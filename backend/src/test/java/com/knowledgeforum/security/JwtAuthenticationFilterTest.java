package com.knowledgeforum.security;

import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.mapper.UserRoleMapper;
import com.knowledgeforum.service.AuthService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JwtAuthenticationFilter 的单元测试，不启动 Redis、数据库或完整 Servlet 容器。
 *
 * <p>AuthService 在这里被 Mock：JWT 签名与声明的真实校验由 JwtTokenServiceTest 覆盖，AuthService 的核对拒绝名单、
 * 查找最新用户由 AuthServiceJwtTest 覆盖。本测试用 MockFilterChain 在请求进入下一个节点时抓取 SecurityContext，
 * 验证该时刻的 principal/authority，以及请求结束后上下文已被清理，不会污染复用的线程。</p>
 */
class JwtAuthenticationFilterTest {

    private AuthService authService;
    private UserRoleMapper userRoleMapper;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        userRoleMapper = mock(UserRoleMapper.class);
        filter = new JwtAuthenticationFilter(authService, userRoleMapper);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest request(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/auth/me");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private Authentication runAndCaptureAuthentication(MockHttpServletRequest request)
            throws ServletException, IOException {
        // 不在外部先取上下文，而是让假的下游过滤器在真实调用时刻读取，验证身份确实对后续鉴权可见。
        AtomicReference<Authentication> observed = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (servletRequest, servletResponse) -> observed.set(SecurityContextHolder.getContext().getAuthentication()));
        return observed.get();
    }

    @Test
    void validTokenUsesDatabaseUserAndLiveDatabaseRolesThenClearsContext() throws Exception {
        UserVO user = new UserVO(42L, "alice", "Alice", "", "", null);
        when(authService.getUserByToken("good-token")).thenReturn(user);
        when(userRoleMapper.selectRoleCodesByUserId(42L))
                .thenReturn(Arrays.asList("ROLE_USER", " ROLE_ADMIN ", "ROLE_USER", "", null));

        // 故意注入空白、重复和空角色，确保实时角色规范化后才成为 authority，而不是原样信任数据库文本。
        Authentication observed = runAndCaptureAuthentication(request("Bearer good-token"));

        assertTrue(observed.isAuthenticated());
        assertSame(user, observed.getPrincipal());
        assertNull(observed.getCredentials());
        Set<String> authorities = observed.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        assertEquals(Set.of("ROLE_USER", "ROLE_ADMIN"), authorities);
        assertEquals(List.of("ROLE_USER", "ROLE_ADMIN"), user.getRoles(),
                "the current role codes are exposed to /auth/me for UI capability hints only");
        verify(authService).getUserByToken("good-token");
        verify(userRoleMapper).selectRoleCodesByUserId(42L);
        assertNull(SecurityContextHolder.getContext().getAuthentication(), "request-scoped context must not leak");
    }

    @Test
    void missingAuthorizationNeverTouchesTokenServiceOrDatabase() throws Exception {
        Authentication observed = runAndCaptureAuthentication(request(null));

        assertNull(observed);
        verify(authService, never()).getUserByToken(org.mockito.ArgumentMatchers.anyString());
        verify(userRoleMapper, never()).selectRoleCodesByUserId(org.mockito.ArgumentMatchers.anyLong());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void expiredInvalidOrRevokedTokenStaysAnonymous() throws Exception {
        // AuthService 对过期、篡改、拒绝名单命中的令牌统一返回 null；过滤器不应继续查角色。
        when(authService.getUserByToken("expired-token")).thenReturn(null);

        Authentication observed = runAndCaptureAuthentication(request("Bearer expired-token"));

        assertNull(observed);
        verify(authService).getUserByToken("expired-token");
        verify(userRoleMapper, never()).selectRoleCodesByUserId(org.mockito.ArgumentMatchers.anyLong());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void validTokenWithoutAnyRoleIsNotAuthenticated() throws Exception {
        when(authService.getUserByToken("no-role-token")).thenReturn(new UserVO(7L, "guest", "Guest", "", "", null));
        when(userRoleMapper.selectRoleCodesByUserId(7L)).thenReturn(List.of("", "  "));

        // 即使令牌签名有效，只要数据库没有任何有效角色就保持匿名，受保护接口仍会返回 401。
        Authentication observed = runAndCaptureAuthentication(request("Bearer no-role-token"));

        assertNull(observed, "a principal with no authority must not become authenticated");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void revocationListFailureFailsClosedAndDoesNotBreakFilterChain() throws Exception {
        when(authService.getUserByToken("redis-down-token")).thenThrow(new IllegalStateException("redis unavailable"));

        Authentication observed = runAndCaptureAuthentication(request("Bearer redis-down-token"));

        assertNull(observed, "backend outage must not accidentally authenticate the request");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void roleLookupFailureFailsClosed() throws Exception {
        when(authService.getUserByToken("db-down-token")).thenReturn(new UserVO(8L, "bob", "Bob", "", "", null));
        when(userRoleMapper.selectRoleCodesByUserId(8L)).thenThrow(new RuntimeException("database unavailable"));

        Authentication observed = runAndCaptureAuthentication(request("Bearer db-down-token"));

        assertNull(observed);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void doesNotReplaceAnAuthenticationAlreadyPresentInContext() throws Exception {
        UserVO user = new UserVO(9L, "existing", "Existing", "", "", null);
        Authentication existing = new UsernamePasswordAuthenticationToken(user, null, List.of());
        SecurityContextHolder.getContext().setAuthentication(existing);

        // 模拟前序过滤器已经建立的认证：本过滤器既不查询 token，也不得在 finally 中清掉不属于它的身份。
        MockHttpServletRequest request = request("Bearer some-token");
        AtomicReference<Authentication> observed = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (servletRequest, servletResponse) -> observed.set(SecurityContextHolder.getContext().getAuthentication()));

        assertSame(existing, observed.get());
        assertFalse(observed.get().getAuthorities().iterator().hasNext());
        verify(authService, never()).getUserByToken(org.mockito.ArgumentMatchers.anyString());
        assertSame(existing, SecurityContextHolder.getContext().getAuthentication(),
                "a pre-existing authentication belongs to the caller and must not be cleared here");
    }
}

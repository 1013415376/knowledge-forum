package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.config.SecurityConfig;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.security.JwtAuthenticationFilter;
import com.knowledgeforum.service.CategoryService;
import com.knowledgeforum.service.PostService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/posts/following} 的 URL 级鉴权回归（MockMvc 切片，不连 MySQL/Redis）。
 *
 * <p>背景：该路径曾经被 SecurityConfig 里更靠后的公开规则 {@code GET /api/posts/*} 的 permitAll 提前放行，
 * 匿名请求会带着 {@code id="following"} 落到 {@code /api/posts/{id}} 的详情接口。现在 {@code /following}
 * 必须作为一条 literals-only 的独立规则排在通配公开规则之前且只允许 ROLE_USER。本测试锁住三件事：</p>
 * <ul>
 *   <li>匿名访问在过滤器链就被 401 拒绝，Service/Controller 不会被调用；</li>
 *   <li>带 ROLE_USER 的已认证用户可正常访问（转发 page/size/sort/category 参数，响应为统一 Result 分页包装）；</li>
 *   <li>已认证但没有 ROLE_USER 的用户（空权限或仅 ROLE_ADMIN）一律 403。</li>
 * </ul>
 *
 * <p>真实 {@link JwtAuthenticationFilter} 依赖 AuthService、Redis 与数据库，不在 Web 切片范围内；
 * 这里用 Mockito 替换它，并仅依据测试专用的 {@code Authorization: Bearer test-<role>} 头写入
 * SecurityContextHolder，从而在不签发真实 JWT 的前提下驱动 Spring Security 的授权规则。</p>
 */
@WebMvcTest(controllers = PostController.class)
@Import(SecurityConfig.class)
class PostFollowingSecurityTest {

    private static final String BEARER_PREFIX = "Bearer test-";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PostService postService;

    @MockitoBean
    private CategoryService categoryService;

    @MockitoBean
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @BeforeEach
    void wireTestAuthFilter() throws Exception {
        // JwtAuthenticationFilter 是 final 方法的 OncePerRequestFilter（doFilter 为 final），inline Mockito 可对 doFilter 打桩。
        // 该 mock 同时会被 Spring Boot 注册为普通 Servlet Filter；外面的安全链无关紧要，安全链内部的实例才是建立认证的地方。
        doAnswer(invocation -> {
            HttpServletRequest request = (HttpServletRequest) invocation.getArgument(0);
            HttpServletResponse response = (HttpServletResponse) invocation.getArgument(1);
            FilterChain chain = invocation.getArgument(2);
            boolean hadAuthentication = SecurityContextHolder.getContext().getAuthentication() != null;
            if (!hadAuthentication) {
                String header = request.getHeader(HttpHeaders.AUTHORIZATION);
                if (header != null && header.startsWith(BEARER_PREFIX)) {
                    String roleSpec = header.substring(BEARER_PREFIX.length());
                    UserVO principal = new UserVO();
                    principal.setId(7L);
                    principal.setNickname("测试用户");
                    principal.setRoles(Collections.singletonList("USER"));
                    List<SimpleGrantedAuthority> authorities;
                    if ("user".equals(roleSpec)) {
                        authorities = Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER"));
                    } else if ("admin-only".equals(roleSpec)) {
                        authorities = Collections.singletonList(new SimpleGrantedAuthority("ROLE_ADMIN"));
                    } else {
                        // 已认证但没有任何业务角色：hasRole("USER") 必须拒绝，而不是只看“是否登录”。
                        authorities = Collections.emptyList();
                    }
                    SecurityContextHolder.getContext()
                            .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, authorities));
                }
            }
            try {
                chain.doFilter(request, response);
            } finally {
                if (!hadAuthentication) {
                    SecurityContextHolder.clearContext();
                }
            }
            return null;
        }).when(jwtAuthenticationFilter).doFilter(any(), any(), any());
    }

    @Test
    void anonymousRequestIsRejectedWith401BeforeControllerRuns() throws Exception {
        mockMvc.perform(get("/api/posts/following"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.data").doesNotExist());

        verifyNoInteractions(postService, categoryService);
    }

    @Test
    void authenticatedUserWithRoleUserCanReadFollowingFeed() throws Exception {
        when(postService.listFollowing(eq(1), eq(10), isNull(), eq("latest"), eq(7L)))
                .thenReturn(new PageResult<PostListVO>(Collections.emptyList(), 0L, 1, 10));

        mockMvc.perform(get("/api/posts/following").header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.records").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.pages").value(0));

        // 只有通过安全链后才到达 Controller；userId 由 UserContext.requireUserId() 从已验证 principal 中取得。
        verify(postService).listFollowing(1, 10, null, "latest", 7L);
    }

    @Test
    void authenticatedUserWithoutUserRoleIsForbidden() throws Exception {
        mockMvc.perform(get("/api/posts/following").header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + "no-role"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(postService, categoryService);
    }

    @Test
    void authenticatedAdminWithoutUserRoleIsAlsoForbidden() throws Exception {
        // 管理员账号在本项目里也同时拥有 ROLE_USER；若被单独剥夺了 USER 角色，就不能再读普通用户的关注流。
        mockMvc.perform(get("/api/posts/following").header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + "admin-only"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(postService, categoryService);
    }

    @Test
    void followingFeedForwardsPagingCategoryAndSortParameters() throws Exception {
        when(postService.listFollowing(eq(2), eq(9), eq("后端"), eq("hot"), eq(7L)))
                .thenReturn(new PageResult<PostListVO>(Collections.emptyList(), 0L, 2, 9));

        mockMvc.perform(get("/api/posts/following")
                        .param("page", "2")
                        .param("size", "9")
                        .param("sort", "hot")
                        .param("category", "后端")
                        .header(HttpHeaders.AUTHORIZATION, BEARER_PREFIX + "user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(9));

        verify(postService).listFollowing(2, 9, "后端", "hot", 7L);
    }

    @Test
    void malformedPageParameterStillRequiresAuthentication() throws Exception {
        // 即使查询参数非法（page=abc），匿名请求也必须先在过滤器链被 401 拒绝，而不是泄漏 400 详情。
        mockMvc.perform(get("/api/posts/following").param("page", "abc"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        verifyNoInteractions(postService, categoryService);
    }
}

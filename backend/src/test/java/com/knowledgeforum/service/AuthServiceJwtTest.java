package com.knowledgeforum.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.knowledgeforum.dto.AuthResponse;
import com.knowledgeforum.dto.LoginRequest;
import com.knowledgeforum.dto.RegisterRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.mapper.UserRoleMapper;
import com.knowledgeforum.security.JwtTokenService;
import com.knowledgeforum.security.JwtTokenService.IssuedToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AuthService 切换 JWT 后的行为测试：使用真实 JwtTokenService 签发/验证令牌，仅隔离数据库、Redis 与 BCrypt。
 *
 * <p>重点是区分三种状态：有效且未注销→恢复数据库用户；明确撤销→匿名；Redis 无响应或抛错→不推测为有效。
 * 同时验证退出只写当前 jti 的限时标记，以及登录/注册不再把会话写入 Redis。</p>
 */
class AuthServiceJwtTest {

    private static final String SECRET = "unit-test-only-auth-service-jwt-secret-more-than-32-bytes";
    private UserMapper userMapper;
    private UserRoleMapper userRoleMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private PasswordEncoder passwordEncoder;
    private JwtTokenService jwtTokenService;
    private AuthService authService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userMapper = mock(UserMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtTokenService = new JwtTokenService(SECRET, Duration.ofDays(7));
        authService = new AuthService(userMapper, userRoleMapper, redisTemplate, passwordEncoder, jwtTokenService);
    }

    private User user(long id, String username) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setPassword("bcrypt-hash");
        user.setNickname("昵称");
        user.setAvatar("");
        user.setBio("");
        return user;
    }

    @Test
    void loginReturnsRealJwtWithRandomJtiAndDoesNotWriteSessionToRedis() {
        when(userMapper.selectOne(any())).thenReturn(user(5L, "alice"));
        when(passwordEncoder.matches("secret", "bcrypt-hash")).thenReturn(true);
        when(userRoleMapper.selectRoleCodesByUserId(5L)).thenReturn(List.of("ROLE_USER"));

        AuthResponse first = authService.login(new LoginRequest(" alice ", "secret"));
        AuthResponse second = authService.login(new LoginRequest("alice", "secret"));

        JwtTokenService.VerifiedToken verified = jwtTokenService.verify(first.getToken());
        assertEquals(5L, verified.userId());
        assertEquals(List.of("ROLE_USER"), first.getUser().getRoles());
        assertNotEquals(verified.jwtId(), jwtTokenService.verify(second.getToken()).jwtId());
        assertNotEquals(first.getToken(), second.getToken());
        verify(redisTemplate, never()).opsForValue();
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void registerInsertsUserAndRoleThenReturnsJwtForGeneratedPrimaryKey() {
        when(userMapper.selectOne(any())).thenReturn(null);
        when(passwordEncoder.encode("pw123456")).thenReturn("new-bcrypt-hash");
        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User inserted = invocation.getArgument(0);
            inserted.setId(99L);
            return 1;
        });
        when(userRoleMapper.insertUserRole(99L, "ROLE_USER")).thenReturn(1);
        when(userRoleMapper.selectRoleCodesByUserId(99L)).thenReturn(List.of("ROLE_USER"));

        AuthResponse response = authService.register(new RegisterRequest("bob_99", "pw123456", " Bob "));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(saved.capture());
        assertEquals("bob_99", saved.getValue().getUsername());
        assertEquals("Bob", saved.getValue().getNickname());
        assertEquals("new-bcrypt-hash", saved.getValue().getPassword(), "only the BCrypt hash is persisted");
        assertEquals(99L, jwtTokenService.verify(response.getToken()).userId());
        assertEquals("bob_99", response.getUser().getUsername());
        assertEquals(List.of("ROLE_USER"), response.getUser().getRoles());
        verify(userRoleMapper).insertUserRole(99L, "ROLE_USER");
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void validUnrevokedJwtRestoresCurrentDatabaseUser() {
        IssuedToken issued = jwtTokenService.issue(42L);
        User current = user(42L, "alice");
        current.setNickname("新昵称");
        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + issued.jwtId())).thenReturn(false);
        when(userMapper.selectById(42L)).thenReturn(current);

        UserVO result = authService.getUserByToken(issued.token());

        assertNotNull(result);
        assertEquals(42L, result.getId());
        assertEquals("新昵称", result.getNickname(), "profile comes from the database, not from JWT claims");
        verify(redisTemplate).hasKey(AuthService.REVOKED_TOKEN_PREFIX + issued.jwtId());
        verify(userMapper).selectById(42L);
    }

    @Test
    void revokedOrUnknownRedisResultIsRejectedBeforeUserLookup() {
        IssuedToken first = jwtTokenService.issue(42L);
        IssuedToken second = jwtTokenService.issue(42L);
        IssuedToken third = jwtTokenService.issue(42L);
        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + first.jwtId())).thenReturn(true);
        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + second.jwtId())).thenReturn(null);

        assertNull(authService.getUserByToken(first.token()));
        assertNull(authService.getUserByToken(second.token()), "unknown Redis result must fail closed");
        verify(userMapper, never()).selectById(anyLong());

        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + third.jwtId())).thenReturn(false);
        when(userMapper.selectById(42L)).thenReturn(user(42L, "alice"));
        assertNotNull(authService.getUserByToken(third.token()));
    }

    @Test
    void logoutRevokesOnlyCurrentJtiWithBoundedRemainingTtl() {
        IssuedToken first = jwtTokenService.issue(12L);
        IssuedToken second = jwtTokenService.issue(12L);
        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        authService.logout(first.token());

        verify(valueOperations).set(eq(AuthService.REVOKED_TOKEN_PREFIX + first.jwtId()), eq("1"), ttl.capture());
        assertTrue(!ttl.getValue().isZero() && !ttl.getValue().isNegative());
        assertTrue(ttl.getValue().compareTo(Duration.ofDays(7)) <= 0);
        assertTrue(ttl.getValue().compareTo(Duration.ofDays(7).minusMinutes(1)) > 0,
                "TTL is tied to the token's remaining validity instead of a fresh or infinite session");

        // 同一用户的另一枚登录令牌使用另一个 jti；撤销第一枚不应误伤第二枚。
        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + second.jwtId())).thenReturn(false);
        when(userMapper.selectById(12L)).thenReturn(user(12L, "alice"));
        assertNotNull(authService.getUserByToken(second.token()));
    }

    @Test
    void logoutIgnoresMissingMalformedTamperedOrExpiredTokenWithoutTouchingRedis() {
        IssuedToken issued = jwtTokenService.issue(3L);
        String[] segments = issued.token().split("\\.");
        String tampered = segments[0] + "." + segments[1] + "." + "A".repeat(segments[2].length());
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String expired = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience(JwtTokenService.AUDIENCE)
                .withSubject("3").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now.minusSeconds(120)).withExpiresAt(now.minusSeconds(60))
                .sign(Algorithm.HMAC256(SECRET));

        authService.logout(null);
        authService.logout("");
        authService.logout("not-a-jwt");
        authService.logout(tampered);
        authService.logout(expired);

        verify(redisTemplate, never()).opsForValue();
        verifyNoInteractions(valueOperations);
    }

    @Test
    void invalidExpiredAndDeletedUserCasesDoNotHitWrongStores() {
        IssuedToken deleted = jwtTokenService.issue(8L);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String expired = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience(JwtTokenService.AUDIENCE)
                .withSubject("8").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now.minusSeconds(120)).withExpiresAt(now.minusSeconds(60))
                .sign(Algorithm.HMAC256(SECRET));

        assertNull(authService.getUserByToken(null));
        assertNull(authService.getUserByToken("garbage"));
        assertNull(authService.getUserByToken(expired));
        verifyNoInteractions(redisTemplate);
        verifyNoInteractions(userMapper);

        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + deleted.jwtId())).thenReturn(false);
        when(userMapper.selectById(8L)).thenReturn(null);
        assertNull(authService.getUserByToken(deleted.token()), "deleted accounts cannot keep using old JWTs");
        verify(userMapper).selectById(8L);
    }

    @Test
    void redisFailureDuringAllowlistCheckPropagatesSoFilterCanFailClosed() {
        IssuedToken issued = jwtTokenService.issue(42L);
        when(redisTemplate.hasKey(AuthService.REVOKED_TOKEN_PREFIX + issued.jwtId()))
                .thenThrow(new IllegalStateException("redis unavailable"));

        assertThrows(IllegalStateException.class, () -> authService.getUserByToken(issued.token()));
        verify(userMapper, never()).selectById(anyLong());
    }
}

package com.knowledgeforum.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.exceptions.TokenExpiredException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.knowledgeforum.security.JwtTokenService.IssuedToken;
import com.knowledgeforum.security.JwtTokenService.VerifiedToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JWT 元数据与安全边界单元测试：真实执行签名、验签和过期校验，不依赖 Spring、数据库或 Redis。 */
class JwtTokenServiceTest {

    private static final String SECRET = "unit-test-only-jwt-hmac-secret-with-more-than-32-bytes";
    private static final String OTHER_SECRET = "another-unit-test-jwt-secret-with-at-least-32-bytes";
    private static final Duration TTL = Duration.ofDays(7);

    private JwtTokenService tokenService;

    @BeforeEach
    void setUp() {
        tokenService = new JwtTokenService(SECRET, TTL);
    }

    @Test
    void issueCreatesVerifiableHs256TokenWithOnlyRequiredIdentityClaims() {
        Instant before = Instant.now().minusSeconds(1);
        IssuedToken issued = tokenService.issue(42L);
        Instant after = Instant.now().plusSeconds(1);

        String[] segments = issued.token().split("\\.");
        assertEquals(3, segments.length, "JWT must contain header, payload and signature");
        DecodedJWT decoded = JWT.decode(issued.token());
        assertEquals("HS256", decoded.getAlgorithm());
        assertEquals(JwtTokenService.ISSUER, decoded.getIssuer());
        assertEquals(List.of(JwtTokenService.AUDIENCE), decoded.getAudience());
        assertEquals("42", decoded.getSubject());
        assertEquals(issued.jwtId(), decoded.getId());
        assertNotNull(issued.jwtId());
        assertEquals(issued.issuedAt(), decoded.getIssuedAtAsInstant());
        assertEquals(issued.expiresAt(), decoded.getExpiresAtAsInstant());
        assertEquals(TTL, Duration.between(decoded.getIssuedAtAsInstant(), decoded.getExpiresAtAsInstant()));
        assertTrue(!decoded.getIssuedAtAsInstant().isBefore(before) && !decoded.getIssuedAtAsInstant().isAfter(after));
        assertTrue(decoded.getClaim("roles").isMissing(), "roles must come from the database, not from the JWT");
        assertTrue(decoded.getClaim("password").isMissing());

        VerifiedToken verified = tokenService.verify(issued.token());
        assertEquals(42L, verified.userId());
        assertEquals(issued.jwtId(), verified.jwtId());
        assertEquals(issued.expiresAt(), verified.expiresAt());
    }

    @Test
    void everyIssueUsesRandomJtiAndExpiresByConfiguredPositiveTtl() {
        IssuedToken first = tokenService.issue(7L);
        IssuedToken second = tokenService.issue(7L);

        assertNotEquals(first.jwtId(), second.jwtId());
        assertNotEquals(first.token(), second.token());
        Duration remaining = tokenService.remainingValidity(tokenService.verify(first.token()));
        assertTrue(!remaining.isNegative() && !remaining.isZero());
        assertTrue(remaining.compareTo(TTL) <= 0);
        JwtTokenService shortLived = new JwtTokenService(SECRET, Duration.ofSeconds(90));
        DecodedJWT decoded = JWT.decode(shortLived.issue(1L).token());
        assertEquals(90, Duration.between(decoded.getIssuedAtAsInstant(), decoded.getExpiresAtAsInstant()).toSeconds());
    }

    @Test
    void tamperedPayloadFailsSignatureVerification() {
        String token = tokenService.issue(42L).token();
        String[] segments = token.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(segments[1]), StandardCharsets.UTF_8);
        assertTrue(payload.contains("\"sub\":\"42\""));
        byte[] forgedPayload = payload.replace("\"sub\":\"42\"", "\"sub\":\"1\"").getBytes(StandardCharsets.UTF_8);
        String forged = segments[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(forgedPayload)
                + "." + segments[2];

        assertThrows(JWTVerificationException.class, () -> tokenService.verify(forged));
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String foreign = new JwtTokenService(OTHER_SECRET, TTL).issue(42L).token();

        assertThrows(JWTVerificationException.class, () -> tokenService.verify(foreign));
    }

    @Test
    void expiredAndWrongAudienceOrIssuerTokensAreRejected() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Algorithm algorithm = Algorithm.HMAC256(SECRET);
        String expired = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience(JwtTokenService.AUDIENCE)
                .withSubject("42").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now.minusSeconds(120)).withExpiresAt(now.minusSeconds(60)).sign(algorithm);
        String wrongAudience = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience("another-api")
                .withSubject("42").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now).withExpiresAt(now.plus(TTL)).sign(algorithm);
        String wrongIssuer = JWT.create().withIssuer("another-issuer").withAudience(JwtTokenService.AUDIENCE)
                .withSubject("42").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now).withExpiresAt(now.plus(TTL)).sign(algorithm);

        assertThrows(TokenExpiredException.class, () -> tokenService.verify(expired));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(wrongAudience));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(wrongIssuer));
    }

    @Test
    void malformedOrIncompleteTokensAreRejectedAsVerificationFailures() {
        assertThrows(JWTVerificationException.class, () -> tokenService.verify("not-a-jwt"));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(""));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(null));

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        // 即使签名正确，也必须有 jti 和数字用户 ID 才能进入后续撤销检查与数据库查询。
        String missingJti = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience(JwtTokenService.AUDIENCE)
                .withSubject("42").withIssuedAt(now).withExpiresAt(now.plus(TTL)).sign(Algorithm.HMAC256(SECRET));
        String nonNumericSubject = JWT.create().withIssuer(JwtTokenService.ISSUER).withAudience(JwtTokenService.AUDIENCE)
                .withSubject("alice").withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now).withExpiresAt(now.plus(TTL)).sign(Algorithm.HMAC256(SECRET));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(missingJti));
        assertThrows(JWTVerificationException.class, () -> tokenService.verify(nonNumericSubject));
    }

    @Test
    void weakSecretOrNonPositiveTtlFailsFast() {
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenService(null, TTL));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenService("too-short", TTL));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenService("短密钥".repeat(3), TTL));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenService(SECRET, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenService(SECRET, Duration.ofDays(-1)));
    }
}

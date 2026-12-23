package com.knowledgeforum.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTDecodeException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * 签发并验证本站的 HMAC-SHA256 JWT。
 *
 * <p>JWT 只证明“服务器签发了某个用户 ID 的凭据”，不保存密码、昵称等资料，也不写入角色：用户资料以数据库为准，
 * 权限在每个请求中从数据库实时查询，避免管理员降权或撤销角色后仍被旧令牌授权。需要立即失效时由
 * {@code AuthService} 把本服务返回的 {@code jti} 写入 Redis 拒绝名单，因此本类不依赖 Redis。</p>
 */
@Component
public class JwtTokenService {

    /** 本站固定签发者；验证时同时校验它和受众，其他系统签发的同密钥令牌也不能拿来登录。 */
    public static final String ISSUER = "knowledge-forum";
    /** 本站 Web/App API 的受众标识。 */
    public static final String AUDIENCE = "knowledge-forum-api";

    /** HMAC-SHA256 密钥至少 32 字节（256 bit），太短的口令更容易被离线暴力破解。 */
    private static final int MIN_SECRET_BYTES = 32;

    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final Duration ttl;

    /**
     * Spring 使用的构造器。{@code app.jwt.ttl} 缺省为 7 天；只要密钥长度不足或有效期非正数，就在启动阶段失败，
     * 不带着不安全的默认值静默运行。
     */
    @Autowired
    public JwtTokenService(@Value("${app.jwt.secret}") String secret,
                           @Value("${app.jwt.ttl:7d}") Duration ttl) {
        validate(secret, ttl);
        // 只允许 HMAC256；验证器会拒绝 alg=none 或攻击者换成其他算法后用公钥/空字节验签的令牌。
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        this.algorithm = Algorithm.HMAC256(key);
        this.verifier = JWT.require(algorithm).withIssuer(ISSUER).withAudience(AUDIENCE).build();
        this.ttl = ttl;
    }

    /**
     * 为指定用户签发新 JWT。
     *
     * <p>{@code sub} 是稳定的用户主键；{@code iat}/{@code exp} 使用 UTC 秒级时间；{@code jti} 每次都随机生成，
     * 让退出登录可以只撤销当前这一枚令牌而不影响同账号的其他设备。时间截断到秒，保证返回的过期时间与令牌内一致。</p>
     */
    public IssuedToken issue(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("JWT subject must not be null");
        }
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(ttl);
        String jwtId = UUID.randomUUID().toString();
        String token = JWT.create()
                .withIssuer(ISSUER)
                .withAudience(AUDIENCE)
                .withSubject(userId.toString())
                .withJWTId(jwtId)
                .withIssuedAt(issuedAt)
                .withExpiresAt(expiresAt)
                .sign(algorithm);
        return new IssuedToken(token, jwtId, issuedAt, expiresAt);
    }

    /**
     * 验证签名、签发者、受众、有效期和必需声明，返回后续业务需要的身份字段。
     *
     * <p>任何格式错误、篡改、过期或声明缺失都抛 {@link JWTVerificationException}，调用方按“未登录”处理。
     * 这个方法不判断角色，也不查询 Redis 拒绝名单。</p>
     */
    public VerifiedToken verify(String token) {
        if (token == null || token.isBlank()) {
            throw new JWTDecodeException("JWT must not be blank");
        }
        DecodedJWT jwt = verifier.verify(token);
        String subject = jwt.getSubject();
        String jwtId = jwt.getId();
        Instant expiresAt = jwt.getExpiresAtAsInstant();
        // 验签只能证明内容由持密钥者签发；仍然显式要求所有声明都存在，避免误签的缺字段令牌被当作完整身份。
        if (subject == null || jwtId == null || jwtId.isBlank()
                || jwt.getIssuedAtAsInstant() == null || expiresAt == null) {
            throw new JWTDecodeException("JWT is missing required claims");
        }
        try {
            return new VerifiedToken(Long.parseLong(subject), jwtId, expiresAt);
        } catch (NumberFormatException e) {
            throw new JWTDecodeException("JWT subject is not a numeric user id", e);
        }
    }

    /** 返回从当前时刻到该令牌自然过期还剩的时间；已过期时可能为零或负数，调用方据此决定是否还能撤销。 */
    public Duration remainingValidity(VerifiedToken token) {
        return Duration.between(Instant.now(), token.expiresAt());
    }

    private static void validate(String secret, Duration ttl) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("app.jwt.secret must contain at least 32 UTF-8 bytes");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("app.jwt.ttl must be positive");
        }
    }

    /** 新签发的令牌及需要持久化/返回的元数据；令牌字符串本身不透明，客户端不应依赖具体 claim 格式。 */
    public record IssuedToken(String token, String jwtId, Instant issuedAt, Instant expiresAt) {
    }

    /** 验签通过后的最小身份信息；{@code expiresAt} 用于计算退出时 Redis 拒绝标记的剩余 TTL。 */
    public record VerifiedToken(long userId, String jwtId, Instant expiresAt) {
    }
}

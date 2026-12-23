package com.knowledgeforum.service;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.AuthResponse;
import com.knowledgeforum.dto.LoginRequest;
import com.knowledgeforum.dto.RegisterRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.mapper.UserRoleMapper;
import com.knowledgeforum.security.JwtTokenService;
import com.knowledgeforum.security.JwtTokenService.IssuedToken;
import com.knowledgeforum.security.JwtTokenService.VerifiedToken;
import com.knowledgeforum.security.RoleCodes;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 认证服务：注册、登录、退出，以及 JWT 的签发、验证和注销。
 *
 * <p>令牌模型：
 * <ul>
 *   <li>登录/注册成功后由 {@link JwtTokenService} 签发 HMAC-SHA256 JWT，只携带用户 ID、签发者、受众、签发/过期时间和随机
 *       {@code jti}，有效期由 {@code app.jwt.ttl} 控制（默认 7 天）。服务端不保存正常登录的会话副本，验签即可识别用户。</li>
 *   <li>每次请求再由数据库读取用户资料和实时角色；JWT 不包含角色，因此降权、角色撤销或删除用户无需等令牌过期才生效。</li>
 *   <li>退出时将当前令牌的 {@code jti} 写入 Redis 拒绝名单，TTL 只到该令牌自然过期为止。验签通过的令牌还必须不在拒绝名单中，
 *       且对应用户仍存在。同一账号的其他设备使用不同 {@code jti}，不会被这次退出波及。</li>
 * </ul>
 *
 * <p>失效与故障边界：
 * <ul>
 *   <li>签名错误、格式错误、非本站签发、过期或缺少必需声明的令牌由 {@link #getUserByToken(String)} 转为 null（未登录），
 *       不会访问 Redis 或数据库。</li>
 *   <li>Redis 拒绝名单查询失败、数据库查询失败等基础设施异常不会被吞掉：过滤器按 fail-closed 清空认证，
 *       受保护接口返回 401，而不会误放行。缺少拒绝名单的确认结果同样按无效令牌处理。</li>
 *   <li>切换为 JWT 后旧的随机 UUID 会话不再被接受；Redis 里遗留的 {@code forum:token:*} 只会在原 TTL 到期后自然消失。</li>
 * </ul>
 *
 * <p>本类负责认证与角色初始化的业务规则；全局 URL 授权由 SecurityConfig 负责，资源归属校验仍由各业务 Service 完成。
 */
@Service
public class AuthService {

    /** 已退出 JWT 的拒绝名单前缀，后接令牌的随机 jti；值只是占位标记，存在即表示拒绝。 */
    public static final String REVOKED_TOKEN_PREFIX = "forum:jwt:revoked:";
    /** Authorization 头前缀 */
    private static final String BEARER_PREFIX = "Bearer ";

    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final StringRedisTemplate redisTemplate;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;

    public AuthService(UserMapper userMapper, UserRoleMapper userRoleMapper, StringRedisTemplate redisTemplate,
                       PasswordEncoder passwordEncoder, JwtTokenService jwtTokenService) {
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.redisTemplate = redisTemplate;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
    }

    /**
     * 注册新用户并自动登录。
     *
     * <p>流程：去除首尾空白 → 校验用户名/昵称（为 null 或昵称为空抛 400）→ 按用户名查重（已存在抛 409）→
     * BCrypt 加密密码、以空头像/空简介和当前时间构造用户 → 写入 forum_user 并授予 ROLE_USER →
     * 为用户主键签发 JWT 并随用户信息一起返回。</p>
     *
     * @param request 注册请求，含 username、password、nickname
     * @return JWT 与新注册用户的 UserVO（角色只用于本次响应展示）
     * @throws BusinessException 400 用户名/昵称缺失；409 用户名已存在（含并发注册命中唯一索引）
     */
    @Transactional(rollbackFor = Exception.class)
    public AuthResponse register(RegisterRequest request) {
        String username = request.getUsername() == null ? null : request.getUsername().trim();
        String nickname = request.getNickname() == null ? null : request.getNickname().trim();
        if (username == null || nickname == null || nickname.isEmpty()) {
            throw new BusinessException(400, "用户名和昵称不能为空");
        }
        // 先查重给出友好提示；并发注册同一用户名时由下方唯一索引兜底
        if (findByUsername(username) != null) {
            throw new BusinessException(409, "用户名已存在，请换一个试试");
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setNickname(nickname);
        user.setAvatar("");
        user.setBio("");
        user.setCreatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册同一用户名时由唯一索引兜底
            throw new BusinessException(409, "用户名已存在，请换一个试试");
        }
        // 用户与角色在同一数据库事务中创建；角色种子缺失时回滚，避免注册出无法访问受保护接口的账号
        if (userRoleMapper.insertUserRole(user.getId(), RoleCodes.ROLE_USER) != 1) {
            throw new BusinessException(500, "用户角色初始化失败，请稍后重试");
        }
        UserVO userVO = UserVO.from(user);
        // 注册成功即登录：为已写入数据库的主键签发 JWT，并返回本次实时查询到的角色供前端展示
        String token = jwtTokenService.issue(user.getId()).token();
        userVO.setRoles(roleCodesOf(user.getId()));
        return new AuthResponse(token, userVO);
    }

    /**
     * 用户名密码登录。
     *
     * <p>按去空白后的用户名查询 forum_user，再用 BCrypt 校验明文密码。
     * 用户不存在、密码为空或密码不匹配时统一抛 401，不暴露具体原因。
     * 登录每次签发带新随机 {@code jti} 的 JWT，不会撤销旧令牌；旧令牌在自己的过期时间到达后自然失效。</p>
     *
     * @param request 登录请求，含 username、password
     * @return JWT 与登录用户的 UserVO（角色只用于本次响应展示）
     * @throws BusinessException 401 用户名或密码错误
     */
    public AuthResponse login(LoginRequest request) {
        String username = request.getUsername() == null ? null : request.getUsername().trim();
        User user = username == null ? null : findByUsername(username);
        // 用户不存在与密码错误统一返回 401，避免暴露账号是否存在
        if (user == null || user.getPassword() == null
                || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BusinessException(401, "用户名或密码错误");
        }
        UserVO userVO = UserVO.from(user);
        // 签发 JWT 不需要读写 Redis；角色只是随当次登录响应返回，不能成为客户端的授权依据。
        String token = jwtTokenService.issue(user.getId()).token();
        userVO.setRoles(roleCodesOf(user.getId()));
        return new AuthResponse(token, userVO);
    }

    /**
     * 退出登录：把当前 JWT 的 {@code jti} 加入 Redis 拒绝名单，直到它本来应该过期的时刻。
     *
     * <p>幂等且局部失效：失效、空或已过期令牌直接忽略；有效令牌使用 SET 写带绝对剩余 TTL 的标记，重复退出不会延长或缩短它。
     * 只撤销传入的这一枚令牌，不影响同账号的其他设备或其他用户。登录态校验由调用方（Controller）保证。</p>
     *
     * @param token 待注销的 JWT（不含 "Bearer " 前缀），允许为 null
     */
    public void logout(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        VerifiedToken verified;
        try {
            // 在写拒绝名单前也验签，避免任意字符串写入 Redis；控制器收到的令牌通常已由过滤器验证过。
            verified = jwtTokenService.verify(token);
        } catch (JWTVerificationException e) {
            return;
        }
        Duration remaining = jwtTokenService.remainingValidity(verified);
        if (!remaining.isZero() && !remaining.isNegative()) {
            // TTL 与令牌自身 exp 对齐，避免已注销的 jti 永久堆积；即使时钟偏差导致早一点过期，令牌本身也已到 exp。
            redisTemplate.opsForValue().set(REVOKED_TOKEN_PREFIX + verified.jwtId(), "1", remaining);
        }
    }

    /**
     * 验证 JWT 并恢复当前数据库中的登录用户。
     *
     * <p>先用 {@link JwtTokenService#verify(String)} 校验签名与全部标准声明；通过后再确认 Redis 中没有该 {@code jti}
     * 的退出标记，最后按 {@code sub} 查询最新用户资料。无效/过期/已退出或用户已被删除时返回 null，便于过滤器按匿名处理。
     * 如果 Redis 或数据库不可用，异常会向上抛出，由过滤器按未登录处理而不是静默绕过注销名单。</p>
     *
     * @param token 纯 JWT 字符串，允许为 null/空
     * @return 最新用户公开信息（不含角色，角色由过滤器实时查询）；无效或已撤销返回 null
     */
    public UserVO getUserByToken(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        VerifiedToken verified;
        try {
            verified = jwtTokenService.verify(token);
        } catch (JWTVerificationException e) {
            return null;
        }
        Boolean revoked = redisTemplate.hasKey(REVOKED_TOKEN_PREFIX + verified.jwtId());
        // 只有 Redis 明确回答“不存在”才继续；null 表示结果未知，与查询异常一样必须 fail-closed。
        if (!Boolean.FALSE.equals(revoked)) {
            return null;
        }
        User user = userMapper.selectById(verified.userId());
        return user == null ? null : UserVO.from(user);
    }

    /**
     * 从 Authorization 请求头中解析 Bearer JWT。
     *
     * <p>前缀匹配忽略大小写（如 "bearer xxx" 也可），并去除前缀与 token 两端空白；
     * 头为空、不是 Bearer 前缀或 token 部分为空时返回 null。这里不判断令牌内容是否有效。</p>
     *
     * @param authorization 原始 Authorization 请求头，允许为 null
     * @return 纯 JWT；解析失败返回 null
     */
    public static String resolveToken(String authorization) {
        if (authorization == null) {
            return null;
        }
        String header = authorization.trim();
        if (header.length() <= BEARER_PREFIX.length()
                || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    /** 按用户名唯一查询用户（用户名在注册时保证唯一）。 */
    private User findByUsername(String username) {
        return userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
    }

    /** 查询用户当前角色码；仅用于认证响应展示，令牌和拒绝名单中都不保存角色。 */
    private List<String> roleCodesOf(Long userId) {
        List<String> codes = userRoleMapper.selectRoleCodesByUserId(userId);
        return codes == null ? List.of() : codes;
    }
}

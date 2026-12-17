package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.AuthResponse;
import com.knowledgeforum.dto.LoginRequest;
import com.knowledgeforum.dto.RegisterRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.UserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 认证服务：注册、登录、退出，以及基于 Redis 的 token 会话管理。
 *
 * <p>核心流程：
 * <ul>
 *   <li>注册：字段校验 → 用户名查重 → BCrypt 加密密码 → 写入 forum_user → 生成 token 并自动登录。</li>
 *   <li>登录：按用户名查询论坛用户 → 用 BCrypt 校验密码 → 生成 token。</li>
 *   <li>鉴权：token 以 {@code forum:token:{token}} 为 key 存入 Redis，value 是 UserVO 的 JSON 快照，
 *       TTL 7 天；{@code AuthInterceptor} 在每个请求中通过 {@link #resolveToken(String)} 与
 *       {@link #getUserByToken(String)} 还原用户并写入 UserContext。</li>
 *   <li>退出：删除对应的 Redis token key，该 token 立即失效。</li>
 * </ul>
 *
 * <p>会话与权限要点：
 * <ul>
 *   <li>用户表为 forum_user；数据库只保存 BCrypt 密码哈希，UserVO 快照中不包含密码。</li>
 *   <li>token 是无签名的随机 UUID，会话是否有效完全取决于 Redis 中是否存在对应 key，无法在本地伪造。</li>
 *   <li>登录失败统一返回 401“用户名或密码错误”，不区分用户不存在与密码错误，避免账号枚举。</li>
 *   <li>注册先查重给出友好提示，并发场景下由 username 唯一索引兜底（DuplicateKeyException 转为 409）。</li>
 *   <li>本类只负责“签发/查询/删除 token”；受保护接口是否必须登录由拦截器与各 Controller 中的
 *       {@code UserContext.requireUser()} 决定，例如退出登录的登录校验就在 Controller 层完成。</li>
 * </ul>
 *
 * <p>注意：除 {@link #getUserByToken(String)} 在 JSON 解析失败时返回 null 外，Redis 读写异常不会在此吞掉，
 * 会向上抛出并由全局异常处理兜底。
 */
@Service
public class AuthService {

    /** Redis token key 前缀 */
    public static final String TOKEN_PREFIX = "forum:token:";
    /** token 有效期 7 天 */
    private static final Duration TOKEN_TTL = Duration.ofDays(7);
    /** Authorization 头前缀 */
    private static final String BEARER_PREFIX = "Bearer ";

    private final UserMapper userMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(UserMapper userMapper, StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.userMapper = userMapper;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * 注册新用户并自动登录。
     *
     * <p>流程：去除首尾空白 → 校验用户名/昵称（为 null 或昵称为空抛 400）→ 按用户名查重（已存在抛 409）→
     * BCrypt 加密密码、以空头像/空简介和当前时间构造用户 → 写入 forum_user →
     * 生成 7 天有效的 token 并随用户信息一起返回。
     *
     * @param request 注册请求，含 username、password、nickname
     * @return token 与新注册用户的 UserVO
     * @throws BusinessException 400 用户名/昵称缺失；409 用户名已存在（含并发注册命中唯一索引）
     * @see #createToken(UserVO)
     */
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
        UserVO userVO = UserVO.from(user);
        // 注册成功即登录：签发新 token 并返回用户信息
        return new AuthResponse(createToken(userVO), userVO);
    }

    /**
     * 用户名密码登录。
     *
     * <p>按去空白后的用户名查询 forum_user，再用 BCrypt 校验明文密码。
     * 用户不存在、密码为空或密码不匹配时统一抛 401，不暴露具体原因。
     * 登录成功不会删除旧 token，旧会话在 7 天 TTL 到期后自然失效。
     *
     * @param request 登录请求，含 username、password
     * @return token 与登录用户的 UserVO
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
        return new AuthResponse(createToken(userVO), userVO);
    }

    /**
     * 退出登录：删除 Redis 中的 token 会话。
     *
     * <p>幂等操作：token 为 null/空字符串时直接忽略；删除后该 token 立即无法通过
     * {@link #getUserByToken(String)} 校验。本方法不判断 token 归属，登录态校验由调用方（Controller）保证。
     *
     * @param token 待注销的 token（不含 "Bearer " 前缀），允许为 null
     */
    public void logout(String token) {
        if (token != null && !token.isEmpty()) {
            redisTemplate.delete(TOKEN_PREFIX + token);
        }
    }

    /**
     * 根据 token 从 Redis 恢复登录用户信息。
     *
     * <p>读取 {@code forum:token:{token}} 中的 JSON 并反序列化为 UserVO；
     * key 不存在（已过期或已退出）或 JSON 解析失败时返回 null，不抛异常，便于拦截器按匿名请求继续处理。
     * 注意：Redis 访问本身出现异常时不会被吞掉，会向上抛出。
     *
     * @param token 纯 token 字符串，允许为 null/空
     * @return 登录用户快照；无效或过期返回 null
     */
    public UserVO getUserByToken(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        String json = redisTemplate.opsForValue().get(TOKEN_PREFIX + token);
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, UserVO.class);
        } catch (JsonProcessingException e) {
            // 旧版本/损坏的会话数据按无效 token 处理，不阻断请求
            return null;
        }
    }

    /**
     * 从 Authorization 请求头中解析 Bearer token。
     *
     * <p>前缀匹配忽略大小写（如 "bearer xxx" 也可），并去除前缀与 token 两端空白；
     * 头为空、不是 Bearer 前缀或 token 部分为空时返回 null。
     *
     * @param authorization 原始 Authorization 请求头，允许为 null
     * @return 纯 token；解析失败返回 null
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

    /**
     * 生成随机 token，并把 UserVO 快照以 JSON 写入 Redis，设置 7 天 TTL。
     *
     * @param userVO 登录/注册成功后的用户快照
     * @return 新生成的 token
     * @throws BusinessException 500 用户信息序列化失败、登录会话创建失败
     */
    private String createToken(UserVO userVO) {
        String token = UUID.randomUUID().toString();
        try {
            String json = objectMapper.writeValueAsString(userVO);
            redisTemplate.opsForValue().set(TOKEN_PREFIX + token, json, TOKEN_TTL);
        } catch (JsonProcessingException e) {
            throw new BusinessException(500, "登录会话创建失败，请稍后重试");
        }
        return token;
    }
}

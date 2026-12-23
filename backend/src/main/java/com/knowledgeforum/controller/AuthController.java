package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.AuthResponse;
import com.knowledgeforum.dto.LoginRequest;
import com.knowledgeforum.dto.RegisterRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口：注册、登录、退出登录与查询当前登录用户。
 *
 * <p>请求链路：本类位于 Controller 层（路由前缀 {@code /api/auth}），只负责接收参数、做登录态断言并
 * 用 {@link Result} 包装响应；注册/登录的业务规则（BCrypt 校验、用户名唯一性、JWT 签发与退出拒绝名单）都在
 * {@link AuthService} 中完成。</p>
 *
 * <p>鉴权模型：{@code SecurityConfig} 仅匿名开放 login/register；{@code JwtAuthenticationFilter} 解析
 * {@code Authorization: Bearer <token>}，验签、检查退出拒绝名单并加载最新用户后，把身份放入 Spring Security 的 SecurityContext。
 * {@code logout}、{@code me} 属于受保护的 {@code /api/**} 路由，未登录或会话失效时由过滤器链统一返回 JSON 401；
 * Controller 中的 {@link UserContext#requireUser()} 作为业务层兜底。</p>
 *
 * <p>异常统一由全局异常处理器转换为 HTTP 状态码 + {@code {code, message, data}} 响应体。</p>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * 用户注册（注册成功即自动登录）。
     *
     * <p>请求：{@code POST /api/auth/register}，Content-Type 为 {@code application/json}。
     * 鉴权：公开接口，无需登录；本接口不读取已有登录态。</p>
     *
     * @param request 注册请求体，字段为用户名、密码、昵称；受 {@code @Valid} 约束，
     *                不合法时由全局异常处理器返回 400
     * @return 统一响应；{@code data} 为 {@link AuthResponse}，含自动生成的 token 与用户信息
     * @throws com.knowledgeforum.common.BusinessException 用户名/昵称业务校验失败（400）、
     *         用户名已存在含并发唯一索引冲突（409）、角色初始化失败（500）
     */
    @PostMapping("/register")
    public Result<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return Result.success(authService.register(request));
    }

    /**
     * 用户登录。
     *
     * <p>请求：{@code POST /api/auth/login}，Content-Type 为 {@code application/json}。
     * 鉴权：无需登录。</p>
     *
     * <p>副作用：校验通过后签发带随机 {@code jti}、默认 7 天有效的 HMAC-SHA256 JWT，并把 token 返回给前端。
     * 正常登录不往 Redis 写入会话副本。</p>
     *
     * @param request 登录请求体，包含用户名和明文密码；受 {@code @Valid} 约束，字段为空返回 400
     * @return 统一响应；{@code data} 为 {@link AuthResponse}，含新 token 与用户信息
     * @throws com.knowledgeforum.common.BusinessException 用户名不存在或密码不匹配（统一返回 401，
     *         不区分具体原因）
     */
    @PostMapping("/login")
    public Result<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.success(authService.login(request));
    }

    /**
     * 退出登录：撤销当前 JWT。
     *
     * <p>请求：{@code POST /api/auth/logout}，无请求体。
     * 鉴权：必须登录；未登录或 token 已失效时由 Spring Security 返回 JSON 401，
     * {@link UserContext#requireUser()} 另行兜底。</p>
     *
     * <p>副作用：把当前 JWT 的随机 {@code jti} 写入 Redis 拒绝名单，TTL 为到令牌自然过期剩余的时间，
     * 使这枚 token 立即失效；重复退出保持幂等且不延长 TTL。进入本方法前过滤器已验签当前 Bearer token，
     * 这里再次解析同一个头以定位需要撤销的 jti。</p>
     *
     * @param authorization 原始 {@code Authorization} 请求头（形如 {@code Bearer xxx}），可为空
     * @return 统一响应，{@code data} 为 {@code null}
     */
    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        UserContext.requireUser();
        authService.logout(AuthService.resolveToken(authorization));
        return Result.success();
    }

    /**
     * 查询当前登录用户信息。
     *
     * <p>请求：{@code GET /api/auth/me}，无参数。
     * 鉴权：必须登录；未登录由 Spring Security 统一返回 401。用户信息和实时角色由
     * {@code JwtAuthenticationFilter} 从数据库加载后放入 SecurityContext 的认证主体，本接口直接读取它，不再重复查库。</p>
     *
     * @return 统一响应；{@code data} 为当前登录用户的 {@link UserVO}
     */
    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.success(UserContext.requireUser());
    }
}

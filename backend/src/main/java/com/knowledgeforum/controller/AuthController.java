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
 * 用 {@link Result} 包装响应；注册/登录的业务规则（BCrypt 校验、用户名唯一性、Redis 会话）都在
 * {@link AuthService} 中完成。</p>
 *
 * <p>鉴权模型：所有 {@code /api/**} 请求都会先经过 {@link com.knowledgeforum.config.AuthInterceptor}，
 * 它按需解析 {@code Authorization: Bearer <token>} 并把 Redis 中的用户信息放入
 * {@code UserContext}（ThreadLocal）；该拦截器不会拒绝未登录请求，因此需要登录的接口（本类中的
 * {@code logout}、{@code me}）必须自行调用 {@link UserContext#requireUser()}，未登录时抛 401。</p>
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
     * 鉴权：无需登录；但若请求携带有效 token，拦截器仍会正常填充 {@code UserContext}，本接口不读取它。</p>
     *
     * @param request 注册请求体，字段为用户名、密码、昵称；受 {@code @Valid} 约束，
     *                不合法时由全局异常处理器返回 400
     * @return 统一响应；{@code data} 为 {@link AuthResponse}，含自动生成的 token 与用户信息
     * @throws com.knowledgeforum.common.BusinessException 用户名/昵称业务校验失败（400）、
     *         用户名已存在含并发唯一索引冲突（409）、会话写入 Redis 失败（500）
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
     * <p>副作用：校验通过后在 Redis 写入会话 {@code forum:token:{token}}（TTL 7 天），
     * 并把 token 返回给前端。</p>
     *
     * @param request 登录请求体，包含用户名和明文密码；受 {@code @Valid} 约束，字段为空返回 400
     * @return 统一响应；{@code data} 为 {@link AuthResponse}，含新 token 与用户信息
     * @throws com.knowledgeforum.common.BusinessException 用户名不存在或密码不匹配（统一返回 401，
     *         不区分具体原因）、会话写入 Redis 失败（500）
     */
    @PostMapping("/login")
    public Result<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.success(authService.login(request));
    }

    /**
     * 退出登录：删除当前 token 对应的 Redis 会话。
     *
     * <p>请求：{@code POST /api/auth/logout}，无请求体。
     * 鉴权：必须登录；未登录或 token 已失效时 {@link UserContext#requireUser()} 抛 401。</p>
     *
     * <p>副作用：删除 Redis 中的 {@code forum:token:{token}}，使该 token 立即失效；删除本身是幂等的。
     * {@code Authorization} 头被声明为可选，仅因为解析失败时无需额外报错——鉴权已由
     * {@code UserContext} 完成，这里拿到的 token 为空时 {@code logout} 内部会直接跳过。</p>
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
     * 鉴权：必须登录；未登录抛 401。用户信息来自 {@code AuthInterceptor} 注入 {@code UserContext}
     * 的 Redis 会话快照，本接口不查数据库。</p>
     *
     * @return 统一响应；{@code data} 为当前登录用户的 {@link UserVO}
     */
    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.success(UserContext.requireUser());
    }
}

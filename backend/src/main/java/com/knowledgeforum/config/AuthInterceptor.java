package com.knowledgeforum.config;

import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 鉴权拦截器：在 Controller 之前解析 {@code Authorization: Bearer <token>}，把 Redis 会话中的
 * {@link UserVO} 放入 {@link UserContext}（ThreadLocal），供后续接口按需读取。
 *
 * <p>在请求链路中的位置：由 {@link WebConfig#addInterceptors} 注册，仅拦截 {@code /api/**} 的动态请求，
 * 不拦截 {@code /uploads/**} 静态资源；每次请求先执行 {@link #preHandle}，Controller 执行完后在
 * {@link #afterCompletion} 中清理上下文。</p>
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li>这是一个“可选登录”解析器而非强制鉴权器：无 token、token 格式不对或 Redis 中查不到会话时
 *       一律不报错、直接放行。这样同一个拦截器既能服务公开读接口（游客可访问），也能让登录用户
 *       获得个性化数据；真正需要登录的接口由方法内调用 {@code UserContext.requireUser()} 抛 401。</li>
 *   <li>会话数据以 JSON 形式存在 Redis，{@link AuthService#getUserByToken} 解析失败会返回 null，
 *       不向外抛异常，避免损坏的缓存影响公开接口。</li>
 *   <li>ThreadLocal 必须在请求入口先清理、请求结束后再清理，防止 Tomcat 线程池复用线程时
 *       上一个请求的用户身份泄漏到下一个请求。</li>
 * </ul>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final AuthService authService;

    public AuthInterceptor(AuthService authService) {
        this.authService = authService;
    }

    /**
     * 请求进入 Controller 前填充登录用户上下文。
     *
     * <p>流程：先清空线程上可能残留的旧用户 → 从 {@code Authorization} 头解析 Bearer token
     * （前缀不区分大小写，非 Bearer 或空 token 视为无 token）→ 通过
     * {@link AuthService#getUserByToken(String)} 从 Redis 读取会话 → 命中则写入 {@code UserContext}。</p>
     *
     * @param request  当前 HTTP 请求，用于读取 {@code Authorization} 头
     * @param response 当前 HTTP 响应，本拦截器不直接写响应
     * @param handler  即将执行的处理器（通常为 Controller 方法）
     * @return 始终返回 {@code true}，不中断请求；登录校验由各接口自行完成
     */
    @Override
    public boolean preHandle(@NonNull HttpServletRequest request,
                             @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        UserContext.clear();
        String token = AuthService.resolveToken(request.getHeader("Authorization"));
        if (token != null) {
            UserVO user = authService.getUserByToken(token);
            if (user != null) {
                UserContext.set(user);
            }
        }
        return true;
    }

    /**
     * 请求处理完成后（包括抛出异常的情况）清理 {@link UserContext}。
     *
     * <p>放在 {@code afterCompletion} 而不是 {@code postHandle}，是为了保证 Controller 抛异常时也会执行，
     * 避免用户信息残留在复用的工作线程上。</p>
     *
     * @param request  当前 HTTP 请求
     * @param response 当前 HTTP 响应
     * @param handler  已执行的处理器
     * @param ex       处理过程中抛出的异常；正常结束时为 {@code null}（本方法不关心）
     */
    @Override
    public void afterCompletion(@NonNull HttpServletRequest request,
                                @NonNull HttpServletResponse response,
                                @NonNull Object handler,
                                Exception ex) {
        UserContext.clear();
    }
}

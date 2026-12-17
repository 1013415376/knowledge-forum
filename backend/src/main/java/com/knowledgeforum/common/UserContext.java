package com.knowledgeforum.common;

import com.knowledgeforum.dto.UserVO;

/**
 * 当前请求登录用户上下文（ThreadLocal）。
 *
 * <p>请求进入时由 AuthInterceptor 解析 token 并调用 {@link #set(UserVO)} 写入，
 * 请求结束时在 finally 中调用 {@link #clear()} 清理，避免线程复用导致用户信息串号或内存泄漏。
 * Controller/Service 需要登录态时统一调用 {@link #requireUser()} 或 {@link #requireUserId()}。</p>
 */
public final class UserContext {

    /** 每个处理请求的线程独立的用户上下文；必须成对 set/clear */
    private static final ThreadLocal<UserVO> HOLDER = new ThreadLocal<>();

    private UserContext() {
        // 工具类，禁止实例化
    }

    /**
     * 将当前请求的登录用户放入线程上下文。
     *
     * @param user 登录用户；未登录时传入 null 或不清除旧值都应在拦截器中处理
     */
    public static void set(UserVO user) {
        HOLDER.set(user);
    }

    /**
     * 获取当前请求的登录用户，未登录返回 null。
     * 仅适用于可选登录的接口（如详情页根据用户附加 liked 状态）。
     */
    public static UserVO get() {
        return HOLDER.get();
    }

    /**
     * 清理当前线程的登录用户，必须在请求结束时调用。
     */
    public static void clear() {
        HOLDER.remove();
    }

    /**
     * 需要登录的接口调用此方法，未登录抛 401。
     *
     * @return 当前登录用户
     */
    public static UserVO requireUser() {
        UserVO user = HOLDER.get();
        if (user == null) {
            throw new BusinessException(401, "请先登录");
        }
        return user;
    }

    /**
     * 获取当前登录用户 ID，等价于 {@code requireUser().getId()}。
     *
     * @return 当前用户 ID
     */
    public static Long requireUserId() {
        return requireUser().getId();
    }
}

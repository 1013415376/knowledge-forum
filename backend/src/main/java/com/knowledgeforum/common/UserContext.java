package com.knowledgeforum.common;

import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.security.RoleCodes;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前请求登录用户上下文：从 Spring Security 的 SecurityContext 读取身份，不再自行维护 ThreadLocal。
 *
 * <p>JwtAuthenticationFilter 验证 Bearer JWT、检查退出拒绝名单并从数据库加载用户后，以 UserVO 为 principal 写入 SecurityContext；
 * Spring Security 过滤器链负责在请求结束时清理上下文。受保护接口先由 SecurityFilterChain 拒绝匿名请求，
 * Service 中仍保留归属检查以及 {@link #requireUser()} 等业务层兜底。</p>
 */
public final class UserContext {

    private UserContext() {
        // 工具类，禁止实例化
    }

    /**
     * 获取当前请求的登录用户，未登录返回 null。
     * 仅适用于可选登录的接口（如详情页根据用户附加 liked 状态）。
     */
    public static UserVO get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        // 只接受本应用过滤器放入的 UserVO；Spring 的匿名 Authentication 或字符串 principal 都视为未登录。
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof UserVO user) {
            return user;
        }
        return null;
    }

    /**
     * 判断当前已认证用户是否拥有指定 authority（例如 ROLE_ADMIN）。
     * 权限来源是每次请求从数据库加载的角色，而不是客户端可读的 JWT 载荷。
     */
    public static boolean hasRole(String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(a -> role.equals(a.getAuthority()));
    }

    /** 当前用户是否拥有管理员角色；用于帖子、评论的删除兜底，不改变编辑的作者归属限制。 */
    public static boolean isAdmin() {
        return hasRole(RoleCodes.ROLE_ADMIN);
    }

    /**
     * 需要登录的接口调用此方法，未登录抛 401。
     *
     * @return 当前登录用户
     */
    public static UserVO requireUser() {
        UserVO user = get();
        if (user == null) {
            throw new BusinessException(401, "请先登录");
        }
        return user;
    }

    /**
     * 管理接口在 URL 层已由 Spring Security 限定 ROLE_ADMIN；Service 再断言一次，
     * 避免将来有新调用方绕过过滤器链直接误用管理能力。
     *
     * @return 当前管理员用户
     */
    public static UserVO requireAdmin() {
        UserVO user = requireUser();
        if (!isAdmin()) {
            throw new BusinessException(403, "需要管理员权限");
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

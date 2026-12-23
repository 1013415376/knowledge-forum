package com.knowledgeforum.security;

import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.mapper.UserRoleMapper;
import com.knowledgeforum.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * 将 Bearer JWT 接入 Spring Security。
 *
 * <p>无令牌、验签失败、令牌过期、已退出、用户已删除或角色为空时保持匿名，由授权规则决定公开接口是否可读、
 * 受保护接口是否返回 401。令牌有效时以数据库最新 UserVO 为 principal，把数据库中的实时角色码转为 authority，
 * 并把本次查询到的角色附在响应对象上供 /api/auth/me 提示页面能力。角色从不进入 JWT，管理员被降权或角色被撤销后，
 * 下一次请求立即生效，无需等待令牌过期。</p>
 *
 * <p>Redis 只用于退出令牌的拒绝名单。Redis 或数据库查询失败时绝不放行，而是按未登录处理。</p>
 */
@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final AuthService authService;
    private final UserRoleMapper userRoleMapper;

    public JwtAuthenticationFilter(AuthService authService, UserRoleMapper userRoleMapper) {
        this.authService = authService;
        this.userRoleMapper = userRoleMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        boolean authenticatedHere = false;
        // 每个请求开始时该线程的上下文通常是空的；若前序过滤器已建立认证，则保留它，不能用请求 Token 覆盖。
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = AuthService.resolveToken(request.getHeader(HttpHeaders.AUTHORIZATION));
            if (token != null) {
                try {
                    // AuthService 先验签并检查退出拒绝名单，再按令牌 sub 取数据库最新用户；
                    // 这里的输入只有经过验证的登录用户，角色不会从客户端可读的 JWT 载荷中取得。
                    UserVO user = authService.getUserByToken(token);
                    if (user != null && user.getId() != null) {
                        // 角色不在 JWT 里：管理员被降权或角色被撤销后，下一次请求立即生效。
                        List<String> roleCodes = userRoleMapper.selectRoleCodesByUserId(user.getId());
                        // 兼容数据库中的空白、null、重复值；不把空字符串包装成看似有效的 authority。
                        List<String> effectiveRoles = roleCodes == null ? List.of()
                                : roleCodes.stream().filter(Objects::nonNull).map(String::trim)
                                .filter(code -> !code.isEmpty()).distinct().toList();
                        List<SimpleGrantedAuthority> authorities = effectiveRoles.stream()
                                .map(SimpleGrantedAuthority::new).toList();
                        if (!authorities.isEmpty()) {
                            // roles 只供本次请求的 /auth/me 展示使用；授权依据是上方实时查询的 authority。
                            user.setRoles(effectiveRoles);
                            UsernamePasswordAuthenticationToken authentication =
                                    new UsernamePasswordAuthenticationToken(user, null, authorities);
                            // principal 是数据库最新 UserVO，凭据无需保留；不把身份写回任何长期登录会话存储。
                            SecurityContext context = SecurityContextHolder.createEmptyContext();
                            context.setAuthentication(authentication);
                            SecurityContextHolder.setContext(context);
                            authenticatedHere = true;
                        }
                    }
                } catch (RuntimeException e) {
                    // Redis 拒绝名单或数据库故障时宁可把本次请求当匿名交给后续授权拒绝，也不能误以为用户仍有效。
                    // 只记录异常类型，避免把令牌、用户信息或底层连接信息写进日志。
                    SecurityContextHolder.clearContext();
                    log.warn("登录令牌校验失败，按未登录处理：{}", e.getClass().getSimpleName());
                }
            }
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 只清理本过滤器写入的身份；若上下文原本已有认证，它属于调用链上游，不能在这里误删。
            if (authenticatedHere) {
                SecurityContextHolder.clearContext();
            }
        }
    }
}

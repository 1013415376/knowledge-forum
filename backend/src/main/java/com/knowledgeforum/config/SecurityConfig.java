package com.knowledgeforum.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.security.JwtAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Spring Security 无状态配置。使用 HMAC-SHA256 签名的 Bearer JWT，不使用表单登录、HTTP Basic 或服务端 Session。
 *
 * <p>默认拒绝：仅显式列出的登录/注册与只读接口匿名开放，其余 /api/** 写操作、个人信息及退出都要求有效 JWT。
 * 用户与管理员都拥有 ROLE_USER，可以正常发帖、评论和上传；细粒度的资源归属校验仍在 Service 内完成。</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /**
     * 论坛自己的密码哈希器。注册和登录都显式使用它，与 Spring Security 默认的 UserDetailsService 无关。
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter tokenFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        // 浏览器不会像携带 Cookie 那样自动附带 Authorization，且后端不建 HttpSession，因此不存在传统表单 CSRF 面；
        // 同时关闭框架自带登录页和注销端点，认证入口只保留本项目的 JSON 登录/注销与 Bearer JWT。
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 业务异常转发到 /error 时已经经过一次授权，这里不能再次拦截并把 401/403 覆盖成别的错误。
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // CORS 预检请求不能携带 Authorization，放行 OPTIONS 只用于让浏览器读取允许的方法和响应头。
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // 仅这两个认证入口可以匿名访问；其余 /api/** 不采用“默认公开再靠方法拦截”的旧模型。
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register").permitAll()
                        // 关注流是登录用户的个性化列表，而它的路径恰好会被下面公开 GET 的 /api/posts/* 通配覆盖，
                        // 因此必须在这里先声明仅 ROLE_USER（规则按声明顺序匹配），否则匿名请求会被 permitAll 提前放行。
                        // Controller 内的 UserContext.requireUserId() 仍作为纵深防御保留。
                        .requestMatchers(HttpMethod.GET, "/api/posts/following").hasRole("USER")
                        // 游客可读范围逐条列出，新增管理或写接口不会因为漏配而意外公开。
                        .requestMatchers(HttpMethod.GET, "/api/posts", "/api/posts/categories",
                                "/api/posts/*", "/api/posts/*/comments").permitAll()
                        // 个人主页、粉丝/关注列表是公开只读资料；关注切换、个人中心与通知仍需登录。
                        .requestMatchers(HttpMethod.GET, "/api/users/*", "/api/users/*/posts",
                                "/api/users/*/followers", "/api/users/*/following").permitAll()
                        // 上传后的媒体通过普通 img/video 标签加载，不能附带 Authorization，所以只开放只读方法。
                        .requestMatchers(HttpMethod.GET, "/uploads/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/uploads/**").permitAll()
                        // 管理后台的全部读写接口只认实时数据库角色 ROLE_ADMIN，普通用户即使已登录也不能进入。
                        // 该规则必须排在 /api/** 的 ROLE_USER 兜底之前，否则普通用户会先被泛化规则放行。
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // hasRole("USER") 对应 authority ROLE_USER；管理员同时拥有基础用户角色，确保能正常使用普通业务。
                        // URL 层只回答“是否登录”，帖子/评论的本人或管理员判断仍在 Service 中按资源复核。
                        .requestMatchers("/api/**").hasRole("USER")
                        .anyRequest().denyAll())
                // 过滤器链的拒绝发生在 Controller 之前，默认响应可能是空体或 HTML；统一写成前端认识的 Result JSON。
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> writeError(response, objectMapper,
                                HttpStatus.UNAUTHORIZED, "未登录或登录已过期，请重新登录"))
                        .accessDeniedHandler((request, response, exception) -> writeError(response, objectMapper,
                        HttpStatus.FORBIDDEN, "权限不足，无法访问该资源")))
                // 放在 Spring 默认用户名密码过滤器之前：本应用只从验签通过的 Bearer JWT 建立认证，不产生表单认证。
                .addFilterBefore(tokenFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 在安全过滤器内直接序列化错误，避免依赖统一的 ControllerAdvice；状态码与响应体 code 必须保持一致。
     */
    private void writeError(HttpServletResponse response, ObjectMapper objectMapper, HttpStatus status, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), Result.error(status.value(), message));
    }
}

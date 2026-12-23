package com.knowledgeforum;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

/**
 * 知享 · 知识分享论坛 后端启动类。
 *
 * <p>{@code @SpringBootApplication} 是组合注解：开启自动配置（Spring Boot 自动装配数据源、MyBatis-Plus、
 * Redis、MVC、Jackson 等）并以本类所在包 {@code com.knowledgeforum} 为根进行组件扫描，因此
 * {@code controller}、{@code service}、{@code config}、{@code task}、{@code mapper} 等子包都能被自动发现。
 * 启动时会执行 {@code sql/schema.sql} 与 {@code sql/data.sql} 初始化脚本。</p>
 *
 * <p>本应用不启用 Spring Security 自带的数据库用户体系：论坛账号、密码哈希与角色都来自自己的
 * {@code forum_user}/{@code forum_role} 表，请求身份由 {@code JwtAuthenticationFilter} 验证 Bearer JWT 后，
 * 再从数据库加载最新用户资料与实时角色。
 * 因此排除 {@link UserDetailsServiceAutoConfiguration}，避免容器启动时额外创建用不到的内存用户并打印随机密码。</p>
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class KnowledgeForumApplication {

    /**
     * 应用入口，启动内嵌 Web 容器并加载 Spring 上下文。
     *
     * @param args 命令行参数，可覆盖 Spring Boot 配置项（如 {@code --server.port=8081}）
     */
    public static void main(String[] args) {
        SpringApplication.run(KnowledgeForumApplication.class, args);
    }
}

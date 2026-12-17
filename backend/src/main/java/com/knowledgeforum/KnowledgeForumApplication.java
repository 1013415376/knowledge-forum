package com.knowledgeforum;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 知享 · 知识分享论坛 后端启动类。
 *
 * <p>{@code @SpringBootApplication} 是组合注解：开启自动配置（Spring Boot 自动装配数据源、MyBatis-Plus、
 * Redis、MVC、Jackson 等）并以本类所在包 {@code com.knowledgeforum} 为根进行组件扫描，因此
 * {@code controller}、{@code service}、{@code config}、{@code task}、{@code mapper} 等子包都能被自动发现。
 * 启动时会执行 {@code sql/schema.sql} 与 {@code sql/data.sql} 初始化脚本。</p>
 */
@SpringBootApplication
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

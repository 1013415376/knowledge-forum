package com.knowledgeforum.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Web MVC 配置：CORS 规则和上传目录的静态资源映射。
 *
 * <p>认证与 URL 授权由 Spring Security 过滤器链负责（见 {@code SecurityConfig}）；
 * 这里只提供 MVC 层的跨域配置与静态资源映射，不直接处理业务请求：</p>
 * <ul>
 *   <li><b>CORS</b>：允许前端开发服务器跨域访问接口与上传后的静态资源。</li>
 *   <li><b>静态资源</b>：把上传目录以 {@code /uploads/**} 暴露出去，与 {@code UploadService}
 *       返回的相对 URL 对应。</li>
 * </ul>
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final String uploadDir;

    /**
     * @param uploadDir 上传文件根目录，来自配置 {@code app.upload-dir}，默认 {@code ./uploads}
     *                  （相对后端进程启动目录）；与 {@code UploadService} 使用同一配置项，保证写入目录与
     *                  静态映射目录一致
     */
    public WebConfig(@Value("${app.upload-dir:./uploads}") String uploadDir) {
        this.uploadDir = uploadDir;
    }

    /**
     * 配置跨域规则，分为接口与静态资源两组。
     *
     * <p>接口组 {@code /api/**} 允许 GET/POST/PUT/DELETE/OPTIONS 与任意请求头，覆盖前端所有业务调用；
     * 静态资源组 {@code /uploads/**} 只允许读方法 GET/HEAD/OPTIONS，上传与删除只能走受登录保护的
     * {@code /api/upload}。两组均设置 {@code allowCredentials(false)}：本项目使用
     * {@code Authorization: Bearer} 头传递 token，不依赖 Cookie，因此可以安全地放开任意来源；
     * {@code maxAge(3600)} 让浏览器缓存预检结果 1 小时，减少 OPTIONS 请求。</p>
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
        registry.addMapping("/uploads/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "HEAD", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
    }

    /**
     * 把上传目录映射为 {@code /uploads/**} 静态资源。
     *
     * <p>实现细节：先把配置目录转为绝对路径并 {@code normalize()}，再拼成 {@code file:} 形式的 URI。
     * 规范化可以消除 {@code ..} 等相对路径片段，目录末尾必须带 {@code /} 才能让 Spring 将其识别为目录
     * 资源位置。该映射是只读的，对应 {@code UploadService} 落盘后返回的
     * {@code /uploads/yyyy/MM/uuid.ext} 地址。</p>
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path baseDir = Paths.get(uploadDir).toAbsolutePath().normalize();
        String location = baseDir.toUri().toString();
        if (!location.endsWith("/")) {
            location = location + "/";
        }
        registry.addResourceHandler("/uploads/**").addResourceLocations(location);
    }
}

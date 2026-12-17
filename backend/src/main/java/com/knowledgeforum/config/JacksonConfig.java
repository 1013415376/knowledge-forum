package com.knowledgeforum.config;

import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.TimeZone;

/**
 * Jackson 日期时间配置：统一接口 JSON 中的时间格式为 {@code yyyy-MM-dd HH:mm:ss}（Asia/Shanghai）。
 *
 * <p>在请求链路中的位置：属于序列化基础设施，影响所有 Controller 返回体与请求体的时间字段，
 * 使前端无需处理 ISO-8601 带 {@code T} 的格式，并与数据库、application.yml 中的时间格式保持一致。</p>
 *
 * <p>为什么用 {@link Jackson2ObjectMapperBuilderCustomizer} 而不是直接定义新的 {@code ObjectMapper} Bean：
 * 前者是在 Spring Boot 自动配置的 Mapper 上追加定制，不会替换掉 Boot 默认注册的其他模块
 * （如 JavaTimeModule、参数解析等）；这里为 {@code LocalDateTime} 同时注册了序列化器与反序列化器，
 * 保证读写格式对称。该配置也会被 {@code RedisCacheConfig} 拷贝使用。</p>
 */
@Configuration
public class JacksonConfig {

    /** 全局统一的日期时间格式 */
    public static final String DATE_TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";

    /**
     * 定制 Spring Boot 自动构建的 ObjectMapper。
     *
     * <p>同时设置：传统 {@code java.util.Date} 的格式与 JVM 时区（简单日期格式 + Asia/Shanghai），
     * 以及 Java 8 {@code LocalDateTime} 的序列化/反序列化格式。时区确保不带偏移量的时间字符串
     * 按东八区解释，避免服务器运行在 UTC 时出现 8 小时偏差。</p>
     *
     * @return 供 Jackson 自动配置调用的定制器
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer jackson2ObjectMapperBuilderCustomizer() {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(DATE_TIME_PATTERN);
        return builder -> {
            builder.simpleDateFormat(DATE_TIME_PATTERN);
            builder.timeZone(TimeZone.getTimeZone("Asia/Shanghai"));
            builder.serializerByType(LocalDateTime.class, new LocalDateTimeSerializer(formatter));
            builder.deserializerByType(LocalDateTime.class, new LocalDateTimeDeserializer(formatter));
        };
    }
}

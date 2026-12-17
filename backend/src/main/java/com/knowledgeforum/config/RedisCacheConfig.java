package com.knowledgeforum.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.knowledgeforum.dto.PostDetailVO;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;

/**
 * Spring Cache 的 Redis 实现配置：自定义 {@link RedisCacheManager} 的序列化方式、TTL 与空值策略。
 *
 * <p>在请求链路中的位置：属于缓存基础设施。通过 {@code @EnableCaching} 开启注解缓存，供
 * {@code PostCacheService} 的 {@code @Cacheable} / {@code @CacheEvict} 使用，缓存名为
 * {@link #POST_DETAIL_CACHE}，key 为帖子 id，value 为 {@link PostDetailVO} 基础详情。</p>
 *
 * <p>关键设计：</p>
 * <ul>
 *   <li>缓存中只存与当前用户无关的基础详情（{@code liked} 固定为 false，浏览量为数据库基础值），
 *       登录用户相关的 {@code liked} 和 Redis 中待落库的浏览量增量由 {@code PostService} 在返回前覆盖/叠加，
 *       避免同一篇帖子按用户拆出多份缓存。</li>
 *   <li>value 使用 JSON 序列化并指定目标类型 {@code PostDetailVO}，相比 JDK 序列化更可读且不依赖类版本；
 *       序列化器基于 {@code ObjectMapper} 的拷贝，复用 {@link JacksonConfig} 配置的 {@code LocalDateTime}
 *       格式，同时不污染全局共享的 ObjectMapper。</li>
 *   <li>key 固定使用字符串序列化，Redis 中可直接读为 {@code postDetail::<id>}。</li>
 *   <li>TTL 30 分钟作为兜底过期，写操作会主动清缓存；不缓存 null，避免“帖子不存在”也被缓存。</li>
 * </ul>
 */
@Configuration
@EnableCaching
public class RedisCacheConfig {

    /** 帖子详情缓存名 */
    public static final String POST_DETAIL_CACHE = "postDetail";

    /**
     * 构建全局默认的 Redis 缓存管理器。
     *
     * <p>所有未单独配置的缓存名都会继承这里的默认配置（30 分钟 TTL、JSON value、字符串 key、禁用 null 缓存）。
     * 当前项目只使用 {@link #POST_DETAIL_CACHE} 一个缓存区。</p>
     *
     * @param connectionFactory Spring Boot 自动配置的 Redis 连接工厂
     * @param objectMapper      应用主 ObjectMapper；此处先 {@code copy()} 再交给
     *                          {@link Jackson2JsonRedisSerializer}，确保序列化器不修改全局 Mapper 的配置
     * @return 自定义的 {@link RedisCacheManager}
     */
    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory, ObjectMapper objectMapper) {
        ObjectMapper redisMapper = objectMapper.copy();
        Jackson2JsonRedisSerializer<PostDetailVO> valueSerializer =
                new Jackson2JsonRedisSerializer<>(redisMapper, PostDetailVO.class);

        RedisCacheConfiguration defaultConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(30))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(valueSerializer));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .build();
    }
}

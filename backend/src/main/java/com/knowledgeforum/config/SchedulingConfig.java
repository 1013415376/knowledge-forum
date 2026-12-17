package com.knowledgeforum.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 定时任务配置：通过 {@code @EnableScheduling} 开启 Spring 的 {@code @Scheduled} 注解支持。
 *
 * <p>在请求链路中的位置：与本类无关的请求线程之外，由 Spring 调度器在后台线程触发定时任务。
 * 当前用于 {@code ViewCountSyncTask}（固定延迟约 60 秒、首次延迟 10 秒），
 * 把 Redis 中累计的帖子浏览量增量批量落库并清理对应详情缓存。</p>
 *
 * <p>本类不声明任何 Bean，仅承担“开启调度”这一配置职责；任务实现及异常兜底见各 {@code @Scheduled}
 * 方法自身（单个任务异常不影响后续调度）。</p>
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

package com.knowledgeforum.task;

import com.knowledgeforum.service.ViewCountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 浏览量缓存落库定时任务。
 *
 * <p>调度配置：由 {@code SchedulingConfig} 上的 {@code @EnableScheduling} 启用；使用 fixedDelay
 * 每 60 秒执行一次，应用启动后延迟 10 秒首次执行（{@code fixedDelay = 60_000L, initialDelay = 10_000L}）。
 * 每次调用 {@link ViewCountService#syncViews()}，把 Redis 中的浏览量增量
 * （{@code forum:post:views:{postId}}）批量累加回 forum_post.view_count。
 *
 * <p>注意：
 * <ul>
 *   <li>fixedDelay 表示“上次执行结束”到“下次开始”间隔 60 秒，在默认单线程调度器下不会与自身重叠执行。</li>
 *   <li>方法内捕获所有异常并记录日志，避免一次失败导致后续调度中断；增量与脏标记的保留/重试策略由
 *       {@link ViewCountService#syncViews()} 负责。</li>
 *   <li>多实例部署时各实例都会触发该任务，而 syncViews 没有分布式锁，可能重复累加浏览量，
 *       需要控制部署形态或加锁。</li>
 * </ul>
 */
@Component
public class ViewCountSyncTask {

    private static final Logger log = LoggerFactory.getLogger(ViewCountSyncTask.class);

    private final ViewCountService viewCountService;

    public ViewCountSyncTask(ViewCountService viewCountService) {
        this.viewCountService = viewCountService;
    }

    /**
     * 定时执行浏览量落库。
     *
     * <p>由固定延迟触发：应用启动 10 秒后首次执行，之后每次执行结束间隔 60 秒再执行。
     * 捕获并记录异常，保证调度线程不会因为单次落库失败而停止后续任务。
     *
     * @see ViewCountService#syncViews()
     */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 10_000L)
    public void syncViewCounts() {
        try {
            viewCountService.syncViews();
        } catch (Exception e) {
            // 兜底记录：syncViews 内部已按帖子捕获异常，这里防御未预期异常导致调度中断
            log.error("浏览量定时落库任务异常", e);
        }
    }
}

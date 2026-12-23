package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.mapper.PostMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * 帖子浏览量 Redis 缓存与落库服务。
 *
 * <p>两段式计数：
 * <ul>
 *   <li>详情访问时不在数据库上做自增，而是对 {@code forum:post:views:{postId}} 执行 INCR，
 *       记录尚未落库的浏览量增量（该 key 不设置 TTL）；</li>
 *   <li>同时把帖子 id 加入集合 {@code forum:post:views:dirty}，作为待落库名单。</li>
 *   <li>定时任务（{@code ViewCountSyncTask}）调用 {@link #syncViews()}，逐条读取增量、累加回
 *       forum_post.view_count，清理帖子详情缓存，删除已落库的 Redis 增量与 dirty 标记，再刷新搜索索引中的 viewCount。</li>
 * </ul>
 *
 * <p>关键点/注意：
 * <ul>
 *   <li>读取路径 {@link #getPendingViews(Long)} 会把 Redis 增量叠加到详情返回值上，因此页面能看到实时浏览量，不必等落库。</li>
 *   <li>Redis 出现异常时 recordView / getPendingViews 会降级：记录 warn 日志、返回 0，不影响详情访问主流程。</li>
 *   <li>落库顺序为 get 增量 → update 数据库 → evict 详情缓存 → 删除计数 key → 移除 dirty 标记；
 *       数据库更新失败时保留 key 与 dirty 标记，下个周期重试，因此这里是“至少一次”累加语义
 *       （若数据库成功但清理 key 失败，下轮可能重复累加）。</li>
 *   <li>多实例部署时 {@link #syncViews()} 没有分布式锁，同一批增量可能被多个实例并发处理，需要额外控制。</li>
 *   <li>{@link PostSearchService#indexPost(Long)} 吞掉搜索侧异常，ES 故障不会使浏览量落库失败或重复累加；
 *       ES 中的 viewCount 始终是已落库值，不包含仍留在 Redis 的待落库增量。</li>
 * </ul>
 */
@Service
public class ViewCountService {

    private static final Logger log = LoggerFactory.getLogger(ViewCountService.class);

    /** 待落库浏览量 key 前缀：forum:post:views:{postId} */
    public static final String VIEW_KEY_PREFIX = "forum:post:views:";
    /** 有待落库增量的帖子 id 集合 */
    public static final String DIRTY_KEY = "forum:post:views:dirty";

    private final StringRedisTemplate redisTemplate;
    private final PostMapper postMapper;
    private final PostCacheService postCacheService;
    private final PostSearchService postSearchService;

    public ViewCountService(StringRedisTemplate redisTemplate, PostMapper postMapper,
                            PostCacheService postCacheService, PostSearchService postSearchService) {
        this.redisTemplate = redisTemplate;
        this.postMapper = postMapper;
        this.postCacheService = postCacheService;
        this.postSearchService = postSearchService;
    }

    /**
     * 记录一次帖子浏览。
     *
     * <p>副作用：{@code forum:post:views:{postId}} 自增 1（首次访问自动创建），并把 postId 写入
     * {@code forum:post:views:dirty} 集合等待定时落库。Redis 异常时只记日志、不抛异常，
     * 保证浏览量统计失败不影响详情访问。
     *
     * @param postId 帖子 id，null 时直接忽略
     */
    public void recordView(Long postId) {
        if (postId == null) {
            return;
        }
        try {
            // 注意：INCR 与 SADD 不是原子操作，极少数情况下增量可能未被登记到 dirty 集合
            redisTemplate.opsForValue().increment(VIEW_KEY_PREFIX + postId);
            redisTemplate.opsForSet().add(DIRTY_KEY, String.valueOf(postId));
        } catch (Exception e) {
            log.warn("记录浏览量失败，postId={}，原因：{}", postId, e.getMessage());
        }
    }

    /**
     * 读取某帖子尚未落库的浏览量增量。
     *
     * <p>从 {@code forum:post:views:{postId}} 读取字符串并解析为 long；key 不存在返回 0。
     * 读取或解析异常时记 warn 日志并返回 0，调用方（详情接口）据此降级，不会因 Redis 抖动报错。
     *
     * @param postId 帖子 id，null 时返回 0
     * @return 待落库的浏览量增量（非负）
     */
    public long getPendingViews(Long postId) {
        if (postId == null) {
            return 0L;
        }
        try {
            String value = redisTemplate.opsForValue().get(VIEW_KEY_PREFIX + postId);
            if (value == null || value.isEmpty()) {
                return 0L;
            }
            // 防御异常数据：负数无意义，按 0 处理
            return Math.max(0L, Long.parseLong(value.trim()));
        } catch (Exception e) {
            log.warn("读取待落库浏览量失败，postId={}，原因：{}", postId, e.getMessage());
            return 0L;
        }
    }

    /**
     * 将所有待落库的浏览量增量批量累加回数据库。
     *
     * <p>流程：读取 {@code forum:post:views:dirty} 集合；对每个帖子 id，读取对应增量 key，
     * 有增量则对 forum_post.view_count 原子累加，并清理该帖子的详情缓存
     * （避免缓存中仍是旧的浏览量基础值）；随后删除增量 key，最后从 dirty 集合移除该 id。
     *
     * <p>异常处理：
     * <ul>
     *   <li>读取脏集合失败直接返回，等待下个周期；</li>
     *   <li>脏集合中的非法成员（空值/非数字）会记录日志并移除，避免长期占用集合；</li>
     *   <li>单帖落库失败时保留其增量 key 与 dirty 标记，跳过本次清理，下个周期重试，不影响其他帖子。</li>
     * </ul>
     */
    public void syncViews() {
        Set<String> dirtyIds;
        try {
            dirtyIds = redisTemplate.opsForSet().members(DIRTY_KEY);
        } catch (Exception e) {
            log.warn("读取待落库浏览量集合失败：{}", e.getMessage());
            return;
        }
        if (dirtyIds == null || dirtyIds.isEmpty()) {
            return;
        }
        int syncedPosts = 0;
        long syncedViews = 0L;
        for (String member : dirtyIds) {
            if (member == null || member.isBlank()) {
                // 空成员无法还原帖子 id，直接从待落库集合剔除
                redisTemplate.opsForSet().remove(DIRTY_KEY, member);
                continue;
            }
            long postId;
            try {
                postId = Long.parseLong(member.trim());
            } catch (NumberFormatException e) {
                log.warn("忽略非法帖子 id 标记：{}", member);
                redisTemplate.opsForSet().remove(DIRTY_KEY, member);
                continue;
            }
            String viewKey = VIEW_KEY_PREFIX + postId;
            boolean refreshSearch = false;
            try {
                String value = redisTemplate.opsForValue().get(viewKey);
                long delta = (value == null || value.isBlank()) ? 0L : Long.parseLong(value.trim());
                if (delta > 0) {
                    // 累加回数据库（未删除的帖子）
                    int rows = postMapper.update(null, new LambdaUpdateWrapper<Post>()
                            .eq(Post::getId, postId)
                            .setSql("view_count = view_count + " + delta));
                    // 落库后清理帖子详情缓存，避免缓存中仍是旧的浏览量基础值
                    postCacheService.evict(postId);
                    refreshSearch = rows > 0;
                    syncedPosts++;
                    syncedViews += delta;
                    log.debug("浏览量落库：postId={}，+{}，数据库更新行数={}", postId, delta, rows);
                }
            } catch (Exception e) {
                // 落库失败则保留 Redis 增量与脏标记，下个周期重试
                log.error("浏览量落库失败，postId={}，将在下个周期重试", postId, e);
                continue;
            }
            // 先 get 后 delete；最后移除 dirty 标记
            redisTemplate.delete(viewKey);
            redisTemplate.opsForSet().remove(DIRTY_KEY, member);
            if (refreshSearch) {
                // 清理已落库增量后才刷新 ES：views 排序使用新的 viewCount，同时避免 ES 慢请求/进程中断把
                // “已更新数据库、未删 Redis 增量”的重复累加窗口拉长。ES 异常由 indexPost 自行吞掉。
                postSearchService.indexPost(postId);
            }
        }
        if (syncedPosts > 0) {
            log.info("浏览量定时落库完成：{} 篇帖子，共 {} 次浏览", syncedPosts, syncedViews);
        }
    }
}

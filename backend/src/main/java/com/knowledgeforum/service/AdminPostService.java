package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.AdminPostStatsVO;
import com.knowledgeforum.dto.AdminPostVO;
import com.knowledgeforum.dto.BatchPostActionRequest;
import com.knowledgeforum.dto.BatchActionResult;
import com.knowledgeforum.dto.PostFlagsRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.AdminPostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 管理后台的帖子治理服务：概览统计、跨状态检索、置顶、上下架、移入回收站与恢复、批量操作。
 *
 * <p>权限在 URL 层与这里各校验一次：所有公开方法首先断言当前认证包含 ROLE_ADMIN，
 * 不依赖前端是否隐藏入口。普通帖子查询通过 @TableLogic 永远看不到回收站，本服务则使用
 * {@link AdminPostMapper} 的显式 SQL 查询全部状态。</p>
 *
 * <p>公开读取会把置顶、下架等结果带进详情缓存，所以每个改变 pinned/hidden/deleted 的操作都必须
 * 清理该帖的 postDetail。列表本身不缓存，无需额外处理。数据库更新在事务内完成；缓存删除即使遇到
 * 回滚也只是多一次回源，不会造成越权展示。</p>
 */
@Service
public class AdminPostService {

    private static final int MAX_PAGE_SIZE = 50;
    private static final Set<String> STATUSES = Set.of("all", "published", "hidden", "deleted", "pinned");
    private static final Set<String> SORTS = Set.of("latest", "updated", "hot", "views");
    private static final Set<String> ACTIONS = Set.of(
            "PIN", "UNPIN", "HIDE", "UNHIDE", "DELETE", "RESTORE");

    private final AdminPostMapper adminPostMapper;
    private final UserMapper userMapper;
    private final PostCacheService postCacheService;
    private final PostSearchService postSearchService;

    public AdminPostService(AdminPostMapper adminPostMapper, UserMapper userMapper,
                            PostCacheService postCacheService, PostSearchService postSearchService) {
        this.adminPostMapper = adminPostMapper;
        this.userMapper = userMapper;
        this.postCacheService = postCacheService;
        this.postSearchService = postSearchService;
    }

    public AdminPostStatsVO stats() {
        UserContext.requireAdmin();
        return adminPostMapper.selectStats();
    }

    public PageResult<AdminPostVO> list(int page, int size, String keyword, String category,
                                        String status, String sort) {
        UserContext.requireAdmin();
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String kw = trimToEmpty(keyword);
        String cat = trimToEmpty(category);
        if ("全部".equals(cat)) {
            cat = "";
        }
        String statusKey = trimToEmpty(status).toLowerCase(Locale.ROOT);
        if (!STATUSES.contains(statusKey)) {
            statusKey = "all";
        }
        String sortKey = trimToEmpty(sort).toLowerCase(Locale.ROOT);
        if (!SORTS.contains(sortKey)) {
            sortKey = "latest";
        }

        long total = adminPostMapper.countAdminPosts(statusKey, cat, kw);
        long offset = (long) (safePage - 1) * safeSize;
        List<Post> posts = total == 0 ? Collections.emptyList()
                : adminPostMapper.selectAdminPosts(statusKey, cat, kw, sortKey, offset, safeSize);
        if (posts == null || posts.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), total, safePage, safeSize);
        }
        Map<Long, UserVO> authors = loadAuthors(posts);
        List<AdminPostVO> records = new ArrayList<>(posts.size());
        for (Post post : posts) {
            records.add(AdminPostVO.from(post, authors.get(post.getUserId())));
        }
        return new PageResult<>(records, total, safePage, safeSize);
    }

    /**
     * 修改置顶和/或下架标记。两个字段互相独立：下架时保留置顶标记，重新上架后恢复原来的排序位置；
     * 回收站中的帖子必须先 RESTORE，避免一次请求同时改变删除状态造成不可预测结果。
     */
    @Transactional(rollbackFor = Exception.class)
    public AdminPostVO updateFlags(Long id, PostFlagsRequest request) {
        UserContext.requireAdmin();
        if (request == null || (request.getPinned() == null && request.getHidden() == null)) {
            throw new BusinessException(400, "至少指定一个要修改的状态");
        }
        Post existing = requireExisting(id);
        if (Boolean.TRUE.equals(isDeleted(existing))) {
            throw new BusinessException(400, "回收站中的帖子请先恢复再操作");
        }
        if (request.getPinned() != null) {
            adminPostMapper.updatePinned(id, request.getPinned());
        }
        if (request.getHidden() != null) {
            adminPostMapper.updateHidden(id, request.getHidden());
        }
        // 详情缓存包含 pinned 与可见性；置顶/取消置顶/上下架都会改变公开响应，必须统一失效。
        postCacheService.evict(id);
        // 置顶影响搜索结果排序，下架需要立刻从索引移除；indexPost 会按最新数据库状态决定写入或删除。
        postSearchService.indexPost(id);
        return loadAdminView(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePost(Long id) {
        UserContext.requireAdmin();
        Post existing = requireExisting(id);
        if (Boolean.TRUE.equals(isDeleted(existing))) {
            throw new BusinessException(400, "帖子已经在回收站中");
        }
        adminPostMapper.softDelete(id);
        postCacheService.evict(id);
        postSearchService.deletePost(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public AdminPostVO restore(Long id) {
        UserContext.requireAdmin();
        Post existing = requireExisting(id);
        if (!Boolean.TRUE.equals(isDeleted(existing))) {
            throw new BusinessException(400, "帖子不在回收站中");
        }
        adminPostMapper.restore(id);
        // 若它原本处于下架状态，恢复后仍保持 hidden=1，不会因恢复而绕过管理员的治理决定。
        postCacheService.evict(id);
        postSearchService.indexPost(id);
        return loadAdminView(id);
    }

    /**
     * 批量动作在一个事务内执行；任意 id 不存在或状态不允许时抛异常并回滚前面已执行的数据库修改。
     * 同一请求内重复的 id 会去重，affected 返回真正尝试处理的不同帖子数。
     */
    @Transactional(rollbackFor = Exception.class)
    public BatchActionResult batch(BatchPostActionRequest request) {
        UserContext.requireAdmin();
        if (request == null || request.getIds() == null || request.getIds().isEmpty()) {
            throw new BusinessException(400, "请选择要操作的帖子");
        }
        if (request.getIds().size() > 100) {
            throw new BusinessException(400, "一次最多操作 100 篇帖子");
        }
        String action = trimToEmpty(request.getAction()).toUpperCase(Locale.ROOT);
        if (!ACTIONS.contains(action)) {
            throw new BusinessException(400, "不支持的批量操作类型");
        }
        LinkedHashSet<Long> uniqueIds = new LinkedHashSet<>();
        for (Long id : request.getIds()) {
            if (id == null) {
                throw new BusinessException(400, "帖子 ID 不能为空");
            }
            uniqueIds.add(id);
        }
        for (Long id : uniqueIds) {
            switch (action) {
                case "PIN" -> updateFlags(id, new PostFlagsRequest(Boolean.TRUE, null));
                case "UNPIN" -> updateFlags(id, new PostFlagsRequest(Boolean.FALSE, null));
                case "HIDE" -> updateFlags(id, new PostFlagsRequest(null, Boolean.TRUE));
                case "UNHIDE" -> updateFlags(id, new PostFlagsRequest(null, Boolean.FALSE));
                case "DELETE" -> deletePost(id);
                case "RESTORE" -> restore(id);
                default -> throw new BusinessException(400, "不支持的批量操作类型");
            }
        }
        return new BatchActionResult(action, uniqueIds.size());
    }

    private Post requireExisting(Long id) {
        Post existing = adminPostMapper.selectAnyById(id);
        if (existing == null) {
            throw new BusinessException(404, "帖子不存在");
        }
        return existing;
    }

    private Boolean isDeleted(Post post) {
        return post.getDeleted() != null && post.getDeleted() == 1;
    }

    private AdminPostVO loadAdminView(Long id) {
        Post latest = adminPostMapper.selectAnyById(id);
        if (latest == null) {
            throw new BusinessException(404, "帖子不存在");
        }
        User author = latest.getUserId() == null ? null : userMapper.selectById(latest.getUserId());
        return AdminPostVO.from(latest, author == null ? null : UserVO.from(author));
    }

    private Map<Long, UserVO> loadAuthors(List<Post> posts) {
        Set<Long> userIds = new LinkedHashSet<>();
        for (Post post : posts) {
            if (post.getUserId() != null) {
                userIds.add(post.getUserId());
            }
        }
        Map<Long, UserVO> authorMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(userIds);
            if (users != null) {
                for (User user : users) {
                    authorMap.put(user.getId(), UserVO.from(user));
                }
            }
        }
        return authorMap;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}

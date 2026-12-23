package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.LikeResult;
import com.knowledgeforum.dto.PostDetailVO;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.PostRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.PostLike;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.PostLikeMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 帖子服务：帖子列表、详情、发布、编辑、逻辑删除与点赞切换（分类由 CategoryService 管理）。
 *
 * <p>核心流程与依赖：
 * <ul>
 *   <li>列表：直接查询 forum_post，支持分类/关键字过滤与 latest、hot、views 排序；作者信息按 userId
 *       批量查询 forum_user 后组装，列表数据不缓存。</li>
 *   <li>详情：先通过 {@link PostCacheService} 读取详情缓存（Redis 缓存名 postDetail，TTL 30 分钟）；
 *       缓存中只有数据库基础浏览量，返回前叠加 {@link ViewCountService} 的 Redis 待落库增量，
 *       并用当前登录用户覆盖 liked。</li>
 *   <li>浏览计数：每次详情访问调用 {@link ViewCountService#recordView(Long)}，对
 *       {@code forum:post:views:{postId}} 做 INCR，并把帖子 id 加入 {@code forum:post:views:dirty}，
 *       由定时任务批量写回 forum_post.view_count。</li>
 *   <li>写操作：create/update/delete/toggleLike 都会写库；update/delete/toggleLike 在写库后调用
 *       {@link PostCacheService#evict(Long)} 删除详情缓存，避免读到陈旧详情。</li>
 * </ul>
 *
 * <p>权限要点：
 * <ul>
 *   <li>list、getDetail 面向匿名用户；getDetail 仅在已登录时查询点赞状态，匿名固定为 false。</li>
 *   <li>create/update/delete/toggleLike 的 userId 由 Controller 通过 {@code UserContext.requireUserId()}
 *       取得（未登录会直接报错）；update 要求操作人必须是帖子作者，delete 允许作者或 ROLE_ADMIN 管理员执行，
 *       其他情况返回 403。</li>
 * </ul>
 *
 * <p>事务/一致性注意点：
 * <ul>
 *   <li>仅 {@link #toggleLike(Long, Long)} 标注事务，保证 forum_post_like 与 forum_post.like_count 同步；
 *       详情缓存清理发生在事务方法内，属于跨存储操作，数据库回滚不会撤销缓存删除（下次读取会回源）。</li>
 *   <li>计数更新使用 {@code setSql} 原子增减（取消点赞用 GREATEST 防止负数），避免先读后写丢失并发更新。</li>
 *   <li>帖子使用 MyBatis-Plus 逻辑删除（forum_post.deleted），deleteById 只置删除标记，
 *       后续 selectById 会自动过滤已删帖子。</li>
 * </ul>
 */
@Service
public class PostService {

    private static final int MAX_PAGE_SIZE = 50;
    private static final String ALL_CATEGORY = "全部";

    private final PostMapper postMapper;
    private final UserMapper userMapper;
    private final PostLikeMapper postLikeMapper;
    private final PostCacheService postCacheService;
    private final ViewCountService viewCountService;
    private final CategoryService categoryService;
    private final UserSocialService userSocialService;
    private final NotificationService notificationService;
    private final PostSearchService postSearchService;

    public PostService(PostMapper postMapper, UserMapper userMapper, PostLikeMapper postLikeMapper,
                       PostCacheService postCacheService, ViewCountService viewCountService,
                       CategoryService categoryService, UserSocialService userSocialService,
                       NotificationService notificationService, PostSearchService postSearchService) {
        this.postMapper = postMapper;
        this.userMapper = userMapper;
        this.postLikeMapper = postLikeMapper;
        this.postCacheService = postCacheService;
        this.viewCountService = viewCountService;
        this.categoryService = categoryService;
        this.userSocialService = userSocialService;
        this.notificationService = notificationService;
        this.postSearchService = postSearchService;
    }

    /**
     * 分页查询帖子列表。
     *
     * <p>过滤条件：category 为空或“全部”时不过滤；keyword 非空时模糊匹配 title/summary/content（OR）。
     * 排序：latest（默认，按创建时间倒序）、hot（点赞数、评论数、浏览量、id 依次倒序）、
     * views（浏览量倒序）；未知排序值按 latest 处理。
     * page 最小为 1，size 限制在 1~50；先 selectCount 统计总数，再手写 LIMIT 取当前页，
     * 最后批量查询作者信息组装 VO。
     *
     * @param page     页码，从 1 开始，非法值按 1 处理
     * @param size     每页条数，越界时收敛到 1~50
     * @param category 分类，可为空或“全部”
     * @param keyword  搜索关键字，可为空
     * @param sort     排序方式：latest / hot / views
     * @return 分页结果，包含当前页数据、总数、页码与页大小；无数据时返回空列表
     */
    public PageResult<PostListVO> list(int page, int size, String category, String keyword, String sort) {
        // 收敛分页参数，防止负数页或超大页拖垮查询
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String kw = keyword == null ? "" : keyword.trim();
        // 关键词查询优先走 ES 获得相关度与中文分词；ES 故障/索引未就绪返回 null，继续原有数据库 LIKE。
        if (!kw.isEmpty()) {
            PageResult<PostListVO> semanticOrFullText = postSearchService.search(safePage, safeSize, category, kw, sort);
            if (semanticOrFullText != null) {
                return semanticOrFullText;
            }
        }

        // 可见性/分类条件与关注流共用同一工厂，避免两个公开入口的可见性口径漂移。
        LambdaQueryWrapper<Post> wrapper = publicVisibleWrapper(category);
        if (!kw.isEmpty()) {
            // 用 and(...) 把 OR 条件整体包起来，避免与后续其他过滤条件组合时优先级出错
            wrapper.and(w -> w.like(Post::getTitle, kw)
                    .or().like(Post::getSummary, kw)
                    .or().like(Post::getContent, kw));
        }

        // 统计总数时排序与 LIMIT 尚未加入，条件与后续列表查询一致
        long total = postMapper.selectCount(wrapper);

        // 置顶优先再按 sort 排序，规则与关注流共用（见 applyPublicListOrder）。
        applyPublicListOrder(wrapper, sort);
        long offset = (long) (safePage - 1) * safeSize;
        // 手写 LIMIT 分页；offset 用 long 计算避免超大页码时 int 溢出
        wrapper.last("LIMIT " + offset + ", " + safeSize);

        // 总数为 0 时无需再查列表（同时避免执行无意义的 SQL）
        List<Post> posts = total == 0 ? Collections.emptyList() : postMapper.selectList(wrapper);
        if (posts == null || posts.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), total, safePage, safeSize);
        }

        // 批量回填作者并组装卡片（与关注流共用 toListVOs）。
        return new PageResult<>(toListVOs(posts), total, safePage, safeSize);
    }

    /**
     * 分页查询“关注流”：当前登录用户关注的作者发布的公开有效帖子（未下架、未删除）。
     *
     * <p>过滤口径：作者必须是当前用户关注的人（forum_user_follow.follower_id = 当前用户），
     * 并显式排除当前用户自己的帖子——正常业务路径下 toggleFollow 已禁止自关注，这里再排除一次，
     * 即使关系表存在异常的“自关注”行，也不会把自己的帖子混进关注流。可见性只取未下架帖子，
     * 逻辑删除由 @TableLogic 自动过滤 deleted=1；category 为空、空白或“全部”不过滤，否则精确匹配。</p>
     *
     * <p>排序与首页公开列表完全共用 applyPublicListOrder：置顶优先，其后 latest（默认，发布时间倒序）、
     * hot（点赞数、评论数、浏览量、id 依次倒序）、views（浏览量、id 依次倒序），未知排序值回退 latest。
     * 分页沿用公开列表规则：page 至少为 1，size 收敛到 1~50；先 COUNT 再手写 LIMIT，total/pages 口径正确。
     * 无关注或没有匹配帖子时返回 records=[]、total=0、pages=0。卡片复用 PostCacheService.toListVO，
     * 作者一次性批量加载；viewCount 与公开列表一致取帖子表数值（不叠加 Redis 详情浏览器增量）。</p>
     *
     * @param page     页码，从 1 开始，非法值按 1 处理
     * @param size     每页条数，越界时收敛到 1~50
     * @param category 分类精确过滤，可为空、空白或“全部”（不过滤）
     * @param sort     排序方式：latest / hot / views，未知值回退 latest
     * @param userId   当前登录用户 ID（关注者），由 Controller 通过 UserContext.requireUserId() 取得；为空抛 401
     * @return 关注流分页结果，记录为公开列表同口径的 PostListVO
     * @throws BusinessException 401 未登录（Controller 已先行校验，此处为 Service 层兜底）
     */
    public PageResult<PostListVO> listFollowing(int page, int size, String category, String sort, Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "请先登录");
        }
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        // 计数与取页各用独立的 wrapper：取页 wrapper 会追加 ORDER BY / LIMIT，不能与计数共用同一可变对象。
        LambdaQueryWrapper<Post> countWrapper = followingVisibleWrapper(userId, category);
        Long totalObj = postMapper.selectCount(countWrapper);
        long total = totalObj == null ? 0L : totalObj;
        // 未关注任何人时子查询结果为空、COUNT 为 0；没有匹配帖子也走这里，直接返回规范空页，不再查列表与作者。
        if (total == 0L) {
            return new PageResult<>(Collections.emptyList(), 0L, safePage, safeSize);
        }

        LambdaQueryWrapper<Post> listWrapper = followingVisibleWrapper(userId, category);
        applyPublicListOrder(listWrapper, sort);
        long offset = (long) (safePage - 1) * safeSize;
        // 手写 LIMIT 分页；offset 用 long 计算避免超大页码时 int 溢出（与公开列表一致）。
        listWrapper.last("LIMIT " + offset + ", " + safeSize);
        List<Post> posts = postMapper.selectList(listWrapper);
        return new PageResult<>(toListVOs(posts == null ? Collections.emptyList() : posts), total, safePage, safeSize);
    }

    /**
     * 关注流的过滤条件：公开可见性/分类（与首页相同）+ 作者是当前用户关注的人 + 显式排除自己。
     *
     * <p>“关注了谁”用 IN 子查询下推到数据库，由 forum_user_follow.follower_id = 当前用户 得到 followee_id，
     * 不把关注列表取回应用层，也避免超长 IN 列表；当前用户 ID 通过 {0} 占位符绑定为 SQL 参数而不是字符串拼接，
     * 不存在注入面。逻辑删除条件 deleted = 0 由 MyBatis-Plus 的 @TableLogic 在 selectCount/selectList 时自动追加。</p>
     */
    private LambdaQueryWrapper<Post> followingVisibleWrapper(Long userId, String category) {
        return publicVisibleWrapper(category)
                .ne(Post::getUserId, userId)
                .apply("user_id IN (SELECT followee_id FROM forum_user_follow WHERE follower_id = {0})", userId);
    }

    /**
     * 公开列表（首页与关注流）共用的过滤条件：始终只取未下架帖子；category 为空、空白或“全部”不过滤，
     * 否则按分类名精确匹配（eq，不是 like）。逻辑删除由 @TableLogic 自动追加 deleted=0，无需在这里重复写。
     */
    private LambdaQueryWrapper<Post> publicVisibleWrapper(String category) {
        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        // 下架与逻辑删除是两种独立状态：前者可恢复展示，后者进入回收站。公开列表只展示正常上架内容。
        wrapper.eq(Post::getHidden, false);
        String categoryFilter = category == null ? "" : category.trim();
        if (!categoryFilter.isEmpty() && !ALL_CATEGORY.equals(categoryFilter)) {
            wrapper.eq(Post::getCategory, categoryFilter);
        }
        return wrapper;
    }

    /**
     * 公开列表（首页与关注流）共用的排序：置顶优先于用户选择的热度/时间排序，让管理员推荐内容稳定出现在第一页顶部。
     * latest（默认）按发布时间倒序、id 倒序；hot 按点赞数、评论数、浏览量、id 依次倒序；
     * views 按浏览量、id 依次倒序；未知排序值统一回退 latest。每个分支都以 id 倒序收尾保证翻页顺序稳定。
     */
    private void applyPublicListOrder(LambdaQueryWrapper<Post> wrapper, String sort) {
        String sortKey = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        wrapper.orderByDesc(Post::getPinned);
        switch (sortKey) {
            case "hot":
                wrapper.orderByDesc(Post::getLikeCount)
                        .orderByDesc(Post::getCommentCount)
                        .orderByDesc(Post::getViewCount)
                        .orderByDesc(Post::getId);
                break;
            case "views":
                wrapper.orderByDesc(Post::getViewCount)
                        .orderByDesc(Post::getId);
                break;
            case "latest":
            default:
                wrapper.orderByDesc(Post::getCreatedAt)
                        .orderByDesc(Post::getId);
                break;
        }
    }

    /**
     * 把帖子实体按顺序批量转换为列表卡片：作者信息一次 selectBatchIds 取回（避免 N+1），
     * 再复用 PostCacheService.toListVO 组装摘要、分类、置顶、计数与未知作者兜底，保证与首页卡片字段一致。
     * viewCount 使用帖子表数值（与公开列表相同口径，不叠加 Redis 待落库的详情浏览器增量）。
     */
    private List<PostListVO> toListVOs(List<Post> posts) {
        if (posts == null || posts.isEmpty()) {
            return Collections.emptyList();
        }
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
        List<PostListVO> records = new ArrayList<>(posts.size());
        for (Post post : posts) {
            records.add(PostCacheService.toListVO(post, authorMap.get(post.getUserId())));
        }
        return records;
    }

    /**
     * 获取帖子详情。
     *
     * <p>先从详情缓存（未命中则查库并回填）取基础详情，帖子不存在或已逻辑删除时抛 404；
     * 然后记录一次浏览（Redis INCR + dirty 标记），并把 Redis 中尚未落库的浏览量增量叠加到
     * 返回对象上，使页面立即看到最新浏览量而不用等待定时落库。
     * 若当前请求已登录，则查询该用户是否已点赞并覆盖 liked；匿名用户固定返回 false。
     *
     * @param id 帖子 id
     * @return 帖子详情（含叠加后的实时浏览量与当前用户的点赞状态）
     * @throws BusinessException 404 帖子不存在或已被删除
     */
    public PostDetailVO getDetail(Long id) {
        PostDetailVO detail = postCacheService.getPostDetail(id);
        if (detail == null) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }
        // 记录本次浏览（Redis INCR + dirty 标记）
        viewCountService.recordView(id);
        // 数据库基础浏览量 + Redis 待落库增量 = 实时浏览量，避免等待定时任务落库
        long pending = viewCountService.getPendingViews(id);
        long totalViews = (detail.getViewCount() == null ? 0L : detail.getViewCount()) + pending;
        detail.setViewCount((int) Math.min(Integer.MAX_VALUE, totalViews));

        // liked 与用户相关，不写入缓存；这里按当前请求用户覆盖，匿名用户恒为 false
        UserVO current = UserContext.get();
        if (current != null && current.getId() != null) {
            detail.setLiked(isLikedBy(id, current.getId()));
            userSocialService.recordView(id, current.getId());
            detail.setFavorited(userSocialService.isFavorited(id, current.getId()));
        } else {
            detail.setLiked(Boolean.FALSE);
            detail.setFavorited(Boolean.FALSE);
        }
        // 收藏数和点赞/历史一样是用户维度状态，不写进公共缓存；收藏数会随其他用户操作变化，响应前实时读取。
        detail.setFavoriteCount(userSocialService.favoriteCount(id));
        if (detail.getContentFormat() == null) {
            detail.setContentFormat("PLAIN");
        }
        return detail;
    }

    /**
     * 发布帖子。
     *
     * <p>以当前登录用户为作者，按 {@link #applyRequest(Post, PostRequest)} 填充标题/摘要/正文/分类/
     * 视频与封面地址；计数字段初始化为 0、deleted 置 0（未删除），写入 forum_post 后组装详情返回。
     * 详情缓存不主动写，后续首次读取详情时由缓存层回填；返回值 liked 固定为 false。
     *
     * @param request 帖子内容请求（字段约束由 Controller 上的校验负责）
     * @param userId  当前登录用户 id（作者）
     * @return 新帖详情
     */
    public PostDetailVO create(PostRequest request, Long userId) {
        LocalDateTime now = LocalDateTime.now();
        Post post = new Post();
        post.setUserId(userId);
        applyRequest(post, request);
        post.setViewCount(0);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setPinned(false);
        post.setHidden(false);
        post.setDeleted(0);
        post.setCreatedAt(now);
        post.setUpdatedAt(now);
        postMapper.insert(post);
        postSearchService.indexPost(post.getId());

        User author = userMapper.selectById(userId);
        PostDetailVO detail = PostCacheService.toDetailVO(post, UserVO.from(author));
        detail.setLiked(Boolean.FALSE);
        detail.setFavorited(Boolean.FALSE);
        detail.setFavoriteCount(0L);
        return detail;
    }

    /**
     * 编辑帖子。
     *
     * <p>先按 id 查询并校验存在；仅作者本人可编辑，否则 403。更新时只拷贝内容字段与 updatedAt，
     * 不覆盖 view_count/like_count/comment_count 等计数字段。写库后清理详情缓存，再重新读取
     * （同时回填缓存）并按当前用户设置 liked 返回。
     *
     * @param id      帖子 id
     * @param request 新的帖子内容
     * @param userId  当前登录用户 id
     * @return 更新后的帖子详情
     * @throws BusinessException 404 帖子不存在或已删除；403 非作者
     */
    public PostDetailVO update(Long id, PostRequest request, Long userId) {
        Post existing = postMapper.selectById(id);
        if (existing == null || Boolean.TRUE.equals(existing.getHidden())) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }
        if (!userId.equals(existing.getUserId())) {
            throw new BusinessException(403, "只能编辑自己的帖子");
        }
        // 只构造要更新的内容字段，不设置计数字段，避免覆盖并发变化的统计值
        Post toUpdate = new Post();
        toUpdate.setId(id);
        // 旧客户端不传格式时保留原帖格式，避免一次普通纠错把 Markdown 内容降级为纯文本源码。
        toUpdate.setContentFormat(existing.getContentFormat());
        applyRequest(toUpdate, request);
        toUpdate.setUpdatedAt(LocalDateTime.now());
        postMapper.updateById(toUpdate);

        postCacheService.evict(id);
        postSearchService.indexPost(id);
        // 重新读取最新基础详情（同时写回缓存）
        PostDetailVO detail = postCacheService.getPostDetail(id);
        if (detail == null) {
            throw new BusinessException(404, "帖子不存在或已被删除");
        }
        detail.setLiked(isLikedBy(id, userId));
        detail.setFavorited(userSocialService.isFavorited(id, userId));
        detail.setFavoriteCount(userSocialService.favoriteCount(id));
        return detail;
    }

    /**
     * 删除帖子（逻辑删除）。
     *
     * <p>校验帖子存在，且属于当前用户或当前用户为管理员（否则 403），调用 deleteById 触发 MyBatis-Plus 逻辑删除
     * （将 deleted 置为已删除，而非物理删除），随后清理详情缓存。评论等关联数据不会被级联删除。
     *
     * @param id     帖子 id
     * @param userId 当前登录用户 id
     * @throws BusinessException 404 帖子不存在或已删除；403 非作者且非管理员
     */
    public void delete(Long id, Long userId) {
        Post existing = postMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(404, "帖子不存在或已被删除");
        }
        // 作者可管理自己的帖子，管理员可代为删除治理内容；两种身份都只授予删除权。
        // 编辑入口仍在 update 中严格限定作者，避免“有管理权”扩大为可以改写别人的原文。
        if (!userId.equals(existing.getUserId()) && !UserContext.isAdmin()) {
            throw new BusinessException(403, "只能删除自己的帖子");
        }
        // deleteById 触发 @TableLogic 逻辑删除（更新 deleted 标记）
        postMapper.deleteById(id);
        postCacheService.evict(id);
        // 下架/删除内容绝不能继续出现在搜索索引里；失败由搜索服务吞掉，不回滚已提交的帖子写操作。
        postSearchService.deletePost(id);
    }

    /**
     * 切换当前用户对帖子的点赞状态（点赞/取消点赞）。
     *
     * <p>在事务内执行：查询 forum_post_like 是否已有记录；有则删除并 like_count-1
     * （GREATEST 保证不为负），无则插入并 like_count+1。插入时若命中唯一键 (post_id, user_id)
     * 并发冲突，视为已点赞且不重复计数。最后清理详情缓存，重新查询数据库返回最新点赞状态与点赞数。
     *
     * @param id     帖子 id
     * @param userId 当前登录用户 id
     * @return 本次操作后的点赞状态（true 表示已点赞）与最新点赞数
     * @throws BusinessException 404 帖子不存在或已删除
     */
    @Transactional(rollbackFor = Exception.class)
    public LikeResult toggleLike(Long id, Long userId) {
        Post post = postMapper.selectById(id);
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }
        PostLike existing = postLikeMapper.selectOne(new LambdaQueryWrapper<PostLike>()
                .eq(PostLike::getPostId, id)
                .eq(PostLike::getUserId, userId));

        boolean liked;
        boolean inserted = false;
        boolean removed = false;
        if (existing != null) {
            // 取消点赞：只有确实删除了一行才减计数
            int deleted = postLikeMapper.delete(new LambdaQueryWrapper<PostLike>()
                    .eq(PostLike::getPostId, id)
                    .eq(PostLike::getUserId, userId));
            liked = false;
            if (deleted > 0) {
                removed = true;
                postMapper.update(null, new LambdaUpdateWrapper<Post>()
                        .eq(Post::getId, id)
                        .setSql("like_count = GREATEST(like_count - 1, 0)"));
            }
        } else {
            PostLike like = new PostLike();
            like.setPostId(id);
            like.setUserId(userId);
            like.setCreatedAt(LocalDateTime.now());
            try {
                inserted = postLikeMapper.insert(like) > 0;
            } catch (DuplicateKeyException e) {
                // 唯一键 (post_id, user_id) 兜底：并发下已存在点赞记录，视为已点赞，不重复加计数
                inserted = false;
            }
            liked = true;
            if (inserted) {
                postMapper.update(null, new LambdaUpdateWrapper<Post>()
                        .eq(Post::getId, id)
                        .setSql("like_count = like_count + 1"));
            }
        }
        postCacheService.evict(id);
        postSearchService.indexPost(id);
        if (liked && inserted) {
            notificationService.notifyLike(post.getUserId(), userId, id);
        } else if (!liked && removed) {
            notificationService.removeLikeNotification(post.getUserId(), userId, id);
        }

        // 返回数据库最新点赞数，保证与本次事务内的计数变更一致
        Post latest = postMapper.selectById(id);
        int likeCount = (latest != null && latest.getLikeCount() != null) ? latest.getLikeCount() : 0;
        return new LikeResult(liked, likeCount);
    }

    /** 查询指定用户是否已给该帖子点赞。 */
    private boolean isLikedBy(Long postId, Long userId) {
        Long count = postLikeMapper.selectCount(new LambdaQueryWrapper<PostLike>()
                .eq(PostLike::getPostId, postId)
                .eq(PostLike::getUserId, userId));
        return count != null && count > 0;
    }

    /**
     * 将请求中的内容字段写入实体：标题、分类、视频/封面地址去除首尾空白；正文保留原始换行与空白；
     * summary 为空时写空字符串。分类必须存在于 forum_category 且不能是虚拟筛选项“全部”，
     * 否则外键失败会暴露为 500；提前由 CategoryService 转成可理解的 400。
     */
    private void applyRequest(Post post, PostRequest request) {
        post.setTitle(request.getTitle() == null ? "" : request.getTitle().trim());
        post.setSummary(request.getSummary() == null ? "" : request.getSummary());
        // 正文保留原始换行与空白
        post.setContent(request.getContent() == null ? "" : request.getContent());
        if (request.getContentFormat() != null && !request.getContentFormat().isBlank()) {
            post.setContentFormat(request.getContentFormat().trim().toUpperCase(Locale.ROOT));
        } else if (post.getContentFormat() == null || post.getContentFormat().isBlank()) {
            // 只有新帖或没有历史值的记录才落到 PLAIN；编辑时调用方已先带入原格式。
            post.setContentFormat("PLAIN");
        }
        post.setCategory(categoryService.requireAssignable(request.getCategory()));
        post.setVideoUrl(request.getVideoUrl() == null ? "" : request.getVideoUrl().trim());
        post.setCoverUrl(request.getCoverUrl() == null ? "" : request.getCoverUrl().trim());
    }
}

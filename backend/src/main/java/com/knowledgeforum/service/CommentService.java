package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.CommentRequest;
import com.knowledgeforum.dto.CommentVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Comment;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 评论服务：按帖子查询评论、发布评论（仅一级回复）、删除评论。
 *
 * <p>核心流程：
 * <ul>
 *   <li>列表：先确认帖子存在且未删除，再按 created_at、id 升序查询 forum_comment
 *       （逻辑删除记录自动排除），批量查询作者信息后组装 VO。</li>
 *   <li>发布：校验帖子存在、父评论存在且属于同一帖子；仅支持一级回复，若父评论本身是回复，
 *       则归并到其根评论；写入评论后 forum_post.comment_count + 1，并清理帖子详情缓存、刷新搜索索引评论数。</li>
 *   <li>删除：评论作者或 ROLE_ADMIN 管理员可删；逻辑删除评论，comment_count 原子减 1（不小于 0），
 *       并清理详情缓存、刷新搜索索引评论数。</li>
 * </ul>
 *
 * <p>缓存/权限/事务注意点：
 * <ul>
 *   <li>评论本身没有缓存；但帖子详情缓存（{@code postDetail}）中包含 commentCount，
 *       所以 create/delete 都要调用 {@link PostCacheService#evict(Long)}。</li>
 *   <li>create/delete 标注 {@code @Transactional}，评论写库与帖子评论数更新在同一数据库事务中；
 *       缓存清理发生在事务内，数据库回滚不会恢复缓存，但后续读会回源重建。</li>
 *   <li>搜索索引评论数同步也发生在同一事务内，但 {@link PostSearchService#indexPost(Long)} 会等到提交后
 *       才读取最新计数并更新 ES；评论事务回滚时不会触碰索引，ES 异常也不会影响评论发布/删除。</li>
 *   <li>权限：create 的 userId 由 Controller 通过 UserContext 传入；delete 校验评论作者，非作者且非管理员 403；
 *       评论列表接口匿名可访问。</li>
 * </ul>
 */
@Service
public class CommentService {

    private final CommentMapper commentMapper;
    private final PostMapper postMapper;
    private final UserMapper userMapper;
    private final PostCacheService postCacheService;
    private final NotificationService notificationService;
    private final PostSearchService postSearchService;

    public CommentService(CommentMapper commentMapper, PostMapper postMapper, UserMapper userMapper,
                          PostCacheService postCacheService, NotificationService notificationService,
                          PostSearchService postSearchService) {
        this.commentMapper = commentMapper;
        this.postMapper = postMapper;
        this.userMapper = userMapper;
        this.postCacheService = postCacheService;
        this.notificationService = notificationService;
        this.postSearchService = postSearchService;
    }

    /**
     * 查询指定帖子下的评论列表。
     *
     * <p>先校验帖子存在（逻辑删除视为不存在，否则 404），再按创建时间升序、id 升序返回全部评论，
     * 并批量查询作者信息填充 author。
     *
     * @param postId 帖子 id
     * @return 评论列表（无评论时返回空列表）
     * @throws BusinessException 404 帖子不存在或已删除
     */
    public List<CommentVO> listByPost(Long postId) {
        Post post = postMapper.selectById(postId);
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }
        List<Comment> comments = commentMapper.selectList(new LambdaQueryWrapper<Comment>()
                .eq(Comment::getPostId, postId)
                .orderByAsc(Comment::getCreatedAt)
                .orderByAsc(Comment::getId));
        if (comments == null || comments.isEmpty()) {
            return new ArrayList<>();
        }
        // 批量查询作者，避免每条评论单独查询 forum_user
        Set<Long> userIds = new LinkedHashSet<>();
        for (Comment comment : comments) {
            if (comment.getUserId() != null) {
                userIds.add(comment.getUserId());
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
        List<CommentVO> result = new ArrayList<>(comments.size());
        for (Comment comment : comments) {
            result.add(toVO(comment, authorMap.get(comment.getUserId())));
        }
        return result;
    }

    /**
     * 发布评论或回复评论。
     *
     * <p>流程：校验帖子存在 → 若带 parentId，校验父评论存在且属于当前帖子（否则 400）；
     * 父评论本身是回复时把 parentId 归并到其根评论，保证层级只有一级 → 写入 forum_comment →
     * 对 forum_post.comment_count 原子 +1 → 清理帖子详情缓存 → 返回带作者信息的评论 VO。
     *
     * @param postId  被评论的帖子 id
     * @param request 评论请求，content 为正文，parentId 可选
     * @param userId  当前登录用户 id（评论作者）
     * @return 新建评论的 VO
     * @throws BusinessException 404 帖子不存在或已删除；400 父评论不存在/不属于该帖子
     */
    @Transactional(rollbackFor = Exception.class)
    public CommentVO create(Long postId, CommentRequest request, Long userId) {
        Post post = postMapper.selectById(postId);
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }
        Long parentId = request.getParentId();
        if (parentId != null) {
            Comment parent = commentMapper.selectById(parentId);
            if (parent == null) {
                throw new BusinessException(400, "回复的评论不存在或已删除");
            }
            if (!postId.equals(parent.getPostId())) {
                throw new BusinessException(400, "回复的评论不属于当前帖子");
            }
            // 仅支持一级回复：父评论本身是回复时，归并到其根评论
            if (parent.getParentId() != null) {
                parentId = parent.getParentId();
            }
        }

        Comment comment = new Comment();
        comment.setPostId(postId);
        comment.setUserId(userId);
        comment.setParentId(parentId);
        comment.setContent(request.getContent());
        comment.setDeleted(0);
        comment.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(comment);

        // 评论与帖子评论数在同一事务内变更，避免计数与实际评论数不一致
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, postId)
                .setSql("comment_count = comment_count + 1"));
        postCacheService.evict(postId);
        // hot 排序会按 commentCount 排；登记在当前事务的 afterCommit 中刷新 ES，失败不影响评论事务。
        postSearchService.indexPost(postId);
        // 通知是主流程的旁路：由 NotificationService 吞掉写入异常，不能因为提醒失败回滚已发布的评论。
        notificationService.notifyCommentCreated(postId, comment.getId(), userId);

        User author = userMapper.selectById(userId);
        return toVO(comment, UserVO.from(author));
    }

    /**
     * 删除评论。
     *
     * <p>仅评论作者或管理员可删除，否则 403；调用 deleteById 触发逻辑删除，随后把所属帖子的 comment_count
     * 原子减 1（GREATEST 保证不小于 0），并清理帖子详情缓存。不会级联删除该评论下的回复。
     *
     * @param commentId 评论 id
     * @param userId    当前登录用户 id
     * @throws BusinessException 404 评论不存在或已删除；403 非评论作者且非管理员
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long commentId, Long userId) {
        Comment comment = commentMapper.selectById(commentId);
        if (comment == null) {
            throw new BusinessException(404, "评论不存在或已被删除");
        }
        // 归属或角色必须由服务层按数据库中的评论作者、当前请求的实时 authority 判断；
        // 前端隐藏按钮只是体验，不能作为拒绝越权删除的依据。管理员只可删除，不因此获得编辑评论的能力。
        if (!userId.equals(comment.getUserId()) && !UserContext.isAdmin()) {
            throw new BusinessException(403, "只能删除自己的评论");
        }
        // deleteById 触发 @TableLogic 逻辑删除（更新 deleted 标记）
        commentMapper.deleteById(commentId);
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, comment.getPostId())
                .setSql("comment_count = GREATEST(comment_count - 1, 0)"));
        postCacheService.evict(comment.getPostId());
        // 评论数变更会改变 hot 排序；indexPost 事务提交后才刷新，回滚不会产生索引脏数据。
        postSearchService.indexPost(comment.getPostId());
    }

    /**
     * 将评论实体转换为 VO；作者缺失时使用兜底用户信息。
     */
    private CommentVO toVO(Comment comment, UserVO author) {
        CommentVO vo = new CommentVO();
        vo.setId(comment.getId());
        vo.setPostId(comment.getPostId());
        vo.setParentId(comment.getParentId());
        vo.setContent(comment.getContent());
        vo.setAuthor(author == null ? PostCacheService.unknownAuthor() : author);
        vo.setCreatedAt(comment.getCreatedAt());
        return vo;
    }
}

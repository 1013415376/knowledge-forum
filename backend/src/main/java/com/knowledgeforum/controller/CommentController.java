package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.CommentRequest;
import com.knowledgeforum.dto.CommentVO;
import com.knowledgeforum.service.CommentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 评论接口：查询某帖子的评论列表、发布评论（含回复）、删除评论。
 *
 * <p>请求链路：本类位于 Controller 层。路由分散在 {@code /api/posts/{postId}/comments}（按帖子查询与发布）
 * 和 {@code /api/comments/{id}}（按评论删除）下，因此类级 {@code @RequestMapping} 只写到 {@code /api}。
 * 排序、回复归并、评论数维护和缓存失效都在 {@link CommentService} 中完成。</p>
 *
 * <p>鉴权模型：评论列表公开可读；发布与删除只对有效登录会话开放，未登录由 Spring Security 在进入
 * Controller 前统一返回 401，方法内的 {@link UserContext#requireUserId()} 作为兜底。删除还会校验评论归属，
 * 作者本人或管理员可删，其他登录用户返回 403。</p>
 */
@RestController
@RequestMapping("/api")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /**
     * 查询某帖子的全部评论。
     *
     * <p>请求：{@code GET /api/posts/{postId}/comments}。鉴权：公开接口，无需登录。</p>
     *
     * @param postId 帖子主键，路径参数
     * @return 统一响应；{@code data} 为评论列表 {@link CommentVO}（按创建时间升序、id 兜底），
     *         每条已装配作者信息，不包含已逻辑删除的评论
     * @throws com.knowledgeforum.common.BusinessException 帖子不存在或已删除时返回 404
     */
    @GetMapping("/posts/{postId}/comments")
    public Result<List<CommentVO>> list(@PathVariable Long postId) {
        return Result.success(commentService.listByPost(postId));
    }

    /**
     * 发布评论或回复评论。
     *
     * <p>请求：{@code POST /api/posts/{postId}/comments}，JSON 请求体。鉴权：必须登录。</p>
     *
     * <p>副作用：插入 {@code forum_comment} 记录，并在同一事务内将对应帖子的
     * {@code comment_count} 加 1、清理帖子详情缓存（详情缓存中保存了评论数，必须失效以避免读到旧值）。
     * 回复仅支持一级：若 {@code parentId} 指向的父评论本身是回复，会自动归并到其根评论。</p>
     *
     * @param postId  被评论的帖子主键，路径参数
     * @param request 评论内容与可选父评论 id；受 {@code @Valid} 约束，内容为空或超长返回 400
     * @return 统一响应；{@code data} 为新建评论的 {@link CommentVO}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、帖子不存在或已删除 404、
     *         父评论不存在/不属于当前帖子 400
     */
    @PostMapping("/posts/{postId}/comments")
    public Result<CommentVO> create(@PathVariable Long postId, @Valid @RequestBody CommentRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(commentService.create(postId, request, userId));
    }

    /**
     * 删除评论（逻辑删除）。
     *
     * <p>请求：{@code DELETE /api/comments/{id}}。鉴权：必须登录，且仅评论作者或管理员可删除。</p>
     *
     * <p>副作用：在事务内逻辑删除评论、将所属帖子的 {@code comment_count} 减 1（下限为 0），
     * 并清理帖子详情缓存。</p>
     *
     * @param id 评论主键，路径参数
     * @return 统一响应，{@code data} 为 {@code null}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、评论不存在或已删除 404、非作者且非管理员 403
     */
    @DeleteMapping("/comments/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        commentService.delete(id, userId);
        return Result.success();
    }
}

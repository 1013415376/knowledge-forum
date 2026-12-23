package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.ProfileUpdateRequest;
import com.knowledgeforum.dto.ReadingHistoryVO;
import com.knowledgeforum.dto.UserCommentVO;
import com.knowledgeforum.dto.UserProfileVO;
import com.knowledgeforum.service.UserSocialService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * “我的”个人中心接口（路由前缀 {@code /api/me}），所有接口都必须登录。
 *
 * <p>鉴权：SecurityConfig 中除公开 GET 之外的所有 {@code /api/**} 都要求 ROLE_USER，
 * 未登录或令牌无效会在过滤器链返回 401；方法内再通过 {@link UserContext#requireUserId()}
 * 取当前用户作为纵深防御。所有数据都只按该 userId 查询，客户端无法通过参数查看他人的
 * “我的评论 / 点赞 / 收藏 / 阅读历史”。</p>
 */
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final UserSocialService userSocialService;

    public MeController(UserSocialService userSocialService) {
        this.userSocialService = userSocialService;
    }

    /**
     * 查看当前登录用户自己的资料页（self=true，并附带角色列表）。
     *
     * @return 当前用户的资料页视图
     */
    @GetMapping("/profile")
    public Result<UserProfileVO> profile() {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.getMyProfile(userId));
    }

    /**
     * 修改当前登录用户的资料（昵称、简介、头像），返回更新后的资料页。
     *
     * <p>请求体受 {@code @Valid} 约束；服务层还会对 trim 后的值再次校验（纯空白昵称、超长、
     * 非法头像地址等返回 400）。不会修改用户名、密码、角色等字段。</p>
     *
     * @param request 资料修改请求
     * @return 更新后的资料页视图
     */
    @PutMapping("/profile")
    public Result<UserProfileVO> updateProfile(@Valid @RequestBody ProfileUpdateRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.updateMyProfile(userId, request));
    }

    /**
     * 分页查看“我发布的帖子”（未下架、未删除），置顶优先，其后按发布时间倒序。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..50
     * @return 帖子列表分页
     */
    @GetMapping("/posts")
    public Result<PageResult<PostListVO>> posts(@RequestParam(value = "page", defaultValue = "1") int page,
                                                @RequestParam(value = "size", defaultValue = "10") int size) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.listMyPosts(userId, page, size));
    }

    /**
     * 分页查看“我的评论”：当前用户未删除的评论，且所属帖子仍可见；按评论时间倒序。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..50
     * @return 评论列表分页（含所属帖子标题）
     */
    @GetMapping("/comments")
    public Result<PageResult<UserCommentVO>> comments(@RequestParam(value = "page", defaultValue = "1") int page,
                                                      @RequestParam(value = "size", defaultValue = "10") int size) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.listMyComments(userId, page, size));
    }

    /**
     * 分页查看“我点赞的帖子”：仅仍可见的帖子，按点赞时间倒序。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..50
     * @return 帖子列表分页
     */
    @GetMapping("/likes")
    public Result<PageResult<PostListVO>> likes(@RequestParam(value = "page", defaultValue = "1") int page,
                                                @RequestParam(value = "size", defaultValue = "10") int size) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.listMyLikes(userId, page, size));
    }

    /**
     * 分页查看“我的收藏”：仅仍可见的帖子，按收藏时间倒序。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..50
     * @return 帖子列表分页
     */
    @GetMapping("/favorites")
    public Result<PageResult<PostListVO>> favorites(@RequestParam(value = "page", defaultValue = "1") int page,
                                                    @RequestParam(value = "size", defaultValue = "10") int size) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.listMyFavorites(userId, page, size));
    }

    /**
     * 分页查看“我的阅读历史”：仅仍可见的帖子，按最近阅读时间倒序。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..100
     * @return 阅读历史分页，每条为 {post, viewedAt}
     */
    @GetMapping("/history")
    public Result<PageResult<ReadingHistoryVO>> history(@RequestParam(value = "page", defaultValue = "1") int page,
                                                        @RequestParam(value = "size", defaultValue = "10") int size) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.listMyHistory(userId, page, size));
    }
}

package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.FollowResultVO;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.UserProfileVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.service.UserSocialService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户公开资料与社交关系接口（路由前缀 {@code /api/users}）。
 *
 * <p>鉴权：GET {@code /{id}}、{@code /{id}/posts}、{@code /{id}/followers}、{@code /{id}/following}
 * 为公开接口（Spring Security 已放行 GET /api/users/* 等路径），匿名访问时个人资料中的
 * following/self 恒为 false；POST {@code /{id}/follow} 需要登录，由 SecurityConfig 的
 * {@code /api/** -> hasRole("USER")} 规则拦截未登录请求，并在方法内用
 * {@link UserContext#requireUserId()} 兜底取当前用户。</p>
 *
 * <p>本类只做参数绑定与 Result 包装，业务校验（self 400、目标不存在 404、分页收敛等）都在
 * {@link UserSocialService} 内完成。</p>
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserSocialService userSocialService;

    public UserController(UserSocialService userSocialService) {
        this.userSocialService = userSocialService;
    }

    /**
     * 查看指定用户的公开资料页。
     *
     * <p>{@code GET /api/users/{id}}：返回公开 UserVO、四项统计（帖子数/粉丝数/关注数/获赞数）
     * 以及当前登录者与该用户的关系（following、self）。角色列表只对本人返回。</p>
     *
     * @param id 目标用户 ID
     * @return 统一响应；用户不存在时 404
     */
    @GetMapping("/{id}")
    public Result<UserProfileVO> profile(@PathVariable Long id) {
        UserVO current = UserContext.get();
        Long viewerId = current == null ? null : current.getId();
        return Result.success(userSocialService.getUserProfile(id, viewerId));
    }

    /**
     * 分页查看某用户发布的可见帖子（未下架、未删除），置顶优先，其后按发布时间倒序。
     *
     * @param id   作者用户 ID
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 10，服务层收敛到 1..50
     * @return 帖子列表分页；用户不存在时 404
     */
    @GetMapping("/{id}/posts")
    public Result<PageResult<PostListVO>> posts(@PathVariable Long id,
                                                @RequestParam(value = "page", defaultValue = "1") int page,
                                                @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(userSocialService.listUserPosts(id, page, size));
    }

    /**
     * 分页查看某用户的粉丝（关注了他的人），按关注时间倒序。匿名可访问。
     *
     * @param id   目标用户 ID（被关注者）
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 20，服务层收敛到 1..50
     * @return 用户公开信息分页；用户不存在时 404
     */
    @GetMapping("/{id}/followers")
    public Result<PageResult<UserVO>> followers(@PathVariable Long id,
                                               @RequestParam(value = "page", defaultValue = "1") int page,
                                               @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.success(userSocialService.listFollowers(id, page, size));
    }

    /**
     * 分页查看某用户关注的人，按关注时间倒序。匿名可访问。
     *
     * @param id   目标用户 ID（关注者）
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 20，服务层收敛到 1..50
     * @return 用户公开信息分页；用户不存在时 404
     */
    @GetMapping("/{id}/following")
    public Result<PageResult<UserVO>> following(@PathVariable Long id,
                                               @RequestParam(value = "page", defaultValue = "1") int page,
                                               @RequestParam(value = "size", defaultValue = "20") int size) {
        return Result.success(userSocialService.listFollowing(id, page, size));
    }

    /**
     * 切换对目标用户的关注状态（已关注则取消，未关注则关注）。
     *
     * <p>{@code POST /api/users/{id}/follow}，无请求体。需登录；不能关注自己（400）；
     * 目标用户不存在返回 404。新增关注成功时会给被关注者发送 FOLLOW 通知，取消关注不发送。
     * 并发/重复提交由事务内用户行锁 + 唯一键 + INSERT IGNORE 保证幂等。</p>
     *
     * @param id 被关注/取消关注的用户 ID
     * @return 操作后的关注状态与该用户的粉丝总数
     */
    @PostMapping("/{id}/follow")
    public Result<FollowResultVO> toggleFollow(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.toggleFollow(id, userId));
    }
}

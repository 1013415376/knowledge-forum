package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.FavoriteResultVO;
import com.knowledgeforum.service.UserSocialService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 帖子收藏操作接口。单独成类是为了避免改动 PostController 的归属文件，
 * 但路由前缀与 PostController 一致（{@code /api/posts}），仅占用不同的子路径
 * {@code POST /{id}/favorite}，不会与帖子查询/编辑/删除/点赞冲突。
 *
 * <p>鉴权：POST 不在 SecurityConfig 的公开 GET 白名单内，匿名访问返回 401；
 * 方法内通过 {@link UserContext#requireUserId()} 取当前用户。</p>
 */
@RestController
@RequestMapping("/api/posts")
public class FavoriteController {

    private final UserSocialService userSocialService;

    public FavoriteController(UserSocialService userSocialService) {
        this.userSocialService = userSocialService;
    }

    /**
     * 切换当前用户对帖子的收藏状态（已收藏则取消，未收藏则收藏）。
     *
     * <p>{@code POST /api/posts/{id}/favorite}，无请求体。仅可收藏存在的、未下架、未删除的帖子，
     * 不存在或不可见统一返回 404；切换在事务内完成，返回操作后的收藏状态与实时收藏总数。</p>
     *
     * @param id 帖子 ID
     * @return 操作后的收藏状态与该帖子的收藏总数
     */
    @PostMapping("/{id}/favorite")
    public Result<FavoriteResultVO> toggleFavorite(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        return Result.success(userSocialService.toggleFavorite(id, userId));
    }
}

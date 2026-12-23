package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.dto.NotificationVO;
import com.knowledgeforum.dto.UnreadCountVO;
import com.knowledgeforum.service.NotificationService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站内通知接口：当前登录用户的通知列表、未读数、已读标记与删除。
 *
 * <p>鉴权：SecurityConfig 已对 /api/** 要求 ROLE_USER，Service 内部再通过
 * {@code UserContext.requireUserId()} 限定数据归属；不存在或非本人通知统一返回 404。</p>
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /**
     * 分页查询当前用户的通知。
     *
     * @param page       页码，默认 1
     * @param size       每页条数，默认 20（Service 收敛到 1~50）
     * @param unreadOnly 是否只看未读，默认 false
     */
    @GetMapping
    public Result<PageResult<NotificationVO>> list(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "unreadOnly", defaultValue = "false") boolean unreadOnly) {
        return Result.success(notificationService.list(page, size, unreadOnly));
    }

    /** 当前用户的未读通知数量，data 形如 {@code {"count": 3}}。 */
    @GetMapping("/unread-count")
    public Result<UnreadCountVO> unreadCount() {
        return Result.success(notificationService.unreadCount());
    }

    /** 将一条通知标记为已读；只能操作自己的通知，否则 404。 */
    @PutMapping("/{id}/read")
    public Result<Void> markRead(@PathVariable Long id) {
        notificationService.markRead(id);
        return Result.success();
    }

    /** 将当前用户全部未读通知标记为已读，data 为本次实际标记的数量。 */
    @PutMapping("/read-all")
    public Result<Integer> markAllRead() {
        return Result.success(notificationService.markAllRead());
    }

    /** 删除一条通知；只能删除自己的通知，否则 404。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        notificationService.delete(id);
        return Result.success();
    }
}

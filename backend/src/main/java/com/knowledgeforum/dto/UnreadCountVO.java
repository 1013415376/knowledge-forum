package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 未读通知数量视图（{@code GET /api/notifications/unread-count}），序列化为 {@code {"count": n}}。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UnreadCountVO {

    /** 当前登录用户的未读通知数量 */
    private long count;
}

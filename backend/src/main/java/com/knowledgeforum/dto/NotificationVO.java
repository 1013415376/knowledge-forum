package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 站内通知对外视图（{@code GET /api/notifications} 的记录）。
 *
 * <p>{@code read} 由实体 {@code readFlag} 转换而来，JSON 字段名固定为 {@code read}，
 * 便于前端直接判断是否高亮未读。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NotificationVO {

    /** 通知 ID */
    private Long id;

    /** 通知类型：COMMENT / REPLY / LIKE / FOLLOW / SYSTEM */
    private String type;

    /** 触发动作的用户；系统通知或用户已不存在时为 null */
    private UserVO actor;

    /** 关联帖子 ID，可为空 */
    private Long postId;

    /** 关联评论 ID，可为空 */
    private Long commentId;

    /** 通知文案 */
    private String content;

    /** 是否已读（true 已读，false 未读） */
    private boolean read;

    /** 创建时间 */
    private LocalDateTime createdAt;
}

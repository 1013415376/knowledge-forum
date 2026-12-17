package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评论视图对象。
 *
 * <p>{@code parentId} 为 null 表示顶级评论；回复的 parentId 指向根评论 ID。
 * 该对象会被放在帖子详情中返回，前端据此组装两级评论树。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CommentVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 评论 ID */
    private Long id;

    /** 所属帖子 ID */
    private Long postId;

    /** 父评论 ID：null 为顶级评论，否则为回复所属的根评论 ID */
    private Long parentId;

    /** 评论内容 */
    private String content;

    /** 评论作者公开信息 */
    private UserVO author;

    /** 评论时间 */
    private LocalDateTime createdAt;
}

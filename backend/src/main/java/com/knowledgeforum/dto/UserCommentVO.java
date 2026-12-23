package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * “我的评论”列表项：评论本体 + 所属帖子的标题。
 *
 * <p>所属帖子被下架或删除后，该评论不再出现在列表中（由服务层按帖子可见性过滤），
 * 因此这里出现的 {@link #postId}/{@link #postTitle} 一定对应仍可访问的帖子。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserCommentVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 评论 ID */
    private Long id;

    /** 评论内容 */
    private String content;

    /** 所属帖子 ID */
    private Long postId;

    /** 所属帖子标题（列表展示与跳转用） */
    private String postTitle;

    /** 父评论 ID；null 表示顶层评论 */
    private Long parentId;

    /** 评论创建时间 */
    private LocalDateTime createdAt;
}

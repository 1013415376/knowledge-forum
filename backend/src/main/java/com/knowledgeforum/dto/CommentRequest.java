package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 发布评论请求体（{@code POST /api/posts/{postId}/comments}）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CommentRequest {

    /** 评论内容，必填，支持 emoji，最多 1000 字符 */
    @NotBlank(message = "评论内容不能为空")
    @Size(max = 1000, message = "评论内容最多 1000 个字符")
    private String content;

    /** 回复的父评论 ID；null 表示发表顶级评论，非 null 时服务端会归并到根评论 */
    private Long parentId;
}

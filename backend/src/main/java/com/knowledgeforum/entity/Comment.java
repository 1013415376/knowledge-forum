package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 评论实体，对应数据库表 {@code forum_comment}。
 *
 * <p>评论只有两级：{@code parentId} 为 null 表示顶级评论；回复统一挂在顶级评论下，
 * 即回复的 parentId 指向根评论 ID。删除同样使用逻辑删除。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_comment")
public class Comment {

    /** 评论 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属帖子 ID，关联 forum_post.id */
    private Long postId;

    /** 评论者用户 ID，关联 forum_user.id */
    private Long userId;

    /** 父评论 ID：null 表示顶级评论；回复时指向根评论 ID */
    private Long parentId;

    /** 评论内容，支持 emoji，最长 1000 字符 */
    private String content;

    /** 逻辑删除标记：0 正常，1 已删除；@TableLogic 自动过滤已删除评论 */
    @TableLogic
    private Integer deleted;

    /** 评论时间 */
    private LocalDateTime createdAt;
}

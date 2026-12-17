package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 帖子点赞记录，对应数据库表 {@code forum_post_like}。
 *
 * <p>通过唯一索引 {@code uk_like_post_user(post_id, user_id)} 保证一个用户对同一帖子最多一条点赞记录。
 * 点赞与取消点赞都是物理增删该表记录，并同步更新 forum_post.like_count。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_post_like")
public class PostLike {

    /** 点赞记录 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 被点赞的帖子 ID，关联 forum_post.id */
    private Long postId;

    /** 点赞用户 ID，关联 forum_user.id */
    private Long userId;

    /** 点赞时间 */
    private LocalDateTime createdAt;
}

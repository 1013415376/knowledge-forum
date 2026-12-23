package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 帖子收藏关系，对应数据库表 {@code forum_post_favorite}。
 *
 * <p>一个用户对同一帖子最多一条记录，由唯一键 {@code uk_favorite_user_post(user_id, post_id)} 保证。
 * 收藏与取消收藏都是物理增删该表的行，收藏总数始终由 {@code COUNT(*)} 实时统计，
 * 不在帖子表上冗余计数，因此不存在“计数与明细不一致”的问题。</p>
 *
 * <p>本表没有逻辑删除字段：取消收藏即删除关系行，重新收藏会生成新行（收藏时间也随之更新）。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_post_favorite")
public class Favorite {

    /** 收藏记录 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 收藏用户 ID，关联 forum_user.id */
    private Long userId;

    /** 被收藏的帖子 ID，关联 forum_post.id */
    private Long postId;

    /** 收藏时间；列表按该字段倒序展示“最近收藏” */
    private LocalDateTime createdAt;
}

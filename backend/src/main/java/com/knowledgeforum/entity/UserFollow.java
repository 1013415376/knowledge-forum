package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户关注关系，对应数据库表 {@code forum_user_follow}。
 *
 * <p>语义：{@code followerId}（关注者）关注了 {@code followeeId}（被关注者）。
 * 唯一键 {@code uk_follow_pair(follower_id, followee_id)} 保证同一对用户之间最多一条关注记录，
 * 重复插入由 {@code INSERT IGNORE} 兜底；关注者/粉丝数量均由实时 COUNT 得出，不维护冗余计数。</p>
 *
 * <p>“不能关注自己”由服务层校验；取消关注即物理删除关系行。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_user_follow")
public class UserFollow {

    /** 关注关系 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 发起关注的用户 ID（粉丝），关联 forum_user.id */
    private Long followerId;

    /** 被关注的用户 ID，关联 forum_user.id */
    private Long followeeId;

    /** 关注时间；粉丝/关注列表按该字段倒序展示 */
    private LocalDateTime createdAt;
}

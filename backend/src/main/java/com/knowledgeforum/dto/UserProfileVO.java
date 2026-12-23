package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 用户资料页视图：公开资料 + 内容统计 + 当前访问者与他的关系。
 *
 * <p>只通过 {@link UserVO} 暴露公开资料字段，绝不包含密码、登录令牌等敏感信息。
 * 统计值全部为实时查询结果（仅统计未下架、未删除的内容）：
 * <ul>
 *   <li>{@link #postCount}：该用户已发布的、状态为未下架且未删除的帖子数；</li>
 *   <li>{@link #followerCount} / {@link #followingCount}：粉丝数 / 关注数；</li>
 *   <li>{@link #receivedLikeCount}：其可见帖子的点赞数之和（帖子被隐藏或删除后不再计入）。</li>
 * </ul>
 *
 * <p>权限边界：{@link #following} 和 {@link #self} 是“相对当前访问者”的字段，匿名访问时分别为
 * false 和 false。资料页不向他人暴露角色信息（{@code user.roles} 仅本人查看时为非空）。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserProfileVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 用户公开资料（id、用户名、昵称、头像、简介；本人查看时附带角色列表） */
    private UserVO user;

    /** 已发布的可见帖子数（非 hidden、未逻辑删除） */
    private long postCount;

    /** 粉丝数：关注该用户的人数 */
    private long followerCount;

    /** 该用户关注的人数 */
    private long followingCount;

    /** 收到的点赞总数：该用户所有可见帖子的 likeCount 之和 */
    private long receivedLikeCount;

    /** 当前登录者是否已关注该用户；匿名或查看自己时为 false */
    private boolean following;

    /** 当前登录者是否就是资料页的主人 */
    private boolean self;
}

package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.UserFollow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 用户关注关系表 {@code forum_user_follow} 的数据访问。
 *
 * <p>关系方向：{@code follower_id} 关注了 {@code followee_id}。
 * 与收藏一致，关注/取关只物理增删关系行，粉丝数与关注数通过 {@code selectCount} 实时统计，
 * 不存在冗余计数字段，因此也不需要计数修复逻辑。</p>
 */
@Mapper
public interface UserFollowMapper extends BaseMapper<UserFollow> {

    /**
     * 幂等写入关注关系。唯一键 {@code uk_follow_pair(follower_id, followee_id)} 冲突时静默返回 0，
     * 不抛重复键异常，也不会刷新已有关系的关注时间。
     *
     * <p>{@code INSERT IGNORE} 用于吸收并发重复关注：先查后插的两个请求只有一个能真正插入，
     * 另一个成为空操作；服务层仅在实际新增（返回 1）时发送关注通知，避免重复打扰被关注者。</p>
     *
     * @param followerId 关注者用户 ID
     * @param followeeId 被关注者用户 ID
     * @param createdAt  关注时间
     * @return 实际新增的行数：1 表示本次新建立关注；0 表示关注关系已存在
     */
    @Insert("INSERT IGNORE INTO forum_user_follow (follower_id, followee_id, created_at) "
            + "VALUES (#{followerId}, #{followeeId}, #{createdAt})")
    int insertIgnore(@Param("followerId") Long followerId, @Param("followeeId") Long followeeId,
                     @Param("createdAt") LocalDateTime createdAt);

    /**
     * 对当前操作者的 {@code forum_user} 行加排他锁（SELECT ... FOR UPDATE），必须在事务内调用。
     *
     * <p>用于串行化同一关注者的并发切换关注操作：仅靠唯一键只能保证不产生重复关系，
     * 无法阻止两个并发的“关注/取关”交错后得到不确定的最终状态。锁按关注者粒度获取，
     * 不同用户互不阻塞，事务结束即释放。</p>
     *
     * @param userId 当前操作者用户 ID
     * @return 用户 ID；用户不存在时为 null
     */
    @Select("SELECT id FROM forum_user WHERE id = #{userId} FOR UPDATE")
    Long lockUserRow(@Param("userId") Long userId);
}

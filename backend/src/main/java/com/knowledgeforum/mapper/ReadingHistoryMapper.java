package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.ReadingHistory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 阅读历史表 {@code forum_post_history} 的数据访问。
 *
 * <p>核心是 {@link #upsertView}：借助唯一键 {@code uk_history_user_post(user_id, post_id)}
 * 用一条 SQL 完成“首次插入 / 再次打开只刷新时间”，并发打开同一帖子不会产生重复行，
 * 也不会把 DuplicateKeyException 抛给详情接口。</p>
 */
@Mapper
public interface ReadingHistoryMapper extends BaseMapper<ReadingHistory> {

    /**
     * 记录或刷新阅读历史（幂等 upsert）。
     *
     * <p>{@code INSERT ... ON DUPLICATE KEY UPDATE viewed_at = CURRENT_TIMESTAMP} 在唯一键
     * {@code (user_id, post_id)} 上原子执行：首次阅读插入一行；再次阅读只更新时间，不新增行。
     * 相比“先查后插/更新”的两步写法，单条语句天然避免并发竞态与重复键异常；
     * 同一秒内重复打开时 MySQL 可能返回 0 行受影响（值未变化），这是正常现象，调用方不应依赖返回值。</p>
     *
     * <p>时间由数据库 CURRENT_TIMESTAMP 生成，与 {@code viewed_at DATETIME DEFAULT CURRENT_TIMESTAMP}
     * 的默认值同源，避免应用服务器与数据库时钟偏差导致排序异常。</p>
     *
     * @param userId 阅读用户 ID
     * @param postId 被阅读帖子 ID
     * @return 受影响行数，仅作诊断用途
     */
    @Insert("INSERT INTO forum_post_history (user_id, post_id, viewed_at) "
            + "VALUES (#{userId}, #{postId}, CURRENT_TIMESTAMP) "
            + "ON DUPLICATE KEY UPDATE viewed_at = CURRENT_TIMESTAMP")
    int upsertView(@Param("userId") Long userId, @Param("postId") Long postId);
}

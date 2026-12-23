package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.dto.ReportStatsVO;
import com.knowledgeforum.entity.Report;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 举报表 {@code forum_report} 的 MyBatis-Plus Mapper。
 *
 * <p>常规增删查改与按状态筛选交给 {@link BaseMapper} 的条件构造器；统计需要按状态分组汇总，
 * 用一条聚合 SQL 一次取回各状态数量，避免多次全表计数之间出现不一致。</p>
 */
@Mapper
public interface ReportMapper extends BaseMapper<Report> {

    /**
     * 统计各状态举报数量与总数。没有记录时 SUM 返回 NULL，用 COALESCE 归零，
     * 保证前端拿到的始终是非负数字而不是 null。
     */
    @Select("""
            SELECT
              COALESCE(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END), 0) AS pending,
              COALESCE(SUM(CASE WHEN status = 'RESOLVED' THEN 1 ELSE 0 END), 0) AS resolved,
              COALESCE(SUM(CASE WHEN status = 'DISMISSED' THEN 1 ELSE 0 END), 0) AS dismissed,
              COUNT(*) AS total
            FROM forum_report
            """)
    ReportStatsVO selectStats();

    /**
     * 在当前事务中锁定指定用户行（{@code SELECT ... FOR UPDATE}），用于串行化同一举报人的举报提交。
     *
     * <p>为什么需要：forum_report 上没有能表达“同一举报人对同一目标最多一条 PENDING”的唯一约束
     * （同一个人对同一目标允许历史 RESOLVED/DISMISSED 后再次举报），仅靠先 {@code selectCount}
     * 再 {@code insert}，并发双击时两个请求都会读到 0 并各自插入一条 PENDING。锁住举报人的
     * {@code forum_user} 行后，同一举报人的提交事务排队执行：后到的事务必须等前一个提交/回滚，
     * 它的第一次一致性读（selectCount）才能看到前一个事务已提交的 PENDING 记录，从而返回 409。
     * 锁粒度是单个用户，不影响其他用户的举报，也不阻塞读接口（普通 SELECT 不加行锁）。</p>
     *
     * <p>调用约束：必须在事务内、且在该事务的第一次一致性读之前调用。InnoDB REPEATABLE READ 的
     * 读视图由事务内第一条普通 SELECT 建立；如果先做 selectById 等普通查询再锁行，读视图会早于
     * 前一个事务的提交，即使排队后 selectCount 也看不到新插入的 PENDING 记录。调用方见
     * {@code ReportService#create}。</p>
     *
     * @param userId 当前举报人的用户 ID
     * @return 被锁定的用户 ID（正常情况下与入参相同）；用户行不存在时为 null
     */
    @Select("SELECT id FROM forum_user WHERE id = #{userId} FOR UPDATE")
    Long lockReporterRow(@Param("userId") Long userId);
}

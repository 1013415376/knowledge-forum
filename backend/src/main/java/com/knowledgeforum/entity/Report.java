package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 帖子/评论举报实体，对应数据库表 {@code forum_report}。
 *
 * <p>状态机：{@code PENDING}（待处理）→ {@code RESOLVED}（举报属实、内容已下架）
 * 或 {@code DISMISSED}（举报不成立、驳回）。只有 PENDING 能被管理员处理，处理后记录
 * {@code handledBy}/{@code handledAt}/{@code resolution}，且不再回退。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_report")
public class Report {

    /** 举报 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 举报人用户 ID */
    private Long reporterId;

    /** 被举报对象类型：POST / COMMENT */
    private String targetType;

    /** 被举报对象 ID：帖子 ID 或评论 ID（由 targetType 决定语义） */
    private Long targetId;

    /** 举报原因，最长 50 字符 */
    private String reason;

    /** 补充说明，默认空串，最长 500 字符 */
    private String detail;

    /** 处理状态：PENDING / RESOLVED / DISMISSED */
    private String status;

    /** 处理结论/备注，默认空串 */
    private String resolution;

    /** 处理管理员 ID，未处理时为 null */
    private Long handledBy;

    /** 处理时间，未处理时为 null */
    private LocalDateTime handledAt;

    /** 举报提交时间 */
    private LocalDateTime createdAt;
}

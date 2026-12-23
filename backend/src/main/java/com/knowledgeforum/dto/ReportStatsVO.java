package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 举报概览统计视图（{@code GET /api/admin/reports/stats}）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportStatsVO {

    /** 待处理数量 */
    private long pending;

    /** 已处理（举报属实、内容已下架/删除）数量 */
    private long resolved;

    /** 已驳回数量 */
    private long dismissed;

    /** 全部举报数量 */
    private long total;
}

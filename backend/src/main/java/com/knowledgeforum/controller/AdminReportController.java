package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.dto.ReportActionRequest;
import com.knowledgeforum.dto.ReportStatsVO;
import com.knowledgeforum.dto.ReportVO;
import com.knowledgeforum.service.ReportService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员举报治理接口，统一位于 /api/admin/reports 下。
 *
 * <p>SecurityConfig 对整个 /api/admin/** 强制 ROLE_ADMIN，Service 再以
 * {@code UserContext.requireAdmin()} 断言；这里只负责参数绑定与统一响应包装，
 * 状态机、并发处理与通知逻辑见 {@link ReportService}。</p>
 */
@RestController
@RequestMapping("/api/admin/reports")
public class AdminReportController {

    private final ReportService reportService;

    public AdminReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * 分页筛选举报。
     *
     * @param status     状态，缺省或 ALL 表示全部；其余仅 PENDING/RESOLVED/DISMISSED 合法，非法值返回 400
     * @param targetType 目标类型 POST/COMMENT，缺省或 ALL 表示全部；非法值返回 400
     */
    @GetMapping
    public Result<PageResult<ReportVO>> list(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "targetType", required = false) String targetType) {
        return Result.success(reportService.listAdmin(page, size, status, targetType));
    }

    /** 各状态举报数量与总数。 */
    @GetMapping("/stats")
    public Result<ReportStatsVO> stats() {
        return Result.success(reportService.stats());
    }

    /**
     * 处理举报：DELETE=举报属实并下架/删除被举报内容；DISMISS=举报不成立并驳回。
     * 只有 PENDING 记录可处理，已处理记录返回 409。
     */
    @PutMapping("/{id}/handle")
    public Result<ReportVO> handle(@PathVariable Long id, @Valid @RequestBody ReportActionRequest request) {
        return Result.success(reportService.handle(id, request));
    }
}

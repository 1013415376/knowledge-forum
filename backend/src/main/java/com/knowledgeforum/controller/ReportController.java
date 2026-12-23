package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.dto.ReportRequest;
import com.knowledgeforum.dto.ReportVO;
import com.knowledgeforum.service.ReportService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 普通用户的举报接口：提交举报、查看自己提交的举报。
 *
 * <p>鉴权：/api/** 由 SecurityConfig 要求登录（ROLE_USER），举报人身份只从登录上下文获取；
 * 管理员处理接口在 {@link AdminReportController}。</p>
 */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * 提交举报。请求体字段约束由 {@link ReportRequest} 上的 Jakarta Validation 注解校验，
     * 不合法返回 400；目标不存在/不可见返回 404；已存在待处理举报返回 409。
     */
    @PostMapping
    public Result<ReportVO> create(@Valid @RequestBody ReportRequest request) {
        return Result.success(reportService.create(request));
    }

    /**
     * 分页查询当前用户提交的举报。
     *
     * @param page 页码，默认 1
     * @param size 每页条数，默认 10（Service 收敛到 1~50）
     */
    @GetMapping("/mine")
    public Result<PageResult<ReportVO>> mine(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(reportService.listMine(page, size));
    }
}

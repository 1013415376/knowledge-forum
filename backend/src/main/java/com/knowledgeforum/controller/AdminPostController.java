package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.dto.AdminPostStatsVO;
import com.knowledgeforum.dto.AdminPostVO;
import com.knowledgeforum.dto.BatchPostActionRequest;
import com.knowledgeforum.dto.BatchActionResult;
import com.knowledgeforum.dto.PostFlagsRequest;
import com.knowledgeforum.service.AdminPostService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理员帖子工作台接口，统一位于 /api/admin/posts 下。
 *
 * <p>SecurityConfig 对整个 /api/admin/** 强制 ROLE_ADMIN（不是仅登录），Service 再以 UserContext 断言；
 * 前端的菜单隐藏和路由守卫只是体验优化，不是访问控制边界。这里只包装响应，状态语义见 AdminPostService。</p>
 */
@RestController
@RequestMapping("/api/admin/posts")
public class AdminPostController {

    private final AdminPostService adminPostService;

    public AdminPostController(AdminPostService adminPostService) {
        this.adminPostService = adminPostService;
    }

    @GetMapping
    public Result<PageResult<AdminPostVO>> list(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "status", defaultValue = "all") String status,
            @RequestParam(value = "sort", defaultValue = "latest") String sort) {
        return Result.success(adminPostService.list(page, size, keyword, category, status, sort));
    }

    @GetMapping("/stats")
    public Result<AdminPostStatsVO> stats() {
        return Result.success(adminPostService.stats());
    }

    @PutMapping("/{id}/flags")
    public Result<AdminPostVO> updateFlags(@PathVariable Long id, @RequestBody PostFlagsRequest request) {
        return Result.success(adminPostService.updateFlags(id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        adminPostService.deletePost(id);
        return Result.success();
    }

    @PostMapping("/{id}/restore")
    public Result<AdminPostVO> restore(@PathVariable Long id) {
        return Result.success(adminPostService.restore(id));
    }

    @PostMapping("/batch")
    public Result<BatchActionResult> batch(@Valid @RequestBody BatchPostActionRequest request) {
        return Result.success(adminPostService.batch(request));
    }
}

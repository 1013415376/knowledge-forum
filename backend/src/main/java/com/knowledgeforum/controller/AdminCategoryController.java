package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.dto.AdminCategoryVO;
import com.knowledgeforum.dto.CategoryRequest;
import com.knowledgeforum.service.CategoryService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 分类管理接口，统一受 /api/admin/** 的 ROLE_ADMIN 规则保护；
 * CategoryService 还会再次断言管理员身份，避免绕过 URL 层误用。
 */
@RestController
@RequestMapping("/api/admin/categories")
public class AdminCategoryController {

    private final CategoryService categoryService;

    public AdminCategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public Result<List<AdminCategoryVO>> list() {
        return Result.success(categoryService.listAdmin());
    }

    @PostMapping
    public Result<AdminCategoryVO> create(@Valid @RequestBody CategoryRequest request) {
        return Result.success(categoryService.create(request));
    }

    @PutMapping("/{id}")
    public Result<AdminCategoryVO> update(@PathVariable Long id, @Valid @RequestBody CategoryRequest request) {
        return Result.success(categoryService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        categoryService.delete(id);
        return Result.success();
    }
}

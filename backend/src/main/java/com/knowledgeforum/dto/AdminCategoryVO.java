package com.knowledgeforum.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 管理后台分类视图。postCount 统计所有未物理删除的帖子，包含下架和回收站中的帖子，
 * 因为回收站帖子仍通过外键引用分类，不能因为前台看不到就允许删除该分类。
 */
@Data
@NoArgsConstructor
public class AdminCategoryVO {

    private Long id;
    private String name;
    private String emoji;
    private String colorStart;
    private String colorEnd;
    private Integer sortOrder;
    private Long postCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

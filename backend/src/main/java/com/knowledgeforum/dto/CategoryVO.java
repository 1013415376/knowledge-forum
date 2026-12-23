package com.knowledgeforum.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 公开的分类元数据。公开帖子接口只附加分类名称，不再复制元数据；
 * 前端通过分类注册表把名称映射为 emoji/渐变色，重命名只需同步更新这个列表。
 */
@Data
@NoArgsConstructor
public class CategoryVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String name;
    private String emoji;
    private String colorStart;
    private String colorEnd;
    private Integer sortOrder;
}

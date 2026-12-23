package com.knowledgeforum.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 新建/编辑分类请求。颜色只接受六位十六进制，避免把任意字符串拼进前端样式或 CSS。
 * sortOrder 可以省略：新建时排到末尾，编辑时保留原顺序。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CategoryRequest {

    @NotBlank(message = "分类名称不能为空")
    @Size(max = 50, message = "分类名称最多 50 个字符")
    private String name;

    @NotBlank(message = "请选择分类图标")
    @Size(max = 16, message = "分类图标过长")
    private String emoji;

    @NotBlank(message = "请选择起始颜色")
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "起始颜色必须是 #RRGGBB 格式")
    private String colorStart;

    @NotBlank(message = "请选择结束颜色")
    @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "结束颜色必须是 #RRGGBB 格式")
    private String colorEnd;

    @Min(value = 0, message = "排序值不能小于 0")
    @Max(value = 9999, message = "排序值不能大于 9999")
    private Integer sortOrder;
}

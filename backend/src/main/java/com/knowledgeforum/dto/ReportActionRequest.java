package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 管理员处理举报请求体（{@code PUT /api/admin/reports/{id}/handle}）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportActionRequest {

    /** 处理动作：DELETE 表示举报属实并下架/删除被举报内容；DISMISS 表示举报不成立并驳回 */
    @NotBlank(message = "处理动作不能为空")
    @Pattern(regexp = "DELETE|DISMISS", message = "处理动作只能是 DELETE 或 DISMISS")
    private String action;

    /** 处理备注，可空，最长 500 字符；DELETE 时留空会使用默认结论“举报属实，内容已处理” */
    @Size(max = 500, message = "处理备注最多 500 个字符")
    private String note;
}

package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 提交举报请求体（{@code POST /api/reports}）。
 *
 * <p>这里的注解只负责字段形状校验；目标是否存在/可见、是否已有待处理举报等业务规则
 * 由 {@code ReportService} 在事务内校验。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportRequest {

    /** 举报目标类型，仅允许 POST 或 COMMENT */
    @NotBlank(message = "举报目标类型不能为空")
    @Pattern(regexp = "POST|COMMENT", message = "举报目标类型只能是 POST 或 COMMENT")
    private String targetType;

    /** 被举报帖子或评论的 ID */
    @NotNull(message = "举报目标 ID 不能为空")
    private Long targetId;

    /** 举报原因，必填，去除首尾空白后最长 50 字符 */
    @NotBlank(message = "举报原因不能为空")
    @Size(max = 50, message = "举报原因最多 50 个字符")
    private String reason;

    /** 补充说明，可空；去除首尾空白后最长 500 字符，未填时存空串 */
    @Size(max = 500, message = "补充说明最多 500 个字符")
    private String detail;
}

package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 批量治理请求：一次对多篇帖子执行同一个明确动作，不支持在批量里混合不同操作。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BatchPostActionRequest {

    @NotEmpty(message = "请选择要操作的帖子")
    @Size(max = 100, message = "一次最多操作 100 篇帖子")
    private List<@NotNull(message = "帖子 ID 不能为空") Long> ids;

    @NotBlank(message = "请选择操作类型")
    private String action;
}

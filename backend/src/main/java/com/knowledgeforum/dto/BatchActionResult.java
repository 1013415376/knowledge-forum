package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 批量治理结果；affected 是去重后成功处理的帖子数量。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BatchActionResult {
    private String action;
    private int affected;
}

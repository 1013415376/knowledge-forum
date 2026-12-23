package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 管理员修改单条帖子运营标记的请求。字段为包装类型以区分“未提交”和 false：
 * pinned=true 置顶，false 取消置顶；hidden=true 下架，false 重新上架。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PostFlagsRequest {
    private Boolean pinned;
    private Boolean hidden;
}

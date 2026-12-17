package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 点赞切换接口的返回结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LikeResult {

    /** 操作后当前用户是否处于已点赞状态 */
    private boolean liked;

    /** 操作后的帖子点赞总数 */
    private int likeCount;
}

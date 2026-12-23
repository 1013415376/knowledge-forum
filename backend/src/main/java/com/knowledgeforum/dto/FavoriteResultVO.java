package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 收藏切换接口的返回结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class FavoriteResultVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 操作后当前用户是否已收藏该帖子 */
    private boolean favorited;

    /** 操作后该帖子的收藏总数（实时 COUNT 查询所得） */
    private long favoriteCount;
}

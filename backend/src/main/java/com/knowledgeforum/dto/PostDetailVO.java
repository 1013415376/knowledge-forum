package com.knowledgeforum.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 帖子详情视图对象：在列表项字段基础上补充正文与当前用户是否已点赞。
 *
 * <p>注意：Redis 中缓存的是 {@code liked=false} 的基础详情，
 * {@code liked} 由接口外层根据当前登录用户实时覆盖，避免缓存被单个用户的状态污染。</p>
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class PostDetailVO extends PostListVO {

    private static final long serialVersionUID = 1L;

    /** 帖子正文，列表接口不返回 */
    private String content;

    /** 当前登录用户是否已点赞；未登录固定为 false */
    private Boolean liked = Boolean.FALSE;

    /** 当前登录用户是否已收藏；不会写入公共详情缓存 */
    private Boolean favorited = Boolean.FALSE;

    /** 帖子被收藏总数；与当前用户无关，但每次查询时实时补充以反映其他用户的收藏变化 */
    private Long favoriteCount = 0L;
}

package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * “阅读历史”列表项：帖子卡片数据 + 最近一次阅读时间。
 *
 * <p>帖子部分复用 {@link PostListVO}（由 PostCacheService 统一组装），前端可直接渲染卡片；
 * {@link #viewedAt} 用于展示“最近阅读于”并按此倒序。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReadingHistoryVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 历史记录对应的帖子（仅可见帖子会出现） */
    private PostListVO post;

    /** 最近一次打开帖子的时间 */
    private LocalDateTime viewedAt;
}

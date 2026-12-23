package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 草稿列表项视图对象，用于 {@code GET /api/drafts} 的 {@code data} 元素。
 *
 * <p>刻意不包含正文：列表通常一次展示几十条草稿，正文最长 50000 字符，全部加载既浪费带宽也拖慢
 * 自动保存后的列表刷新；点击某条草稿时再通过 {@code GET /api/drafts/{id}} 取完整 {@link DraftVO}。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DraftSummaryVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 草稿 ID */
    private Long id;

    /** 标题，空草稿为空串 */
    private String title;

    /** 摘要，空草稿为空串 */
    private String summary;

    /** 分类，可为空串；草稿阶段可能尚未选择或不是已存在的分类 */
    private String category;

    /** 正文格式：PLAIN 或 MARKDOWN */
    private String contentFormat;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 最近保存时间，列表按它倒序（相同则按 id 倒序） */
    private LocalDateTime updatedAt;
}

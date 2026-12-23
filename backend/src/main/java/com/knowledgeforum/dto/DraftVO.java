package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 草稿详情视图对象，用于创建、读取、保存草稿接口的 {@code data}。
 *
 * <p>包含完整正文，供编辑器恢复现场；文本字段在服务层已归一化（null 内容转为空串），
 * 前端可以直接绑定到输入框，无需再判空。{@code contentFormat} 始终为 PLAIN 或 MARKDOWN。
 * 不返回 {@code userId}：草稿接口只操作当前登录者自己的数据，前端无需也无法切换归属。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DraftVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 草稿 ID */
    private Long id;

    /** 标题，空草稿为空串 */
    private String title;

    /** 摘要，空草稿为空串 */
    private String summary;

    /** 正文，空草稿为空串（数据库 NULL 已归一化），保留原始换行与空白 */
    private String content;

    /** 分类，可为空串；草稿阶段可能尚未选择或不是已存在的分类 */
    private String category;

    /** 视频地址，可为空串 */
    private String videoUrl;

    /** 封面图片地址，可为空串 */
    private String coverUrl;

    /** 正文格式：PLAIN 或 MARKDOWN */
    private String contentFormat;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 最近保存时间（每次 PUT 都会刷新，即使本次没有字段值变化） */
    private LocalDateTime updatedAt;
}

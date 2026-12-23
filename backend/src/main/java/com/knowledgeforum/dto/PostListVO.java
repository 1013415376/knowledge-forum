package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 帖子列表项视图对象。
 *
 * <p>只包含卡片展示所需字段，不包含正文，避免列表接口返回大量数据；
 * 同时作为 {@link PostDetailVO} 的父类复用公共字段。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PostListVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 帖子 ID */
    private Long id;

    /** 帖子标题 */
    private String title;

    /** 摘要 */
    private String summary;

    /** 分类名称 */
    private String category;

    /** 封面图片地址，可为空 */
    private String coverUrl;

    /** 视频地址，可为空 */
    private String videoUrl;

    /** 作者公开信息 */
    private UserVO author;

    /** 浏览量 */
    private Integer viewCount;

    /** 点赞数 */
    private Integer likeCount;

    /** 评论数 */
    private Integer commentCount;

    /** 是否置顶；旧版详情缓存没有该字段时按未置顶处理 */
    private Boolean pinned;

    /** 正文格式：PLAIN 纯文本 / MARKDOWN。旧版缓存缺失时由转换层回退为 PLAIN */
    private String contentFormat;

    /** 发布时间 */
    private LocalDateTime createdAt;
}

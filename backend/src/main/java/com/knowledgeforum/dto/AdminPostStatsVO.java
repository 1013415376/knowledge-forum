package com.knowledgeforum.dto;

import lombok.Data;

/**
 * 管理后台顶部概览。total 为未删除帖子（已发布 + 已下架），deleted 单列为回收站数量；
 * 累计浏览/点赞/评论只统计未删除内容，避免已进回收站的帖子继续抬高社区概览。
 */
@Data
public class AdminPostStatsVO {
    private Long total;
    private Long published;
    private Long pinned;
    private Long hidden;
    private Long deleted;
    private Long totalViews;
    private Long totalLikes;
    private Long totalComments;
}

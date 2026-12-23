package com.knowledgeforum.dto;

import com.knowledgeforum.entity.Post;
import com.knowledgeforum.service.PostCacheService;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 管理后台的帖子行视图。与公开 VO 分开，携带下架/回收站等只应由管理员看到的状态，
 * 避免把治理字段混入游客接口；刻意不返回完整正文，搜索结果只展示摘要。
 */
@Data
@NoArgsConstructor
public class AdminPostVO {

    private Long id;
    private String title;
    private String summary;
    private String category;
    private String coverUrl;
    private UserVO author;
    private Integer viewCount;
    private Integer likeCount;
    private Integer commentCount;
    private Boolean pinned;
    private Boolean hidden;
    private Boolean deleted;
    /** 派生状态：published / hidden / deleted；置顶是 published 上的附加标记。 */
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static AdminPostVO from(Post post, UserVO author) {
        AdminPostVO vo = new AdminPostVO();
        vo.setId(post.getId());
        vo.setTitle(post.getTitle());
        vo.setSummary(PostCacheService.resolveSummary(post.getSummary(), post.getContent()));
        vo.setCategory(post.getCategory());
        vo.setCoverUrl(post.getCoverUrl() == null ? "" : post.getCoverUrl());
        vo.setAuthor(author == null ? PostCacheService.unknownAuthor() : author);
        vo.setViewCount(post.getViewCount() == null ? 0 : post.getViewCount());
        vo.setLikeCount(post.getLikeCount() == null ? 0 : post.getLikeCount());
        vo.setCommentCount(post.getCommentCount() == null ? 0 : post.getCommentCount());
        boolean pinned = Boolean.TRUE.equals(post.getPinned());
        boolean hidden = Boolean.TRUE.equals(post.getHidden());
        boolean deleted = Boolean.TRUE.equals(post.getDeleted()) || Integer.valueOf(1).equals(post.getDeleted());
        vo.setPinned(pinned);
        vo.setHidden(hidden);
        vo.setDeleted(deleted);
        vo.setStatus(deleted ? "deleted" : hidden ? "hidden" : "published");
        vo.setCreatedAt(post.getCreatedAt());
        vo.setUpdatedAt(post.getUpdatedAt());
        return vo;
    }
}

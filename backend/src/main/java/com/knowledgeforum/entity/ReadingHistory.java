package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户阅读历史，对应数据库表 {@code forum_post_history}。
 *
 * <p>同一用户对同一帖子只保留一行（唯一键 {@code uk_history_user_post(user_id, post_id)}），
 * 再次打开详情只刷新 {@link #viewedAt}，不追加重复记录。写入使用
 * {@code INSERT ... ON DUPLICATE KEY UPDATE} 单条 SQL 原子完成，详见 ReadingHistoryMapper。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_post_history")
public class ReadingHistory {

    /** 阅读历史记录 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 阅读用户 ID，关联 forum_user.id */
    private Long userId;

    /** 被阅读的帖子 ID，关联 forum_post.id */
    private Long postId;

    /** 最近一次打开帖子的时间 */
    private LocalDateTime viewedAt;
}

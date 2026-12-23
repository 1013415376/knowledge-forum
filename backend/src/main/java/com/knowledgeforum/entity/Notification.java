package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 站内通知实体，对应数据库表 {@code forum_notification}。
 *
 * <p>一条通知只属于一个接收者（{@code recipientId}），由某个用户动作或系统事件触发。
 * {@code actorId} 为 null 表示系统通知；{@code readFlag} 映射数据库列 {@code read_flag}
 * （0 未读、1 已读），没有逻辑删除列，删除通知是物理删除。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_notification")
public class Notification {

    /** 通知 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 接收者用户 ID：所有查询/已读/删除都必须以该字段限定归属 */
    private Long recipientId;

    /** 触发动作的用户 ID；系统通知为 null */
    private Long actorId;

    /** 通知类型：COMMENT / REPLY / LIKE / FOLLOW / SYSTEM */
    private String type;

    /** 关联帖子 ID，可为空（如关注、无帖子的系统通知） */
    private Long postId;

    /** 关联评论 ID，可为空 */
    private Long commentId;

    /** 通知文案，保证总长不超过 500 字符（数据库 VARCHAR(500)） */
    private String content;

    /** 是否已读：对应列 read_flag，0 未读，1 已读 */
    @TableField("read_flag")
    private Integer readFlag;

    /** 创建时间 */
    private LocalDateTime createdAt;
}

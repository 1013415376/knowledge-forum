package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 帖子实体，对应数据库表 {@code forum_post}。
 *
 * <p>一条帖子包含正文、分类、可选的视频/封面地址以及浏览、点赞、评论三个计数字段。
 * 删除采用 MyBatis-Plus 逻辑删除（{@code deleted=1}），查询会自动过滤已删除记录。
 * {@code pinned}/{@code hidden} 是管理员运营标记，普通查询不会自动按它们过滤，公开接口需显式处理。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_post")
public class Post {

    /** 帖子 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 作者用户 ID，关联 forum_user.id */
    private Long userId;

    /** 帖子标题 */
    private String title;

    /** 列表页展示的摘要 */
    private String summary;

    /** 帖子正文，最长 50000 字符 */
    private String content;

    /** 正文格式：PLAIN 纯文本（历史帖子默认）/ MARKDOWN；渲染器按此选择解析方式 */
    private String contentFormat;

    /** 分类名称，例如“后端开发”“前端开发” */
    private String category;

    /** 视频地址，可为空；支持上传后的 /uploads/... 或外部 URL */
    private String videoUrl;

    /** 封面图片地址，可为空 */
    private String coverUrl;

    /** 浏览量，读取详情时先在 Redis 累加，由定时任务回写数据库 */
    private Integer viewCount;

    /** 点赞数 */
    private Integer likeCount;

    /** 评论数（包含回复） */
    private Integer commentCount;

    /** 是否被管理员置顶：置顶帖在公开列表中优先展示，不影响是否可见 */
    private Boolean pinned;

    /** 是否被管理员下架：下架帖普通用户不可见、不可互动，但数据仍保留供恢复 */
    private Boolean hidden;

    /** 逻辑删除标记：0 正常，1 已删除；@TableLogic 让 MyBatis-Plus 自动拼接 deleted=0 */
    @TableLogic
    private Integer deleted;

    /** 发布时间 */
    private LocalDateTime createdAt;

    /** 最近修改时间，数据库 ON UPDATE CURRENT_TIMESTAMP 自动更新 */
    private LocalDateTime updatedAt;
}

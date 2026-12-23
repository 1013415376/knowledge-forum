package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 草稿实体，对应数据库表 {@code forum_post_draft}。
 *
 * <p>草稿是尚未发布、允许不完整的编辑快照：标题、正文、分类等都可以为空，不参与公开帖子列表、
 * 详情缓存或任何计数。每个用户最多保存固定数量的草稿，且只能由本人读写。</p>
 *
 * <p>与 {@link Post} 不同，草稿表没有 {@code deleted} 字段，也不加 {@code @TableLogic}：
 * 删除草稿是物理删除，不保留回收站记录。同一用户存在多条同标题草稿是允许的（没有唯一约束）。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_post_draft")
public class PostDraft {

    /** 草稿 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户 ID，只取自当前登录用户，绝不接受客户端传入 */
    private Long userId;

    /** 草稿标题，可为空串，最长 200 字符 */
    private String title;

    /** 草稿摘要，可为空串，最长 500 字符 */
    private String summary;

    /** 草稿正文，数据库列允许 NULL、最长 50000 字符；服务层统一把 null 归一为空串，并保留原始换行与空白 */
    private String content;

    /** 分类名称，草稿阶段允许为空或任意不超过 50 字符的值，不要求已存在于 forum_category */
    private String category;

    /** 视频地址，可为空串，最长 500 字符 */
    private String videoUrl;

    /** 封面图片地址，可为空串，最长 500 字符 */
    private String coverUrl;

    /** 正文格式：PLAIN 或 MARKDOWN，默认 MARKDOWN；草稿格式独立于发布接口的缺省处理 */
    private String contentFormat;

    /** 创建时间，由服务层显式写入 */
    private LocalDateTime createdAt;

    /**
     * 最近保存时间。每次保存由服务层显式写入（不要只依赖数据库 ON UPDATE）：
     * 内容未变化时数据库不会触发 ON UPDATE，而自动保存仍应让该草稿排到列表最前。
     */
    private LocalDateTime updatedAt;
}

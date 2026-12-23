package com.knowledgeforum.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 举报对外视图（我的举报列表、管理员举报列表与处理结果共用）。
 *
 * <p>{@code targetTitle}/{@code targetSnippet}/{@code targetAuthor}/{@code postId}
 * 是查询时按被举报对象实时拼装的展示信息：目标被逻辑删除或物理删除后仍能正常返回，
 * 此时标题/节选使用占位文案“内容已删除”，作者为 null，不会导致列表报错。</p>
 */
@Data
@NoArgsConstructor
public class ReportVO {

    /** 举报 ID */
    private Long id;

    /** 被举报对象类型：POST / COMMENT */
    private String targetType;

    /** 被举报对象 ID */
    private Long targetId;

    /** 举报原因 */
    private String reason;

    /** 补充说明，未填为空串 */
    private String detail;

    /** 处理状态：PENDING / RESOLVED / DISMISSED */
    private String status;

    /** 处理结论/备注，未处理为空串 */
    private String resolution;

    /** 举报人公开信息 */
    private UserVO reporter;

    /** 被举报内容作者；目标已不存在时为 null */
    private UserVO targetAuthor;

    /** 被举报内容所属帖子的标题；目标已不存在时为“内容已删除” */
    private String targetTitle;

    /** 被举报内容节选（帖子正文或评论正文），最长 160 字符；目标已不存在时为“内容已删除” */
    private String targetSnippet;

    /** 所属帖子 ID：举报帖子即 targetId；举报评论时为该评论所属帖子 ID（评论已不存在时为 null） */
    private Long postId;

    /** 处理管理员；未处理时为 null */
    private UserVO handledBy;

    /** 处理时间；未处理时为 null */
    private LocalDateTime handledAt;

    /** 举报提交时间 */
    private LocalDateTime createdAt;
}

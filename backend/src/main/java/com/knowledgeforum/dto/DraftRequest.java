package com.knowledgeforum.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 草稿创建/保存请求体（{@code POST /api/drafts}、{@code PUT /api/drafts/{id}}）。
 *
 * <p>为什么所有字段都允许为空：草稿保存的是“尚未完成的编辑状态”，用户可能只写了标题、只粘了一段正文，
 * 甚至只是新建一个空白草稿。因此这里不设 {@code @NotBlank}/{@code @NotNull}，也不校验分类是否存在；
 * 标题、正文、分类等必填规则以及分类合法性只在正式发布接口 {@link PostRequest} 中严格校验。</p>
 *
 * <p>为什么 {@code PUT} 是“仅更新非 null 字段”的部分更新语义：编辑器自动保存通常只提交发生变化的字段，
 * 如果把省略/null 当成清空，就会把用户刚写的其它内容误抹掉。因此省略或传 null 表示“本次不修改”，
 * 显式传空串才会清空该文本字段；{@code contentFormat} 传 null/省略表示保持原值（创建时用 MARKDOWN），
 * 但它不接受空串（由 {@code @Pattern} 拒绝）。需要真正清空 {@code contentFormat} 时没有业务含义，
 * 因为它是非空枚举。</p>
 *
 * <p>为什么这里没有 {@code userId}：草稿归属永远由服务端从当前登录态取得，请求体即使夹带 userId
 * 也不会被读取（项目 Jackson 默认忽略未知字段），不存在越权写入他人草稿的入口。</p>
 *
 * <p>字段长度校验发生在 trim 之前；标题/摘要/分类/URL 由服务层 trim 后保存，正文保留原样。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DraftRequest {

    /** 标题，可空，最多 200 字符；保存时去除首尾空白 */
    @Size(max = 200, message = "标题最多 200 个字符")
    private String title;

    /** 摘要，可空，最多 500 字符；保存时去除首尾空白 */
    @Size(max = 500, message = "摘要最多 500 个字符")
    private String summary;

    /** 正文，可空，最多 50000 字符；保存时原样保留（不 trim，避免破坏代码块和 Markdown 的换行） */
    @Size(max = 50000, message = "正文最多 50000 个字符")
    private String content;

    /** 分类，可空，最多 50 字符；草稿阶段允许任意值（不超过长度即可），不要求已存在于分类表 */
    @Size(max = 50, message = "分类最多 50 个字符")
    private String category;

    /** 视频地址，可空，最多 500 字符；保存时去除首尾空白 */
    @Size(max = 500, message = "视频地址最多 500 个字符")
    private String videoUrl;

    /** 封面图片地址，可空，最多 500 字符；保存时去除首尾空白 */
    @Size(max = 500, message = "封面地址最多 500 个字符")
    private String coverUrl;

    /**
     * 正文格式，可空：仅允许 {@code PLAIN} 或 {@code MARKDOWN}（区分大小写）。
     * 创建时缺省为 MARKDOWN；更新时缺省保留数据库原值；空串不是合法值，会被校验拒绝。
     */
    @Pattern(regexp = "PLAIN|MARKDOWN", message = "正文格式仅支持 PLAIN 或 MARKDOWN")
    private String contentFormat;
}

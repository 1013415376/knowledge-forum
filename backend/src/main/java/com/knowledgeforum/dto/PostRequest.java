package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 发布/编辑帖子请求体（{@code POST /api/posts}、{@code PUT /api/posts/{id}}）。
 *
 * <p>发布和编辑共用同一份校验规则；是否允许修改由 PostService 根据当前登录用户与帖子作者判断。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PostRequest {

    /** 标题，必填，最多 200 字符 */
    @NotBlank(message = "标题不能为空")
    @Size(max = 200, message = "标题最多 200 个字符")
    private String title;

    /** 摘要，可选，最多 500 字符 */
    @Size(max = 500, message = "摘要最多 500 个字符")
    private String summary;

    /** 正文，必填，最多 50000 字符 */
    @NotBlank(message = "正文不能为空")
    @Size(max = 50000, message = "正文最多 50000 个字符")
    private String content;

    /**
     * 正文格式：PLAIN 纯文本 / MARKDOWN。未传时由服务端处理：
     * 新帖默认 PLAIN（兼容旧客户端），编辑时保留数据库原格式。
     */
    @Pattern(regexp = "PLAIN|MARKDOWN", message = "正文格式仅支持 PLAIN 或 MARKDOWN")
    private String contentFormat;

    /** 分类，必填，最多 50 字符 */
    @NotBlank(message = "请选择分类")
    @Size(max = 50, message = "分类最多 50 个字符")
    private String category;

    /** 视频地址，可选，可为上传返回的 /uploads/... 或外部 URL */
    @Size(max = 500, message = "视频地址最多 500 个字符")
    private String videoUrl;

    /** 封面图片地址，可选 */
    @Size(max = 500, message = "封面地址最多 500 个字符")
    private String coverUrl;
}

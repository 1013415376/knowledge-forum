package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.UploadResult;
import com.knowledgeforum.service.UploadService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件上传接口：用于给帖子正文/封面/视频上传图片与视频，落盘到本地上传目录。
 *
 * <p>请求链路：本类位于 Controller 层（路由 {@code /api/upload}），接收 {@code multipart/form-data}；
 * 文件类型推断、大小校验、防路径穿越、按年月分目录存储都由 {@link UploadService} 处理。
 * 上传成功后返回以 {@code /uploads/...} 开头的相对 URL，该路径由
 * {@link com.knowledgeforum.config.WebConfig} 映射为静态资源，前端可直接用于 {@code <img>} / {@code <video>}。</p>
 *
 * <p>鉴权模型：/api/upload 不在 Spring Security 的公开白名单中，匿名或失效 token 由过滤器链返回 JSON 401；
 * 方法内的 {@link UserContext#requireUser()} 作为兜底，因此上传必须登录。</p>
 */
@RestController
@RequestMapping("/api")
public class UploadController {

    private final UploadService uploadService;

    public UploadController(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    /**
     * 上传单个文件。
     *
     * <p>请求：{@code POST /api/upload}，Content-Type 为 {@code multipart/form-data}。
     * 鉴权：必须登录，未登录返回 401。</p>
     *
     * <p>副作用：将文件写入配置项 {@code app.upload-dir}（默认 {@code ./uploads}）下的
     * {@code yyyy/MM/} 子目录，文件名使用随机 UUID 重命名；不覆盖原文件，也不修改数据库。</p>
     *
     * @param file 文件表单项，字段名必须为 {@code file}；必填，不能为空文件
     * @param type 可选的类型声明，仅接受 {@code image} 或 {@code video}；传入时会校验与文件实际类型一致，
     *             不传则由扩展名优先、Content-Type 兜底推断
     * @return 统一响应；{@code data} 为 {@link UploadResult}，包含可访问的 URL、推断出的类型、原始文件名与字节大小
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、文件为空/类型不支持/类型不匹配/非法路径 400、
     *         图片超过 5MB 或视频超过 200MB 返回 413、落盘 IO 失败返回 500；
     *         超过 Spring multipart 限制（单文件 200MB）时由全局异常处理器返回 413
     */
    @PostMapping("/upload")
    public Result<UploadResult> upload(@RequestParam("file") MultipartFile file,
                                       @RequestParam(value = "type", required = false) String type) {
        UserContext.requireUser();
        return Result.success(uploadService.upload(file, type));
    }
}

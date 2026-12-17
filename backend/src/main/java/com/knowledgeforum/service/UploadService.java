package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.UploadResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 文件上传服务：校验文件类型与大小后保存到本地磁盘，返回可访问的 URL。
 *
 * <p>核心流程：
 * <ul>
 *   <li>清洗原始文件名（去掉路径部分，避免使用客户端伪造的路径）并提取小写扩展名。</li>
 *   <li>类型判定：扩展名优先（图片 jpg/jpeg/png/gif/webp，视频 mp4/webm/ogg/mov）；
 *       扩展名缺失或不在白名单时再用 Content-Type 映射兜底；显式 type 参数必须与推断结果一致。</li>
 *   <li>大小限制：图片 ≤ 5MB，视频 ≤ 200MB，超限返回 413。</li>
 *   <li>落盘：保存到 {@code app.upload-dir}（默认 ./uploads）下的 {@code yyyy/MM/<uuid>.<ext>}，
 *       返回 URL {@code /uploads/yyyy/MM/<uuid>.<ext>}，由静态资源映射对外提供访问。</li>
 * </ul>
 *
 * <p>安全与运维注意点：
 * <ul>
 *   <li>存储文件名使用去掉连字符的 UUID + 校验后的扩展名，不使用用户原始文件名，规避重名覆盖与路径注入；
 *       落盘前还会校验目标路径位于上传根目录内。</li>
 *   <li>当前只按扩展名 / Content-Type 判断类型，不校验文件内容魔数；如需更强安全，应在网关或后续逻辑中补充。</li>
 *   <li>本类不处理登录态，上传接口的登录校验由 UploadController 调用 {@code UserContext.requireUser()} 完成。</li>
 *   <li>写盘是外部副作用：写盘成功后即使后续业务失败，文件也会残留，需要手工清理。</li>
 * </ul>
 */
@Service
public class UploadService {

    private static final Logger log = LoggerFactory.getLogger(UploadService.class);

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "webp");
    private static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "webm", "ogg", "mov");
    private static final long IMAGE_MAX_BYTES = 5L * 1024 * 1024;
    private static final long VIDEO_MAX_BYTES = 200L * 1024 * 1024;

    private static final String TYPE_IMAGE = "image";
    private static final String TYPE_VIDEO = "video";

    /** 常见 Content-Type 到扩展名的映射（扩展名缺失或非法时兜底） */
    private static final Map<String, String> CONTENT_TYPE_EXTENSIONS = Map.of(
            "image/jpeg", "jpg",
            "image/jpg", "jpg",
            "image/png", "png",
            "image/gif", "gif",
            "image/webp", "webp",
            "video/mp4", "mp4",
            "video/webm", "webm",
            "video/ogg", "ogg",
            "video/quicktime", "mov"
    );

    private final String uploadDir;

    public UploadService(@Value("${app.upload-dir:./uploads}") String uploadDir) {
        this.uploadDir = uploadDir;
    }

    /**
     * 上传文件并保存到本地磁盘。
     *
     * <p>校验顺序：文件非空 → 显式 type 合法 → 推断实际类型（扩展名优先、Content-Type 兜底）→
     * 显式 type 与推断类型一致 → 大小限制 → 校验目标路径在上传根目录内 → 创建目录并写盘。
     *
     * @param file 上传文件（必填，multipart 表单字段 file）
     * @param type 可选类型，仅支持 image 或 video；为空时按文件扩展名 / Content-Type 推断
     * @return 上传结果：访问 URL、实际类型（image/video）、原始文件名与字节大小
     * @throws BusinessException 400 文件为空/类型不支持/类型不匹配/非法路径；413 超出大小限制；
     *                           500 保存文件失败（IOException）
     */
    public UploadResult upload(MultipartFile file, String type) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "请选择要上传的文件");
        }
        // 只保留纯文件名再取扩展名，后续所有类型判断都基于清洗后的结果
        String originalName = sanitizeFilename(file.getOriginalFilename());
        String ext = extensionOf(originalName);

        // 校验显式 type 参数
        String expectedType = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        if (!expectedType.isEmpty() && !TYPE_IMAGE.equals(expectedType) && !TYPE_VIDEO.equals(expectedType)) {
            throw new BusinessException(400, "上传类型仅支持 image 或 video");
        }

        // 推断实际类型：扩展名优先，其次 content-type
        String actualType;
        if (IMAGE_EXTENSIONS.contains(ext)) {
            actualType = TYPE_IMAGE;
        } else if (VIDEO_EXTENSIONS.contains(ext)) {
            actualType = TYPE_VIDEO;
        } else {
            String contentType = file.getContentType() == null
                    ? "" : file.getContentType().trim().toLowerCase(Locale.ROOT);
            String mappedExt = CONTENT_TYPE_EXTENSIONS.get(contentType);
            if (mappedExt == null) {
                throw new BusinessException(400, "仅支持图片（jpg/jpeg/png/gif/webp）或视频（mp4/webm/ogg/mov）");
            }
            actualType = TYPE_IMAGE.equals(inferTypeFromContentType(contentType)) ? TYPE_IMAGE : TYPE_VIDEO;
            // 用 Content-Type 映射出的扩展名替换原始（缺失/非法的）扩展名，确保落盘扩展名在白名单内
            ext = mappedExt;
        }

        // 显式 type 与文件实际类型不一致时拒绝
        if (!expectedType.isEmpty() && !expectedType.equals(actualType)) {
            String label = TYPE_IMAGE.equals(expectedType) ? "图片" : "视频";
            throw new BusinessException(400, "文件类型与上传类型不匹配，请上传" + label + "文件");
        }

        // 大小校验
        long size = file.getSize();
        if (TYPE_IMAGE.equals(actualType) && size > IMAGE_MAX_BYTES) {
            throw new BusinessException(413, "图片大小不能超过 5MB");
        }
        if (TYPE_VIDEO.equals(actualType) && size > VIDEO_MAX_BYTES) {
            throw new BusinessException(413, "视频大小不能超过 200MB");
        }

        LocalDate today = LocalDate.now();
        String year = String.valueOf(today.getYear());
        String month = String.format("%02d", today.getMonthValue());
        // 存储名与原始文件名解耦：UUID 防重名、防猜测，扩展名取校验/映射后的白名单值
        String storedName = UUID.randomUUID().toString().replace("-", "") + "." + ext;

        Path baseDir = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path targetDir = baseDir.resolve(year).resolve(month);
        Path target = targetDir.resolve(storedName).normalize();
        if (!target.startsWith(baseDir)) {
            // 理论上不会发生，防御路径穿越
            throw new BusinessException(400, "非法的文件路径");
        }
        try {
            // 按年/月分目录存放，避免单目录文件过多
            Files.createDirectories(targetDir);
            file.transferTo(target.toFile());
        } catch (IOException e) {
            log.error("保存上传文件失败，目标路径：{}", target, e);
            throw new BusinessException(500, "文件保存失败，请稍后重试");
        }

        String url = "/uploads/" + year + "/" + month + "/" + storedName;
        return new UploadResult(url, actualType, originalName, size);
    }

    /** 根据 Content-Type 前缀粗略判断是图片还是视频（只在映射表已命中时调用）。 */
    private static String inferTypeFromContentType(String contentType) {
        return contentType.startsWith("image/") ? TYPE_IMAGE : TYPE_VIDEO;
    }

    /**
     * 去掉路径部分（兼容浏览器传入的 C:\fakepath\xxx.png 或 ../../xxx），返回纯文件名。
     * 处理反斜杠、空白、"."/".." 等异常值，并截断到最多 255 个字符。
     */
    private static String sanitizeFilename(String originalFilename) {
        if (originalFilename == null) {
            return "file";
        }
        String name = originalFilename.replace('\\', '/');
        int idx = name.lastIndexOf('/');
        if (idx >= 0) {
            name = name.substring(idx + 1);
        }
        name = name.trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return "file";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    /** 提取小写扩展名（不含点）；无扩展名或以点结尾时返回空字符串。 */
    private static String extensionOf(String filename) {
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "";
        }
        return filename.substring(idx + 1).toLowerCase(Locale.ROOT);
    }
}

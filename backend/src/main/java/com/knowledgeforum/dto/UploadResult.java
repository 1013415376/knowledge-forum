package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 文件上传成功后的返回结果（图片或视频）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UploadResult {

    /** 可直接供前端访问的相对地址，例如 /uploads/2026/12/xxx.mp4 */
    private String url;

    /** 上传类型：image 或 video */
    private String type;

    /** 原始文件名 */
    private String originalName;

    /** 文件大小（字节） */
    private long size;
}

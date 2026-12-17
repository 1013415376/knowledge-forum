package com.knowledgeforum.common;

import lombok.Getter;

/**
 * 业务异常，{@code code} 同时作为 HTTP 状态码与响应体 code。
 *
 * <p>Service 层遇到参数错误、未登录、无权限、资源不存在等情况时直接抛出，
 * 由 {@link GlobalExceptionHandler#handleBusinessException} 统一转换为响应。</p>
 */
@Getter
public class BusinessException extends RuntimeException {

    /** 错误码（HTTP 状态码语义，如 400/401/403/404/409） */
    private final int code;

    /**
     * 使用指定错误码抛出业务异常。
     *
     * @param code    错误码
     * @param message 给用户看的错误提示
     */
    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 默认使用 400（参数/业务校验失败）抛出异常。
     *
     * @param message 错误提示
     */
    public BusinessException(String message) {
        this(400, message);
    }
}

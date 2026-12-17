package com.knowledgeforum.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 统一响应体：{@code { "code": 0, "message": "success", "data": ... }}。
 *
 * <p>接口约定：HTTP 200 且 {@code code=0} 表示成功；业务失败时由
 * {@link GlobalExceptionHandler} 设置对应的 HTTP 状态码，并把错误码与提示写入
 * {@code code}/{@code message}。因此前端通常直接读取 {@code data}，异常分支由 axios 拦截器处理。</p>
 *
 * @param <T> data 的数据类型
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Result<T> {

    /** 业务状态码：0 表示成功，失败时与 HTTP 状态码保持一致 */
    private int code;

    /** 提示信息，成功时为 success，失败时为中文错误说明 */
    private String message;

    /** 业务数据，失败时为 null */
    private T data;

    /**
     * 构造成功响应并携带数据。
     *
     * @param data 返回给前端的数据
     * @return code=0、message=success 的响应
     */
    public static <T> Result<T> success(T data) {
        return new Result<>(0, "success", data);
    }

    /**
     * 构造不带数据的成功响应。
     *
     * @return data 为 null 的成功响应
     */
    public static <T> Result<T> success() {
        return new Result<>(0, "success", null);
    }

    /**
     * 构造失败响应，data 固定为 null。
     *
     * @param code    业务状态码 / HTTP 状态码
     * @param message 错误提示
     */
    public static <T> Result<T> error(int code, String message) {
        return new Result<>(code, message, null);
    }
}

package com.knowledgeforum.common;

import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理：统一转换为 {@code { code, message, data }} 响应。
 *
 * <p>这里把常见异常映射到明确的 HTTP 状态码与中文提示，避免异常堆栈直接暴露给前端；
 * 未知异常统一记录 error 日志并返回 500，方便排查。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 构造带 HTTP 状态码的统一错误响应。
     *
     * @param status  响应的 HTTP 状态
     * @param message 错误提示
     */
    private ResponseEntity<Result<Void>> respond(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Result.error(status.value(), message));
    }

    /**
     * 处理业务异常：取异常里的 code 作为 HTTP 状态码，非法码统一降级为 400。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BusinessException e) {
        int code = e.getCode();
        HttpStatus status = (code >= 400 && code <= 599) ? HttpStatus.resolve(code) : HttpStatus.BAD_REQUEST;
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        return ResponseEntity.status(status).body(Result.error(status.value(), e.getMessage()));
    }

    /**
     * 处理 @Valid @RequestBody 的字段校验失败，取第一个字段错误作为提示。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleMethodArgumentNotValid(MethodArgumentNotValidException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = (fieldError != null && fieldError.getDefaultMessage() != null)
                ? fieldError.getDefaultMessage() : "参数校验失败";
        return respond(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * 处理表单/参数绑定（非 JSON 请求体）时的校验失败。
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<Void>> handleBindException(BindException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = (fieldError != null && fieldError.getDefaultMessage() != null)
                ? fieldError.getDefaultMessage() : "参数校验失败";
        return respond(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * 处理 @Validated 方法参数（如 @RequestParam）上的约束校验失败。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Void>> handleConstraintViolation(ConstraintViolationException e) {
        String message = e.getConstraintViolations().stream()
                .findFirst().map(v -> v.getMessage()).orElse("参数校验失败");
        return respond(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * 处理 JSON 解析失败（格式错误、缺少必填字段等）。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleNotReadable(HttpMessageNotReadableException e) {
        return respond(HttpStatus.BAD_REQUEST, "请求体格式错误，请检查提交的数据");
    }

    /**
     * 处理缺失查询参数/路径参数。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Result<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        return respond(HttpStatus.BAD_REQUEST, "缺少必要参数：" + e.getParameterName());
    }

    /**
     * 处理 multipart 请求缺少指定 part（如上传字段 file 未提交）。
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Result<Void>> handleMissingPart(MissingServletRequestPartException e) {
        return respond(HttpStatus.BAD_REQUEST, "缺少上传文件字段：" + e.getRequestPartName());
    }

    /**
     * 处理路径/查询参数类型转换失败（如 id 传入非数字）。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Result<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return respond(HttpStatus.BAD_REQUEST, "参数格式错误：" + e.getName());
    }

    /**
     * 处理超过 multipart 配置上限的上传请求。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Result<Void>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        return respond(HttpStatus.PAYLOAD_TOO_LARGE, "上传文件过大，图片最大 5MB，视频最大 200MB");
    }

    /**
     * 处理 multipart 请求解析失败（表单损坏、边界异常等）。
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Result<Void>> handleMultipart(MultipartException e) {
        return respond(HttpStatus.BAD_REQUEST, "文件上传请求解析失败，请重新选择文件上传");
    }

    /**
     * 处理不支持的 HTTP 方法（例如对只支持 GET 的接口发 POST）。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return respond(HttpStatus.METHOD_NOT_ALLOWED, "不支持的请求方法：" + e.getMethod());
    }

    /**
     * 处理不支持的 Content-Type。
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e) {
        return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "不支持的 Content-Type");
    }

    /**
     * 处理静态资源或接口路径不存在的情况。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Result<Void>> handleNoResource(NoResourceFoundException e) {
        return respond(HttpStatus.NOT_FOUND, "接口或资源不存在");
    }

    /**
     * 兜底处理未预期异常：记录完整堆栈，但只向前端返回通用错误信息。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleException(Exception e) {
        log.error("服务器内部错误", e);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误，请稍后重试");
    }
}

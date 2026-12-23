package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录/注册成功响应。
 *
 * <p>{@code token} 是后续请求放在 Authorization: Bearer 后的 HMAC-SHA256 JWT，服务端正常登录不保存会话副本；
 * {@code user} 是脱敏后的用户信息，其中 roles 仅用于本次响应展示。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {

    /** 签名 JWT：包含 sub、jti、iat、exp 等声明，默认 7 天有效 */
    private String token;

    /** 当前登录用户公开信息（不含密码） */
    private UserVO user;
}

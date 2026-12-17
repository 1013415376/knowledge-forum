package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录/注册成功响应。
 *
 * <p>{@code token} 是后续请求放在 Authorization: Bearer 后的会话令牌，
 * 对应 Redis 中的 {@code forum:token:<token>} 键；{@code user} 是脱敏后的用户信息。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AuthResponse {

    /** Redis 会话令牌，默认 7 天有效 */
    private String token;

    /** 当前登录用户公开信息（不含密码） */
    private UserVO user;
}

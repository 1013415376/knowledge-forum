package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录请求体（{@code POST /api/auth/login}）。
 *
 * <p>只校验非空；用户名不存在或密码不匹配由 {@code AuthService} 统一返回 401。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LoginRequest {

    /** 用户名 */
    @NotBlank(message = "请输入用户名")
    private String username;

    /** 明文密码，服务端使用 BCrypt 校验 */
    @NotBlank(message = "请输入密码")
    private String password;
}

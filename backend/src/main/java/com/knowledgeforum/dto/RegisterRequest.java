package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 注册请求体（{@code POST /api/auth/register}）。
 *
 * <p>用户名校验为 3-20 位字母、数字或下划线；密码长度 6-32 位；
 * 昵称长度 1-20 个字符。用户名唯一性由数据库唯一索引和 AuthService 共同保证。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegisterRequest {

    /** 登录用户名，3-20 位字母、数字或下划线 */
    @NotBlank(message = "请输入用户名")
    @Pattern(regexp = "^[A-Za-z0-9_]{3,20}$", message = "用户名须为 3-20 位字母、数字或下划线")
    private String username;

    /** 明文密码，服务端接收后会 BCrypt 加密再入库 */
    @NotBlank(message = "请输入密码")
    @Size(min = 6, max = 32, message = "密码长度须为 6-32 位")
    private String password;

    /** 展示昵称 */
    @NotBlank(message = "请输入昵称")
    @Size(min = 1, max = 20, message = "昵称长度须为 1-20 个字符")
    private String nickname;
}

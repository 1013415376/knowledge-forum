package com.knowledgeforum.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改“我的资料”请求体。只允许修改昵称、简介、头像三个公开字段；
 * 用户名、角色、状态等字段不在本 DTO 中，避免被批量赋值。
 *
 * <p>校验分两层：Bean Validation 保证必填与最大长度；服务层再做 trim 后的非空/长度校验
 * （避免纯空白昵称绕过 {@code @NotBlank}，以及“首尾空格导致 trim 后长度变化”），
 * 并校验头像地址只允许 http(s) 或站内 /uploads/ 路径，拒绝 javascript: 等危险协议。</p>
 */
@Data
public class ProfileUpdateRequest {

    /** 昵称：必填，trim 后 1..50 个字符 */
    @NotBlank(message = "昵称不能为空")
    @Size(max = 50, message = "昵称不能超过 50 个字符")
    private String nickname;

    /** 个人简介：可选，trim 后可为空，最长 255 个字符 */
    @Size(max = 255, message = "简介不能超过 255 个字符")
    private String bio;

    /** 头像地址：可选；空字符串表示不设置，否则必须是 http(s):// 或站内 /uploads/ 路径 */
    @Size(max = 255, message = "头像地址不能超过 255 个字符")
    private String avatar;
}

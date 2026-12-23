package com.knowledgeforum.security;

/**
 * 论坛角色码。存储值与 Spring Security 的 authority 使用同一种格式，便于直接授予权限。
 */
public final class RoleCodes {

    /** 基础成员角色：新注册用户自动获得，管理员也保留它才能通过普通 /api/** 授权。 */
    public static final String ROLE_USER = "ROLE_USER";
    /** 管理员角色：额外开放帖子、评论删除权限，不扩大为编辑他人内容或读取他人隐私。 */
    public static final String ROLE_ADMIN = "ROLE_ADMIN";

    private RoleCodes() {
        // 仅作为常量命名空间使用，禁止创建实例。
    }
}

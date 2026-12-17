package com.knowledgeforum.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户实体，对应数据库表 {@code forum_user}。
 *
 * <p>由 MyBatis-Plus 映射，保存平台注册用户的基础信息与 BCrypt 密码哈希。
 * 返回给前端时会转换为 {@link com.knowledgeforum.dto.UserVO}，不会携带 {@code password} 字段。</p>
 */
@Data
@NoArgsConstructor
@TableName("forum_user")
public class User {

    /** 用户 ID，数据库自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录用户名，全局唯一（uk_user_username），注册后不可修改 */
    private String username;

    /** 密码哈希（BCrypt），只用于登录校验，禁止明文存储或返回给前端 */
    private String password;

    /** 页面展示的昵称 */
    private String nickname;

    /** 头像地址，空字符串表示使用前端默认占位头像 */
    private String avatar;

    /** 个人简介 */
    private String bio;

    /** 注册时间 */
    private LocalDateTime createdAt;
}

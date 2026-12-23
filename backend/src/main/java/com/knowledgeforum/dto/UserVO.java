package com.knowledgeforum.dto;

import com.knowledgeforum.entity.User;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 用户公开信息（不含密码）。
 *
 * <p>用于登录响应、认证过滤器取得的当前用户、帖子/评论作者信息。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 用户 ID */
    private Long id;

    /** 登录用户名 */
    private String username;

    /** 展示昵称 */
    private String nickname;

    /** 头像地址 */
    private String avatar;

    /** 个人简介 */
    private String bio;

    /**
     * 当前用户拥有的角色码，仅用于认证响应和页面能力提示（如管理员删除入口）。
     * JWT 和 Redis 拒绝名单都不保存角色；JwtAuthenticationFilter 每次请求都从数据库重新读取并覆盖本字段，
     * 后端鉴权始终以当次读取的角色为准，不信任客户端或旧令牌中的角色列表。
     */
    private List<String> roles;

    /**
     * 将实体转换为对外暴露的 VO，刻意不复制 password 字段。
     *
     * @param user 用户实体，可为 null
     * @return 脱敏后的 VO（入参为 null 时返回空 VO，而不是 null）
     */
    public static UserVO from(User user) {
        UserVO vo = new UserVO();
        if (user != null) {
            vo.setId(user.getId());
            vo.setUsername(user.getUsername());
            vo.setNickname(user.getNickname());
            vo.setAvatar(user.getAvatar());
            vo.setBio(user.getBio());
        }
        return vo;
    }
}

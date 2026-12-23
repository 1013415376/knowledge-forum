package com.knowledgeforum.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 关注切换接口的返回结果。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class FollowResultVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 操作后当前用户是否关注了目标用户（true=已关注，false=已取消关注） */
    private boolean following;

    /** 操作后被关注者的粉丝总数（实时 COUNT 查询所得） */
    private long followerCount;
}

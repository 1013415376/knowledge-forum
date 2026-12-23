package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.FollowResultVO;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.FavoriteMapper;
import com.knowledgeforum.mapper.PostLikeMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.ReadingHistoryMapper;
import com.knowledgeforum.mapper.UserFollowMapper;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.mapper.UserRoleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 关注切换与 FOLLOW 通知联动规则（L2 回归）：
 * 取消关注必须撤回通知；新增关注才通知；INSERT IGNORE 吸收重复时不重复通知。
 * 用 Mockito 隔离数据库，不依赖运行中的 MySQL/Redis。
 */
class UserSocialServiceFollowNotificationTest {

    private static final Long FOLLOWER_ID = 10L;
    private static final Long TARGET_ID = 20L;

    private UserMapper userMapper;
    private UserRoleMapper userRoleMapper;
    private PostMapper postMapper;
    private PostLikeMapper postLikeMapper;
    private CommentMapper commentMapper;
    private FavoriteMapper favoriteMapper;
    private UserFollowMapper userFollowMapper;
    private ReadingHistoryMapper readingHistoryMapper;
    private NotificationService notificationService;
    private UserSocialService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        userRoleMapper = mock(UserRoleMapper.class);
        postMapper = mock(PostMapper.class);
        postLikeMapper = mock(PostLikeMapper.class);
        commentMapper = mock(CommentMapper.class);
        favoriteMapper = mock(FavoriteMapper.class);
        userFollowMapper = mock(UserFollowMapper.class);
        readingHistoryMapper = mock(ReadingHistoryMapper.class);
        notificationService = mock(NotificationService.class);
        service = new UserSocialService(userMapper, userRoleMapper, postMapper, postLikeMapper, commentMapper,
                favoriteMapper, userFollowMapper, readingHistoryMapper, notificationService);

        User target = new User();
        target.setId(TARGET_ID);
        target.setNickname("被关注者");
        when(userMapper.selectById(TARGET_ID)).thenReturn(target);
        when(userFollowMapper.lockUserRow(FOLLOWER_ID)).thenReturn(FOLLOWER_ID);
        // 粉丝数实时 COUNT 的返回值（只用于断言结果透传，不是本测试重点）
        when(userFollowMapper.selectCount(any())).thenReturn(1L);
    }

    @Test
    void unfollowRevokesFollowNotificationAndNeverNotifies() {
        when(userFollowMapper.delete(any())).thenReturn(1);

        FollowResultVO result = service.toggleFollow(TARGET_ID, FOLLOWER_ID);

        assertFalse(result.isFollowing());
        assertEquals(1L, result.getFollowerCount());
        verify(notificationService).removeFollowNotification(TARGET_ID, FOLLOWER_ID);
        verify(notificationService, never()).notifyFollow(anyLong(), anyLong());
        verify(userFollowMapper, never()).insertIgnore(anyLong(), anyLong(), any(LocalDateTime.class));
    }

    @Test
    void newFollowNotifiesExactlyOnceAndNeverRemoves() {
        when(userFollowMapper.delete(any())).thenReturn(0);
        when(userFollowMapper.insertIgnore(eq(FOLLOWER_ID), eq(TARGET_ID), any(LocalDateTime.class))).thenReturn(1);

        FollowResultVO result = service.toggleFollow(TARGET_ID, FOLLOWER_ID);

        assertTrue(result.isFollowing());
        assertEquals(1L, result.getFollowerCount());
        verify(notificationService).notifyFollow(TARGET_ID, FOLLOWER_ID);
        verify(notificationService, never()).removeFollowNotification(anyLong(), anyLong());
    }

    @Test
    void concurrentDuplicateInsertAbsorbedByUniqueKeyDoesNotNotifyAgain() {
        when(userFollowMapper.delete(any())).thenReturn(0);
        // 唯一键兜底：INSERT IGNORE 被吸收（影响行数 0），说明关系已由并发请求建立，本次不能再发通知。
        when(userFollowMapper.insertIgnore(eq(FOLLOWER_ID), eq(TARGET_ID), any(LocalDateTime.class))).thenReturn(0);

        FollowResultVO result = service.toggleFollow(TARGET_ID, FOLLOWER_ID);

        assertTrue(result.isFollowing());
        verifyNoInteractions(notificationService);
    }

    @Test
    void selfFollowIsRejectedWithoutTouchingRelationOrNotification() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.toggleFollow(FOLLOWER_ID, FOLLOWER_ID));

        assertEquals(400, error.getCode());
        verifyNoInteractions(userFollowMapper, notificationService);
    }
}

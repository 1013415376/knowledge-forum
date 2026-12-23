package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.knowledgeforum.entity.Notification;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.NotificationMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * FOLLOW 通知写入/撤回规则（L2 回归）：未读去重、取消关注撤回对应通知、异常不外泄。
 * 用 Mockito 隔离数据库；构造的 QueryWrapper 的列名/参数断言依赖 MyBatis-Plus 的实体元数据缓存。
 */
class NotificationServiceFollowNotificationTest {

    private static final Long RECIPIENT_ID = 2L;
    private static final Long ACTOR_ID = 1L;

    private NotificationMapper notificationMapper;
    private UserMapper userMapper;
    private PostMapper postMapper;
    private CommentMapper commentMapper;
    private NotificationService service;

    @BeforeAll
    static void initEntityMetadata() {
        // LambdaQueryWrapper.getSqlSegment() 需要实体列缓存，纯单元测试没有 MyBatis 启动过程，这里手动初始化。
        if (TableInfoHelper.getTableInfo(Notification.class) == null) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Notification.class);
        }
    }

    @BeforeEach
    void setUp() {
        notificationMapper = mock(NotificationMapper.class);
        userMapper = mock(UserMapper.class);
        postMapper = mock(PostMapper.class);
        commentMapper = mock(CommentMapper.class);
        service = new NotificationService(notificationMapper, userMapper, postMapper, commentMapper);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<LambdaQueryWrapper<Notification>> wrapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(LambdaQueryWrapper.class);
    }

    @Test
    void existingUnreadFollowNotificationSuppressesDuplicateInsert() {
        when(notificationMapper.selectCount(any())).thenReturn(1L);

        service.notifyFollow(RECIPIENT_ID, ACTOR_ID);

        verify(notificationMapper, never()).insert(any(Notification.class));
        // 发现已有未读就不再查昵称/拼文案，避免无谓查询。
        verify(userMapper, never()).selectById(any());

        ArgumentCaptor<LambdaQueryWrapper<Notification>> captor = wrapperCaptor();
        verify(notificationMapper).selectCount(captor.capture());
        LambdaQueryWrapper<Notification> wrapper = captor.getValue();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("recipient_id"), sql);
        assertTrue(sql.contains("actor_id"), sql);
        assertTrue(sql.contains("type"), sql);
        // 只按“未读”去重：已读的旧通知不阻止新的关注提醒。
        assertTrue(sql.contains("read_flag"), sql);
        assertFalse(sql.contains("post_id"), sql);
        assertFalse(sql.contains("created_at"), sql);
        Map<String, Object> params = wrapper.getParamNameValuePairs();
        assertTrue(params.containsValue(RECIPIENT_ID), String.valueOf(params));
        assertTrue(params.containsValue(ACTOR_ID), String.valueOf(params));
        assertTrue(params.containsValue(NotificationService.TYPE_FOLLOW), String.valueOf(params));
        assertTrue(params.containsValue(0), String.valueOf(params));
    }

    @Test
    void noExistingUnreadInsertsExactlyOneFollowNotification() {
        when(notificationMapper.selectCount(any())).thenReturn(0L);
        User actor = new User();
        actor.setId(ACTOR_ID);
        actor.setUsername("alice");
        actor.setNickname(" 爱丽丝 ");
        when(userMapper.selectById(ACTOR_ID)).thenReturn(actor);
        when(notificationMapper.insert(any(Notification.class))).thenReturn(1);

        service.notifyFollow(RECIPIENT_ID, ACTOR_ID);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insert(captor.capture());
        Notification saved = captor.getValue();
        assertEquals(RECIPIENT_ID, saved.getRecipientId());
        assertEquals(ACTOR_ID, saved.getActorId());
        assertEquals(NotificationService.TYPE_FOLLOW, saved.getType());
        assertNull(saved.getPostId());
        assertNull(saved.getCommentId());
        assertEquals(0, saved.getReadFlag());
        assertEquals("爱丽丝 关注了你", saved.getContent());
        assertNotNull(saved.getCreatedAt());
    }

    @Test
    void selfAndNullFollowSkipsWithoutTouchingMapper() {
        service.notifyFollow(ACTOR_ID, ACTOR_ID);
        service.notifyFollow(null, ACTOR_ID);
        service.notifyFollow(RECIPIENT_ID, null);
        service.notifyFollow(null, null);

        verifyNoInteractions(notificationMapper, userMapper);
    }

    @Test
    void removeFollowNotificationDeletesOnlyThatActorAndRecipientPair() {
        service.removeFollowNotification(RECIPIENT_ID, ACTOR_ID);

        ArgumentCaptor<LambdaQueryWrapper<Notification>> captor = wrapperCaptor();
        verify(notificationMapper).delete(captor.capture());
        LambdaQueryWrapper<Notification> wrapper = captor.getValue();
        String sql = wrapper.getSqlSegment();
        assertTrue(sql.contains("recipient_id"), sql);
        assertTrue(sql.contains("actor_id"), sql);
        assertTrue(sql.contains("type"), sql);
        // 撤回该关注者触发的全部 FOLLOW 通知（未读与已读都失效），因此不应带 read_flag 条件。
        assertFalse(sql.contains("read_flag"), sql);
        assertFalse(sql.contains("post_id"), sql);
        Map<String, Object> params = wrapper.getParamNameValuePairs();
        assertTrue(params.containsValue(RECIPIENT_ID), String.valueOf(params));
        assertTrue(params.containsValue(ACTOR_ID), String.valueOf(params));
        assertTrue(params.containsValue(NotificationService.TYPE_FOLLOW), String.valueOf(params));
        assertEquals(3, params.size(), String.valueOf(params));
    }

    @Test
    void removeFollowNotificationIgnoresNullOrEmptyArguments() {
        service.removeFollowNotification(null, ACTOR_ID);
        service.removeFollowNotification(RECIPIENT_ID, null);
        service.removeFollowNotification(null, null);

        verifyNoInteractions(notificationMapper);
    }

    @Test
    void failuresInFollowNotificationAreSwallowedAndNeverBlockMainFlow() {
        when(notificationMapper.selectCount(any())).thenThrow(new RuntimeException("db down"));
        when(notificationMapper.delete(any())).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> service.notifyFollow(RECIPIENT_ID, ACTOR_ID));
        assertDoesNotThrow(() -> service.removeFollowNotification(RECIPIENT_ID, ACTOR_ID));

        verify(notificationMapper, never()).insert(any(Notification.class));
    }

    @Test
    void followUnfollowFollowLeavesOnlyOneUnreadNotification() {
        // 用内存列表模拟 forum_notification 中 (recipient, actor, FOLLOW) 的记录，验证完整往返语义。
        List<Notification> store = new ArrayList<>();
        when(notificationMapper.selectCount(any())).thenAnswer(invocation -> store.stream()
                .filter(n -> RECIPIENT_ID.equals(n.getRecipientId())
                        && ACTOR_ID.equals(n.getActorId())
                        && NotificationService.TYPE_FOLLOW.equals(n.getType())
                        && Integer.valueOf(0).equals(n.getReadFlag()))
                .count());
        when(notificationMapper.insert(any(Notification.class))).thenAnswer(invocation -> {
            Notification n = invocation.getArgument(0);
            n.setId((long) store.size() + 1);
            store.add(n);
            return 1;
        });
        when(notificationMapper.delete(any())).thenAnswer(invocation -> {
            int before = store.size();
            store.clear();
            return before;
        });
        User actor = new User();
        actor.setId(ACTOR_ID);
        actor.setNickname("爱丽丝");
        when(userMapper.selectById(ACTOR_ID)).thenReturn(actor);

        // 重复触发（并发/重试/快速再次关注）不累计未读。
        service.notifyFollow(RECIPIENT_ID, ACTOR_ID);
        service.notifyFollow(RECIPIENT_ID, ACTOR_ID);
        assertEquals(1, store.size());

        // 取消关注：通知被撤回。
        service.removeFollowNotification(RECIPIENT_ID, ACTOR_ID);
        assertTrue(store.isEmpty());

        // 重新关注：重新产生一条跟进提醒。
        service.notifyFollow(RECIPIENT_ID, ACTOR_ID);
        assertEquals(1, store.size());
        assertEquals(NotificationService.TYPE_FOLLOW, store.get(0).getType());
    }
}

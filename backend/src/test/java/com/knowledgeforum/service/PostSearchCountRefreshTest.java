package com.knowledgeforum.service;

import com.knowledgeforum.dto.CommentRequest;
import com.knowledgeforum.dto.CommentVO;
import com.knowledgeforum.entity.Comment;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 评论数、浏览数落库链路必须通知搜索索引刷新，否则带关键词的 hot/views 排序会长期落后于数据库。
 * 全部使用 Mockito，不发真实 SQL/Redis/ES 请求。
 */
class PostSearchCountRefreshTest {

    @Test
    void creatingCommentRefreshesCommentCountInSearchIndexForThatPost() {
        CommentMapper commentMapper = mock(CommentMapper.class);
        PostMapper postMapper = mock(PostMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        PostCacheService cache = mock(PostCacheService.class);
        NotificationService notifications = mock(NotificationService.class);
        PostSearchService search = mock(PostSearchService.class);
        CommentService service = new CommentService(commentMapper, postMapper, userMapper, cache, notifications, search);

        Post post = new Post();
        post.setId(10L);
        post.setUserId(7L);
        post.setHidden(false);
        when(postMapper.selectById(10L)).thenReturn(post);
        User author = new User();
        author.setId(5L);
        author.setUsername("alice");
        author.setNickname("爱丽丝");
        author.setAvatar("");
        author.setBio("");
        when(userMapper.selectById(5L)).thenReturn(author);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);

        CommentRequest request = new CommentRequest();
        request.setContent("新评论");
        CommentVO created = service.create(10L, request, 5L);

        assertNotNull(created);
        verify(search).indexPost(10L);
        verify(cache).evict(10L);
    }

    @Test
    void deletingCommentRefreshesCommentCountInSearchIndexForThatPost() {
        CommentMapper commentMapper = mock(CommentMapper.class);
        PostMapper postMapper = mock(PostMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        PostCacheService cache = mock(PostCacheService.class);
        NotificationService notifications = mock(NotificationService.class);
        PostSearchService search = mock(PostSearchService.class);
        CommentService service = new CommentService(commentMapper, postMapper, userMapper, cache, notifications, search);

        Comment comment = new Comment();
        comment.setId(3L);
        comment.setPostId(10L);
        comment.setUserId(5L);
        when(commentMapper.selectById(3L)).thenReturn(comment);

        // 作者本人删除：不依赖管理员上下文，避免读取全局 SecurityContext。
        service.delete(3L, 5L);

        verify(search).indexPost(10L);
        verify(cache).evict(10L);
    }

    @Test
    void viewCountSyncRefreshesSearchDocumentAfterDatabaseUpdate() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        @SuppressWarnings("unchecked")
        SetOperations<String, String> setOps = mock(SetOperations.class);
        PostMapper postMapper = mock(PostMapper.class);
        PostCacheService cache = mock(PostCacheService.class);
        PostSearchService search = mock(PostSearchService.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.opsForSet()).thenReturn(setOps);

        Set<String> dirty = new LinkedHashSet<>();
        dirty.add("10");
        when(setOps.members(ViewCountService.DIRTY_KEY)).thenReturn(dirty);
        when(valueOps.get(ViewCountService.VIEW_KEY_PREFIX + 10)).thenReturn("7");
        when(postMapper.update(any(), any())).thenReturn(1);
        ViewCountService service = new ViewCountService(redis, postMapper, cache, search);

        service.syncViews();

        // 先清掉已落库的 Redis 增量，再刷新 ES，避免 ES 网络耗时扩大重复累加的窗口。
        var order = inOrder(postMapper, cache, redis, setOps, search);
        order.verify(postMapper).update(any(), any());
        order.verify(cache).evict(10L);
        order.verify(redis).delete(ViewCountService.VIEW_KEY_PREFIX + 10);
        order.verify(setOps).remove(ViewCountService.DIRTY_KEY, "10");
        order.verify(search).indexPost(10L);
        assertEquals(new LinkedHashSet<>(Set.of("10")), dirty, "服务不应修改 Redis 返回的集合本身");
    }
}

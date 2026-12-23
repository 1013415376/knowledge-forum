package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.dto.AdminPostStatsVO;
import com.knowledgeforum.dto.AdminPostVO;
import com.knowledgeforum.dto.BatchPostActionRequest;
import com.knowledgeforum.dto.BatchActionResult;
import com.knowledgeforum.dto.PostFlagsRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.AdminPostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 管理工作台的核心规则测试：管理员兜底、分页边界、跨状态读取、标记独立修改、回收站保护和批量状态校验。
 * 用 Mockito 隔离数据库/缓存，不依赖运行中的 MySQL、Redis；真实 SQL 与迁移在联调阶段另行验证。
 */
class AdminPostServiceTest {

    private AdminPostMapper adminPostMapper;
    private UserMapper userMapper;
    private PostCacheService postCacheService;
    private PostSearchService postSearchService;
    private AdminPostService service;

    @BeforeEach
    void setUp() {
        adminPostMapper = mock(AdminPostMapper.class);
        userMapper = mock(UserMapper.class);
        postCacheService = mock(PostCacheService.class);
        postSearchService = mock(PostSearchService.class);
        service = new AdminPostService(adminPostMapper, userMapper, postCacheService, postSearchService);
        authenticateWith("ROLE_ADMIN");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateWith(String... roles) {
        UserVO principal = new UserVO(9L, "tester", "测试用户", "", "", Arrays.asList(roles));
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, authorities));
    }

    private Post post(long id, long userId, boolean pinned, boolean hidden, int deleted) {
        Post post = new Post();
        post.setId(id);
        post.setUserId(userId);
        post.setTitle("JVM 面试题");
        post.setSummary("");
        post.setContent("  方法区与直接内存的区别，这是一段足够长的正文摘要。 ");
        post.setCategory("java基础");
        post.setCoverUrl(null);
        post.setViewCount(12);
        post.setLikeCount(3);
        post.setCommentCount(2);
        post.setPinned(pinned);
        post.setHidden(hidden);
        post.setDeleted(deleted);
        post.setCreatedAt(LocalDateTime.of(2026, 12, 1, 9, 0));
        post.setUpdatedAt(LocalDateTime.of(2026, 12, 2, 10, 0));
        return post;
    }

    private User author(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("alice");
        user.setNickname("爱丽丝");
        user.setAvatar("");
        user.setBio("");
        return user;
    }

    private BusinessException expectBusinessError(int code, org.junit.jupiter.api.function.Executable executable) {
        BusinessException error = assertThrows(BusinessException.class, executable);
        assertEquals(code, error.getCode());
        return error;
    }

    @Test
    void ordinaryUserCannotReadAdminData() {
        authenticateWith("ROLE_USER");

        BusinessException error = expectBusinessError(403, () -> service.stats());

        assertEquals("需要管理员权限", error.getMessage());
        verifyNoInteractions(adminPostMapper, userMapper, postCacheService);
    }

    @Test
    void anonymousUserGets401() {
        SecurityContextHolder.clearContext();
        expectBusinessError(401, () -> service.list(1, 10, null, null, "all", "latest"));
        verifyNoInteractions(adminPostMapper);
    }

    @Test
    void listClampsPagingNormalizesFiltersAndKeepsCrossStatusData() {
        Post pinned = post(11L, 5L, true, false, 0);
        when(adminPostMapper.countAdminPosts("pinned", "java基础", "JVM")).thenReturn(1L);
        when(adminPostMapper.selectAdminPosts("pinned", "java基础", "JVM", "hot", 0L, 50))
                .thenReturn(List.of(pinned));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(author(5L)));

        PageResult<AdminPostVO> page = service.list(0, 999, "  JVM  ", " java基础 ", " PINNED ", " HOT ");

        assertEquals(1, page.getPage());
        assertEquals(50, page.getSize());
        assertEquals(1L, page.getTotal());
        AdminPostVO vo = page.getRecords().get(0);
        assertEquals(11L, vo.getId());
        assertTrue(vo.getPinned());
        assertFalse(vo.getHidden());
        assertFalse(vo.getDeleted());
        assertEquals("published", vo.getStatus());
        assertEquals("alice", vo.getAuthor().getUsername());
        assertEquals(12, vo.getViewCount());
        assertTrue(vo.getSummary().startsWith("方法区与直接内存"));
    }

    @Test
    void unknownStatusAndSortFallBackAndAllCategoryIsTreatedAsNoCategory() {
        when(adminPostMapper.countAdminPosts("all", "", "")).thenReturn(0L);

        PageResult<AdminPostVO> page = service.list(2, 10, null, "全部", "not-a-status", "unknown");

        assertTrue(page.getRecords().isEmpty());
        assertEquals(2, page.getPage());
        verify(adminPostMapper).countAdminPosts("all", "", "");
        verify(adminPostMapper, never()).selectAdminPosts(anyString(), anyString(), anyString(),
                anyString(), anyLong(), anyInt());
        verifyNoInteractions(userMapper, postCacheService);
    }

    @Test
    void deletingIsLogicalEvictsDetailAndIsOnlyAllowedOnce() {
        when(adminPostMapper.selectAnyById(7L)).thenReturn(post(7L, 5L, false, false, 0));

        service.deletePost(7L);

        verify(adminPostMapper).softDelete(7L);
        verify(postCacheService).evict(7L);

        when(adminPostMapper.selectAnyById(7L)).thenReturn(post(7L, 5L, true, false, 1));
        expectBusinessError(400, () -> service.deletePost(7L));
    }

    @Test
    void restoreKeepsOriginalHiddenFlagAndEvictsStalePublicDetail() {
        Post before = post(8L, 5L, true, true, 1);
        Post after = post(8L, 5L, true, true, 0);
        when(adminPostMapper.selectAnyById(8L)).thenReturn(before, after);
        when(userMapper.selectById(5L)).thenReturn(author(5L));

        AdminPostVO vo = service.restore(8L);

        verify(adminPostMapper).restore(8L);
        verify(postCacheService).evict(8L);
        assertEquals("hidden", vo.getStatus());
        assertTrue(vo.getPinned());
        assertTrue(vo.getHidden());
        assertFalse(vo.getDeleted());
    }

    @Test
    void restoreRejectsPostThatIsNotInTrash() {
        when(adminPostMapper.selectAnyById(7L)).thenReturn(post(7L, 5L, false, false, 0));

        expectBusinessError(400, () -> service.restore(7L));

        verify(adminPostMapper, never()).restore(anyLong());
        verifyNoInteractions(postCacheService);
    }

    @Test
    void updateFlagsWritesOnlyProvidedFieldsAndReturnsFreshAdminView() {
        Post before = post(7L, 5L, false, false, 0);
        Post after = post(7L, 5L, true, true, 0);
        when(adminPostMapper.selectAnyById(7L)).thenReturn(before, after);
        when(userMapper.selectById(5L)).thenReturn(author(5L));

        AdminPostVO vo = service.updateFlags(7L, new PostFlagsRequest(true, true));

        verify(adminPostMapper).updatePinned(7L, true);
        verify(adminPostMapper).updateHidden(7L, true);
        verify(postCacheService).evict(7L);
        assertEquals("hidden", vo.getStatus());
        assertTrue(vo.getPinned());
    }

    @Test
    void updateFlagsWithoutAnyValueAndOnDeletedPostAreRejectedBeforeWrites() {
        expectBusinessError(400, () -> service.updateFlags(7L, new PostFlagsRequest()));
        verifyNoInteractions(adminPostMapper, postCacheService);

        when(adminPostMapper.selectAnyById(8L)).thenReturn(post(8L, 5L, false, false, 1));
        expectBusinessError(400, () -> service.updateFlags(8L, new PostFlagsRequest(false, null)));

        verify(adminPostMapper, never()).updatePinned(anyLong(), anyBoolean());
        verify(adminPostMapper, never()).updateHidden(anyLong(), anyBoolean());
        verifyNoInteractions(postCacheService);
    }

    @Test
    void missingPostReturns404InsteadOfSilentSuccess() {
        when(adminPostMapper.selectAnyById(404L)).thenReturn(null);

        expectBusinessError(404, () -> service.updateFlags(404L, new PostFlagsRequest(true, null)));

        verify(postCacheService, never()).evict(anyLong());
    }

    @Test
    void batchNormalizesActionDeduplicatesIdsAndEvictsEachChangedPost() {
        when(adminPostMapper.selectAnyById(1L)).thenReturn(post(1L, 5L, false, false, 0), post(1L, 5L, false, true, 0));
        when(adminPostMapper.selectAnyById(2L)).thenReturn(post(2L, 6L, false, false, 0), post(2L, 6L, false, true, 0));

        BatchActionResult result = service.batch(new BatchPostActionRequest(List.of(2L, 1L, 2L), " hide "));

        assertEquals("HIDE", result.getAction());
        assertEquals(2, result.getAffected());
        verify(adminPostMapper).updateHidden(1L, true);
        verify(adminPostMapper).updateHidden(2L, true);
        verify(postCacheService).evict(1L);
        verify(postCacheService).evict(2L);
        verify(postCacheService, never()).evict(3L);
    }

    @Test
    void batchRejectsUnsupportedActionAndOversizedSelectionBeforeAnyLookup() {
        expectBusinessError(400, () -> service.batch(new BatchPostActionRequest(List.of(1L), "DROP")));
        verifyNoInteractions(adminPostMapper, postCacheService);

        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, 101).boxed().toList();
        expectBusinessError(400, () -> service.batch(new BatchPostActionRequest(tooMany, "PIN")));
        verifyNoInteractions(adminPostMapper, postCacheService);
    }

    @Test
    void batchWithMissingIdStopsAndDoesNotContinueLaterItems() {
        when(adminPostMapper.selectAnyById(1L)).thenReturn(post(1L, 5L, false, false, 0), post(1L, 5L, false, true, 0));
        when(adminPostMapper.selectAnyById(2L)).thenReturn(null);

        expectBusinessError(404, () -> service.batch(new BatchPostActionRequest(List.of(1L, 2L, 3L), "HIDE")));

        verify(adminPostMapper).updateHidden(1L, true);
        verify(adminPostMapper, never()).selectAnyById(3L);
        // 运行时 @Transactional 会回滚第一条数据库更新；单元测试只确认在缺失项处立即失败、没有继续处理后续项。
    }

    @Test
    void statsAreReturnedForAdmin() {
        AdminPostStatsVO stats = new AdminPostStatsVO();
        stats.setTotal(3L);
        stats.setHidden(1L);
        when(adminPostMapper.selectStats()).thenReturn(stats);

        assertEquals(3L, service.stats().getTotal());
        assertEquals(1L, service.stats().getHidden());
        verify(postCacheService, never()).evict(anyLong());
    }
}

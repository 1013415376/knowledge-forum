package com.knowledgeforum.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.AdminCategoryVO;
import com.knowledgeforum.dto.CategoryRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Category;
import com.knowledgeforum.mapper.CategoryMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.search.PostSearchRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 动态分类的核心约束：名称可读且稳定、配色只能是有界 hex、重命名要清缓存、被引用或最后一个分类不能删。
 * 数据库外键/级联由真实 MySQL 联调验证；这里以 Mockito 验证 Service 在任何 SQL 前作出的业务判断。
 */
class CategoryServiceTest {

    private CategoryMapper categoryMapper;
    private PostCacheService postCacheService;
    private PostSearchService postSearchService;
    private CategoryService service;

    @BeforeEach
    void setUp() {
        categoryMapper = mock(CategoryMapper.class);
        postCacheService = mock(PostCacheService.class);
        postSearchService = mock(PostSearchService.class);
        service = new CategoryService(categoryMapper, postCacheService, postSearchService);
        authenticateWith("ROLE_ADMIN");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateWith(String... roles) {
        UserVO principal = new UserVO(9L, "tester", "测试用户", "", "", List.of(roles));
        List<SimpleGrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, authorities));
    }

    private Category category(long id, String name) {
        Category category = new Category();
        category.setId(id);
        category.setName(name);
        category.setEmoji("⚙️");
        category.setColorStart("#0F766E");
        category.setColorEnd("#14B8A6");
        category.setSortOrder(1);
        return category;
    }

    private CategoryRequest request(String name, String emoji, String start, String end, Integer sort) {
        CategoryRequest request = new CategoryRequest();
        request.setName(name);
        request.setEmoji(emoji);
        request.setColorStart(start);
        request.setColorEnd(end);
        request.setSortOrder(sort);
        return request;
    }

    private AdminCategoryVO view(long id, String name) {
        AdminCategoryVO view = new AdminCategoryVO();
        view.setId(id);
        view.setName(name);
        view.setPostCount(0L);
        return view;
    }

    private BusinessException expectBusinessError(int status, org.junit.jupiter.api.function.Executable executable) {
        BusinessException error = assertThrows(BusinessException.class, executable);
        assertEquals(status, error.getCode());
        return error;
    }

    @Test
    void ordinaryUserCannotManageCategories() {
        authenticateWith("ROLE_USER");

        expectBusinessError(403, () -> service.listAdmin());
        expectBusinessError(403, () -> service.create(request("测试", "🧪", "#123456", "#ABCDEF", 8)));
        verifyNoInteractions(categoryMapper, postCacheService, postSearchService);
    }

    @Test
    void assignableNameMustExistAndReservedAllIsNeverAcceptedAsData() {
        when(categoryMapper.selectCount(any())).thenReturn(1L);

        assertEquals("后端开发", service.requireAssignable("  后端开发  "));
        expectBusinessError(400, () -> service.requireAssignable("  "));
        expectBusinessError(400, () -> service.requireAssignable("全部"));

        when(categoryMapper.selectCount(any())).thenReturn(0L);
        BusinessException missing = expectBusinessError(400, () -> service.requireAssignable("前端"));
        assertEquals("所选分类不存在，请刷新后重新选择", missing.getMessage());
    }

    @Test
    void createNormalizesValuesAppendsSortAndPersistsAllMetadata() {
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(categoryMapper.selectMaxSortOrder()).thenReturn(7);
        doAnswer(invocation -> {
            Category inserted = invocation.getArgument(0);
            inserted.setId(8L);
            return 1;
        }).when(categoryMapper).insert(any(Category.class));
        when(categoryMapper.selectAdminById(8L)).thenReturn(view(8L, "移动开发"));

        AdminCategoryVO created = service.create(request("  移动开发  ", " 📱 ", "#123456", "#abcdef", null));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper).insert(captor.capture());
        Category persisted = captor.getValue();
        assertEquals("移动开发", persisted.getName());
        assertEquals("📱", persisted.getEmoji());
        assertEquals("#123456", persisted.getColorStart());
        assertEquals("#ABCDEF", persisted.getColorEnd());
        assertEquals(8, persisted.getSortOrder());
        assertNotNull(persisted.getCreatedAt());
        assertNotNull(persisted.getUpdatedAt());
        assertEquals(8L, created.getId());
        verifyNoInteractions(postCacheService, postSearchService);
    }

    @Test
    void createRejectsUnsafeOrReservedMetadataBeforeInsert() {
        expectBusinessError(400, () -> service.create(request(" 全部 ", "🧪", "#123456", "#ABCDEF", 8)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "red; background:url(x)", "#ABCDEF", 8)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "#123456", "#ABCDEF", 10000)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "#123456", "#ABCDEF", -1)));
        expectBusinessError(400, () -> service.create(request("正常名称", "12345678901234567", "#123456", "#ABCDEF", 8)));
        verify(categoryMapper, never()).insert(any(Category.class));
        verifyNoInteractions(postCacheService, postSearchService);
    }

    @Test
    void duplicateNameIsRejectedEvenWhenSubmittedWithDifferentSpacing() {
        when(categoryMapper.selectCount(any())).thenReturn(1L);

        BusinessException error = expectBusinessError(409,
                () -> service.create(request(" 后端开发 ", "🧪", "#123456", "#ABCDEF", 8)));

        assertEquals("分类名称已存在，请换一个名称", error.getMessage());
        verify(categoryMapper, never()).insert(any(Category.class));
    }

    @Test
    void updateRenamesExistingPostsThroughEntityAndEvictsEveryAffectedDetailCache() {
        when(categoryMapper.selectById(2L)).thenReturn(category(2L, "前端开发"));
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(categoryMapper.selectPostIdsByCategory("前端开发")).thenReturn(List.of(2L, 6L));
        when(categoryMapper.selectAdminById(2L)).thenReturn(view(2L, "客户端开发"));

        AdminCategoryVO updated = service.update(2L,
                request(" 客户端开发 ", "📱", "#2563eb", "#38bdf8", 20));

        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper).updateById(captor.capture());
        assertEquals(2L, captor.getValue().getId());
        assertEquals("客户端开发", captor.getValue().getName());
        assertEquals("📱", captor.getValue().getEmoji());
        assertEquals("#2563EB", captor.getValue().getColorStart());
        assertEquals(20, captor.getValue().getSortOrder());
        verify(postCacheService).evict(2L);
        verify(postCacheService).evict(6L);
        var order = inOrder(postCacheService, postSearchService);
        order.verify(postCacheService).evict(2L);
        order.verify(postCacheService).evict(6L);
        order.verify(postSearchService).indexPost(2L);
        order.verify(postSearchService).indexPost(6L);
        assertEquals("客户端开发", updated.getName());
    }

    @Test
    void updateRenameRefreshesAffectedPostsAfterCommitAndSearchFailureDoesNotBlockCommit() {
        when(categoryMapper.selectById(2L)).thenReturn(category(2L, "前端开发"));
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(categoryMapper.selectPostIdsByCategory("前端开发")).thenReturn(List.of(2L, 6L));
        when(categoryMapper.selectAdminById(2L)).thenReturn(view(2L, "客户端开发"));

        // 用真实的 PostSearchService 验证事务边界；搜索客户端 mock 在取索引时抛错，模拟提交后 ES 不可用。
        // 它读取 Mapper 即说明 afterCommit 已逐篇触发；异常必须被搜索旁路吞掉，不能把分类改名回滚。
        PostMapper postMapper = mock(PostMapper.class);
        ElasticsearchOperations searchOperations = mock(ElasticsearchOperations.class);
        when(searchOperations.indexOps(com.knowledgeforum.search.PostSearchDocument.class))
                .thenThrow(new IllegalStateException("Elasticsearch unavailable"));
        PostSearchService realSearch = new PostSearchService(postMapper, mock(UserMapper.class),
                new ObjectMapper(), mock(PostSearchRepository.class), searchOperations,
                mock(ElasticsearchClient.class));
        CategoryService transactionalService = new CategoryService(categoryMapper, postCacheService, realSearch);
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {
            AdminCategoryVO updated = transactionalService.update(2L,
                    request("客户端开发", "📱", "#2563eb", "#38bdf8", 20));

            assertEquals("客户端开发", updated.getName());
            assertFalse(status.isRollbackOnly());
            verify(postMapper, never()).selectById(any());
            verify(postCacheService).evict(2L);
            verify(postCacheService).evict(6L);
        });

        // 事务确实提交，且提交后才对两个受影响帖子分别回表刷新（不是只刷新第一篇或同步在事务里执行）。
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
        verify(postMapper).selectById(2L);
        verify(postMapper).selectById(6L);
        verify(categoryMapper).updateById(any(Category.class));
    }

    @Test
    void updateRenameDoesNotRefreshAffectedPostsWhenTransactionRollsBack() {
        when(categoryMapper.selectById(2L)).thenReturn(category(2L, "前端开发"));
        when(categoryMapper.selectCount(any())).thenReturn(0L);
        when(categoryMapper.selectPostIdsByCategory("前端开发")).thenReturn(List.of(2L, 6L));
        when(categoryMapper.selectAdminById(2L)).thenReturn(view(2L, "客户端开发"));

        PostMapper postMapper = mock(PostMapper.class);
        ElasticsearchOperations searchOperations = mock(ElasticsearchOperations.class);
        PostSearchService realSearch = new PostSearchService(postMapper, mock(UserMapper.class),
                new ObjectMapper(), mock(PostSearchRepository.class), searchOperations,
                mock(ElasticsearchClient.class));
        CategoryService transactionalService = new CategoryService(categoryMapper, postCacheService, realSearch);
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {
            transactionalService.update(2L, request("客户端开发", "📱", "#2563eb", "#38bdf8", 20));

            // 事务尚未提交，数据库级联改名还不能被 afterCommit 回表读取。
            verify(postMapper, never()).selectById(any());
            status.setRollbackOnly();
        });

        assertEquals(0, transactionManager.commits);
        assertEquals(1, transactionManager.rollbacks);
        verify(postMapper, never()).selectById(any());
        verify(categoryMapper).updateById(any(Category.class));
        verify(postCacheService).evict(2L);
        verify(postCacheService).evict(6L);
    }

    @Test
    void updateRejectsAnotherCategorysNameWithoutWritingOrEvicting() {
        when(categoryMapper.selectById(2L)).thenReturn(category(2L, "前端开发"));
        when(categoryMapper.selectCount(any())).thenReturn(1L);

        expectBusinessError(409, () -> service.update(2L,
                request("后端开发", "🎨", "#2563eb", "#38bdf8", 2)));

        verify(categoryMapper, never()).updateById(any(Category.class));
        verifyNoInteractions(postCacheService, postSearchService);
    }

    @Test
    void updateMissingCategoryReturns404() {
        when(categoryMapper.selectById(404L)).thenReturn(null);

        expectBusinessError(404, () -> service.update(404L,
                request("测试", "🧪", "#123456", "#ABCDEF", 8)));

        verify(categoryMapper, never()).updateById(any(Category.class));
        verifyNoInteractions(postCacheService, postSearchService);
    }

    @Test
    void referencedCategoryCannotBeDeletedEvenWhenOnlyAdminCanSeeThosePosts() {
        when(categoryMapper.selectById(1L)).thenReturn(category(1L, "后端开发"));
        when(categoryMapper.countPostsByCategory("后端开发")).thenReturn(3L);

        BusinessException error = expectBusinessError(409, () -> service.delete(1L));

        assertEquals("该分类下还有 3 篇帖子，请先调整或删除这些帖子", error.getMessage());
        verify(categoryMapper, never()).deleteById(anyLong());
    }

    @Test
    void lastCategoryCannotBeDeletedAndUnusedNonLastCategoryCanBeDeleted() {
        when(categoryMapper.selectById(7L)).thenReturn(category(7L, "其他"));
        when(categoryMapper.countPostsByCategory("其他")).thenReturn(0L);
        when(categoryMapper.selectCount(null)).thenReturn(1L);

        expectBusinessError(400, () -> service.delete(7L));
        verify(categoryMapper, never()).deleteById(anyLong());

        when(categoryMapper.selectCount(null)).thenReturn(2L);
        service.delete(7L);
        verify(categoryMapper).deleteById(7L);
    }

    /** 仅实现空事务的 PlatformTransactionManager，用于触发 Spring 真实 afterCommit / rollback 生命周期。 */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private static final long serialVersionUID = 1L;
        private int commits;
        private int rollbacks;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            // 测试不访问真实数据库。
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
        }
    }
}

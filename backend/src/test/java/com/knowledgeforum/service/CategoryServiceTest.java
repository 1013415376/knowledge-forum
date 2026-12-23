package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.AdminCategoryVO;
import com.knowledgeforum.dto.CategoryRequest;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Category;
import com.knowledgeforum.mapper.CategoryMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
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
    private CategoryService service;

    @BeforeEach
    void setUp() {
        categoryMapper = mock(CategoryMapper.class);
        postCacheService = mock(PostCacheService.class);
        service = new CategoryService(categoryMapper, postCacheService);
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
        verifyNoInteractions(categoryMapper, postCacheService);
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
        verifyNoInteractions(postCacheService);
    }

    @Test
    void createRejectsUnsafeOrReservedMetadataBeforeInsert() {
        expectBusinessError(400, () -> service.create(request(" 全部 ", "🧪", "#123456", "#ABCDEF", 8)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "red; background:url(x)", "#ABCDEF", 8)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "#123456", "#ABCDEF", 10000)));
        expectBusinessError(400, () -> service.create(request("正常名称", "🧪", "#123456", "#ABCDEF", -1)));
        expectBusinessError(400, () -> service.create(request("正常名称", "12345678901234567", "#123456", "#ABCDEF", 8)));
        verify(categoryMapper, never()).insert(any(Category.class));
        verifyNoInteractions(postCacheService);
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
        assertEquals("客户端开发", updated.getName());
    }

    @Test
    void updateRejectsAnotherCategorysNameWithoutWritingOrEvicting() {
        when(categoryMapper.selectById(2L)).thenReturn(category(2L, "前端开发"));
        when(categoryMapper.selectCount(any())).thenReturn(1L);

        expectBusinessError(409, () -> service.update(2L,
                request("后端开发", "🎨", "#2563eb", "#38bdf8", 2)));

        verify(categoryMapper, never()).updateById(any(Category.class));
        verifyNoInteractions(postCacheService);
    }

    @Test
    void updateMissingCategoryReturns404() {
        when(categoryMapper.selectById(404L)).thenReturn(null);

        expectBusinessError(404, () -> service.update(404L,
                request("测试", "🧪", "#123456", "#ABCDEF", 8)));

        verify(categoryMapper, never()).updateById(any(Category.class));
        verifyNoInteractions(postCacheService);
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
}

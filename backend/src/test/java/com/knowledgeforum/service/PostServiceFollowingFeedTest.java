package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.PostLikeMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * “关注流”服务规则（纯 Mockito，不依赖运行中的 MySQL/Redis）：
 * <ul>
 *   <li>未登录直接 401，不触碰任何 Mapper；</li>
 *   <li>查询范围是“我关注的人发布的、未下架未删除的帖子”，并显式排除自己的帖子；</li>
 *   <li>category 去除首尾空白、空串/“全部”不过滤；sort 与公开列表同口径且置顶永远优先；</li>
 *   <li>分页参数纠正与 LIMIT 偏移用 long 计算；无关注（total=0）时直接返回规范空页，不再查列表与作者；</li>
 *   <li>作者只做一次 selectBatchIds 批量查询，缺失作者由 PostCacheService 的“未知用户”兜底。</li>
 * </ul>
 */
class PostServiceFollowingFeedTest {

    private static final Long VIEWER_ID = 7L;

    private PostMapper postMapper;
    private UserMapper userMapper;
    private PostService service;

    @BeforeAll
    static void initEntityMetadata() {
        // LambdaQueryWrapper 的列名解析依赖 MyBatis-Plus 实体元数据缓存；纯单元测试没有 MyBatis 启动过程，这里手动初始化。
        if (TableInfoHelper.getTableInfo(Post.class) == null) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Post.class);
        }
    }

    @BeforeEach
    void setUp() {
        postMapper = mock(PostMapper.class);
        userMapper = mock(UserMapper.class);
        // 关注流只用到 postMapper/userMapper 与静态的 PostCacheService.toListVO；其余协作者与新的公开列表逻辑无关。
        service = new PostService(postMapper, userMapper, mock(PostLikeMapper.class), mock(PostCacheService.class),
                mock(ViewCountService.class), mock(CategoryService.class), mock(UserSocialService.class),
                mock(NotificationService.class), mock(PostSearchService.class));
    }

    @Test
    void anonymousCannotReadFollowingFeed() {
        BusinessException error = assertThrows(BusinessException.class,
                () -> service.listFollowing(1, 10, null, "latest", null));

        assertEquals(401, error.getCode());
        verifyNoInteractions(postMapper, userMapper);
    }

    @Test
    void emptyFollowGraphReturnsCanonicalEmptyPageWithoutListOrAuthorQueries() {
        when(postMapper.selectCount(any())).thenReturn(0L);

        // page=0 应纠正为 1，size=999 应收敛为 50；空关注时不再多查一次列表和作者。
        PageResult<PostListVO> result = service.listFollowing(0, 999, null, "latest", VIEWER_ID);

        assertNotNull(result.getRecords());
        assertTrue(result.getRecords().isEmpty());
        assertEquals(0L, result.getTotal());
        assertEquals(1, result.getPage());
        assertEquals(50, result.getSize());
        assertEquals(0L, result.getPages());
        assertFalse(result.getRecords() == null);

        ArgumentCaptor<LambdaQueryWrapper<Post>> captor = wrapperCaptor();
        verify(postMapper).selectCount(captor.capture());
        LambdaQueryWrapper<Post> wrapper = captor.getValue();
        String sql = normalizedSql(wrapper);
        assertTrue(sql.contains("hidden"), "必须过滤下架帖子: " + sql);
        assertTrue(sql.contains("user_id <>"), "必须排除自己的帖子: " + sql);
        assertTrue(sql.contains("user_id in (select followee_id from forum_user_follow where follower_id ="),
                "必须限定在我关注的作者范围内: " + sql);
        assertFalse(sql.contains("category"), "category 为 null 时不应有分类条件: " + sql);
        assertFalse(sql.contains("limit"), "count 查询不能带 LIMIT: " + sql);
        Collection<Object> params = wrapper.getParamNameValuePairs().values();
        assertTrue(params.contains(Boolean.FALSE), "hidden 必须以 false 参数绑定: " + params);
        assertTrue(params.contains(VIEWER_ID), "follower_id 必须以当前用户参数绑定: " + params);

        verify(postMapper, never()).selectList(any());
        verifyNoInteractions(userMapper);
    }

    @Test
    void followedAuthorsFeedUsesPublicOrderPagingAndOneBatchAuthorQuery() {
        Post pinned = post(101L, 21L, "置顶关注帖", true);
        Post normal = post(102L, 22L, "普通关注帖", false);
        when(postMapper.selectCount(any())).thenReturn(2L);
        when(postMapper.selectList(any())).thenReturn(Arrays.asList(pinned, normal));
        User author = new User();
        author.setId(21L);
        author.setNickname("关注作者");
        author.setAvatar("/uploads/a.png");
        when(userMapper.selectBatchIds(any())).thenReturn(Collections.singletonList(author));

        // page=2&size=10：偏移 10；作者 22 已不存在，仍要产出该帖并由未知用户兜底，不能丢掉帖子或抛空指针。
        PageResult<PostListVO> result = service.listFollowing(2, 10, null, null, VIEWER_ID);

        assertEquals(2L, result.getTotal());
        assertEquals(2, result.getPage());
        assertEquals(10, result.getSize());
        assertEquals(1L, result.getPages());
        assertEquals(2, result.getRecords().size());
        PostListVO first = result.getRecords().get(0);
        assertEquals(101L, first.getId());
        assertEquals("置顶关注帖", first.getTitle());
        assertNotNull(first.getAuthor());
        assertEquals(21L, first.getAuthor().getId());
        assertEquals("关注作者", first.getAuthor().getNickname());
        PostListVO second = result.getRecords().get(1);
        assertEquals(102L, second.getId());
        assertNotNull(second.getAuthor(), "缺失作者必须由未知用户兜底");

        ArgumentCaptor<Collection<Long>> idsCaptor = collectionCaptor();
        verify(userMapper, times(1)).selectBatchIds(idsCaptor.capture());
        assertEquals(new HashSet<>(Arrays.asList(21L, 22L)), new HashSet<>(idsCaptor.getValue()),
                "两位不同作者应在一次批量查询中取回");

        ArgumentCaptor<LambdaQueryWrapper<Post>> captor = wrapperCaptor();
        verify(postMapper).selectCount(captor.capture());
        verify(postMapper).selectList(captor.capture());
        List<LambdaQueryWrapper<Post>> wrappers = captor.getAllValues();
        assertEquals(2, wrappers.size());
        for (LambdaQueryWrapper<Post> wrapper : wrappers) {
            String sql = normalizedSql(wrapper);
            assertTrue(sql.contains("hidden"), sql);
            assertTrue(sql.contains("user_id <>"), sql);
            assertTrue(sql.contains("user_id in (select followee_id from forum_user_follow where follower_id ="), sql);
            assertFalse(sql.contains("category"), sql);
            Collection<Object> params = wrapper.getParamNameValuePairs().values();
            assertTrue(params.contains(Boolean.FALSE), "hidden 必须以 false 参数绑定: " + params);
            assertTrue(params.contains(VIEWER_ID), "只应绑定当前登录用户作为 follower_id: " + params);
        }

        String listSql = normalizedSql(wrappers.get(1));
        assertTrue(Pattern.compile("order by pinned desc, ?created_at desc, ?id desc").matcher(listSql).find(),
                "默认排序必须是置顶优先、再无筛选的最新优先: " + listSql);
        assertTrue(Pattern.compile("limit 10, ?10$").matcher(listSql).find(),
                "page=2&size=10 应生成 LIMIT 10, 10: " + listSql);
    }

    @Test
    void veryLargePageNumberUsesLongOffsetInsteadOfOverflowingInt() {
        when(postMapper.selectCount(any())).thenReturn(1L);
        when(postMapper.selectList(any())).thenReturn(Collections.singletonList(post(103L, 21L, "末尾帖子", false)));
        when(userMapper.selectBatchIds(any())).thenReturn(Collections.emptyList());

        PageResult<PostListVO> result = service.listFollowing(Integer.MAX_VALUE, 10, null, "latest", VIEWER_ID);

        assertEquals(Integer.MAX_VALUE, result.getPage());
        assertEquals(Collections.singletonList(103L),
                result.getRecords().stream().map(PostListVO::getId).collect(Collectors.toList()));
        ArgumentCaptor<LambdaQueryWrapper<Post>> captor = wrapperCaptor();
        verify(postMapper).selectList(captor.capture());
        String sql = normalizedSql(captor.getValue());
        // (2147483647 - 1) * 10 = 21474836460；若用 int 计算会溢出为负数并导致 SQL 报错。
        assertTrue(Pattern.compile("limit 21474836460, ?10$").matcher(sql).find(),
                "超大页码的 OFFSET 必须用 long 计算: " + sql);
    }

    @Test
    void sortModesAndCategoryFilterMatchPublicListConventions() {
        // 让 count 返回非 0，服务才会继续构造排序列；排序只加在列表查询的 wrapper 上，count wrapper 不应带 ORDER BY。
        when(postMapper.selectCount(any())).thenReturn(1L);
        when(postMapper.selectList(any())).thenReturn(Collections.emptyList());

        service.listFollowing(1, 10, "  后端  ", "hot", VIEWER_ID);
        service.listFollowing(1, 10, "全部", "views", VIEWER_ID);
        service.listFollowing(1, 10, "   ", "unknown", VIEWER_ID);
        service.listFollowing(1, 10, null, " HOT ", VIEWER_ID);

        ArgumentCaptor<LambdaQueryWrapper<Post>> countCaptor = wrapperCaptor();
        verify(postMapper, times(4)).selectCount(countCaptor.capture());
        ArgumentCaptor<LambdaQueryWrapper<Post>> listCaptor = wrapperCaptor();
        verify(postMapper, times(4)).selectList(listCaptor.capture());
        List<LambdaQueryWrapper<Post>> countWrappers = countCaptor.getAllValues();
        List<LambdaQueryWrapper<Post>> listWrappers = listCaptor.getAllValues();
        assertEquals(4, countWrappers.size());
        assertEquals(4, listWrappers.size());

        LambdaQueryWrapper<Post> hotCategory = countWrappers.get(0);
        String hotSql = normalizedSql(hotCategory);
        assertTrue(Pattern.compile("category = #\\{ew\\.paramnamevaluepairs\\.mpgenval\\d+}").matcher(hotSql).find(),
                "分类必须以绑定参数精确过滤: " + hotSql);
        assertTrue(hotCategory.getParamNameValuePairs().values().contains("后端"),
                "分类值应去除首尾空白并作为参数绑定: " + hotCategory.getParamNameValuePairs().values());
        assertFalse(hotSql.contains("order by"), "count 查询不应带排序，避免无谓的排序开销: " + hotSql);
        String hotListSql = normalizedSql(listWrappers.get(0));
        assertTrue(Pattern.compile(
                        "order by pinned desc, ?like_count desc, ?comment_count desc, ?view_count desc, ?id desc")
                        .matcher(hotListSql).find(), "hot 排序口径: " + hotListSql);

        LambdaQueryWrapper<Post> viewsWrapper = countWrappers.get(1);
        String viewsSql = normalizedSql(viewsWrapper);
        assertFalse(viewsSql.contains("category"), "“全部”不按分类过滤: " + viewsSql);
        String viewsListSql = normalizedSql(listWrappers.get(1));
        assertTrue(Pattern.compile("order by pinned desc, ?view_count desc, ?id desc").matcher(viewsListSql).find(),
                "views 排序口径: " + viewsListSql);

        LambdaQueryWrapper<Post> fallbackWrapper = countWrappers.get(2);
        String fallbackSql = normalizedSql(fallbackWrapper);
        assertFalse(fallbackSql.contains("category"), "空白分类不按分类过滤: " + fallbackSql);
        String fallbackListSql = normalizedSql(listWrappers.get(2));
        assertTrue(Pattern.compile("order by pinned desc, ?created_at desc, ?id desc").matcher(fallbackListSql).find(),
                "未知 sort 必须回退到 latest: " + fallbackListSql);

        LambdaQueryWrapper<Post> hotUpperWrapper = countWrappers.get(3);
        String hotUpperSql = normalizedSql(hotUpperWrapper);
        assertFalse(hotUpperSql.contains("category"), "null 分类不按分类过滤: " + hotUpperSql);
        String hotUpperListSql = normalizedSql(listWrappers.get(3));
        assertTrue(Pattern.compile(
                        "order by pinned desc, ?like_count desc, ?comment_count desc, ?view_count desc, ?id desc")
                        .matcher(hotUpperListSql).find(), "sort 应 trim 且大小写不敏感: " + hotUpperListSql);
    }

    @Test
    void sizeIsClampedToOneWhenNonPositive() {
        when(postMapper.selectCount(any())).thenReturn(0L);

        PageResult<PostListVO> result = service.listFollowing(-3, -5, null, "latest", VIEWER_ID);

        assertEquals(1, result.getPage());
        assertEquals(1, result.getSize());
        assertEquals(0L, result.getPages());
    }

    private static Post post(Long id, Long userId, String title, boolean pinned) {
        Post post = new Post();
        post.setId(id);
        post.setUserId(userId);
        post.setTitle(title);
        post.setContent("content-" + id);
        post.setCategory("后端");
        post.setPinned(pinned);
        post.setHidden(false);
        post.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0).plusMinutes(id));
        return post;
    }

    private static String normalizedSql(LambdaQueryWrapper<Post> wrapper) {
        return wrapper.getSqlSegment().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<LambdaQueryWrapper<Post>> wrapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(LambdaQueryWrapper.class);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<Long>> collectionCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Collection.class);
    }
}

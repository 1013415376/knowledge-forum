package com.knowledgeforum.service;

import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.ReportRequest;
import com.knowledgeforum.dto.ReportVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.Report;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.ReportMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ReportService#create} 的单元测试：锁定“并发重复举报”修复的关键顺序，并回归普通提交路径。
 *
 * <p>为什么用 Mockito 而不是真并发：本机单测不允许连 MySQL。真正阻止并发重复插入的是数据库行锁
 * （{@code ReportMapper.lockReporterRow} 的 {@code SELECT ... FOR UPDATE}），它依赖 InnoDB 的
 * 事务与 REPEATABLE READ 读视图语义；这里无法用内存 mock 复现出“两个事务都先读 0 再各自插入”。
 * 因此单测断言的是修复成立的前提：
 * <ol>
 *   <li>重复 PENDING 时返回 409 且从不执行 insert；</li>
 *   <li>调用顺序必须是 lockReporterRow → 第一条会建立一致性读快照的普通 SELECT
 *       （举报目标的 selectById）→ selectCount 查重 → （仅在无重复时）insert。若以后有人把加锁挪到
 *       查重之后，InnoDB REPEATABLE READ 下后到事务的快照会早于前一个提交，重复仍会发生，所以用
 *       InOrder 把顺序钉住；</li>
 *   <li>第一次举报正常写入 PENDING 并回填 ReportVO。</li>
 * </ol>
 */
class ReportServiceCreateConcurrencyTest {

    private static final Long REPORTER_ID = 7L;
    private static final Long POST_ID = 100L;
    private static final Long AUTHOR_ID = 5L;

    private ReportMapper reportMapper;
    private NotificationService notificationService;
    private UserMapper userMapper;
    private PostMapper postMapper;
    private CommentMapper commentMapper;
    private PostService postService;
    private CommentService commentService;
    private ReportService reportService;

    @BeforeEach
    void setUp() {
        // 用 mock(...) 手动创建依赖（不挂 MockitoExtension 的严格 stub 检查），每个用例只声明自己用到的桩。
        reportMapper = mock(ReportMapper.class);
        notificationService = mock(NotificationService.class);
        userMapper = mock(UserMapper.class);
        postMapper = mock(PostMapper.class);
        commentMapper = mock(CommentMapper.class);
        postService = mock(PostService.class);
        commentService = mock(CommentService.class);
        reportService = new ReportService(reportMapper, notificationService, userMapper, postMapper,
                commentMapper, postService, commentService);

        UserVO principal = new UserVO(REPORTER_ID, "u" + REPORTER_ID, "举报人", null, null,
                List.of("ROLE_USER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("同一举报人对同一目标已有 PENDING 举报时返回 409 且不写入")
    void duplicatePendingReportReturns409WithoutInsert() {
        when(reportMapper.lockReporterRow(REPORTER_ID)).thenReturn(REPORTER_ID);
        when(postMapper.selectById(POST_ID)).thenReturn(visiblePost());
        when(reportMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> reportService.create(new ReportRequest("POST", POST_ID, "spam", null)));

        assertEquals(409, ex.getCode(), "重复 PENDING 举报应返回 409 冲突");
        verify(reportMapper, never()).insert(any(Report.class));
    }

    @Test
    @DisplayName("加锁必须先于首次一致性读与查重：顺序 lockReporterRow → selectById → selectCount")
    void lockIsAcquiredBeforeFirstConsistentReadAndDuplicateCheck() {
        when(reportMapper.lockReporterRow(REPORTER_ID)).thenReturn(REPORTER_ID);
        when(postMapper.selectById(POST_ID)).thenReturn(visiblePost());
        when(reportMapper.selectCount(any())).thenReturn(1L);

        assertThrows(BusinessException.class,
                () -> reportService.create(new ReportRequest("POST", POST_ID, "spam", "detail")));

        // 顺序就是修复本身：锁必须发生在事务里第一条普通 SELECT（这里是被举报帖子的 selectById）之前。
        // 若先普通读建立快照再锁行，并发后到事务的快照早于前一个提交，查重会漏掉刚写入的 PENDING。
        InOrder order = inOrder(reportMapper, postMapper);
        order.verify(reportMapper).lockReporterRow(REPORTER_ID);
        order.verify(postMapper).selectById(POST_ID);
        order.verify(reportMapper).selectCount(any());
        order.verify(reportMapper, never()).insert(any(Report.class));
    }

    @Test
    @DisplayName("首次举报写入 PENDING，handledBy/handledAt 为空，并返回完整 ReportVO")
    void firstReportIsStoredAsPendingAndReturned() {
        Post post = visiblePost();
        when(reportMapper.lockReporterRow(REPORTER_ID)).thenReturn(REPORTER_ID);
        when(postMapper.selectById(POST_ID)).thenReturn(post);
        when(reportMapper.selectCount(any())).thenReturn(0L);
        when(reportMapper.insert(any(Report.class))).thenAnswer(invocation -> {
            Report toSave = invocation.getArgument(0);
            toSave.setId(1L); // 模拟数据库自增主键回填
            return 1;
        });
        when(postMapper.selectBatchIds(anyCollection())).thenReturn(List.of(post));
        when(userMapper.selectBatchIds(anyCollection())).thenReturn(List.of(
                user(REPORTER_ID, "u7", "举报人"),
                user(AUTHOR_ID, "u5", "作者")));

        ReportVO vo = reportService.create(new ReportRequest("POST", POST_ID, "  spam  ", null));

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportMapper).insert(captor.capture());
        Report saved = captor.getValue();
        assertEquals(REPORTER_ID, saved.getReporterId());
        assertEquals("POST", saved.getTargetType());
        assertEquals(POST_ID, saved.getTargetId());
        assertEquals("spam", saved.getReason(), "reason 必须 trim 后写入");
        assertEquals("", saved.getDetail(), "detail 为空时默认空串");
        assertEquals("PENDING", saved.getStatus());
        assertEquals("", saved.getResolution());
        assertNull(saved.getHandledBy(), "新举报尚未处理，handledBy 必须为空");
        assertNull(saved.getHandledAt(), "新举报尚未处理，handledAt 必须为空");
        assertNotNull(saved.getCreatedAt());

        assertNotNull(vo);
        assertEquals(1L, vo.getId());
        assertEquals("POST", vo.getTargetType());
        assertEquals(POST_ID, vo.getTargetId());
        assertEquals("spam", vo.getReason());
        assertEquals("", vo.getDetail());
        assertEquals("PENDING", vo.getStatus());
        assertNull(vo.getHandledBy());
        assertNull(vo.getHandledAt());
        assertNotNull(vo.getReporter());
        assertEquals(REPORTER_ID, vo.getReporter().getId());
        assertNotNull(vo.getTargetAuthor());
        assertEquals(AUTHOR_ID, vo.getTargetAuthor().getId());
        assertEquals("测试帖子标题", vo.getTargetTitle());
        assertEquals("测试帖子正文内容", vo.getTargetSnippet());
        assertEquals(POST_ID, vo.getPostId());
    }

    @Test
    @DisplayName("举报人用户行不存在（无法建立互斥点）时按未登录 401，不写入")
    void missingReporterRowRejectsWith401() {
        when(reportMapper.lockReporterRow(REPORTER_ID)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> reportService.create(new ReportRequest("POST", POST_ID, "spam", null)));

        assertEquals(401, ex.getCode());
        verify(reportMapper, never()).insert(any(Report.class));
        verify(postMapper, never()).selectById(any());
    }

    @Test
    @DisplayName("加锁语句由 ReportMapper 以 SELECT ... FOR UPDATE 声明，锁的是 forum_user 行")
    void lockMapperMethodDeclaresForUpdateSelect() throws Exception {
        // 防止有人把 FOR UPDATE 去掉后单测仍然“通过”：注解缺失/被改动时这里会直接失败。
        String sql = ReportMapper.class.getMethod("lockReporterRow", Long.class)
                .getAnnotation(org.apache.ibatis.annotations.Select.class).value()[0];
        String normalized = sql.replaceAll("\\s+", " ").trim().toUpperCase();
        assertTrue(normalized.contains("FOR UPDATE"), "lockReporterRow 必须带 FOR UPDATE，实际：" + sql);
        assertTrue(normalized.startsWith("SELECT ID FROM FORUM_USER"), "必须锁 forum_user 行，实际：" + sql);
    }

    private static Post visiblePost() {
        Post post = new Post();
        post.setId(POST_ID);
        post.setUserId(AUTHOR_ID);
        post.setTitle("测试帖子标题");
        post.setContent("测试帖子正文内容");
        post.setHidden(false);
        post.setDeleted(0);
        return post;
    }

    private static User user(Long id, String username, String nickname) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(nickname);
        return user;
    }
}

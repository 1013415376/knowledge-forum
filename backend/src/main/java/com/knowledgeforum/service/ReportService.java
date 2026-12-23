package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.ReportActionRequest;
import com.knowledgeforum.dto.ReportRequest;
import com.knowledgeforum.dto.ReportStatsVO;
import com.knowledgeforum.dto.ReportVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Comment;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.Report;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.ReportMapper;
import com.knowledgeforum.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 帖子/评论举报服务：普通用户提交与查看自己的举报，管理员筛选、统计与处理举报。
 *
 * <p>权限边界：
 * <ul>
 *   <li>普通用户相关方法只信任 {@code UserContext.requireUserId()}：提交时以当前用户为举报人，
 *       “我的举报”只查当前用户，不接受调用方传入 reporterId。</li>
 *   <li>管理方法入口统一 {@code UserContext.requireAdmin()} 再断言一次 ROLE_ADMIN，
 *       与 SecurityConfig 的 /api/admin/** 规则形成双保险；被举报对象的下架直接复用
 *       {@link PostService#delete(Long, Long)} / {@link CommentService#delete(Long, Long)}，
 *       不重复实现逻辑删除、评论计数与缓存失效。</li>
 * </ul>
 *
 * <p>状态机与并发：
 * <ul>
 *   <li>举报只有三种状态：PENDING →（DELETE 属实）RESOLVED 或 PENDING →（DISMISS 驳回）DISMISSED，
 *       已处理记录不可再次处理、不可回退；对非 PENDING 记录执行 handle 一律 409。</li>
 *   <li>并发处理同一举报时，用 {@code UPDATE ... WHERE id=? AND status='PENDING'} 的条件更新（CAS）
 *       决定唯一赢家：更新影响行数为 0 的请求得到 409，且不会继续删除内容。整个 handle 在事务内，
 *       下架内容遇到非 404 异常时连同举报状态一起回滚。</li>
 *   <li>并发提交举报时，create 在事务内先 {@code SELECT ... FOR UPDATE} 锁住举报人自己的
 *       forum_user 行再查重、写入，使同一举报人的提交排队执行，不会因并发双击生成多条同目标
 *       PENDING；重复举报仍以 409 返回。不同举报人之间互不阻塞。</li>
 * </ul>
 *
 * <p>展示信息容错：{@link ReportVO} 中的标题、节选、作者、所属帖子都是查询时按目标实时拼装的，
 * 目标被删除后列表不会 500，而是返回“内容已删除”占位或 null。
 */
@Slf4j
@Service
public class ReportService {

    public static final String TARGET_POST = "POST";
    public static final String TARGET_COMMENT = "COMMENT";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RESOLVED = "RESOLVED";
    public static final String STATUS_DISMISSED = "DISMISSED";

    private static final String ACTION_DELETE = "DELETE";
    private static final String ACTION_DISMISS = "DISMISS";
    private static final String FILTER_ALL = "ALL";

    private static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_REASON_LENGTH = 50;
    private static final int MAX_TEXT_LENGTH = 500;
    private static final int MAX_SNIPPET_LENGTH = 160;
    private static final String DELETED_PLACEHOLDER = "内容已删除";
    private static final String DEFAULT_RESOLUTION = "举报属实，内容已处理";

    /** 管理员可按状态筛选的合法值；ALL 在 Service 中转换为“不加状态条件”。 */
    private static final Set<String> STATUS_FILTERS = Set.of(
            FILTER_ALL, STATUS_PENDING, STATUS_RESOLVED, STATUS_DISMISSED);
    /** 合法的被举报对象类型。 */
    private static final Set<String> TARGET_TYPES = Set.of(TARGET_POST, TARGET_COMMENT);

    private final ReportMapper reportMapper;
    private final NotificationService notificationService;
    private final UserMapper userMapper;
    private final PostMapper postMapper;
    private final CommentMapper commentMapper;
    private final PostService postService;
    private final CommentService commentService;

    public ReportService(ReportMapper reportMapper, NotificationService notificationService,
                         UserMapper userMapper, PostMapper postMapper, CommentMapper commentMapper,
                         PostService postService, CommentService commentService) {
        this.reportMapper = reportMapper;
        this.notificationService = notificationService;
        this.userMapper = userMapper;
        this.postMapper = postMapper;
        this.commentMapper = commentMapper;
        this.postService = postService;
        this.commentService = commentService;
    }

    // ======================================================================
    // 普通用户
    // ======================================================================

    /**
     * 提交一条举报。举报人固定为当前登录用户（允许举报自己的内容）。
     *
     * <p>校验顺序：字段规范化/长度 → 目标存在且可见（帖子未逻辑删除且未下架；评论未逻辑删除且
     * 所属帖子未删除未下架）→ 同一用户对同一对象没有 PENDING 举报。违反前置条件分别返回
     * 400/404/409，只有全部通过才写入 PENDING 记录。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public ReportVO create(ReportRequest request) {
        Long reporterId = UserContext.requireUserId();
        // 防并发重复：必须在事务内、在第一次普通 SELECT（requireVisibleTarget/selectCount）之前锁住
        // 举报人的 forum_user 行。InnoDB REPEATABLE READ 的读视图由第一条一致性读建立，若先读后锁，
        // 读视图会早于前一个提交，排队后 selectCount 仍看不到它刚插入的 PENDING。
        // 锁住后同一举报人的并发提交串行：先到者 insert 并提交释放锁，后到者此后的 selectCount
        // 才建立读视图并看到该记录 → 409；不同举报人锁各自的行，互不影响。锁随事务提交/回滚释放。
        Long lockedReporterId = reportMapper.lockReporterRow(reporterId);
        if (lockedReporterId == null) {
            // 登录态存在但用户行已被清理：既无法归属举报，也无法建立可靠的互斥点，按未登录处理。
            throw new BusinessException(401, "请先登录");
        }
        if (request == null) {
            throw new BusinessException(400, "举报内容不能为空");
        }
        // Controller 的 @Pattern 已限定大写枚举；Service 再做一次规范化，兼容内部直接调用。
        String targetType = normalizeTargetType(request.getTargetType(), false);
        Long targetId = request.getTargetId();
        if (targetId == null) {
            throw new BusinessException(400, "举报目标 ID 不能为空");
        }
        String reason = request.getReason() == null ? "" : request.getReason().trim();
        if (reason.isEmpty()) {
            throw new BusinessException(400, "举报原因不能为空");
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(400, "举报原因最多 50 个字符");
        }
        String detail = request.getDetail() == null ? "" : request.getDetail().trim();
        if (detail.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "补充说明最多 500 个字符");
        }

        // 只有当前仍公开可见的目标才允许举报；已删除/已下架内容对普通用户不可见，返回 404 不泄露详情。
        requireVisibleTarget(targetType, targetId);

        // 上面的锁保证了：同一举报人的并发提交中，只有抢到锁的那个事务会走到这里并可能插入；
        // 后到的事务在它提交后重新计数，能看到新 PENDING 并在此返回 409。
        Long pending = reportMapper.selectCount(new LambdaQueryWrapper<Report>()
                .eq(Report::getReporterId, reporterId)
                .eq(Report::getTargetType, targetType)
                .eq(Report::getTargetId, targetId)
                .eq(Report::getStatus, STATUS_PENDING));
        if (pending != null && pending > 0) {
            throw new BusinessException(409, "你已举报过该内容，请等待管理员处理");
        }

        Report report = new Report();
        report.setReporterId(reporterId);
        report.setTargetType(targetType);
        report.setTargetId(targetId);
        report.setReason(reason);
        report.setDetail(detail);
        report.setStatus(STATUS_PENDING);
        report.setResolution("");
        // 新举报尚未处理：处理人、处理时间必须为空，状态机从 PENDING 开始。
        report.setHandledBy(null);
        report.setHandledAt(null);
        report.setCreatedAt(LocalDateTime.now());
        reportMapper.insert(report);
        return assemble(Collections.singletonList(report)).get(0);
    }

    /**
     * 分页查询当前用户提交的举报，按 createdAt 倒序、id 倒序。
     *
     * @param page 页码，从 1 开始，小于 1 按 1 处理
     * @param size 每页条数，收敛到 1~50
     */
    public PageResult<ReportVO> listMine(int page, int size) {
        Long userId = UserContext.requireUserId();
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<Report>()
                .eq(Report::getReporterId, userId);
        Long totalObj = reportMapper.selectCount(wrapper);
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0) {
            return new PageResult<>(Collections.emptyList(), 0L, safePage, safeSize);
        }
        long offset = (long) (safePage - 1) * safeSize;
        wrapper.orderByDesc(Report::getCreatedAt)
                .orderByDesc(Report::getId)
                .last("LIMIT " + offset + ", " + safeSize);
        List<Report> reports = reportMapper.selectList(wrapper);
        if (reports == null || reports.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), total, safePage, safeSize);
        }
        return new PageResult<>(assemble(reports), total, safePage, safeSize);
    }

    // ======================================================================
    // 管理员
    // ======================================================================

    /**
     * 管理员分页筛选举报。
     *
     * @param status     状态筛选，空、null 或 ALL 表示不过滤；其余仅 PENDING/RESOLVED/DISMISSED 合法，非法值 400
     * @param targetType 目标类型筛选，空、null 或 ALL 表示不过滤；仅 POST/COMMENT 合法，其余 400
     */
    public PageResult<ReportVO> listAdmin(int page, int size, String status, String targetType) {
        UserContext.requireAdmin();
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String statusFilter = normalizeStatusFilter(status);
        String targetTypeFilter = normalizeTargetType(targetType, true);

        LambdaQueryWrapper<Report> wrapper = new LambdaQueryWrapper<Report>()
                .eq(statusFilter != null, Report::getStatus, statusFilter)
                .eq(targetTypeFilter != null, Report::getTargetType, targetTypeFilter);
        Long totalObj = reportMapper.selectCount(wrapper);
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0) {
            return new PageResult<>(Collections.emptyList(), 0L, safePage, safeSize);
        }
        long offset = (long) (safePage - 1) * safeSize;
        wrapper.orderByDesc(Report::getCreatedAt)
                .orderByDesc(Report::getId)
                .last("LIMIT " + offset + ", " + safeSize);
        List<Report> reports = reportMapper.selectList(wrapper);
        if (reports == null || reports.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), total, safePage, safeSize);
        }
        return new PageResult<>(assemble(reports), total, safePage, safeSize);
    }

    /** 各状态举报数量与总数；没有记录时各计数均为 0。 */
    public ReportStatsVO stats() {
        UserContext.requireAdmin();
        ReportStatsVO stats = reportMapper.selectStats();
        if (stats == null) {
            return new ReportStatsVO(0L, 0L, 0L, 0L);
        }
        return stats;
    }

    /**
     * 管理员处理一条 PENDING 举报。
     *
     * <p>DISMISS：只把举报标记为 DISMISSED 并记录备注，不触碰被举报内容，也不通知被举报者。
     * DELETE：先以条件更新把举报结案为 RESOLVED（备注为空时使用默认结论），再调用现有
     * PostService/CommentService 以管理员身份下架/删除目标；目标已不存在导致的 404 视为已经达成
     * “内容不可见”，仍结案 RESOLVED；其他异常原样抛出使整个事务回滚。处理成功后给举报人发
     * SYSTEM 通知，DELETE 时还会通知被处理内容作者（与举报人不同且不是操作管理员本人时）。</p>
     *
     * <p>通知是旁路：{@link NotificationService} 的写入入口内部已 try/catch 不外泄，这里再包一层
     * try/catch，确保通知失败只记日志、不会让举报处理回滚。</p>
     *
     * @return 处理后的举报视图（含处理人、处理时间与新状态）
     * @throws BusinessException 400 参数/动作非法；404 举报不存在；409 举报已被处理
     */
    @Transactional(rollbackFor = Exception.class)
    public ReportVO handle(Long id, ReportActionRequest request) {
        UserVO admin = UserContext.requireAdmin();
        Long adminId = admin.getId();
        if (request == null) {
            throw new BusinessException(400, "处理参数不能为空");
        }
        String action = request.getAction() == null ? "" : request.getAction().trim().toUpperCase(Locale.ROOT);
        if (!ACTION_DELETE.equals(action) && !ACTION_DISMISS.equals(action)) {
            throw new BusinessException(400, "处理动作只能是 DELETE 或 DISMISS");
        }
        String note = request.getNote() == null ? "" : request.getNote().trim();
        if (note.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "处理备注最多 500 个字符");
        }

        Report report = id == null ? null : reportMapper.selectById(id);
        if (report == null) {
            throw new BusinessException(404, "举报记录不存在");
        }
        if (!STATUS_PENDING.equals(report.getStatus())) {
            throw new BusinessException(409, "该举报已处理，不能重复处理");
        }

        String targetType = report.getTargetType();
        Long targetId = report.getTargetId();
        boolean deleteAction = ACTION_DELETE.equals(action);

        // 下架前先读取目标上下文：删除后再查就取不到被处理内容的作者与所属帖子了。
        // 目标已不存在时这些值保持 null，不影响结案与通知发送。
        Long targetAuthorId = null;
        Long targetPostId = null;
        if (TARGET_POST.equals(targetType)) {
            targetPostId = targetId;
            Post post = postMapper.selectById(targetId);
            if (post != null) {
                targetAuthorId = post.getUserId();
            }
        } else if (TARGET_COMMENT.equals(targetType)) {
            Comment comment = commentMapper.selectById(targetId);
            if (comment != null) {
                targetAuthorId = comment.getUserId();
                targetPostId = comment.getPostId();
            }
        }

        String newStatus = deleteAction ? STATUS_RESOLVED : STATUS_DISMISSED;
        String resolution = deleteAction ? (note.isEmpty() ? DEFAULT_RESOLUTION : note) : note;
        LocalDateTime now = LocalDateTime.now();
        // CAS：只有仍处于 PENDING 的记录才能被本次请求结案。并发处理时只有一个请求能更新成功，
        // 失败方影响行数为 0 → 409，且不会继续执行后面的内容下架，避免重复删除或覆盖前一位管理员的结论。
        int updated = reportMapper.update(null, new LambdaUpdateWrapper<Report>()
                .eq(Report::getId, id)
                .eq(Report::getStatus, STATUS_PENDING)
                .set(Report::getStatus, newStatus)
                .set(Report::getResolution, resolution)
                .set(Report::getHandledBy, adminId)
                .set(Report::getHandledAt, now));
        if (updated == 0) {
            throw new BusinessException(409, "该举报已被其他管理员处理");
        }

        if (deleteAction) {
            try {
                if (TARGET_POST.equals(targetType)) {
                    // 复用 PostService 的逻辑删除 + 详情缓存失效；管理员身份由当前请求的 ROLE_ADMIN 提供。
                    postService.delete(targetId, adminId);
                } else if (TARGET_COMMENT.equals(targetType)) {
                    // 复用 CommentService 的逻辑删除、评论计数维护与缓存失效，不重复实现子回复/计数逻辑。
                    commentService.delete(targetId, adminId);
                }
            } catch (BusinessException e) {
                if (e.getCode() != 404) {
                    // 非“目标已不存在”的业务失败（如权限不足、参数错误）需要连同上面的结案一起回滚。
                    throw e;
                }
                // 目标已被其他途径删除：视为内容已不可见，举报照常结案为 RESOLVED。
            }
            // 其他运行时异常不捕获：@Transactional(rollbackFor = Exception.class) 会整体回滚。
        }

        // 处理结果通知：通知失败不能导致举报处理回滚。note 不会改变通知文案。
        try {
            String label = TARGET_POST.equals(targetType) ? "帖子" : "评论";
            String reporterContent = deleteAction
                    ? "您举报的" + label + "已处理"
                    : "您举报的" + label + "未成立，已驳回";
            notificationService.notifySystem(report.getReporterId(), reporterContent, targetPostId);
            if (deleteAction && targetAuthorId != null
                    && !targetAuthorId.equals(report.getReporterId())
                    && !targetAuthorId.equals(adminId)) {
                // 只在内容确实被下架时通知作者；DISMISS 不打扰被举报者；作者与举报人相同或就是操作管理员时避免自通知。
                notificationService.notifySystem(targetAuthorId,
                        "你的" + label + "因违反社区规范已被管理员处理", targetPostId);
            }
        } catch (Exception e) {
            log.warn("发送举报处理通知失败 reportId={}", id, e);
        }

        Report latest = reportMapper.selectById(id);
        return assemble(Collections.singletonList(latest == null ? report : latest)).get(0);
    }

    // ======================================================================
    // 校验与规范化
    // ======================================================================

    /**
     * 校验举报目标当前对普通用户可见。
     * 帖子：未逻辑删除（selectById 自动过滤）且未下架；评论：未逻辑删除且所属帖子仍可见。
     */
    private void requireVisibleTarget(String targetType, Long targetId) {
        if (TARGET_POST.equals(targetType)) {
            Post post = postMapper.selectById(targetId);
            if (post == null || Boolean.TRUE.equals(post.getHidden())) {
                throw new BusinessException(404, "举报的帖子不存在或已被下架");
            }
            return;
        }
        Comment comment = commentMapper.selectById(targetId);
        if (comment == null) {
            throw new BusinessException(404, "举报的评论不存在或已被删除");
        }
        Post post = postMapper.selectById(comment.getPostId());
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            throw new BusinessException(404, "该评论所属帖子不存在或已被下架");
        }
    }

    /**
     * 规范化举报目标类型。allowBlank=true 用于管理员列表：空值返回 null 表示不过滤，
     * 并按 lead 对齐口径额外接受 ALL；allowBlank=false 用于提交举报，此时既不允许空也不允许 ALL。
     * 非法枚举一律 400。
     */
    private String normalizeTargetType(String raw, boolean allowBlank) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            if (allowBlank) {
                return null;
            }
            throw new BusinessException(400, "举报目标类型不能为空");
        }
        if (allowBlank && FILTER_ALL.equals(value)) {
            return null;
        }
        if (!TARGET_TYPES.contains(value)) {
            throw new BusinessException(400, "非法的举报目标类型，只能是 POST 或 COMMENT");
        }
        return value;
    }

    /**
     * 管理员状态筛选：按 lead 对齐口径，缺省/空白与 ALL 一样表示不过滤（返回 null）；
     * 其余只接受 PENDING/RESOLVED/DISMISSED，非法值 400。
     */
    private String normalizeStatusFilter(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            return null;
        }
        if (!STATUS_FILTERS.contains(value)) {
            throw new BusinessException(400, "非法的举报状态，只能是 ALL、PENDING、RESOLVED 或 DISMISSED");
        }
        return FILTER_ALL.equals(value) ? null : value;
    }

    // ======================================================================
    // VO 装配
    // ======================================================================

    /**
     * 批量装配举报视图，避免逐条查询用户/帖子/评论造成 N+1：
     * 先收集所有相关用户、帖子、评论 ID，各用一次 selectBatchIds 取回后按 ID 组装。
     * 被逻辑删除的帖子/评论 selectBatchIds 查不到，按“目标已不存在”容错处理。
     */
    private List<ReportVO> assemble(List<Report> reports) {
        if (reports == null || reports.isEmpty()) {
            return new ArrayList<>();
        }
        Set<Long> userIds = new HashSet<>();
        Set<Long> commentIds = new HashSet<>();
        Set<Long> postIds = new HashSet<>();
        for (Report report : reports) {
            if (report.getReporterId() != null) {
                userIds.add(report.getReporterId());
            }
            if (report.getHandledBy() != null) {
                userIds.add(report.getHandledBy());
            }
            if (report.getTargetId() != null) {
                if (TARGET_COMMENT.equals(report.getTargetType())) {
                    commentIds.add(report.getTargetId());
                } else if (TARGET_POST.equals(report.getTargetType())) {
                    postIds.add(report.getTargetId());
                }
            }
        }

        Map<Long, Comment> commentMap = new HashMap<>();
        if (!commentIds.isEmpty()) {
            List<Comment> comments = commentMapper.selectBatchIds(commentIds);
            if (comments != null) {
                for (Comment comment : comments) {
                    commentMap.put(comment.getId(), comment);
                    if (comment.getPostId() != null) {
                        postIds.add(comment.getPostId());
                    }
                    if (comment.getUserId() != null) {
                        userIds.add(comment.getUserId());
                    }
                }
            }
        }

        Map<Long, Post> postMap = new HashMap<>();
        if (!postIds.isEmpty()) {
            List<Post> posts = postMapper.selectBatchIds(postIds);
            if (posts != null) {
                for (Post post : posts) {
                    postMap.put(post.getId(), post);
                    if (post.getUserId() != null) {
                        userIds.add(post.getUserId());
                    }
                }
            }
        }

        Map<Long, UserVO> userMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(userIds);
            if (users != null) {
                for (User user : users) {
                    userMap.put(user.getId(), UserVO.from(user));
                }
            }
        }

        List<ReportVO> result = new ArrayList<>(reports.size());
        for (Report report : reports) {
            result.add(toVO(report, userMap, postMap, commentMap));
        }
        return result;
    }

    private ReportVO toVO(Report report, Map<Long, UserVO> userMap,
                          Map<Long, Post> postMap, Map<Long, Comment> commentMap) {
        ReportVO vo = new ReportVO();
        vo.setId(report.getId());
        vo.setTargetType(report.getTargetType());
        vo.setTargetId(report.getTargetId());
        vo.setReason(report.getReason());
        vo.setDetail(report.getDetail() == null ? "" : report.getDetail());
        vo.setStatus(report.getStatus());
        vo.setResolution(report.getResolution() == null ? "" : report.getResolution());
        vo.setReporter(report.getReporterId() == null ? null : userMap.get(report.getReporterId()));
        vo.setHandledBy(report.getHandledBy() == null ? null : userMap.get(report.getHandledBy()));
        vo.setHandledAt(report.getHandledAt());
        vo.setCreatedAt(report.getCreatedAt());

        Long targetAuthorId = null;
        Long postId = null;
        String targetTitle = DELETED_PLACEHOLDER;
        String targetSnippet = DELETED_PLACEHOLDER;
        if (TARGET_POST.equals(report.getTargetType())) {
            postId = report.getTargetId();
            Post post = postMap.get(report.getTargetId());
            if (post != null) {
                targetAuthorId = post.getUserId();
                targetTitle = post.getTitle() == null ? "" : post.getTitle();
                targetSnippet = NotificationService.truncate(post.getContent(), MAX_SNIPPET_LENGTH);
            }
        } else if (TARGET_COMMENT.equals(report.getTargetType())) {
            Comment comment = commentMap.get(report.getTargetId());
            if (comment != null) {
                targetAuthorId = comment.getUserId();
                postId = comment.getPostId();
                Post post = postId == null ? null : postMap.get(postId);
                if (post != null) {
                    targetTitle = post.getTitle() == null ? "" : post.getTitle();
                }
                targetSnippet = NotificationService.truncate(comment.getContent(), MAX_SNIPPET_LENGTH);
            }
        }
        vo.setTargetAuthor(targetAuthorId == null ? null : userMap.get(targetAuthorId));
        vo.setTargetTitle(targetTitle);
        vo.setTargetSnippet(targetSnippet);
        vo.setPostId(postId);
        return vo;
    }
}

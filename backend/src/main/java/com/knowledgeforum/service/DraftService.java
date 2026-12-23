package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.dto.DraftRequest;
import com.knowledgeforum.dto.DraftSummaryVO;
import com.knowledgeforum.dto.DraftVO;
import com.knowledgeforum.entity.PostDraft;
import com.knowledgeforum.mapper.PostDraftMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 草稿箱服务：当前登录用户的草稿列表、详情、创建、保存与物理删除。
 *
 * <p>业务定位：草稿是尚未发布的私人编辑快照，允许标题/正文/分类等不完整，也不校验分类是否存在；
 * 只有正式发布接口（{@code PostService#create}/{@code PostService#update}）才做严格校验并进入公开帖子体系。
 * 草稿不写任何缓存，不触发帖子详情缓存失效，也不参与浏览/点赞/评论计数。</p>
 *
 * <p>权限边界：所有方法都由 Controller 传入 {@code UserContext.requireUserId()} 得到的 userId；
 * 所有查询/更新/删除的 SQL 都带 user_id 条件，并且“不存在”与“非本人”统一返回 404、同一提示，
 * 不暴露他人草稿是否存在。管理员没有跨用户读取/修改/删除草稿的后门。</p>
 *
 * <p>事务边界：create/update/delete 各自是独立事务。create 额外用 {@code SELECT ... FOR UPDATE}
 * 锁定当前用户行，把同一用户的并发创建串行化以守住 20 条上限；其余写操作通过带 user_id 的条件
 * 与“先校验、后带条件写”避免并发下的越权或误删。</p>
 */
@Service
public class DraftService {

    /** 单个用户最多保留的草稿数（含空白草稿）；创建时超过该数量返回 400 */
    private static final int MAX_DRAFTS_PER_USER = 20;

    /**
     * 列表最多返回的条数。正常情况下每用户最多 20 条不会被截断；这里再设 100 条硬上限，
     * 避免历史异常数据或未来上限调整后一次列表查询拖垮响应。
     */
    private static final int MAX_LIST_SIZE = 100;

    /** 创建草稿未指定正文格式时的默认值，与表默认值保持一致 */
    private static final String DEFAULT_CONTENT_FORMAT = "MARKDOWN";

    /** 允许的正文格式；区分大小写，与 {@link DraftRequest#getContentFormat()} 的 @Pattern 一致 */
    private static final Set<String> ALLOWED_CONTENT_FORMATS = Set.of("PLAIN", "MARKDOWN");

    /**
     * 草稿不存在与“存在但不属于当前用户”共用的 404 提示。
     * 两种情况必须完全不可区分，否则他人可通过错误差异枚举草稿 ID。
     */
    private static final String NOT_FOUND_MESSAGE = "草稿不存在";

    private final PostDraftMapper draftMapper;

    public DraftService(PostDraftMapper draftMapper) {
        this.draftMapper = draftMapper;
    }

    /**
     * 查询当前登录用户的草稿列表（只含摘要字段，不含正文）。
     *
     * @param userId 当前登录用户 ID
     * @return 仅属于 userId 的草稿摘要，按 updatedAt 倒序、id 倒序排列，最多 100 条；无草稿时返回空列表
     */
    public List<DraftSummaryVO> list(Long userId) {
        LambdaQueryWrapper<PostDraft> wrapper = new LambdaQueryWrapper<PostDraft>()
                // 只查摘要需要的列：正文最长 50000 字符，列表阶段不读取，避免无谓的数据传输
                .select(PostDraft::getId, PostDraft::getTitle, PostDraft::getSummary, PostDraft::getCategory,
                        PostDraft::getContentFormat, PostDraft::getCreatedAt, PostDraft::getUpdatedAt)
                // 所有权边界：只查当前登录用户的草稿；管理接口不使用本方法，也没有跨用户查询入口
                .eq(PostDraft::getUserId, userId)
                // 最近保存的排最前；updated_at 为秒级 DATETIME，同一秒内再用 id 倒序保证顺序稳定
                .orderByDesc(PostDraft::getUpdatedAt)
                .orderByDesc(PostDraft::getId)
                // 常量拼接，不含任何用户输入；防止异常数据下返回无上限结果
                .last("LIMIT " + MAX_LIST_SIZE);
        List<PostDraft> drafts = draftMapper.selectList(wrapper);
        if (drafts == null || drafts.isEmpty()) {
            return new ArrayList<>();
        }
        List<DraftSummaryVO> result = new ArrayList<>(drafts.size());
        for (PostDraft draft : drafts) {
            result.add(toSummaryVO(draft));
        }
        return result;
    }

    /**
     * 获取当前用户指定草稿的完整内容。
     *
     * <p>不存在或不属于当前用户都抛 404，且提示相同，不区分“没找到”和“没权限”。</p>
     *
     * @param id     草稿 ID
     * @param userId 当前登录用户 ID
     * @return 草稿详情（正文 null 已归一为空串，contentFormat 保证合法）
     * @throws BusinessException 404 草稿不存在或不属于当前用户
     */
    public DraftVO get(Long id, Long userId) {
        return toVO(requireOwnedDraft(id, userId));
    }

    /**
     * 创建草稿，归属固定为当前登录用户。
     *
     * <p>允许所有字段为空以保存半成品：title/summary/category/videoUrl/coverUrl 去除首尾空白，
     * 正文原样保留（null 归一为空串）；contentFormat 缺省 MARKDOWN，传了则必须是 PLAIN/MARKDOWN。
     * category 不做存在性校验，正式发布时由 PostService 严格校验。</p>
     *
     * <p>配额并发：整个方法在一个事务内，先通过 {@code SELECT ... FOR UPDATE} 锁定当前用户行，
     * 再统计并插入。这样同一用户的并发创建会排队执行，后来者能看到前一个事务已提交的草稿，
     * 不会出现两个请求都读到 19 条后各自插入、突破 20 条上限的情况。锁只针对单个用户行，
     * 不影响其他用户。超过上限抛 400（BusinessException 默认码），事务回滚且不插入。</p>
     *
     * @param request 草稿内容（字段约束由 Controller 的 @Valid 负责）
     * @param userId  当前登录用户 ID（只能来自 UserContext.requireUserId()）
     * @return 创建后的草稿详情（含数据库生成的自增 ID 与实际时间）
     * @throws BusinessException 400 草稿数量已达上限，或正文格式非法（Service 兜底校验）
     */
    @Transactional(rollbackFor = Exception.class)
    public DraftVO create(DraftRequest request, Long userId) {
        // 先锁当前用户行。必须在事务内：锁在事务提交/回滚时才释放，从而串行化同一用户的配额检查
        draftMapper.lockUserForDraftQuota(userId);
        Long count = draftMapper.selectCount(new LambdaQueryWrapper<PostDraft>()
                .eq(PostDraft::getUserId, userId));
        if (count != null && count >= MAX_DRAFTS_PER_USER) {
            throw new BusinessException("草稿数量已达上限（最多 " + MAX_DRAFTS_PER_USER + " 条），请先删除不再需要的草稿");
        }

        LocalDateTime now = LocalDateTime.now();
        PostDraft draft = new PostDraft();
        // 归属只认服务端传入的登录用户 ID，绝不从请求体读取
        draft.setUserId(userId);
        draft.setTitle(trimToEmpty(request.getTitle()));
        draft.setSummary(trimToEmpty(request.getSummary()));
        // 正文只在 null 时归一为空串，非 null 原样保存：不能 trim，否则会破坏代码块缩进、Markdown 尾换行
        draft.setContent(request.getContent() == null ? "" : request.getContent());
        draft.setCategory(trimToEmpty(request.getCategory()));
        draft.setVideoUrl(trimToEmpty(request.getVideoUrl()));
        draft.setCoverUrl(trimToEmpty(request.getCoverUrl()));
        draft.setContentFormat(request.getContentFormat() == null
                ? DEFAULT_CONTENT_FORMAT
                : requireValidContentFormat(request.getContentFormat()));
        // 时间由服务端显式写入，不依赖数据库默认值，便于返回完整对象；两者初始相同
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        draftMapper.insert(draft);

        // 重新读取，使返回值（尤其时间字段）与数据库实际存储一致；正常不会为空，为空时退回内存实体
        PostDraft saved = draftMapper.selectById(draft.getId());
        return toVO(saved == null ? draft : saved);
    }

    /**
     * 保存（更新）当前用户的草稿，返回数据库中最新的草稿。
     *
     * <p><b>部分更新语义</b>：只写入请求中非 null 的字段，省略或 null 表示保留数据库原值，显式空串才会清空。
     * 这是为了适配编辑器自动保存——前端可以只提交发生变化的字段，而不会把未提交的其它内容误清空。
     * 文本字段规则同创建：title/summary/category/videoUrl/coverUrl trim，正文原样保留；
     * contentFormat 非 null 时必须是合法枚举并覆盖原值，null 时保留原值（若历史数据为空则 VO 按 MARKDOWN 返回）。</p>
     *
     * <p><b>权限</b>：先按 id 查库校验归属，不存在或非本人统一 404；实际 UPDATE 的 WHERE 再带上 user_id，
     * 防止校验后被并发删除时误更新，也保证管理员不能修改他人草稿。</p>
     *
     * <p><b>updatedAt</b>：每次都显式写入 {@code LocalDateTime.now()}，即使没有任何字段值变化也刷新，
     * 保证“点保存”后草稿列表按最近保存重排（数据库 ON UPDATE 在列值未变时不一定触发）。
     * 更新后重新 selectById 获取数据库实际存储的 updatedAt 与全部字段，而不是用内存拼装。</p>
     *
     * @param id      草稿 ID
     * @param request 本次要保存的字段（非 null 字段生效）
     * @param userId  当前登录用户 ID
     * @return 更新并重新加载后的草稿详情
     * @throws BusinessException 404 草稿不存在或不属于当前用户（含校验后被并发删除）；400 正文格式非法
     */
    @Transactional(rollbackFor = Exception.class)
    public DraftVO update(Long id, DraftRequest request, Long userId) {
        // 先做存在性与归属校验：不存在/非本人都是 404 + 同一提示，不泄露他人草稿是否存在
        requireOwnedDraft(id, userId);

        // 用 UpdateWrapper 只 set 本次显式提供的列，未提供的列不会出现在 UPDATE SET 中，因此不会被覆盖或清空。
        // 相比“读出实体改字段再 updateById”，不会把读取之后被另一个保存请求改过的其它字段用旧值覆盖回去。
        LambdaUpdateWrapper<PostDraft> wrapper = new LambdaUpdateWrapper<PostDraft>()
                .eq(PostDraft::getId, id)
                .eq(PostDraft::getUserId, userId);
        if (request.getTitle() != null) {
            wrapper.set(PostDraft::getTitle, request.getTitle().trim());
        }
        if (request.getSummary() != null) {
            wrapper.set(PostDraft::getSummary, request.getSummary().trim());
        }
        if (request.getContent() != null) {
            // 只判 null，不 trim：显式 "" 会被写入为空串，实现清空正文
            wrapper.set(PostDraft::getContent, request.getContent());
        }
        if (request.getCategory() != null) {
            wrapper.set(PostDraft::getCategory, request.getCategory().trim());
        }
        if (request.getVideoUrl() != null) {
            wrapper.set(PostDraft::getVideoUrl, request.getVideoUrl().trim());
        }
        if (request.getCoverUrl() != null) {
            wrapper.set(PostDraft::getCoverUrl, request.getCoverUrl().trim());
        }
        if (request.getContentFormat() != null) {
            wrapper.set(PostDraft::getContentFormat, requireValidContentFormat(request.getContentFormat()));
        }
        // 无论本次是否有字段值变化都刷新排序时间；由服务端生成，不接受客户端时间
        wrapper.set(PostDraft::getUpdatedAt, LocalDateTime.now());
        int updated = draftMapper.update(null, wrapper);
        if (updated == 0) {
            // 带 id + user_id 的 UPDATE 没有命中任何行：草稿已在校验后被并发删除（归属不会改变）。
            // 必须在事务内直接报 404，不能只靠下面的 selectById——MySQL 默认 REPEATABLE READ 下，
            // 本事务第一次普通 select 建立的快照可能仍能看到已被其它事务删除的旧行。
            throw new BusinessException(404, NOT_FOUND_MESSAGE);
        }

        // 重新加载，拿到数据库实际存储的时间与全部字段（本事务已持有该行的写锁，读到的是刚写入的最新值）
        PostDraft latest = draftMapper.selectById(id);
        if (latest == null || !Objects.equals(latest.getUserId(), userId)) {
            throw new BusinessException(404, NOT_FOUND_MESSAGE);
        }
        return toVO(latest);
    }

    /**
     * 物理删除当前用户自己的草稿。
     *
     * <p>不存在或不属于当前用户都返回 404 同一提示；管理员也不能删除他人草稿（草稿是私人未发布内容，
     * 不属于公开帖子的管理治理范围）。删除语句同样带 user_id 条件，防止校验后草稿被并发变更时越权删除。
     * PostDraft 没有 {@code @TableLogic}，因此这里执行真正的 DELETE，删除后不可恢复。</p>
     *
     * @param id     草稿 ID
     * @param userId 当前登录用户 ID
     * @throws BusinessException 404 草稿不存在、不属于当前用户，或在校验后被并发删除
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id, Long userId) {
        requireOwnedDraft(id, userId);
        int deleted = draftMapper.delete(new LambdaQueryWrapper<PostDraft>()
                .eq(PostDraft::getId, id)
                .eq(PostDraft::getUserId, userId));
        if (deleted == 0) {
            // 校验通过后被并发删除：仍按不存在处理，不误报成功
            throw new BusinessException(404, NOT_FOUND_MESSAGE);
        }
    }

    /**
     * 查询草稿并断言属于指定用户。不存在与非本人返回完全相同的 404 与提示，
     * 避免调用方通过状态码/提示差异判断他人草稿 ID 是否存在。
     */
    private PostDraft requireOwnedDraft(Long id, Long userId) {
        PostDraft draft = draftMapper.selectById(id);
        if (draft == null || !Objects.equals(draft.getUserId(), userId)) {
            throw new BusinessException(404, NOT_FOUND_MESSAGE);
        }
        return draft;
    }

    /**
     * 兜底校验正文格式。Controller 上的 @Pattern 已是第一道校验；这里再查一次，
     * 保证将来有其它调用方绕过 MVC 校验直接调用 Service 时也不会写入非法枚举。
     */
    private static String requireValidContentFormat(String contentFormat) {
        if (!ALLOWED_CONTENT_FORMATS.contains(contentFormat)) {
            throw new BusinessException("正文格式仅支持 PLAIN 或 MARKDOWN");
        }
        return contentFormat;
    }

    /** null 归一为空串并去除首尾空白，用于标题/摘要/分类/URL。 */
    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /** null 归一为空串，用于返回 VO 时稳定字段；不会改动已有内容的空白。 */
    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 返回给前端前把历史空格式归一为 MARKDOWN，保证 contentFormat 始终是合法枚举。 */
    private static String normalizeContentFormat(String contentFormat) {
        return contentFormat == null || contentFormat.isBlank() ? DEFAULT_CONTENT_FORMAT : contentFormat;
    }

    /** 实体转草稿详情 VO；contentFormat 可空字段的默认值已处理，防止旧数据让前端拿到 null。 */
    private DraftVO toVO(PostDraft draft) {
        return new DraftVO(
                draft.getId(),
                nullToEmpty(draft.getTitle()),
                nullToEmpty(draft.getSummary()),
                nullToEmpty(draft.getContent()),
                nullToEmpty(draft.getCategory()),
                nullToEmpty(draft.getVideoUrl()),
                nullToEmpty(draft.getCoverUrl()),
                normalizeContentFormat(draft.getContentFormat()),
                draft.getCreatedAt(),
                draft.getUpdatedAt());
    }

    /** 实体转草稿列表摘要 VO，不包含正文。 */
    private DraftSummaryVO toSummaryVO(PostDraft draft) {
        return new DraftSummaryVO(
                draft.getId(),
                nullToEmpty(draft.getTitle()),
                nullToEmpty(draft.getSummary()),
                nullToEmpty(draft.getCategory()),
                normalizeContentFormat(draft.getContentFormat()),
                draft.getCreatedAt(),
                draft.getUpdatedAt());
    }
}

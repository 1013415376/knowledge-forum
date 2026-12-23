package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.AdminCategoryVO;
import com.knowledgeforum.dto.CategoryRequest;
import com.knowledgeforum.dto.CategoryVO;
import com.knowledgeforum.entity.Category;
import com.knowledgeforum.mapper.CategoryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 数据库驱动的帖子分类服务。
 *
 * <p>“全部”只是前端选择的“不按分类筛选”，不是可发布、可编辑或可删除的持久化分类，
 * 因此不存入 forum_category 且保留名称禁止创建。公开列表按 sort_order 排序；管理操作均由
 * Controller 的 ROLE_ADMIN 规则与这里再次 requireAdmin 双重保护。</p>
 *
 * <p>帖子通过外键引用分类名：重命名由数据库级联到（包括已下架/已逻辑删除的）帖子，
 * 同时清理受影响帖子的详情缓存，否则旧 Redis 详情还会显示旧分类。只有没有任何帖子引用时
 * 才允许删除分类，且必须至少保留一个可选分类，避免发布页彻底没有可选项。
 * 分类名同时是搜索索引的 keyword 过滤字段，改名后必须逐篇通知
 * {@link PostSearchService#indexPost(Long)}；该方法会在事务提交后重新读取数据库并同步 ES，
 * 回滚时不会触发，搜索旁路失败也不会影响分类改名本身。</p>
 */
@Service
public class CategoryService {

    public static final String ALL_CATEGORY = "全部";
    private static final String DEFAULT_CREATED_EMOJI = "🏷️";
    private static final String DEFAULT_CREATED_START = "#64748b";
    private static final String DEFAULT_CREATED_END = "#94a3b8";
    private static final Pattern COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Logger log = LoggerFactory.getLogger(CategoryService.class);

    private final CategoryMapper categoryMapper;
    private final PostCacheService postCacheService;
    private final PostSearchService postSearchService;

    public CategoryService(CategoryMapper categoryMapper, PostCacheService postCacheService,
                           PostSearchService postSearchService) {
        this.categoryMapper = categoryMapper;
        this.postCacheService = postCacheService;
        this.postSearchService = postSearchService;
    }

    public List<CategoryVO> listPublic() {
        return categoryMapper.selectPublicList();
    }

    public List<AdminCategoryVO> listAdmin() {
        UserContext.requireAdmin();
        return categoryMapper.selectAdminList();
    }

    /**
     * 校验发帖/编辑时提交的分类名。调用方必须在保存前使用返回值（已去掉首尾空格），
     * 不能直接把请求字符串写入 forum_post。
     */
    public String requireAssignable(String requestedName) {
        String name = trimToEmpty(requestedName);
        if (name.isEmpty()) {
            throw new BusinessException(400, "请选择分类");
        }
        if (ALL_CATEGORY.equals(name)) {
            throw new BusinessException(400, "“全部”仅用于筛选，请选择具体分类");
        }
        if (categoryMapper.selectCount(new LambdaQueryWrapper<Category>().eq(Category::getName, name)) == 0) {
            throw new BusinessException(400, "所选分类不存在，请刷新后重新选择");
        }
        return name;
    }

    @Transactional(rollbackFor = Exception.class)
    public AdminCategoryVO create(CategoryRequest request) {
        UserContext.requireAdmin();
        Normalized normalized = normalize(request);
        ensureNameAvailable(normalized.name(), null);

        Category category = new Category();
        category.setName(normalized.name());
        category.setEmoji(normalized.emoji());
        category.setColorStart(normalized.colorStart());
        category.setColorEnd(normalized.colorEnd());
        Integer maxSort = categoryMapper.selectMaxSortOrder();
        category.setSortOrder(normalized.sortOrder() != null
                ? normalized.sortOrder() : (maxSort == null ? 1 : maxSort + 1));
        LocalDateTime now = LocalDateTime.now();
        category.setCreatedAt(now);
        category.setUpdatedAt(now);
        try {
            categoryMapper.insert(category);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(409, "分类名称已存在，请换一个名称");
        }
        return requireAdminView(category.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public AdminCategoryVO update(Long id, CategoryRequest request) {
        UserContext.requireAdmin();
        Category existing = requireExisting(id);
        Normalized normalized = normalize(request);
        ensureNameAvailable(normalized.name(), id);

        String oldName = existing.getName();
        // 先取出受影响帖子 id；重命名后按旧名称将查不到它们。
        List<Long> affectedPostIds = categoryMapper.selectPostIdsByCategory(oldName);
        existing.setName(normalized.name());
        existing.setEmoji(normalized.emoji());
        existing.setColorStart(normalized.colorStart());
        existing.setColorEnd(normalized.colorEnd());
        if (normalized.sortOrder() != null) {
            existing.setSortOrder(normalized.sortOrder());
        }
        existing.setUpdatedAt(LocalDateTime.now());
        try {
            categoryMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(409, "分类名称已存在，请换一个名称");
        }
        // 即使只改颜色或 emoji，详情缓存里的分类名称本身不变，但前端依赖分类元数据刷新；
        // 清掉引用帖的缓存可避免升级前缓存的旧结构继续被返回。
        for (Long postId : affectedPostIds) {
            postCacheService.evict(postId);
        }
        if (!oldName.equals(normalized.name())) {
            refreshSearchDocumentsAfterCategoryRename(affectedPostIds);
        }
        return requireAdminView(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        UserContext.requireAdmin();
        Category existing = requireExisting(id);
        long postCount = categoryMapper.countPostsByCategory(existing.getName());
        if (postCount > 0) {
            throw new BusinessException(409, "该分类下还有 " + postCount + " 篇帖子，请先调整或删除这些帖子");
        }
        Long total = categoryMapper.selectCount(null);
        if (total == null || total <= 1) {
            throw new BusinessException(400, "至少保留一个分类，不能删除最后一个分类");
        }
        categoryMapper.deleteById(id);
    }

    private Category requireExisting(Long id) {
        Category existing = id == null ? null : categoryMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException(404, "分类不存在");
        }
        return existing;
    }

    private AdminCategoryVO requireAdminView(Long id) {
        AdminCategoryVO view = categoryMapper.selectAdminById(id);
        if (view == null) {
            throw new BusinessException(404, "分类不存在");
        }
        return view;
    }

    private void ensureNameAvailable(String name, Long excludeId) {
        LambdaQueryWrapper<Category> query = new LambdaQueryWrapper<Category>().eq(Category::getName, name);
        if (excludeId != null) {
            query.ne(Category::getId, excludeId);
        }
        Long count = categoryMapper.selectCount(query);
        if (count != null && count > 0) {
            throw new BusinessException(409, "分类名称已存在，请换一个名称");
        }
    }

    /**
     * 分类名被数据库外键级联到帖子后，逐篇登记搜索索引刷新。
     *
     * <p>这里不直接发 ES 请求，也不自注入代理：{@link PostSearchService#indexPost(Long)} 已有事务感知，
     * 当前改名事务内调用只会注册 afterCommit；回滚不执行，提交后它再按最新数据库行重建文档。
     * 即使该调用意外抛出运行时异常，也只记录告警并继续后续帖子，不能把已经成功的分类改名回滚，
     * 缺失的文档由后续帖子写入、启动全量同步或手动重建修复。</p>
     */
    private void refreshSearchDocumentsAfterCategoryRename(List<Long> affectedPostIds) {
        for (Long postId : affectedPostIds) {
            try {
                postSearchService.indexPost(postId);
            } catch (RuntimeException e) {
                log.warn("分类改名后登记搜索索引刷新失败，postId={}（分类改名照常提交，索引待后续重建恢复）：{}",
                        postId, e.toString());
            }
        }
    }

    private Normalized normalize(CategoryRequest request) {
        if (request == null) {
            throw new BusinessException(400, "分类信息不能为空");
        }
        String name = trimToEmpty(request.getName());
        if (name.isEmpty()) {
            throw new BusinessException(400, "分类名称不能为空");
        }
        if (name.length() > 50) {
            throw new BusinessException(400, "分类名称最多 50 个字符");
        }
        if (ALL_CATEGORY.equals(name)) {
            throw new BusinessException(400, "“全部”仅用于筛选，不能作为分类名称");
        }
        String emoji = trimToEmpty(request.getEmoji());
        if (emoji.isEmpty()) {
            emoji = DEFAULT_CREATED_EMOJI;
        }
        if (emoji.length() > 16) {
            throw new BusinessException(400, "分类图标过长");
        }
        String start = normalizeColor(request.getColorStart(), DEFAULT_CREATED_START);
        String end = normalizeColor(request.getColorEnd(), DEFAULT_CREATED_END);
        Integer sort = request.getSortOrder();
        if (sort != null && (sort < 0 || sort > 9999)) {
            throw new BusinessException(400, "排序值必须在 0 到 9999 之间");
        }
        return new Normalized(name, emoji, start, end, sort);
    }

    /** Controller 的 Pattern 校验与这里互为兜底；内部调用绕过校验时仍返回合法颜色。 */
    private String normalizeColor(String value, String fallback) {
        String color = trimToEmpty(value);
        if (color.isEmpty()) {
            return fallback;
        }
        if (!COLOR.matcher(color).matches()) {
            throw new BusinessException(400, "分类颜色必须是 #RRGGBB 格式");
        }
        return color.toUpperCase(Locale.ROOT);
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private record Normalized(String name, String emoji, String colorStart, String colorEnd, Integer sortOrder) {
    }
}

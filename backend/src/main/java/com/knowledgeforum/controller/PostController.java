package com.knowledgeforum.controller;

import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.CategoryVO;
import com.knowledgeforum.dto.LikeResult;
import com.knowledgeforum.dto.PostDetailVO;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.PostRequest;
import com.knowledgeforum.service.CategoryService;
import com.knowledgeforum.service.PostService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 帖子接口：列表、分类、详情、发布、编辑、删除、点赞。
 *
 * <p>请求链路：本类位于 Controller 层（路由前缀 {@code /api/posts}），仅做参数绑定、登录态断言与
 * {@link Result} 包装；查询条件、权限校验（是否作者）、缓存与计数维护都在 {@link PostService} 中。</p>
 *
 * <p>鉴权模型：Spring Security 允许游客读取列表、分类、详情；携带有效 Bearer token 时还能获得
 * 个性化字段（如详情的 {@code liked}）。写接口只允许 ROLE_USER/ROLE_ADMIN，未登录或 token 失效能被
 * 过滤器链在进入 Controller 前直接返回 401；方法内的 {@link UserContext#requireUserId()} 是兜底，
 * 资源归属不符返回 403。管理员可以删除任意帖子，但仍不能冒充作者编辑帖子。</p>
 */
@RestController
@RequestMapping("/api/posts")
public class PostController {

    private final PostService postService;
    private final CategoryService categoryService;

    public PostController(PostService postService, CategoryService categoryService) {
        this.postService = postService;
        this.categoryService = categoryService;
    }

    /**
     * 分页查询帖子列表。
     *
     * <p>请求：{@code GET /api/posts}。鉴权：公开接口，无需登录。</p>
     *
     * @param page     页码，从 1 开始，默认 1；越界由 Service 纠正为不小于 1
     * @param size     每页条数，默认 9；越界由 Service 限制在 1-50 之间
     * @param category 分类过滤，可选；不传、空串或“全部”表示不过滤
     * @param keyword  关键字，可选；匹配标题、摘要、正文
     * @param sort     排序方式，默认 {@code latest}；支持 {@code latest}（最新）、{@code hot}（点赞/评论/浏览综合）、
     *                 {@code views}（浏览最多），其他值按 {@code latest} 处理
     * @return 统一响应；{@code data} 为分页结果 {@link PageResult}，记录为 {@link PostListVO}，已批量装配作者信息
     * @throws com.knowledgeforum.common.BusinessException 一般无业务异常；参数类型错误由全局异常处理器返回 400
     */
    @GetMapping
    public Result<PageResult<PostListVO>> list(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "9") int size,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "sort", defaultValue = "latest") String sort) {
        return Result.success(postService.list(page, size, category, keyword, sort));
    }

    /**
     * 查询“关注流”：当前登录用户关注的作者发布的公开有效帖子（未下架、未删除）。
     *
     * <p>请求：{@code GET /api/posts/following}。鉴权：必须登录且拥有 ROLE_USER；
     * {@link com.knowledgeforum.config.SecurityConfig} 对该路径单独声明 hasRole("USER")，并且排在
     * 公开的 {@code GET /api/posts/*} 通配规则之前，因此匿名请求在过滤器层就会被 401 拒绝；
     * 方法内的 {@link UserContext#requireUserId()} 作为纵深防御，也防止将来规则顺序变化后匿名调用落到 Service。</p>
     *
     * <p>语义：只返回 forum_user_follow.follower_id = 当前用户 的 followee_id 所发布的帖子，且显式排除自己的帖子；
     * 可见性、category 过滤、置顶与 sort 排序规则与首页公开列表完全一致（latest 默认 / hot / views），
     * viewCount 也取公开列表同口径的帖子表数值。无关注或没有匹配帖子时返回 records=[]、total=0、pages=0。</p>
     *
     * @param page     页码，从 1 开始，默认 1；越界由 Service 纠正为不小于 1
     * @param size     每页条数，默认 10；越界由 Service 收敛到 1-50
     * @param category 分类精确过滤，可选；不传、空串或“全部”表示不过滤
     * @param sort     排序方式，默认 latest；支持 latest（最新）、hot（点赞/评论/浏览综合）、views（浏览最多），
     *                 其他值按 latest 处理
     * @return 统一响应；{@code data} 为分页结果，记录为与公开列表同口径的 {@link PostListVO}
     */
    @GetMapping("/following")
    public Result<PageResult<PostListVO>> following(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "sort", defaultValue = "latest") String sort) {
        // 未登录（匿名）在此抛 BusinessException(401)，由全局异常处理器写成 HTTP 401 + Result JSON。
        Long userId = UserContext.requireUserId();
        return Result.success(postService.listFollowing(page, size, category, sort, userId));
    }

    /**
     * 获取可选帖子分类列表。
     *
     * <p>请求：{@code GET /api/posts/categories}。鉴权：公开接口。</p>
     *
     * @return 统一响应；{@code data} 为按 sortOrder 排序的数据库分类（id、名称、图标与渐变色）。
     *         不包含虚拟筛选项“全部”，该值只用于列表查询的 category 参数。
     */
    @GetMapping("/categories")
    public Result<List<CategoryVO>> categories() {
        return Result.success(categoryService.listPublic());
    }

    /**
     * 查看帖子详情。
     *
     * <p>请求：{@code GET /api/posts/{id}}。鉴权：公开接口；但若携带有效 token，会额外计算当前用户是否已点赞。</p>
     *
     * <p>副作用：每次访问都会在 Redis 中把该帖浏览量 +1 并标记待落库，由定时任务异步累加回数据库；
     * 返回前会把尚未落库的增量叠加到详情浏览量上，因此返回值比数据库更快反映实时热度。
     * 缓存只保存与用户无关的基础详情，当前用户的 {@code liked} 在返回前按登录态覆盖。</p>
     *
     * @param id 帖子主键，路径参数
     * @return 统一响应；{@code data} 为 {@link PostDetailVO}，含作者、正文、当前用户点赞状态与实时浏览量
     * @throws com.knowledgeforum.common.BusinessException 帖子不存在或已逻辑删除时返回 404
     */
    @GetMapping("/{id}")
    public Result<PostDetailVO> detail(@PathVariable Long id) {
        return Result.success(postService.getDetail(id));
    }

    /**
     * 发布新帖子。
     *
     * <p>请求：{@code POST /api/posts}，JSON 请求体。鉴权：必须登录，未登录返回 401。</p>
     *
     * <p>副作用：向 {@code forum_post} 插入记录（初始计数归零），作者取当前登录用户；
     * 返回刚创建的帖子详情，{@code liked} 固定为 false。</p>
     *
     * @param request 帖子内容，包含标题、摘要、正文、分类及可选的视频/封面地址；受 {@code @Valid} 约束
     * @return 统一响应；{@code data} 为新建帖子的 {@link PostDetailVO}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401；字段校验不通过由全局异常处理器返回 400
     */
    @PostMapping
    public Result<PostDetailVO> create(@Valid @RequestBody PostRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(postService.create(request, userId));
    }

    /**
     * 编辑帖子。
     *
     * <p>请求：{@code PUT /api/posts/{id}}，JSON 请求体。鉴权：必须登录，且仅帖子作者可编辑。</p>
     *
     * <p>副作用：只更新标题、摘要、正文、分类、视频/封面等内容字段，不覆盖浏览量/点赞数/评论数；
     * 随后清理 Redis 中的帖子详情缓存并重新加载最新详情。</p>
     *
     * @param id      待编辑帖子主键，路径参数
     * @param request 新的帖子内容，受 {@code @Valid} 约束
     * @return 统一响应；{@code data} 为更新后的 {@link PostDetailVO}，{@code liked} 按当前用户计算
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、帖子不存在或已删除 404、非作者 403
     */
    @PutMapping("/{id}")
    public Result<PostDetailVO> update(@PathVariable Long id, @Valid @RequestBody PostRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(postService.update(id, request, userId));
    }

    /**
     * 删除帖子（逻辑删除）。
     *
     * <p>请求：{@code DELETE /api/posts/{id}}。鉴权：必须登录，且仅帖子作者或管理员可删除。</p>
     *
     * <p>副作用：将帖子标记为已删除（{@code @TableLogic}，数据库中 {@code deleted=1} 而非物理删除），
     * 并清理帖子详情缓存。已删除的帖子在详情、评论等接口中表现为不存在。</p>
     *
     * @param id 帖子主键，路径参数
     * @return 统一响应，{@code data} 为 {@code null}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、帖子不存在或已删除 404、非作者且非管理员 403
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        postService.delete(id, userId);
        return Result.success();
    }

    /**
     * 切换当前用户对帖子的点赞状态（已赞则取消，未赞则点赞）。
     *
     * <p>请求：{@code POST /api/posts/{id}/like}，无请求体。鉴权：必须登录。</p>
     *
     * <p>副作用：在事务内同步维护 {@code forum_post_like} 点赞明细与 {@code forum_post.like_count} 计数，
     * 并清理帖子详情缓存；重复点赞依赖唯一键兜底，不会重复加计数。</p>
     *
     * @param id 帖子主键，路径参数
     * @return 统一响应；{@code data} 为 {@link LikeResult}，含切换后的点赞状态与最新点赞总数
     * @throws com.knowledgeforum.common.BusinessException 未登录 401、帖子不存在或已删除 404
     */
    @PostMapping("/{id}/like")
    public Result<LikeResult> toggleLike(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        return Result.success(postService.toggleLike(id, userId));
    }
}

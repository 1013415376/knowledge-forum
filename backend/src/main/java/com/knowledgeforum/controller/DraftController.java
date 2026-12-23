package com.knowledgeforum.controller;

import com.knowledgeforum.common.Result;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.DraftRequest;
import com.knowledgeforum.dto.DraftSummaryVO;
import com.knowledgeforum.dto.DraftVO;
import com.knowledgeforum.service.DraftService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 草稿箱接口：列表、详情、创建、保存、删除，路由前缀 {@code /api/drafts}。
 *
 * <p>请求链路：Controller 只负责参数绑定、登录态断言与 {@link Result} 包装；归属校验、字段归一化、
 * 配额控制与事务都在 {@link DraftService} 中。请求体没有 userId 字段，所有接口的归属都取当前登录者，
 * 客户端无法查看或操作他人的草稿。</p>
 *
 * <p>鉴权模型：SecurityConfig 中 {@code /api/**} 要求 ROLE_USER，所以未登录/失效 token 在过滤器链即返回 401；
 * 每个方法仍调用 {@link UserContext#requireUserId()} 作为业务层兜底（直接调用 Controller 或过滤器链调整时
 * 依然要求登录）。对已登录用户，访问不存在或不属于自己的草稿统一返回 404，而不是 403，
 * 避免通过状态码差异探测他人草稿 ID；管理员与普通用户在本接口权限相同。</p>
 *
 * <p>草稿允许不完整（标题/正文/分类都可空、分类不要求已存在），因此本接口的校验明显宽于发布接口
 * {@code POST /api/posts}。发布仍走正式接口并执行严格校验；发布成功后由前端调用本接口的 DELETE 删除草稿，
 * 本服务不提供发布逻辑，也不与帖子详情缓存/计数交互。</p>
 */
@RestController
@RequestMapping("/api/drafts")
public class DraftController {

    private final DraftService draftService;

    public DraftController(DraftService draftService) {
        this.draftService = draftService;
    }

    /**
     * 查询当前登录用户的草稿列表（摘要，不含正文）。
     *
     * <p>请求：{@code GET /api/drafts}。鉴权：必须登录。</p>
     *
     * @return 统一响应；{@code data} 为 {@link DraftSummaryVO} 列表，按 updatedAt 倒序、id 倒序，最多 100 条；
     *         只包含当前用户的草稿，没有草稿时为空数组
     */
    @GetMapping
    public Result<List<DraftSummaryVO>> list() {
        Long userId = UserContext.requireUserId();
        return Result.success(draftService.list(userId));
    }

    /**
     * 创建草稿（允许所有字段为空，用于保存半成品或新建空白草稿）。
     *
     * <p>请求：{@code POST /api/drafts}，JSON 请求体。鉴权：必须登录。</p>
     *
     * <p>副作用：在 forum_post_draft 插入一条归属于当前用户的记录；每次保存的 updatedAt 由服务端生成。
     * 每用户最多 20 条，超限返回 400。title/summary/category/videoUrl/coverUrl 会 trim，content 原样保留，
     * 缺省 contentFormat 为 MARKDOWN。</p>
     *
     * @param request 草稿内容，所有字段可空；受 {@code @Valid} 约束（长度上限、格式枚举）
     * @return 统一响应；{@code data} 为新建草稿的 {@link DraftVO}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401；草稿数量超限 400
     */
    @PostMapping
    public Result<DraftVO> create(@Valid @RequestBody DraftRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(draftService.create(request, userId));
    }

    /**
     * 查看当前用户自己的某条草稿（含完整正文）。
     *
     * <p>请求：{@code GET /api/drafts/{id}}。鉴权：必须登录，且仅草稿所有者可读。</p>
     *
     * @param id 草稿主键，路径参数
     * @return 统一响应；{@code data} 为 {@link DraftVO}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401；不存在或非本人 404（同一提示，不泄露归属）
     */
    @GetMapping("/{id}")
    public Result<DraftVO> detail(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        return Result.success(draftService.get(id, userId));
    }

    /**
     * 保存当前用户自己的草稿（部分更新）。
     *
     * <p>请求：{@code PUT /api/drafts/{id}}，JSON 请求体。鉴权：必须登录，且仅草稿所有者可写。</p>
     *
     * <p>语义：只更新请求中非 null 的字段；省略或 null 保留原值，显式空串清空该文本字段。
     * 因此编辑器自动保存可只提交变更字段。contentFormat 省略/ null 保留原值，非 null 必须是 PLAIN/MARKDOWN。
     * 即使没有任何字段值变化，updatedAt 也会刷新，使该草稿排到列表最前。</p>
     *
     * @param id      待保存草稿主键，路径参数
     * @param request 本次要保存的字段，受 {@code @Valid} 约束
     * @return 统一响应；{@code data} 为重新加载后的最新 {@link DraftVO}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401；不存在或非本人 404（同一提示）
     */
    @PutMapping("/{id}")
    public Result<DraftVO> update(@PathVariable Long id, @Valid @RequestBody DraftRequest request) {
        Long userId = UserContext.requireUserId();
        return Result.success(draftService.update(id, request, userId));
    }

    /**
     * 删除当前用户自己的草稿（物理删除，不可恢复）。
     *
     * <p>请求：{@code DELETE /api/drafts/{id}}。鉴权：必须登录，且仅草稿所有者可删；管理员无例外。</p>
     *
     * <p>前端在正式发布接口成功后可调用本接口清理已发布草稿；本接口不做发布或校验帖子内容。</p>
     *
     * @param id 草稿主键，路径参数
     * @return 统一响应，{@code data} 为 {@code null}
     * @throws com.knowledgeforum.common.BusinessException 未登录 401；不存在或非本人 404（同一提示）
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long userId = UserContext.requireUserId();
        draftService.delete(id, userId);
        return Result.success();
    }
}

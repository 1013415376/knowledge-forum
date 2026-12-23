package com.knowledgeforum.service;

import com.knowledgeforum.config.RedisCacheConfig;
import com.knowledgeforum.dto.PostDetailVO;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

/**
 * 帖子详情缓存服务（独立 Bean，避免 Spring AOP 自调用导致缓存注解失效）。
 *
 * <p>职责：封装帖子详情的缓存读取、缓存清理，以及 Post/User 到列表、详情 VO 的转换。
 *
 * <p>缓存要点：
 * <ul>
 *   <li>缓存名 {@link RedisCacheConfig#POST_DETAIL_CACHE}（"postDetail"），key 为帖子 id；
 *       由 RedisCacheConfig 统一配置为 30 分钟 TTL、JSON 序列化、不缓存 null。</li>
 *   <li>缓存内容是与当前用户无关的基础详情：liked 固定为 false，viewCount 是数据库中的基础值；
 *       Redis 中尚未落库的浏览量增量由 PostService 返回前叠加，liked 由 PostService 按当前用户覆盖。</li>
 *   <li>任何会改变详情或计数的操作（编辑/删除/点赞/评论/浏览量落库）都必须调用 {@link #evict(Long)}，
 *       否则下一次读取会拿到旧详情（含旧计数）。</li>
 * </ul>
 *
 * <p>本类不做登录/作者权限校验，只负责读取与转换；权限校验与写库由 PostService、CommentService 等调用方负责。
 */
@Service
public class PostCacheService {

    private final PostMapper postMapper;
    private final UserMapper userMapper;

    public PostCacheService(PostMapper postMapper, UserMapper userMapper) {
        this.postMapper = postMapper;
        this.userMapper = userMapper;
    }

    /**
     * 从缓存或数据库获取帖子基础详情。
     *
     * <p>缓存命中直接返回；未命中时查询 forum_post（逻辑删除的帖子查不到）与作者 forum_user，
     * 转换为 liked=false 的详情。已下架帖子与不存在/已删除一样返回 null，防止脏缓存绕过下架；
     * 由于 {@code unless = "#result == null"}
     * 且全局禁用了缓存 null，不会把空结果写入缓存，避免删除后长期命中空缓存。
     *
     * @param postId 帖子 id，允许为 null（直接返回 null）
     * @return 基础详情（liked=false、viewCount 为数据库值）；不存在返回 null
     */
    @Cacheable(cacheNames = RedisCacheConfig.POST_DETAIL_CACHE, key = "#postId", unless = "#result == null")
    public PostDetailVO getPostDetail(Long postId) {
        if (postId == null) {
            return null;
        }
        Post post = postMapper.selectById(postId);
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            return null;
        }
        User author = userMapper.selectById(post.getUserId());
        return toDetailVO(post, UserVO.from(author));
    }

    /**
     * 清理指定帖子的详情缓存。
     *
     * <p>仅用于触发 {@code @CacheEvict} 删除 Redis 中对应的缓存 key，方法体无业务逻辑；
     * 即使缓存 key 不存在也安全。
     *
     * @param postId 帖子 id
     */
    @CacheEvict(cacheNames = RedisCacheConfig.POST_DETAIL_CACHE, key = "#postId")
    public void evict(Long postId) {
        // 仅用于触发缓存清理
    }

    /**
     * 将帖子实体转换为列表 VO。
     *
     * <p>摘要为空时由正文前 120 个字符兜底；作者缺失时使用 {@link #unknownAuthor()}；
     * 各计数字段为 null 时按 0 处理。列表 VO 不包含正文。
     *
     * @param post   帖子实体
     * @param author 作者信息，可为 null
     * @return 列表项 VO
     */
    public static PostListVO toListVO(Post post, UserVO author) {
        PostListVO vo = new PostListVO();
        fillBase(vo, post, author);
        return vo;
    }

    /**
     * 将帖子实体转换为详情 VO。
     *
     * <p>在列表字段基础上补充正文；liked 固定为 false，因为该对象会进入缓存且必须与当前用户无关，
     * 实际点赞状态由调用方覆盖。
     *
     * @param post   帖子实体
     * @param author 作者信息，可为 null
     * @return 详情 VO（不含当前用户的点赞状态）
     */
    public static PostDetailVO toDetailVO(Post post, UserVO author) {
        PostDetailVO vo = new PostDetailVO();
        fillBase(vo, post, author);
        vo.setContent(post.getContent() == null ? "" : post.getContent());
        vo.setLiked(Boolean.FALSE);
        return vo;
    }

    /**
     * 生成帖子摘要：summary 非空白时直接使用，否则截取去除首尾空白后的正文前 120 个字符；
     * 正文为 null 时返回空字符串。
     *
     * @param summary 原始摘要，可为 null/空白
     * @param content 正文，可为 null
     * @return 用于展示的摘要
     */
    public static String resolveSummary(String summary, String content) {
        return resolveSummary(summary, content, null);
    }

    /**
     * Markdown 正文会自动生成列表摘要，但卡片只展示纯文本；这里只移除常见标记与代码块，
     * 不解析 HTML（正文渲染端的 DOMPurify 才是安全边界）。显式填写的摘要始终原样优先。
     */
    public static String resolveSummary(String summary, String content, String contentFormat) {
        if (summary != null && !summary.isBlank()) {
            return summary;
        }
        if (content == null) {
            return "";
        }
        String text = content.trim();
        if ("MARKDOWN".equalsIgnoreCase(contentFormat)) {
            text = markdownToPlainText(text);
        }
        return text.length() > 120 ? text.substring(0, 120) : text;
    }

    private static String markdownToPlainText(String markdown) {
        return markdown
                .replaceAll("(?s)```.*?```", " ")
                .replaceAll("(?s)~~~.*?~~~", " ")
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                .replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "")
                .replaceAll("(?m)^\\s{0,3}>\\s?", "")
                .replaceAll("(?m)^\\s*[-*+]\\s+", "")
                .replaceAll("(?m)^\\s*\\d+[.)]\\s+", "")
                .replaceAll("(?m)^\\s*(?:[-*_]\\s*){3,}$", " ")
                .replaceAll("`([^`]+)`", "$1")
                .replaceAll("(\\*\\*|__)(.*?)\\1", "$2")
                .replaceAll("(?<!\\*)\\*([^*]+)\\*(?!\\*)", "$1")
                .replaceAll("~~([^~]+)~~", "$1")
                .replace('|', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * 作者缺失（用户记录已删除或查不到）时的兜底展示信息：“未知用户”、空头像与空简介。
     *
     * @return 兜底的 UserVO
     */
    public static UserVO unknownAuthor() {
        UserVO user = new UserVO();
        user.setUsername("unknown");
        user.setNickname("未知用户");
        user.setAvatar("");
        user.setBio("");
        return user;
    }

    /**
     * 填充列表与详情共用的基础字段：标题、摘要（自动兜底）、分类、封面/视频地址、作者（自动兜底）
     * 与各项计数（null 转 0）。
     */
    private static void fillBase(PostListVO vo, Post post, UserVO author) {
        vo.setId(post.getId());
        vo.setTitle(post.getTitle());
        vo.setSummary(resolveSummary(post.getSummary(), post.getContent(), post.getContentFormat()));
        vo.setCategory(post.getCategory());
        vo.setCoverUrl(post.getCoverUrl() == null ? "" : post.getCoverUrl());
        vo.setVideoUrl(post.getVideoUrl() == null ? "" : post.getVideoUrl());
        vo.setAuthor(author == null ? unknownAuthor() : author);
        vo.setViewCount(post.getViewCount() == null ? 0 : post.getViewCount());
        vo.setLikeCount(post.getLikeCount() == null ? 0 : post.getLikeCount());
        vo.setCommentCount(post.getCommentCount() == null ? 0 : post.getCommentCount());
        // 旧版 Redis 详情可能缺少 pinned 字段，反序列化为 null 时等价于未置顶。
        vo.setPinned(Boolean.TRUE.equals(post.getPinned()));
        // 未回填格式的历史记录按纯文本处理，绝不能把代码/尖括号当 Markdown 或 HTML 执行。
        vo.setContentFormat("MARKDOWN".equals(post.getContentFormat()) ? "MARKDOWN" : "PLAIN");
        vo.setCreatedAt(post.getCreatedAt());
    }
}

package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.dto.FavoriteResultVO;
import com.knowledgeforum.dto.FollowResultVO;
import com.knowledgeforum.dto.PostListVO;
import com.knowledgeforum.dto.ProfileUpdateRequest;
import com.knowledgeforum.dto.ReadingHistoryVO;
import com.knowledgeforum.dto.UserCommentVO;
import com.knowledgeforum.dto.UserProfileVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Comment;
import com.knowledgeforum.entity.Favorite;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.PostLike;
import com.knowledgeforum.entity.ReadingHistory;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.entity.UserFollow;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.FavoriteMapper;
import com.knowledgeforum.mapper.PostLikeMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.ReadingHistoryMapper;
import com.knowledgeforum.mapper.UserFollowMapper;
import com.knowledgeforum.mapper.UserMapper;
import com.knowledgeforum.mapper.UserRoleMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 用户社交纵切服务：个人资料、关注关系、帖子收藏、阅读历史，以及“我的内容”聚合查询。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li><b>计数不落冗余列</b>：粉丝数、关注数、收藏数、获赞数全部通过实时 COUNT/SUM 查询得出，
 *       不存在“关系表与计数列不一致”的问题；获赞数只统计作者仍可见（非 hidden、未删除）的帖子。</li>
 *   <li><b>切换操作串行化</b>：关注、收藏都是“有则删、无则插”的读改写流程。事务内先对当前操作者的
 *       forum_user 行加排他锁（SELECT ... FOR UPDATE），使同一用户的并发切换排队执行，
 *       避免两次并发点击交错后得到不确定的最终状态；不同用户之间互不阻塞。</li>
 *   <li><b>唯一键兜底</b>：关系写入使用 INSERT IGNORE，命中唯一键时静默返回 0，不把重复键异常抛给前端；
 *       即便存在绕过锁的写入路径，也不会产生重复行。</li>
 *   <li><b>可见性是列表的统一前提</b>：任何面向他人的帖子/评论/点赞/收藏/历史列表，
 *       都要求帖子未下架（hidden=false）且未逻辑删除（deleted=0，由 MyBatis-Plus 逻辑删除插件自动附加）。</li>
 *   <li><b>批量装配避免 N+1</b>：作者、帖子标题等关联信息一次性 selectBatchIds 查询后在内存中按 id 组装。</li>
 * </ul>
 */
@Slf4j
@Service
public class UserSocialService {

    /** 普通列表每页最大条数 */
    private static final int MAX_PAGE_SIZE = 50;

    /** 阅读历史每页最大条数（历史条目通常更多，单独放宽到 100） */
    private static final int MAX_HISTORY_PAGE_SIZE = 100;

    /** 昵称最大长度，与 ProfileUpdateRequest 的 @Size(max = 50) 保持一致 */
    private static final int MAX_NICKNAME_LENGTH = 50;

    /** 简介与头像地址最大长度，与 ProfileUpdateRequest 的 @Size(max = 255) 保持一致 */
    private static final int MAX_TEXT_LENGTH = 255;

    /** 站内头像路径前缀：只允许上传接口产出的 /uploads/ 路径 */
    private static final String UPLOADS_PREFIX = "/uploads/";

    /**
     * “仍对外可见的帖子”子查询：未下架且未逻辑删除。
     *
     * <p>这里直接写 SQL 而不是依赖 {@code @TableLogic}，因为 {@code inSql} 拼接的是原生片段，
     * 不会经过实体逻辑删除的条件注入。片段为常量，不含任何用户输入，不存在注入风险。</p>
     */
    private static final String VISIBLE_POST_IDS_SQL =
            "SELECT id FROM forum_post WHERE deleted = 0 AND hidden = 0";

    /**
     * 允许的外部头像地址：http/https 协议、合法 URL 字符集（不含空白、引号、尖括号等）。
     * 协议头大小写不敏感；{@code javascript:}、{@code data:}、协议相对的 {@code //host} 都不会匹配。
     */
    private static final Pattern HTTP_URL_PATTERN = Pattern.compile(
            "^https?://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%\\-]+$", Pattern.CASE_INSENSITIVE);

    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final PostMapper postMapper;
    private final PostLikeMapper postLikeMapper;
    private final CommentMapper commentMapper;
    private final FavoriteMapper favoriteMapper;
    private final UserFollowMapper userFollowMapper;
    private final ReadingHistoryMapper readingHistoryMapper;
    private final NotificationService notificationService;

    public UserSocialService(UserMapper userMapper, UserRoleMapper userRoleMapper, PostMapper postMapper,
                             PostLikeMapper postLikeMapper, CommentMapper commentMapper,
                             FavoriteMapper favoriteMapper, UserFollowMapper userFollowMapper,
                             ReadingHistoryMapper readingHistoryMapper,
                             NotificationService notificationService) {
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.postMapper = postMapper;
        this.postLikeMapper = postLikeMapper;
        this.commentMapper = commentMapper;
        this.favoriteMapper = favoriteMapper;
        this.userFollowMapper = userFollowMapper;
        this.readingHistoryMapper = readingHistoryMapper;
        this.notificationService = notificationService;
    }

    // ------------------------------------------------------------------ 个人资料

    /**
     * 查询指定用户的公开资料页。
     *
     * <p>匿名访问（viewerId 为 null）时 following 与 self 恒为 false；角色列表只对本人返回，
     * 避免向其他用户暴露权限信息。用户不存在（含已删除）时抛 404。</p>
     *
     * @param userId   资料页主人的用户 ID
     * @param viewerId 当前登录用户 ID，可为 null（匿名）
     * @return 资料页视图
     */
    public UserProfileVO getUserProfile(Long userId, Long viewerId) {
        User user = requireExistingUser(userId);
        return buildProfile(user, viewerId);
    }

    /**
     * 查询当前登录用户自己的资料（self=true，并附带角色列表）。
     *
     * @param userId 当前登录用户 ID
     * @return 当前用户的资料页视图
     */
    public UserProfileVO getMyProfile(Long userId) {
        requireLogin(userId);
        return buildProfile(requireExistingUser(userId), userId);
    }

    /**
     * 修改当前用户的公开资料（昵称、简介、头像），并返回更新后的完整资料页。
     *
     * <p>权限边界：只更新这三列，请求体中的其他内容一律忽略；用户名、角色、计数等均不会被客户端影响。
     * 校验顺序：先 trim 再做非空/长度判断（避免纯空白昵称或首尾空白绕过校验），
     * 头像只接受 http(s):// 或站内 /uploads/ 路径，拒绝 javascript:、data:、路径穿越等危险值。</p>
     *
     * @param userId  当前登录用户 ID
     * @param request 资料修改请求
     * @return 更新后的资料页视图
     */
    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateMyProfile(Long userId, ProfileUpdateRequest request) {
        requireLogin(userId);
        if (request == null) {
            throw new BusinessException(400, "请求体不能为空");
        }

        String nickname = request.getNickname() == null ? "" : request.getNickname().trim();
        if (nickname.isEmpty()) {
            throw new BusinessException(400, "昵称不能为空");
        }
        if (nickname.length() > MAX_NICKNAME_LENGTH) {
            throw new BusinessException(400, "昵称不能超过 " + MAX_NICKNAME_LENGTH + " 个字符");
        }

        String bio = trimToEmpty(request.getBio());
        if (bio.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "简介不能超过 " + MAX_TEXT_LENGTH + " 个字符");
        }

        String avatar = trimToEmpty(request.getAvatar());
        if (avatar.length() > MAX_TEXT_LENGTH) {
            throw new BusinessException(400, "头像地址不能超过 " + MAX_TEXT_LENGTH + " 个字符");
        }
        if (!avatar.isEmpty() && !isAllowedAvatar(avatar)) {
            throw new BusinessException(400, "头像地址仅支持 http(s):// 开头的链接或站内 /uploads/ 路径");
        }

        // 先确认账号仍存在（已删除/不存在的账号不应能更新资料）
        requireExistingUser(userId);

        // MyBatis-Plus 的 updateById 默认忽略 null 字段，这里显式构造只含 id 与三个可改字段的实体：
        // 即使将来 User 实体新增了字段，也不会被本次请求意外改动；空字符串（清空 bio/avatar）会被正常写入。
        User update = new User();
        update.setId(userId);
        update.setNickname(nickname);
        update.setBio(bio);
        update.setAvatar(avatar);
        userMapper.updateById(update);

        return buildProfile(requireExistingUser(userId), userId);
    }

    /**
     * 组装资料页：公开 UserVO + 四项实时统计 + 与访问者的关系。
     *
     * @param user     已确认存在的用户实体
     * @param viewerId 当前访问者 ID，可为 null
     * @return 资料页视图
     */
    private UserProfileVO buildProfile(User user, Long viewerId) {
        Long userId = user.getId();
        UserVO userVO = UserVO.from(user);
        boolean self = viewerId != null && viewerId.equals(userId);
        if (self) {
            // 角色只回填给本人：资料页对外只展示 UserVO 的公开字段。
            List<String> roles = userRoleMapper.selectRoleCodesByUserId(userId);
            userVO.setRoles(roles == null ? Collections.emptyList() : roles);
        }

        long postCount = countVisiblePostsByUser(userId);
        long followerCount = countFollowers(userId);
        long followingCount = countFollowing(userId);
        long receivedLikeCount = sumReceivedLikes(userId);
        boolean following = !self && isFollowing(viewerId, userId);

        return new UserProfileVO(userVO, postCount, followerCount, followingCount,
                receivedLikeCount, following, self);
    }

    /** 该用户未下架、未删除的帖子数。 */
    private long countVisiblePostsByUser(Long userId) {
        Long count = postMapper.selectCount(new LambdaQueryWrapper<Post>()
                .eq(Post::getUserId, userId)
                .eq(Post::getHidden, false));
        return count == null ? 0L : count;
    }

    /**
     * 该用户收到的点赞总数：其未删除、未下架帖子的 likeCount 之和。
     *
     * <p>不在应用层把帖子全部取出来再累加，而是下推为一条 SUM 聚合 SQL；
     * 逻辑删除条件（deleted=0）由 MyBatis-Plus 自动附加，聚合列为空时 COALESCE 兜底为 0。</p>
     */
    private long sumReceivedLikes(Long userId) {
        QueryWrapper<Post> wrapper = new QueryWrapper<>();
        wrapper.select("COALESCE(SUM(like_count), 0)")
                .eq("user_id", userId)
                .eq("hidden", false);
        List<Object> sums = postMapper.selectObjs(wrapper);
        if (sums == null || sums.isEmpty() || sums.get(0) == null) {
            return 0L;
        }
        return ((Number) sums.get(0)).longValue();
    }

    // ------------------------------------------------------------------ 关注关系

    /**
     * 分页查询某用户的粉丝列表，按关注时间倒序。
     *
     * @param userId 目标用户 ID（被关注者）
     * @param page   页码，从 1 开始，非法值按 1 处理
     * @param size   每页条数，收敛到 1..50
     * @return 粉丝的公开信息分页
     */
    public PageResult<UserVO> listFollowers(Long userId, int page, int size) {
        return pageFollowUsers(userId, page, size, true);
    }

    /**
     * 分页查询某用户关注的人，按关注时间倒序。
     *
     * @param userId 目标用户 ID（关注者）
     * @param page   页码，从 1 开始，非法值按 1 处理
     * @param size   每页条数，收敛到 1..50
     * @return 被关注用户的公开信息分页
     */
    public PageResult<UserVO> listFollowing(Long userId, int page, int size) {
        return pageFollowUsers(userId, page, size, false);
    }

    /**
     * 粉丝/关注列表的统一分页实现。
     *
     * @param userId    目标用户 ID，必须先校验存在（否则 404）
     * @param page      页码
     * @param size      每页条数
     * @param followers true=查粉丝（我是被关注者）；false=查关注（我是关注者）
     */
    private PageResult<UserVO> pageFollowUsers(Long userId, int page, int size, boolean followers) {
        requireExistingUser(userId);
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_PAGE_SIZE);

        LambdaQueryWrapper<UserFollow> countWrapper = new LambdaQueryWrapper<UserFollow>();
        applyFollowListFilter(countWrapper, userId, followers);
        Long totalObj = userFollowMapper.selectCount(countWrapper);
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<UserVO>emptyList(), total, safePage, safeSize);
        }

        LambdaQueryWrapper<UserFollow> listWrapper = new LambdaQueryWrapper<UserFollow>();
        applyFollowListFilter(listWrapper, userId, followers);
        listWrapper.orderByDesc(UserFollow::getCreatedAt)
                .orderByDesc(UserFollow::getId)
                .last(limitClause(safePage, safeSize));
        List<UserFollow> relations = userFollowMapper.selectList(listWrapper);

        // 关注时间倒序遍历关系行，按关系顺序映射对方用户；一次性批量取用户，避免逐条查询。
        List<Long> targetIds = new ArrayList<>(relations.size());
        for (UserFollow relation : relations) {
            Long targetId = followers ? relation.getFollowerId() : relation.getFolloweeId();
            if (targetId != null) {
                targetIds.add(targetId);
            }
        }
        Map<Long, UserVO> users = loadUserVOs(new HashSet<>(targetIds));
        List<UserVO> records = new ArrayList<>(relations.size());
        for (Long targetId : targetIds) {
            UserVO vo = users.get(targetId);
            // 极端情况（用户行已被物理删除）下仍保持关系条数一致，用统一的未知用户占位。
            records.add(vo == null ? PostCacheService.unknownAuthor() : vo);
        }
        return new PageResult<>(records, total, safePage, safeSize);
    }

    /** 注入粉丝/关注列表的过滤条件；计数与取列表共用，保证两者口径一致。 */
    private void applyFollowListFilter(LambdaQueryWrapper<UserFollow> wrapper, Long userId, boolean followers) {
        if (followers) {
            wrapper.eq(UserFollow::getFolloweeId, userId);
        } else {
            wrapper.eq(UserFollow::getFollowerId, userId);
        }
    }

    /**
     * 当前登录者是否已关注目标用户。任一参数为空、或自己与自己比较时返回 false（不抛异常，
     * 便于公开资料页在匿名场景直接调用）。
     *
     * @param followerId 关注者（当前登录用户）ID
     * @param followeeId 被关注者 ID
     * @return 是否已关注
     */
    public boolean isFollowing(Long followerId, Long followeeId) {
        if (followerId == null || followeeId == null || followerId.equals(followeeId)) {
            return false;
        }
        Long count = userFollowMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, followerId)
                .eq(UserFollow::getFolloweeId, followeeId));
        return count != null && count > 0;
    }

    /**
     * 切换当前用户对目标用户的关注状态。
     *
     * <p>权限与校验：未登录 401；关注自己 400；目标用户不存在 404。
     * 事务内先锁操作者用户行，串行化同一用户的并发切换；随后删除关系行，删掉了说明原来是已关注（取消成功），
     * 没删掉则用 INSERT IGNORE 新增（关注成功）。只有真正新增了关系行（影响行数=1）才发送关注通知；
     * 取消关注时撤回该关注者此前触发的 FOLLOW 通知（未读与已读一并撤回），与取消点赞撤回 LIKE 通知一致，
     * 避免“已取关却仍显示对方关注了你”以及反复关注累计多条未读。粉丝数在事务内实时 COUNT，返回操作后的准确值。</p>
     *
     * @param targetUserId 被关注/取消关注的用户 ID
     * @param followerId   当前登录用户 ID（关注者）
     * @return 操作后的关注状态与目标用户的粉丝数
     */
    @Transactional(rollbackFor = Exception.class)
    public FollowResultVO toggleFollow(Long targetUserId, Long followerId) {
        requireLogin(followerId);
        if (targetUserId == null) {
            throw new BusinessException(404, "用户不存在");
        }
        if (followerId.equals(targetUserId)) {
            throw new BusinessException(400, "不能关注自己");
        }
        requireExistingUser(targetUserId);

        // 用操作者自己的用户行作为互斥点：同一用户并发的关注/取关会在此串行，事务结束自动释放。
        Long locked = userFollowMapper.lockUserRow(followerId);
        if (locked == null) {
            throw new BusinessException(401, "请先登录");
        }

        int deleted = userFollowMapper.delete(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, followerId)
                .eq(UserFollow::getFolloweeId, targetUserId));
        boolean following;
        if (deleted > 0) {
            // 原关系存在，本次为取消关注
            following = false;
            // 关系已解除，关注通知随之失效；NotificationService 内部吞掉异常，不会影响取关事务。
            notificationService.removeFollowNotification(targetUserId, followerId);
        } else {
            // 原关系不存在，本次为新增关注；唯一键 + INSERT IGNORE 吸收任何重复写入
            int inserted = userFollowMapper.insertIgnore(followerId, targetUserId, LocalDateTime.now());
            following = true;
            if (inserted == 1) {
                // 通知发生在新增关注时；NotificationService 内部已自行捕获异常，不会影响关注事务。
                notificationService.notifyFollow(targetUserId, followerId);
            }
        }
        return new FollowResultVO(following, countFollowers(targetUserId));
    }

    /** 某用户的粉丝数（实时 COUNT）。 */
    private long countFollowers(Long userId) {
        Long count = userFollowMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFolloweeId, userId));
        return count == null ? 0L : count;
    }

    /** 某用户关注的人数（实时 COUNT）。 */
    private long countFollowing(Long userId) {
        Long count = userFollowMapper.selectCount(new LambdaQueryWrapper<UserFollow>()
                .eq(UserFollow::getFollowerId, userId));
        return count == null ? 0L : count;
    }

    // ------------------------------------------------------------------ 收藏

    /**
     * 切换当前用户对某帖子的收藏状态。
     *
     * <p>权限与可见性：仅可操作存在的、未下架、未删除的帖子（selectById 自动过滤 deleted，
     * 再判断 hidden），不存在或不可见统一返回 404，避免泄露被下架帖子的存在。
     * 事务内先锁操作者用户行串行化同一用户的并发切换，再删除/插入收藏关系；
     * INSERT IGNORE 吸收唯一键冲突。返回的收藏总数是同事务内实时 COUNT 的结果，
     * 能立即看到本次操作的增减。</p>
     *
     * @param postId 帖子 ID
     * @param userId 当前登录用户 ID
     * @return 操作后的收藏状态与该帖子的收藏总数
     */
    @Transactional(rollbackFor = Exception.class)
    public FavoriteResultVO toggleFavorite(Long postId, Long userId) {
        requireLogin(userId);
        Post post = postId == null ? null : postMapper.selectById(postId);
        if (post == null || Boolean.TRUE.equals(post.getHidden())) {
            throw new BusinessException(404, "帖子不存在或已被下架");
        }

        // 锁当前用户行，保证同一用户并发收藏/取消收藏串行，避免状态互相抵消。
        Long locked = favoriteMapper.lockUserRow(userId);
        if (locked == null) {
            throw new BusinessException(401, "请先登录");
        }

        int deleted = favoriteMapper.delete(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .eq(Favorite::getPostId, postId));
        boolean favorited;
        if (deleted > 0) {
            favorited = false;
        } else {
            favoriteMapper.insertIgnore(userId, postId, LocalDateTime.now());
            favorited = true;
        }
        return new FavoriteResultVO(favorited, favoriteCount(postId));
    }

    /**
     * 当前用户是否已收藏该帖子。任一参数为空时安全返回 false。
     * 供帖子详情装配个性化字段使用；收藏关系与帖子可见性无关，详情入口已先校验可见性。
     *
     * @param postId 帖子 ID，可为 null
     * @param userId 当前登录用户 ID，可为 null（匿名）
     * @return 是否已收藏
     */
    public boolean isFavorited(Long postId, Long userId) {
        if (postId == null || userId == null) {
            return false;
        }
        Long count = favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getPostId, postId)
                .eq(Favorite::getUserId, userId));
        return count != null && count > 0;
    }

    /**
     * 某帖子的收藏总数，实时 COUNT，postId 为空时返回 0。
     *
     * @param postId 帖子 ID，可为 null
     * @return 收藏总数
     */
    public long favoriteCount(Long postId) {
        if (postId == null) {
            return 0L;
        }
        Long count = favoriteMapper.selectCount(new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getPostId, postId));
        return count == null ? 0L : count;
    }

    // ------------------------------------------------------------------ 阅读历史（供 PostService 集成）

    /**
     * 记录一次阅读：登录用户打开帖子详情时 upsert 阅读历史并刷新最近阅读时间。
     *
     * <p>幂等与并发：依靠唯一键 (user_id, post_id) + {@code INSERT ... ON DUPLICATE KEY UPDATE}
     * 在数据库内原子完成，重复打开只更新时间、不新增行；并发首次打开也不会抛重复键异常。
     * 匿名用户（userId 为 null）直接忽略。</p>
     *
     * <p>失败策略：阅读历史属于详情接口的附属副作用，写历史失败不应让用户看不到帖子详情。
     * 因此这里只记录告警并吞掉数据库访问异常（不向外抛，避免调用方事务被异常穿透）。</p>
     *
     * @param postId 帖子 ID，可为 null
     * @param userId 当前登录用户 ID；匿名时为 null
     */
    public void recordView(Long postId, Long userId) {
        if (postId == null || userId == null) {
            return;
        }
        try {
            readingHistoryMapper.upsertView(userId, postId);
        } catch (DataAccessException e) {
            log.warn("记录阅读历史失败 postId={}, userId={}: {}", postId, userId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 帖子列表（我的/指定用户的）

    /**
     * 分页查询指定用户发布的可见帖子（未下架、未删除），置顶优先，其后按发布时间倒序、id 倒序。
     *
     * @param userId 作者用户 ID；不存在时 404
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..50
     * @return 帖子列表分页
     */
    public PageResult<PostListVO> listUserPosts(Long userId, int page, int size) {
        requireExistingUser(userId);
        return pageUserPosts(userId, page, size);
    }

    /**
     * 分页查询当前用户发布的可见帖子（“我的帖子”），排序规则与公开的作者帖子列表一致。
     *
     * @param userId 当前登录用户 ID
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..50
     * @return 帖子列表分页
     */
    public PageResult<PostListVO> listMyPosts(Long userId, int page, int size) {
        requireLogin(userId);
        return pageUserPosts(userId, page, size);
    }

    /**
     * 某作者可见帖子的统一分页实现。
     *
     * <p>先 COUNT 再手写 LIMIT 取当前页，排序：pinned DESC, created_at DESC, id DESC。
     * 注意不可以把 pinned=true 的“下架帖”带出来——hidden=false 与逻辑删除条件始终生效。
     * 列表转换复用 PostCacheService.toListVO，作者信息批量加载。</p>
     */
    private PageResult<PostListVO> pageUserPosts(Long userId, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_PAGE_SIZE);

        Long totalObj = postMapper.selectCount(new LambdaQueryWrapper<Post>()
                .eq(Post::getUserId, userId)
                .eq(Post::getHidden, false));
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<PostListVO>emptyList(), total, safePage, safeSize);
        }

        List<Post> posts = postMapper.selectList(new LambdaQueryWrapper<Post>()
                .eq(Post::getUserId, userId)
                .eq(Post::getHidden, false)
                .orderByDesc(Post::getPinned)
                .orderByDesc(Post::getCreatedAt)
                .orderByDesc(Post::getId)
                .last(limitClause(safePage, safeSize)));
        return new PageResult<>(toPostListVOs(posts), total, safePage, safeSize);
    }

    // ------------------------------------------------------------------ 我的内容

    /**
     * 分页查询“我的评论”：当前用户未逻辑删除的评论，且所属帖子仍可见（未下架、未删除）。
     * 按评论时间倒序（同一时间按 id 倒序稳定排序）。
     *
     * @param userId 当前登录用户 ID
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..50
     * @return 评论列表分页，附所属帖子标题
     */
    public PageResult<UserCommentVO> listMyComments(Long userId, int page, int size) {
        requireLogin(userId);
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_PAGE_SIZE);

        Long totalObj = commentMapper.selectCount(myCommentsWrapper(userId));
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<UserCommentVO>emptyList(), total, safePage, safeSize);
        }

        List<Comment> comments = commentMapper.selectList(myCommentsWrapper(userId)
                .orderByDesc(Comment::getCreatedAt)
                .orderByDesc(Comment::getId)
                .last(limitClause(safePage, safeSize)));
        if (comments == null || comments.isEmpty()) {
            return new PageResult<>(Collections.<UserCommentVO>emptyList(), total, safePage, safeSize);
        }

        // 收集本页涉及的帖子 ID，一次性只查 id 与 title（不加载正文等大字段）。
        Set<Long> postIds = new HashSet<>();
        for (Comment comment : comments) {
            if (comment.getPostId() != null) {
                postIds.add(comment.getPostId());
            }
        }
        Map<Long, String> postTitles = new HashMap<>();
        if (!postIds.isEmpty()) {
            List<Post> posts = postMapper.selectList(new LambdaQueryWrapper<Post>()
                    .select(Post::getId, Post::getTitle)
                    .in(Post::getId, postIds)
                    .eq(Post::getHidden, false));
            for (Post post : posts) {
                postTitles.put(post.getId(), post.getTitle());
            }
        }

        List<UserCommentVO> records = new ArrayList<>(comments.size());
        for (Comment comment : comments) {
            String postTitle = postTitles.get(comment.getPostId());
            // 查询间隙帖子被下架/删除时直接跳过该条，保证返回的每条评论都指向仍可访问的帖子。
            if (postTitle == null) {
                continue;
            }
            records.add(new UserCommentVO(comment.getId(), comment.getContent(), comment.getPostId(),
                    postTitle, comment.getParentId(), comment.getCreatedAt()));
        }
        return new PageResult<>(records, total, safePage, safeSize);
    }

    /** “我的评论”过滤条件：本人 + 未逻辑删除（自动） + 所属帖子可见。计数与列表共用。 */
    private LambdaQueryWrapper<Comment> myCommentsWrapper(Long userId) {
        return new LambdaQueryWrapper<Comment>()
                .eq(Comment::getUserId, userId)
                .inSql(Comment::getPostId, VISIBLE_POST_IDS_SQL);
    }

    /**
     * 分页查询“我点赞的帖子”：仅保留仍可见的帖子，按点赞时间倒序（同时间按点赞记录 id 倒序）。
     *
     * <p>实现顺序：先查 forum_post_like 得到当前页的点赞记录顺序，再按 id 批量取帖子并在此顺序上重组，
     * 因此最终顺序是点赞时间而不是帖子发布时间。帖子可见性用 inSql 子查询过滤，
     * 同时在内存中再次核对 hidden，防御查询间隙的并发下架。</p>
     *
     * @param userId 当前登录用户 ID
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..50
     * @return 帖子列表分页
     */
    public PageResult<PostListVO> listMyLikes(Long userId, int page, int size) {
        requireLogin(userId);
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_PAGE_SIZE);

        Long totalObj = postLikeMapper.selectCount(likedPostsWrapper(userId));
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<PostListVO>emptyList(), total, safePage, safeSize);
        }

        List<PostLike> likes = postLikeMapper.selectList(likedPostsWrapper(userId)
                .orderByDesc(PostLike::getCreatedAt)
                .orderByDesc(PostLike::getId)
                .last(limitClause(safePage, safeSize)));
        List<Long> orderedPostIds = new ArrayList<>();
        for (PostLike like : likes) {
            if (like.getPostId() != null && !orderedPostIds.contains(like.getPostId())) {
                orderedPostIds.add(like.getPostId());
            }
        }
        List<Post> orderedPosts = loadVisiblePostsInOrder(orderedPostIds);
        return new PageResult<>(toPostListVOs(orderedPosts), total, safePage, safeSize);
    }

    /** “我点赞的帖子”过滤条件：本人点赞 + 帖子可见。 */
    private LambdaQueryWrapper<PostLike> likedPostsWrapper(Long userId) {
        return new LambdaQueryWrapper<PostLike>()
                .eq(PostLike::getUserId, userId)
                .inSql(PostLike::getPostId, VISIBLE_POST_IDS_SQL);
    }

    /**
     * 分页查询“我的收藏”：仅保留仍可见的帖子，按收藏时间倒序（同时间按收藏记录 id 倒序）。
     *
     * @param userId 当前登录用户 ID
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..50
     * @return 帖子列表分页
     */
    public PageResult<PostListVO> listMyFavorites(Long userId, int page, int size) {
        requireLogin(userId);
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_PAGE_SIZE);

        Long totalObj = favoriteMapper.selectCount(favoritedPostsWrapper(userId));
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<PostListVO>emptyList(), total, safePage, safeSize);
        }

        List<Favorite> favorites = favoriteMapper.selectList(favoritedPostsWrapper(userId)
                .orderByDesc(Favorite::getCreatedAt)
                .orderByDesc(Favorite::getId)
                .last(limitClause(safePage, safeSize)));
        List<Long> orderedPostIds = new ArrayList<>();
        for (Favorite favorite : favorites) {
            if (favorite.getPostId() != null && !orderedPostIds.contains(favorite.getPostId())) {
                orderedPostIds.add(favorite.getPostId());
            }
        }
        List<Post> orderedPosts = loadVisiblePostsInOrder(orderedPostIds);
        return new PageResult<>(toPostListVOs(orderedPosts), total, safePage, safeSize);
    }

    /** “我的收藏”过滤条件：本人收藏 + 帖子可见。 */
    private LambdaQueryWrapper<Favorite> favoritedPostsWrapper(Long userId) {
        return new LambdaQueryWrapper<Favorite>()
                .eq(Favorite::getUserId, userId)
                .inSql(Favorite::getPostId, VISIBLE_POST_IDS_SQL);
    }

    /**
     * 分页查询“我的阅读历史”：仅保留仍可见的帖子，按最近阅读时间倒序（同时间按历史记录 id 倒序）。
     *
     * <p>返回结构为 {@code {post, viewedAt}}；post 复用 PostListVO 的完整卡片数据（含作者）。
     * 每页上限放宽到 100。</p>
     *
     * @param userId 当前登录用户 ID
     * @param page   页码，从 1 开始
     * @param size   每页条数，收敛到 1..100
     * @return 阅读历史分页
     */
    public PageResult<ReadingHistoryVO> listMyHistory(Long userId, int page, int size) {
        requireLogin(userId);
        int safePage = Math.max(1, page);
        int safeSize = clampSize(size, MAX_HISTORY_PAGE_SIZE);

        Long totalObj = readingHistoryMapper.selectCount(historyWrapper(userId));
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0L || safePage > Integer.MAX_VALUE / safeSize + 1) {
            return new PageResult<>(Collections.<ReadingHistoryVO>emptyList(), total, safePage, safeSize);
        }

        List<ReadingHistory> rows = readingHistoryMapper.selectList(historyWrapper(userId)
                .orderByDesc(ReadingHistory::getViewedAt)
                .orderByDesc(ReadingHistory::getId)
                .last(limitClause(safePage, safeSize)));
        if (rows == null || rows.isEmpty()) {
            return new PageResult<>(Collections.<ReadingHistoryVO>emptyList(), total, safePage, safeSize);
        }

        List<Long> orderedPostIds = new ArrayList<>();
        for (ReadingHistory row : rows) {
            if (row.getPostId() != null && !orderedPostIds.contains(row.getPostId())) {
                orderedPostIds.add(row.getPostId());
            }
        }
        // 一次批量取帖子并组装 PostListVO（含批量作者），再按历史顺序映射回每条记录。
        List<Post> orderedPosts = loadVisiblePostsInOrder(orderedPostIds);
        Map<Long, PostListVO> postVOMap = new LinkedHashMap<>();
        if (!orderedPosts.isEmpty()) {
            Map<Long, UserVO> authors = loadUserVOs(collectAuthorIds(orderedPosts));
            for (Post post : orderedPosts) {
                UserVO author = post.getUserId() == null ? null : authors.get(post.getUserId());
                postVOMap.put(post.getId(), PostCacheService.toListVO(post, author));
            }
        }

        List<ReadingHistoryVO> records = new ArrayList<>(rows.size());
        for (ReadingHistory row : rows) {
            PostListVO postVO = postVOMap.get(row.getPostId());
            if (postVO == null) {
                // 查询间隙帖子被下架/删除：跳过该条，不向用户暴露不可见帖子。
                continue;
            }
            records.add(new ReadingHistoryVO(postVO, row.getViewedAt()));
        }
        return new PageResult<>(records, total, safePage, safeSize);
    }

    /** “我的阅读历史”过滤条件：本人历史 + 帖子可见。 */
    private LambdaQueryWrapper<ReadingHistory> historyWrapper(Long userId) {
        return new LambdaQueryWrapper<ReadingHistory>()
                .eq(ReadingHistory::getUserId, userId)
                .inSql(ReadingHistory::getPostId, VISIBLE_POST_IDS_SQL);
    }

    // ------------------------------------------------------------------ 通用内部工具

    /**
     * 按给定帖子 ID 顺序批量加载仍可见的帖子（未删除且未下架），保持入参顺序。
     *
     * @param orderedPostIds 帖子 ID 顺序（可能含重复，调用方已去重）
     * @return 仍可见的帖子列表，顺序与入参一致，跳过不可见项
     */
    private List<Post> loadVisiblePostsInOrder(List<Long> orderedPostIds) {
        if (orderedPostIds == null || orderedPostIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<Post> posts = postMapper.selectBatchIds(orderedPostIds);
        Map<Long, Post> postMap = new HashMap<>();
        if (posts != null) {
            for (Post post : posts) {
                // 再次核对 hidden：避免“查询关系后帖子被下架”的极端竞态把不可见帖子返回出去。
                if (post != null && !Boolean.TRUE.equals(post.getHidden())) {
                    postMap.put(post.getId(), post);
                }
            }
        }
        List<Post> ordered = new ArrayList<>(orderedPostIds.size());
        for (Long postId : orderedPostIds) {
            Post post = postMap.get(postId);
            if (post != null) {
                ordered.add(post);
            }
        }
        return ordered;
    }

    /** 批量加载用户并转为公开 UserVO（不含 roles），不存在的用户不在 map 中。 */
    private Map<Long, UserVO> loadUserVOs(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<User> users = userMapper.selectBatchIds(userIds);
        if (users == null || users.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, UserVO> result = new HashMap<>();
        for (User user : users) {
            if (user != null && user.getId() != null) {
                result.put(user.getId(), UserVO.from(user));
            }
        }
        return result;
    }

    /** 收集一批帖子的作者 ID（去重、去 null）。 */
    private Set<Long> collectAuthorIds(List<Post> posts) {
        Set<Long> authorIds = new HashSet<>();
        for (Post post : posts) {
            if (post.getUserId() != null) {
                authorIds.add(post.getUserId());
            }
        }
        return authorIds;
    }

    /**
     * 把帖子实体按顺序转换为 PostListVO：一次性批量加载作者（避免 N+1），再复用 PostCacheService.toListVO
     * 的摘要、默认计数、置顶与未知作者兜底逻辑，保证与首页/详情卡片字段一致。
     */
    private List<PostListVO> toPostListVOs(List<Post> posts) {
        if (posts == null || posts.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, UserVO> authors = loadUserVOs(collectAuthorIds(posts));
        List<PostListVO> result = new ArrayList<>(posts.size());
        for (Post post : posts) {
            UserVO author = post.getUserId() == null ? null : authors.get(post.getUserId());
            result.add(PostCacheService.toListVO(post, author));
        }
        return result;
    }

    /** 当前登录兜底校验：未登录统一 401（正常情况下 Spring Security 已在过滤器层拒绝）。 */
    private void requireLogin(Long userId) {
        if (userId == null) {
            throw new BusinessException(401, "请先登录");
        }
    }

    /** 按 ID 取用户，不存在（含已删除）抛 404。 */
    private User requireExistingUser(Long userId) {
        if (userId == null) {
            throw new BusinessException(404, "用户不存在");
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(404, "用户不存在");
        }
        return user;
    }

    /** 分页 size 收敛到 [1, max]。 */
    private int clampSize(int size, int max) {
        return Math.min(Math.max(1, size), max);
    }

    /** 生成常量型 LIMIT 子句；page/size 已归一化为正整数，offset 用 long 防止溢出。 */
    private String limitClause(int page, int size) {
        long offset = (long) (page - 1) * size;
        return "LIMIT " + offset + ", " + size;
    }

    /** null 安全的 trim：null 归一化为空字符串。 */
    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * 头像地址白名单校验。
     *
     * <p>允许：① http:// 或 https:// 开头的常规 URL（只允许 URL 合法字符，不含空白、引号、尖括号、反斜杠）；
     * ② 站内上传路径 /uploads/ 开头且带具体文件名。拒绝 javascript:、data:、vbscript:、协议相对 //host、
     * 其它相对路径，以及 /uploads/ 内的 ..、编码点号、反斜杠等可能造成路径穿越或混淆的写法。</p>
     */
    private boolean isAllowedAvatar(String avatar) {
        // 统一拒绝所有空白与控制字符（数据库/浏览器解析 URL 时会忽略它们，留着可能绕过前缀判断）
        for (int i = 0; i < avatar.length(); i++) {
            char c = avatar.charAt(i);
            if (c <= 0x20 || c == 0x7f) {
                return false;
            }
        }
        if (avatar.startsWith(UPLOADS_PREFIX)) {
            if (avatar.length() <= UPLOADS_PREFIX.length()) {
                return false;
            }
            String lower = avatar.toLowerCase(Locale.ROOT);
            if (lower.contains("..") || lower.contains("\\") || lower.contains("%2e")
                    || lower.contains("%2f") || lower.contains("%5c") || lower.contains("://")) {
                return false;
            }
            // 只接受上传接口生成的站内绝对路径；不允许冒号/问号/井号等改变 URL 解析语义的字符
            return avatar.indexOf('?') < 0 && avatar.indexOf('#') < 0 && avatar.indexOf(':') < 0;
        }
        return HTTP_URL_PATTERN.matcher(avatar).matches();
    }
}

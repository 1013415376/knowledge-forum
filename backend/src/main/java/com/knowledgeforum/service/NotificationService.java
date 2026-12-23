package com.knowledgeforum.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.knowledgeforum.common.BusinessException;
import com.knowledgeforum.common.PageResult;
import com.knowledgeforum.common.UserContext;
import com.knowledgeforum.dto.NotificationVO;
import com.knowledgeforum.dto.UnreadCountVO;
import com.knowledgeforum.dto.UserVO;
import com.knowledgeforum.entity.Comment;
import com.knowledgeforum.entity.Notification;
import com.knowledgeforum.entity.Post;
import com.knowledgeforum.entity.User;
import com.knowledgeforum.mapper.CommentMapper;
import com.knowledgeforum.mapper.NotificationMapper;
import com.knowledgeforum.mapper.PostMapper;
import com.knowledgeforum.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 站内通知服务：业务侧通知写入（评论/回复/点赞/关注/系统）与当前用户的通知读取、已读、删除。
 *
 * <p>设计约束：
 * <ul>
 *   <li><b>只依赖 Mapper</b>：不注入 UserSocialService、PostService 等业务服务，避免与关注、帖子、
 *       评论服务形成循环依赖；通知写入由业务方在自身事务内调用，本类只做旁路记录。</li>
 *   <li><b>通知失败不影响主业务</b>：所有写入入口都整体 try/catch 并记录 warn 日志，任何异常都不会
 *       向调用方外泄；单条通知插入失败也不会阻断同一动作中的其他通知。写库方法刻意不加
 *       {@code @Transactional}，避免异常穿过事务代理边界把主业务事务标记为 rollback-only；若调用方
 *       自带事务，插入会自然加入该事务并随业务一起提交/回滚。</li>
 *   <li><b>接收者与幂等</b>：写入前统一做空值与“自己触发自己跳过”判断；点赞通知按
 *       “同一接收者+同一操作者+同一帖子”的未读或当天记录去重，避免并发/重试造成刷屏。</li>
 *   <li><b>归属校验</b>：读取、标已读、删除都以 {@code UserContext.requireUserId()} 限定
 *       {@code recipientId}，不存在与非本人一律 404，不泄露他人的通知是否存在。</li>
 * </ul>
 */
@Slf4j
@Service
public class NotificationService {

    /** 顶级评论（或回复场景下列表作者的“评论了你的帖子”）通知类型 */
    public static final String TYPE_COMMENT = "COMMENT";
    /** 回复通知类型 */
    public static final String TYPE_REPLY = "REPLY";
    /** 点赞通知类型 */
    public static final String TYPE_LIKE = "LIKE";
    /** 关注通知类型 */
    public static final String TYPE_FOLLOW = "FOLLOW";
    /** 系统/管理员处理通知类型（actorId 为 null） */
    public static final String TYPE_SYSTEM = "SYSTEM";

    /** 通知文案上限，与 forum_notification.content VARCHAR(500) 对齐 */
    private static final int MAX_CONTENT_LENGTH = 500;
    /** 单页最大条数，防止超大 size 拖垮查询 */
    private static final int MAX_PAGE_SIZE = 50;
    /** 操作者用户记录缺失时的兜底昵称 */
    private static final String UNKNOWN_NICKNAME = "某用户";

    private final NotificationMapper notificationMapper;
    private final UserMapper userMapper;
    private final PostMapper postMapper;
    private final CommentMapper commentMapper;

    public NotificationService(NotificationMapper notificationMapper, UserMapper userMapper,
                               PostMapper postMapper, CommentMapper commentMapper) {
        this.notificationMapper = notificationMapper;
        this.userMapper = userMapper;
        this.postMapper = postMapper;
        this.commentMapper = commentMapper;
    }

    // ======================================================================
    // 供 PostService / CommentService / 社交服务调用的写入入口
    // ======================================================================

    /**
     * 评论创建后的通知（在评论写入成功后调用）。
     *
     * <p>规则：
     * <ul>
     *   <li>顶级评论（{@code parentId == null}）：通知帖子作者，类型 COMMENT。</li>
     *   <li>回复：通知被回复评论的作者，类型 REPLY；如果帖子作者既不是被回复评论作者也不是操作者，
     *       再给帖子作者发一条 COMMENT。同一动作中每种接收者最多一条通知。</li>
     *   <li>操作者自己触发自己的通知一律跳过；父评论不存在时忽略 REPLY 部分、不影响其他通知也不抛异常。</li>
     * </ul>
     *
     * @param postId    评论所属帖子 ID（以评论记录中的 postId 为准，避免通知挂错帖子）
     * @param commentId 新建评论 ID
     * @param actorId   评论作者（当前登录用户）ID
     */
    public void notifyCommentCreated(Long postId, Long commentId, Long actorId) {
        try {
            if (commentId == null || actorId == null) {
                return;
            }
            Comment comment = commentMapper.selectById(commentId);
            if (comment == null) {
                return;
            }
            // 以评论记录中的 postId 为准：调用方传错帖子时也不会把通知关联到别的帖子。
            Long actualPostId = comment.getPostId();
            if (actualPostId == null) {
                return;
            }
            Post post = postMapper.selectById(actualPostId);
            if (post == null) {
                // 帖子已不存在（逻辑删除）或传入的帖子不可用：没有可展示的标题，直接放弃。
                return;
            }
            String actorNickname = nicknameOf(actorId);
            Long postAuthorId = post.getUserId();

            if (comment.getParentId() == null) {
                // 顶级评论：只通知帖子作者（自己评论自己的帖子会被 self-skip 跳过）。
                createNotification(postAuthorId, actorId, TYPE_COMMENT, actualPostId, commentId,
                        actorNickname + " 评论了你的帖子《" + safeTitle(post) + "》");
                return;
            }

            // 回复：父评论可能已被删除（逻辑删除后 selectById 返回 null），此时忽略 REPLY 通知。
            Comment parent = commentMapper.selectById(comment.getParentId());
            Long parentAuthorId = parent == null ? null : parent.getUserId();
            if (parentAuthorId != null) {
                createNotification(parentAuthorId, actorId, TYPE_REPLY, actualPostId, commentId,
                        actorNickname + " 回复了你的评论");
            }
            // 帖子作者与父评论作者不同（也不同于操作者）时，额外告知帖子作者有人评论了帖子。
            if (postAuthorId != null && !postAuthorId.equals(parentAuthorId)) {
                createNotification(postAuthorId, actorId, TYPE_COMMENT, actualPostId, commentId,
                        actorNickname + " 评论了你的帖子《" + safeTitle(post) + "》");
            }
        } catch (Exception e) {
            // 通知是主业务的旁路：任何异常（读库失败、数据异常等）都吞掉并记日志，不影响评论成功。
            log.warn("创建评论通知失败 postId={}, commentId={}, actorId={}", postId, commentId, actorId, e);
        }
    }

    /**
     * 新增点赞时调用：给帖子作者写入 LIKE 通知。接收者为空、操作者为空或自己赞自己时跳过。
     *
     * <p>幂等：同一 (recipient, actor, LIKE, post) 已存在“未读”或“当天创建”的通知时不再重复写入，
     * 覆盖并发/重试导致的重复调用；取消点赞后由 {@link #removeLikeNotification} 清理记录，
     * 隔天或已读后的再次点赞可重新提醒。</p>
     *
     * @param recipientId 帖子作者（通知接收者）ID
     * @param actorId     点赞用户 ID
     * @param postId      被点赞帖子 ID
     */
    public void notifyLike(Long recipientId, Long actorId, Long postId) {
        try {
            if (recipientId == null || actorId == null || postId == null || recipientId.equals(actorId)) {
                return;
            }
            Post post = postMapper.selectById(postId);
            if (post == null) {
                return;
            }
            Long duplicate = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getRecipientId, recipientId)
                    .eq(Notification::getActorId, actorId)
                    .eq(Notification::getType, TYPE_LIKE)
                    .eq(Notification::getPostId, postId)
                    // 未读的旧通知仍有效（避免反复点赞刷未读数）；已读的只在当天去重。
                    .and(w -> w.eq(Notification::getReadFlag, 0)
                            .or().ge(Notification::getCreatedAt, LocalDate.now().atStartOfDay())));
            if (duplicate != null && duplicate > 0) {
                return;
            }
            createNotification(recipientId, actorId, TYPE_LIKE, postId, null,
                    nicknameOf(actorId) + " 赞了你的帖子《" + safeTitle(post) + "》");
        } catch (Exception e) {
            log.warn("创建点赞通知失败 recipientId={}, actorId={}, postId={}", recipientId, actorId, postId, e);
        }
    }

    /**
     * 取消点赞时删除对应的既有 LIKE 通知（同一接收者 + 操作者 + 帖子）。
     * 简单物理删除；找不到记录时无副作用，异常不外泄。
     */
    public void removeLikeNotification(Long recipientId, Long actorId, Long postId) {
        try {
            if (recipientId == null || actorId == null || postId == null) {
                return;
            }
            notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getRecipientId, recipientId)
                    .eq(Notification::getActorId, actorId)
                    .eq(Notification::getType, TYPE_LIKE)
                    .eq(Notification::getPostId, postId));
        } catch (Exception e) {
            log.warn("删除点赞通知失败 recipientId={}, actorId={}, postId={}", recipientId, actorId, postId, e);
        }
    }

    /**
     * 新增关注时调用：给被关注者写入 FOLLOW 通知。接收者/操作者为空或自己关注自己时跳过。
     *
     * <p>幂等：同一 (recipient, actor, FOLLOW) 已存在未读通知时不再重复写入，与点赞通知同口径；
     * 避免并发/重试/反复关注累计多条未读。取消关注时由 {@link #removeFollowNotification} 撤回记录，
     * 之后重新关注可以重新提醒。</p>
     *
     * @param recipientId 被关注者（通知接收者）ID
     * @param actorId     关注者 ID
     */
    public void notifyFollow(Long recipientId, Long actorId) {
        try {
            if (recipientId == null || actorId == null || recipientId.equals(actorId)) {
                return;
            }
            // 同一关注者对被关注者只保留一条未读 FOLLOW：已读的旧通知不阻止新的提醒。
            Long unread = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getRecipientId, recipientId)
                    .eq(Notification::getActorId, actorId)
                    .eq(Notification::getType, TYPE_FOLLOW)
                    .eq(Notification::getReadFlag, 0));
            if (unread != null && unread > 0) {
                return;
            }
            createNotification(recipientId, actorId, TYPE_FOLLOW, null, null,
                    nicknameOf(actorId) + " 关注了你");
        } catch (Exception e) {
            log.warn("创建关注通知失败 recipientId={}, actorId={}", recipientId, actorId, e);
        }
    }

    /**
     * 取消关注时撤回对应的 FOLLOW 通知（同一接收者 + 操作者），与取消点赞撤回 LIKE 通知保持一致。
     * 该关注关系已不存在，因此物理删除这组关注者触发的全部 FOLLOW 通知（含已读）；
     * 找不到记录时无副作用，异常只记 warn 不外泄，不阻断取消关注主流程。
     */
    public void removeFollowNotification(Long recipientId, Long actorId) {
        try {
            if (recipientId == null || actorId == null) {
                return;
            }
            notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                    .eq(Notification::getRecipientId, recipientId)
                    .eq(Notification::getActorId, actorId)
                    .eq(Notification::getType, TYPE_FOLLOW));
        } catch (Exception e) {
            log.warn("删除关注通知失败 recipientId={}, actorId={}", recipientId, actorId, e);
        }
    }

    /**
     * 写入系统通知（actorId 固定为 null）。管理员处理举报结果、平台公告等场景使用。
     * 接收者为空时忽略；content 为空时使用兜底文案，超过 500 字符按字符边界截断。
     *
     * @param recipientId 接收者用户 ID
     * @param content     通知文案
     * @param postId      关联帖子 ID，可为 null
     */
    public void notifySystem(Long recipientId, String content, Long postId) {
        try {
            if (recipientId == null) {
                return;
            }
            String text = content == null ? "" : content.trim();
            if (text.isEmpty()) {
                text = "您有一条新的系统通知";
            }
            createNotification(recipientId, null, TYPE_SYSTEM, postId, null, text);
        } catch (Exception e) {
            log.warn("创建系统通知失败 recipientId={}", recipientId, e);
        }
    }

    // ======================================================================
    // 当前用户的通知读取与管理
    // ======================================================================

    /**
     * 分页查询当前用户的通知，按 createdAt 倒序、id 倒序。
     *
     * @param page       页码，从 1 开始，小于 1 按 1 处理
     * @param size       每页条数，收敛到 1~50
     * @param unreadOnly true 时只返回未读通知
     */
    public PageResult<NotificationVO> list(int page, int size, boolean unreadOnly) {
        Long userId = UserContext.requireUserId();
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        LambdaQueryWrapper<Notification> wrapper = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .eq(unreadOnly, Notification::getReadFlag, 0);
        Long totalObj = notificationMapper.selectCount(wrapper);
        long total = totalObj == null ? 0L : totalObj;
        if (total == 0) {
            return new PageResult<>(Collections.emptyList(), 0L, safePage, safeSize);
        }
        long offset = (long) (safePage - 1) * safeSize;
        wrapper.orderByDesc(Notification::getCreatedAt)
                .orderByDesc(Notification::getId)
                .last("LIMIT " + offset + ", " + safeSize);
        List<Notification> notifications = notificationMapper.selectList(wrapper);
        if (notifications == null || notifications.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), total, safePage, safeSize);
        }

        // 批量查询触发者信息，避免每条通知单独查一次 forum_user（N+1）。
        Set<Long> actorIds = new LinkedHashSet<>();
        for (Notification notification : notifications) {
            if (notification.getActorId() != null) {
                actorIds.add(notification.getActorId());
            }
        }
        Map<Long, UserVO> actorMap = new HashMap<>();
        if (!actorIds.isEmpty()) {
            List<User> users = userMapper.selectBatchIds(actorIds);
            if (users != null) {
                for (User user : users) {
                    actorMap.put(user.getId(), UserVO.from(user));
                }
            }
        }
        List<NotificationVO> records = new ArrayList<>(notifications.size());
        for (Notification notification : notifications) {
            records.add(toVO(notification, actorMap));
        }
        return new PageResult<>(records, total, safePage, safeSize);
    }

    /** 当前登录用户的未读通知数量。 */
    public UnreadCountVO unreadCount() {
        Long userId = UserContext.requireUserId();
        Long count = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .eq(Notification::getReadFlag, 0));
        return new UnreadCountVO(count == null ? 0L : count);
    }

    /**
     * 将一条通知标记为已读。只能操作自己的通知：不存在或不属于当前用户统一返回 404，
     * 避免通过状态码探测他人通知 ID。已经是已读时幂等返回成功。
     */
    public void markRead(Long id) {
        Long userId = UserContext.requireUserId();
        Notification notification = id == null ? null : notificationMapper.selectById(id);
        if (notification == null || !userId.equals(notification.getRecipientId())) {
            throw new BusinessException(404, "通知不存在");
        }
        if (notification.getReadFlag() != null && notification.getReadFlag() != 0) {
            return;
        }
        // 更新条件再次带上 recipient 与未读状态：缩小并发窗口，且只统计真正从 0 变 1 的记录。
        notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                .eq(Notification::getId, id)
                .eq(Notification::getRecipientId, userId)
                .eq(Notification::getReadFlag, 0)
                .set(Notification::getReadFlag, 1));
    }

    /**
     * 将当前用户的全部未读通知标记为已读。
     *
     * @return 本次实际从“未读”变为“已读”的通知数量（重复调用第二次返回 0）
     */
    public int markAllRead() {
        Long userId = UserContext.requireUserId();
        return notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .eq(Notification::getReadFlag, 0)
                .set(Notification::getReadFlag, 1));
    }

    /**
     * 删除一条通知。只能删除自己的通知：不存在或不属于当前用户统一返回 404。
     */
    public void delete(Long id) {
        Long userId = UserContext.requireUserId();
        Notification notification = id == null ? null : notificationMapper.selectById(id);
        if (notification == null || !userId.equals(notification.getRecipientId())) {
            throw new BusinessException(404, "通知不存在");
        }
        // 删除条件同样限定 recipient，保证并发情况下也不可能删到别人的通知。
        notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getId, id)
                .eq(Notification::getRecipientId, userId));
    }

    // ======================================================================
    // 内部辅助
    // ======================================================================

    /**
     * 写入一条通知的公共入口：校验接收者、跳过“自己通知自己”、截断文案。
     * 单条失败只记日志不抛出，保证多接收者场景下其他通知照常尝试写入。
     */
    private void createNotification(Long recipientId, Long actorId, String type, Long postId,
                                    Long commentId, String content) {
        if (recipientId == null) {
            return;
        }
        // 自己触发的动作不需要提醒自己（系统通知 actorId 为 null，不会命中该分支）。
        if (actorId != null && recipientId.equals(actorId)) {
            return;
        }
        try {
            Notification notification = new Notification();
            notification.setRecipientId(recipientId);
            notification.setActorId(actorId);
            notification.setType(type);
            notification.setPostId(postId);
            notification.setCommentId(commentId);
            notification.setContent(truncate(content, MAX_CONTENT_LENGTH));
            notification.setReadFlag(0);
            notification.setCreatedAt(LocalDateTime.now());
            notificationMapper.insert(notification);
        } catch (Exception e) {
            log.warn("写入站内通知失败 recipientId={}, actorId={}, type={}, postId={}, commentId={}",
                    recipientId, actorId, type, postId, commentId, e);
        }
    }

    private NotificationVO toVO(Notification notification, Map<Long, UserVO> actorMap) {
        NotificationVO vo = new NotificationVO();
        vo.setId(notification.getId());
        vo.setType(notification.getType());
        vo.setActor(notification.getActorId() == null ? null : actorMap.get(notification.getActorId()));
        vo.setPostId(notification.getPostId());
        vo.setCommentId(notification.getCommentId());
        vo.setContent(notification.getContent());
        vo.setRead(notification.getReadFlag() != null && notification.getReadFlag() != 0);
        vo.setCreatedAt(notification.getCreatedAt());
        return vo;
    }

    /** 取操作者昵称用于文案；用户记录缺失时退回用户名，再退回“某用户”。 */
    private String nicknameOf(Long userId) {
        if (userId == null) {
            return UNKNOWN_NICKNAME;
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return UNKNOWN_NICKNAME;
        }
        String nickname = user.getNickname();
        if (nickname == null || nickname.isBlank()) {
            nickname = user.getUsername();
        }
        if (nickname == null || nickname.isBlank()) {
            return UNKNOWN_NICKNAME;
        }
        return nickname.trim();
    }

    private static String safeTitle(Post post) {
        String title = post.getTitle();
        return title == null ? "" : title.trim();
    }

    /**
     * 截断到 UTF-16 长度不超过 maxLength（与数据库 VARCHAR(500) 的字符计数口径一致）。
     * 超出时保留前缀并以省略号结尾；避免从代理对中间切断 emoji。
     */
    static String truncate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        if (value.length() <= maxLength) {
            return value;
        }
        if (maxLength <= 1) {
            return value.substring(0, Math.max(0, maxLength));
        }
        int end = maxLength - 1;
        if (end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end) + "…";
    }
}

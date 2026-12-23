package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.Favorite;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/**
 * 帖子收藏关系表 {@code forum_post_favorite} 的数据访问。
 *
 * <p>在 {@link BaseMapper} 的单表 CRUD 之外补充两条手写 SQL：
 * <ul>
 *   <li>{@link #insertIgnore}：依赖唯一键 {@code (user_id, post_id)} 幂等插入，
 *       把“并发双击”转化为“第二次静默无效”，而不是抛 DuplicateKeyException；</li>
 *   <li>{@link #lockUserRow}：收藏切换前锁住操作者的用户行，使同一用户的多次切换串行执行，
 *       保证“有则删、无则插”的读改写流程在并发下不会相互抵消成不确定结果。</li>
 * </ul>
 *
 * <p>收藏总数不落冗余列，统一通过 {@code selectCount} 实时统计，因此本 Mapper 不需要任何计数更新语句。</p>
 */
@Mapper
public interface FavoriteMapper extends BaseMapper<Favorite> {

    /**
     * 幂等写入收藏关系。命中唯一键 {@code uk_favorite_user_post(user_id, post_id)} 时
     * 不报错、不改动已有行（保留原收藏时间），返回 0。
     *
     * <p>为何用 {@code INSERT IGNORE}：先查后插存在竞态，两个并发请求都查到“未收藏”后会同时插入，
     * 其中一个必然撞唯一键；IGNORE 让该请求成为无害的空操作。本表没有外键，
     * IGNORE 不会掩盖引用完整性错误；其他数据错误仍会让本次请求失败并回滚事务。</p>
     *
     * @param userId    收藏用户 ID
     * @param postId    被收藏帖子 ID
     * @param createdAt 收藏时间（由服务层传入，便于与事务内其他时间保持一致）
     * @return 实际新增的行数：1 表示新收藏成功；0 表示已存在（并发重复请求）
     */
    @Insert("INSERT IGNORE INTO forum_post_favorite (user_id, post_id, created_at) "
            + "VALUES (#{userId}, #{postId}, #{createdAt})")
    int insertIgnore(@Param("userId") Long userId, @Param("postId") Long postId,
                     @Param("createdAt") LocalDateTime createdAt);

    /**
     * 对指定用户的 {@code forum_user} 行加排他锁（SELECT ... FOR UPDATE），必须在事务内调用。
     *
     * <p>为什么锁用户行而不是收藏关系行：取消收藏时关系行本就不存在，无法对它加锁；
     * 而“切换收藏”是同一用户的读改写序列，锁定该用户行可以把同一用户的并发切换排成串行，
     * 避免两次几乎同时的点击交错成“取消+重新收藏”的意外结果。不同用户的锁互不阻塞，
     * 锁在本次事务提交/回滚时释放。用户行只被本流程短暂加锁，认证等其他流程对它只做普通快照读，不受影响。</p>
     *
     * @param userId 当前操作用户 ID（必须已登录且存在）
     * @return 用户 ID；用户不存在时为 null
     */
    @Select("SELECT id FROM forum_user WHERE id = #{userId} FOR UPDATE")
    Long lockUserRow(@Param("userId") Long userId);
}

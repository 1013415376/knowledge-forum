package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.PostDraft;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 草稿表 {@code forum_post_draft} 的 MyBatis-Plus Mapper。
 *
 * <p>继承 {@link BaseMapper} 获得单表 CRUD 与条件查询能力；服务层通过
 * {@code LambdaQueryWrapper}/{@code LambdaUpdateWrapper} 组装条件，且每次读写都带当前用户 ID。
 * 草稿没有逻辑删除字段，因此 {@code deleteById}/{@code delete} 都是物理删除。</p>
 */
@Mapper
public interface PostDraftMapper extends BaseMapper<PostDraft> {

    /**
     * 在当前事务中锁定指定用户行（{@code SELECT ... FOR UPDATE}），用于串行化同一用户的草稿创建。
     *
     * <p>为什么要锁：需求规定每个用户最多 20 条草稿，但表上没有能表达“每用户最多 N 行”的唯一约束，
     * 仅靠先 {@code selectCount} 再 {@code insert} 在并发创建时会同时读到 19 而都插入成功。
     * 锁住该用户的 {@code forum_user} 行后，同一用户的创建事务必须排队执行：后到的事务等前一个提交后
     * 再统计数量，就能看到最新已提交草稿数。锁粒度是单个用户，不会阻塞其他用户的草稿操作。</p>
     *
     * <p>必须在事务内调用：事务结束（提交或回滚）时行锁才会释放；若无事务，自动提交后锁立即失效。
     * 调用方见 {@code DraftService#create}。</p>
     *
     * @param userId 当前登录用户 ID
     * @return 被锁定的用户 ID（正常情况下与入参相同）
     */
    @Select("SELECT id FROM forum_user WHERE id = #{userId} FOR UPDATE")
    Long lockUserForDraftQuota(@Param("userId") Long userId);
}

package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.Comment;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评论表 {@code forum_comment} 的 MyBatis-Plus Mapper。
 *
 * <p>在请求链路中的位置：属于持久层。继承 {@link BaseMapper} 后自动提供按主键查询、插入、逻辑删除与
 * 条件查询等单表能力，本接口没有自定义 SQL；主要被 {@code CommentService} 用于按帖子查询评论列表、
 * 校验父评论和读写评论记录。</p>
 *
 * <p>注意：{@link Comment} 的 {@code deleted} 字段标注了 {@code @TableLogic}，查询会自动过滤已删除评论，
 * {@code deleteById} 为逻辑删除（{@code deleted=1}），不会真正删除历史行。</p>
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {
}

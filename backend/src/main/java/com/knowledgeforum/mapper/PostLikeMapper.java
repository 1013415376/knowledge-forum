package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.PostLike;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子点赞关系表 {@code forum_post_like} 的 MyBatis-Plus Mapper。
 *
 * <p>在请求链路中的位置：属于持久层。继承 {@link BaseMapper} 后即可完成点赞记录的查询、插入与删除，
 * 本接口没有自定义 SQL；主要被 {@code PostService} 用于切换点赞状态、统计当前用户是否点赞。</p>
 *
 * <p>数据约束：表上 {@code (post_id, user_id)} 唯一键保证同一用户对同一帖子最多一条点赞记录，
 * 并发重复点赞时由唯一键兜底（服务层捕获 {@code DuplicateKeyException} 后不重复增加点赞计数）；
 * 与 {@code forum_post.like_count} 的增减必须在同一事务内完成。</p>
 */
@Mapper
public interface PostLikeMapper extends BaseMapper<PostLike> {
}

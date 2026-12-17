package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.Post;
import org.apache.ibatis.annotations.Mapper;

/**
 * 帖子表 {@code forum_post} 的 MyBatis-Plus Mapper。
 *
 * <p>在请求链路中的位置：属于持久层。继承 {@link BaseMapper} 后拥有单表 CRUD 与条件查询能力，
 * 本接口无需自定义 SQL；服务层通过 {@code LambdaQueryWrapper}/{@code LambdaUpdateWrapper} 组装条件。
 * 主要调用方包括 {@code PostService}、{@code PostCacheService}、{@code ViewCountService}、{@code CommentService}。</p>
 *
 * <p>注意：{@link Post} 的 {@code deleted} 字段标注了 {@code @TableLogic}，因此通过本 Mapper 的查询会自动
 * 追加未删除条件，{@code deleteById} 实际执行逻辑删除；更新计数（如浏览量、评论数）时服务层使用
 * {@code setSql} 做原子增减，避免并发覆盖。</p>
 */
@Mapper
public interface PostMapper extends BaseMapper<Post> {
}

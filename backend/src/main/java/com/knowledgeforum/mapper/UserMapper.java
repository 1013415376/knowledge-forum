package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.User;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户表 {@code forum_user} 的 MyBatis-Plus Mapper。
 *
 * <p>在请求链路中的位置：属于持久层。继承 {@link BaseMapper} 后自动获得按主键查询、插入、更新、
 * 批量查询（{@code selectBatchIds}）与条件构造器查询等单表 CRUD 方法，本接口没有额外自定义 SQL。
 * 主要被 {@code AuthService}（注册时查重、插入用户）以及帖子/评论服务（批量装配作者信息）调用。</p>
 *
 * <p>使用约定：与 MyBatis-Plus 全局配置一致，下划线列名自动映射为驼峰属性；用户实体的表映射与主键
 * 由 {@link User} 上的注解声明（自增主键）。</p>
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {
}

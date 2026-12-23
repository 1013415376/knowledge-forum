package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.entity.Notification;
import org.apache.ibatis.annotations.Mapper;

/**
 * 站内通知表 {@code forum_notification} 的 MyBatis-Plus Mapper。
 *
 * <p>只做单表读写：查询、已读标记、未读计数与删除都由 Service 通过条件构造器
 * （{@code LambdaQueryWrapper}/{@code LambdaUpdateWrapper}）显式带上 recipient 归属条件，
 * 避免依赖调用方传入的 ID 直接改到别人的通知。</p>
 */
@Mapper
public interface NotificationMapper extends BaseMapper<Notification> {
}

package com.knowledgeforum.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 用户角色关联的数据访问。角色只在认证时读取，避免把可能变动的权限固化在 JWT 或 Redis 缓存中。
 */
@Mapper
public interface UserRoleMapper {

    /**
     * 实时读取用户当前拥有的全部角色码。每次认证都走主键/索引关联查询，故意不复用请求之间的缓存：
     * 角色表很小而权限撤销需要及时生效，不能为了省一次查询保留一个独立失效的授权缓存。
     * {@code ORDER BY r.id} 只保证结果稳定，授权判断本身不依赖角色顺序。
     */
    @Select("SELECT r.code FROM forum_role r "
            + "INNER JOIN forum_user_role ur ON ur.role_id = r.id "
            + "WHERE ur.user_id = #{userId} ORDER BY r.id")
    List<String> selectRoleCodesByUserId(@Param("userId") Long userId);

    /**
     * 为新用户授予角色；同一关系重复写入时由主键与 INSERT IGNORE 保持幂等。
     *
     * @return 实际新增的关联行数；角色不存在或关联已存在时返回 0
     */
    @Insert("INSERT IGNORE INTO forum_user_role (user_id, role_id) "
            + "SELECT #{userId}, id FROM forum_role WHERE code = #{roleCode}")
    int insertUserRole(@Param("userId") Long userId, @Param("roleCode") String roleCode);
}

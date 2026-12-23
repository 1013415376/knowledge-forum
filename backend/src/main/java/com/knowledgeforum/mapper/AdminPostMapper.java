package com.knowledgeforum.mapper;

import com.knowledgeforum.dto.AdminPostStatsVO;
import com.knowledgeforum.entity.Post;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 管理后台专用 SQL。不能直接用 MyBatis-Plus BaseMapper：Post 上的 @TableLogic 会自动追加
 * deleted=0，从而让管理员看不到回收站、也无法恢复已删除帖子。这里全部使用显式 SQL 控制状态。
 */
@Mapper
public interface AdminPostMapper {

    /** 关联作者表是为了让管理员可以直接按作者用户名/昵称搜索，而不用先取全部用户 id。 */
    String FROM_AND_WHERE = " FROM forum_post p LEFT JOIN forum_user u ON u.id = p.user_id ";
    String FILTERS = """
            <where>
              <if test="keyword != null and keyword != ''">
                AND (p.title LIKE CONCAT('%', #{keyword}, '%')
                  OR p.summary LIKE CONCAT('%', #{keyword}, '%')
                  OR p.content LIKE CONCAT('%', #{keyword}, '%')
                  OR u.username LIKE CONCAT('%', #{keyword}, '%')
                  OR u.nickname LIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="category != null and category != ''">AND p.category = #{category}</if>
              <if test="status == 'published'">AND p.deleted = 0 AND p.hidden = 0</if>
              <if test="status == 'hidden'">AND p.deleted = 0 AND p.hidden = 1</if>
              <if test="status == 'deleted'">AND p.deleted = 1</if>
              <if test="status == 'pinned'">AND p.deleted = 0 AND p.hidden = 0 AND p.pinned = 1</if>
            </where>
            """;

    @Select("<script>SELECT p.*" + FROM_AND_WHERE + FILTERS
            + """
            ORDER BY CASE WHEN p.deleted = 0 AND p.hidden = 0 THEN p.pinned ELSE 0 END DESC,
            <choose>
              <when test="sort == 'updated'">p.updated_at DESC,</when>
              <when test="sort == 'hot'">p.like_count DESC, p.comment_count DESC, p.view_count DESC,</when>
              <when test="sort == 'views'">p.view_count DESC,</when>
              <otherwise>p.created_at DESC,</otherwise>
            </choose>
            p.id DESC
            LIMIT #{offset}, #{size}
            </script>
            """)
    List<Post> selectAdminPosts(@Param("status") String status, @Param("category") String category,
                                @Param("keyword") String keyword, @Param("sort") String sort,
                                @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT COUNT(*)" + FROM_AND_WHERE + FILTERS + "</script>")
    long countAdminPosts(@Param("status") String status, @Param("category") String category,
                         @Param("keyword") String keyword);

    @Select("""
            SELECT
              COALESCE(SUM(CASE WHEN deleted = 0 THEN 1 ELSE 0 END), 0) AS total,
              COALESCE(SUM(CASE WHEN deleted = 0 AND hidden = 0 THEN 1 ELSE 0 END), 0) AS published,
              COALESCE(SUM(CASE WHEN deleted = 0 AND hidden = 0 AND pinned = 1 THEN 1 ELSE 0 END), 0) AS pinned,
              COALESCE(SUM(CASE WHEN deleted = 0 AND hidden = 1 THEN 1 ELSE 0 END), 0) AS hidden,
              COALESCE(SUM(CASE WHEN deleted = 1 THEN 1 ELSE 0 END), 0) AS deleted,
              COALESCE(SUM(CASE WHEN deleted = 0 THEN view_count ELSE 0 END), 0) AS totalViews,
              COALESCE(SUM(CASE WHEN deleted = 0 THEN like_count ELSE 0 END), 0) AS totalLikes,
              COALESCE(SUM(CASE WHEN deleted = 0 THEN comment_count ELSE 0 END), 0) AS totalComments
            FROM forum_post
            """)
    AdminPostStatsVO selectStats();

    /** 包含逻辑删除行和隐藏行的原始查询，仅供管理操作做存在性/状态校验。 */
    @Select("SELECT * FROM forum_post WHERE id = #{id}")
    Post selectAnyById(@Param("id") Long id);

    @Update("UPDATE forum_post SET pinned = #{pinned} WHERE id = #{id} AND deleted = 0")
    int updatePinned(@Param("id") Long id, @Param("pinned") boolean pinned);

    @Update("UPDATE forum_post SET hidden = #{hidden} WHERE id = #{id} AND deleted = 0")
    int updateHidden(@Param("id") Long id, @Param("hidden") boolean hidden);

    @Update("UPDATE forum_post SET deleted = 1 WHERE id = #{id} AND deleted = 0")
    int softDelete(@Param("id") Long id);

    @Update("UPDATE forum_post SET deleted = 0 WHERE id = #{id} AND deleted = 1")
    int restore(@Param("id") Long id);
}

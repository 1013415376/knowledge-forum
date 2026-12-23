package com.knowledgeforum.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.knowledgeforum.dto.AdminCategoryVO;
import com.knowledgeforum.dto.CategoryVO;
import com.knowledgeforum.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 分类查询。写操作复用 BaseMapper；需要帖子数量时用相关子查询，
 * 这样不会因为 LEFT JOIN 帖子而把一个分类复制成多行，也不会漏掉没有任何帖子的分类。
 */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {

    String ADMIN_COLUMNS = """
            c.id, c.name, c.emoji, c.color_start, c.color_end, c.sort_order,
            c.created_at, c.updated_at,
            (SELECT COUNT(*) FROM forum_post p WHERE p.category = c.name) AS post_count
            """;

    @Select("""
            SELECT id, name, emoji, color_start, color_end, sort_order
            FROM forum_category
            ORDER BY sort_order ASC, id ASC
            """)
    List<CategoryVO> selectPublicList();

    @Select("SELECT " + ADMIN_COLUMNS + " FROM forum_category c ORDER BY c.sort_order ASC, c.id ASC")
    List<AdminCategoryVO> selectAdminList();

    @Select("SELECT " + ADMIN_COLUMNS + " FROM forum_category c WHERE c.id = #{id}")
    AdminCategoryVO selectAdminById(@Param("id") Long id);

    /** 被下架或放入回收站的帖子仍引用分类，存在性保护必须包含全部未物理删除的帖子。 */
    @Select("SELECT COUNT(*) FROM forum_post WHERE category = #{name}")
    long countPostsByCategory(@Param("name") String name);

    @Select("SELECT id FROM forum_post WHERE category = #{name}")
    List<Long> selectPostIdsByCategory(@Param("name") String name);

    @Select("SELECT COALESCE(MAX(sort_order), 0) FROM forum_category")
    Integer selectMaxSortOrder();
}

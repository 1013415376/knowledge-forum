package com.knowledgeforum.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 为已经存在的 forum_post 表补齐帖子治理所需的字段和索引。
 *
 * <p>schema.sql 使用 CREATE TABLE IF NOT EXISTS，不会修改旧表结构；如果只在建表语句里新增
 * pinned/hidden，旧数据库启动后查询会直接报未知列。这里等待官方 SQL 初始化完成后，按
 * information_schema 的查询结果只执行缺失的 DDL，使全新库与已有库都能幂等启动。</p>
 */
@Component
@DependsOnDatabaseInitialization
public class PostSchemaMigration implements InitializingBean {

    private final JdbcTemplate jdbcTemplate;

    public PostSchemaMigration(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void afterPropertiesSet() {
        ensureColumn("pinned",
                "ALTER TABLE forum_post ADD COLUMN pinned TINYINT NOT NULL DEFAULT 0 "
                        + "COMMENT '管理员置顶：0 否 1 是' AFTER comment_count");
        ensureColumn("hidden",
                "ALTER TABLE forum_post ADD COLUMN hidden TINYINT NOT NULL DEFAULT 0 "
                        + "COMMENT '管理员下架：0 正常 1 已下架' AFTER pinned");
        // 公开列表和后台“已发布/置顶/下架”筛选共享 deleted + hidden + pinned 条件；
        // 把排序字段 created_at 放在末尾，可同时满足过滤和“置顶优先、新帖在前”的排序。
        ensureIndex("idx_post_governance",
                "ALTER TABLE forum_post ADD INDEX idx_post_governance (deleted, hidden, pinned, created_at)");
        ensureIndex("idx_post_updated_at",
                "ALTER TABLE forum_post ADD INDEX idx_post_updated_at (updated_at)");
    }

    private void ensureColumn(String columnName, String ddl) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'forum_post' AND COLUMN_NAME = ?",
                Integer.class, columnName);
        if (count == null || count == 0) {
            jdbcTemplate.execute(ddl);
        }
    }

    private void ensureIndex(String indexName, String ddl) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'forum_post' AND INDEX_NAME = ?",
                Integer.class, indexName);
        if (count == null || count == 0) {
            jdbcTemplate.execute(ddl);
        }
    }
}

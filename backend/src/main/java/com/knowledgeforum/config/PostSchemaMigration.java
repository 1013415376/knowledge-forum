package com.knowledgeforum.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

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
        // 第一轮内容体验升级：历史帖子默认按纯文本展示，不能误当成 Markdown 解析。
        ensureColumn("content_format",
                "ALTER TABLE forum_post ADD COLUMN content_format VARCHAR(16) NOT NULL DEFAULT 'PLAIN' "
                        + "COMMENT '正文格式：PLAIN 纯文本 / MARKDOWN' AFTER content");
        // 公开列表和后台“已发布/置顶/下架”筛选共享 deleted + hidden + pinned 条件；
        // 把排序字段 created_at 放在末尾，可同时满足过滤和“置顶优先、新帖在前”的排序。
        ensureIndex("idx_post_governance",
                "ALTER TABLE forum_post ADD INDEX idx_post_governance (deleted, hidden, pinned, created_at)");
        ensureIndex("idx_post_updated_at",
                "ALTER TABLE forum_post ADD INDEX idx_post_updated_at (updated_at)");
        migrateLegacyCategories();
        ensureCategoryForeignKey();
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

    /**
     * 老库中分类是客户端自由提交的字符串。先为所有历史值补充分类行并把空白/保留名归入“其他”，
     * 再建立外键；否则 ALTER TABLE 会因为找不到父行而失败，或让原帖失去可选分类。
     * schema.sql/data.sql 已在当前 Bean 之前执行，所以新库通常会直接跳过这里的全部工作。
     */
    private void migrateLegacyCategories() {
        List<String> unknownNames = jdbcTemplate.queryForList(
                "SELECT DISTINCT p.category FROM forum_post p "
                        + "LEFT JOIN forum_category c ON c.name = p.category WHERE c.id IS NULL",
                String.class);
        if (unknownNames.isEmpty()) {
            return;
        }
        Integer currentMax = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(sort_order), 0) FROM forum_category", Integer.class);
        int nextSort = currentMax == null ? 1 : currentMax + 1;
        for (String rawName : unknownNames) {
            String normalized = rawName == null ? "" : rawName.trim();
            if (normalized.isEmpty() || "全部".equals(normalized)) {
                normalized = "其他";
            }
            jdbcTemplate.update(
                    "INSERT IGNORE INTO forum_category "
                            + "(name, emoji, color_start, color_end, sort_order) "
                            + "VALUES (?, '🏷️', '#64748b', '#94a3b8', ?)",
                    normalized, nextSort++);
            if (!normalized.equals(rawName)) {
                jdbcTemplate.update("UPDATE forum_post SET category = ? WHERE category = ?", normalized, rawName);
            }
        }
    }

    /** 外键让重命名级联并阻止绕过 Service 删除仍被引用的分类；先查约束名保证启动幂等。 */
    private void ensureCategoryForeignKey() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS "
                        + "WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = 'forum_post' "
                        + "AND CONSTRAINT_TYPE = 'FOREIGN KEY' AND CONSTRAINT_NAME = 'fk_post_category'",
                Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.execute("ALTER TABLE forum_post ADD CONSTRAINT fk_post_category "
                    + "FOREIGN KEY (category) REFERENCES forum_category (name) "
                    + "ON UPDATE CASCADE ON DELETE RESTRICT");
        }
    }
}

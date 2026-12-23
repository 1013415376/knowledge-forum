-- 知享 · 知识分享论坛 数据库表结构（MySQL，utf8mb4）
-- 使用 CREATE TABLE IF NOT EXISTS 保证重复启动幂等

CREATE TABLE IF NOT EXISTS forum_user (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '用户 ID',
    username VARCHAR(50) NOT NULL COMMENT '用户名（唯一）',
    password VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码哈希',
    nickname VARCHAR(50) NOT NULL COMMENT '昵称',
    avatar VARCHAR(255) DEFAULT '' COMMENT '头像地址',
    bio VARCHAR(255) DEFAULT '' COMMENT '个人简介',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '论坛用户';

CREATE TABLE IF NOT EXISTS forum_role (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '角色 ID',
    code VARCHAR(50) NOT NULL COMMENT 'Spring Security 角色码，以 ROLE_ 开头',
    name VARCHAR(50) NOT NULL COMMENT '角色显示名称',
    PRIMARY KEY (id),
    UNIQUE KEY uk_role_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '论坛角色';

CREATE TABLE IF NOT EXISTS forum_user_role (
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    role_id BIGINT NOT NULL COMMENT '角色 ID',
    PRIMARY KEY (user_id, role_id),
    KEY idx_user_role_role_id (role_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户角色关联';

-- 分类由管理员维护；帖子保留分类名称作为易读、稳定的外键，重命名时级联同步。
CREATE TABLE IF NOT EXISTS forum_category (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '分类 ID',
    name VARCHAR(50) NOT NULL COMMENT '分类名称（唯一，不能为“全部”）',
    emoji VARCHAR(16) NOT NULL DEFAULT '🏷️' COMMENT '展示图标',
    color_start CHAR(7) NOT NULL DEFAULT '#64748B' COMMENT '封面渐变起始色 #RRGGBB',
    color_end CHAR(7) NOT NULL DEFAULT '#94A3B8' COMMENT '封面渐变结束色 #RRGGBB',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '展示顺序，越小越靠前',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_category_name (name),
    KEY idx_category_sort (sort_order, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子分类';

CREATE TABLE IF NOT EXISTS forum_post (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '作者 ID',
    title VARCHAR(200) NOT NULL COMMENT '标题',
    summary VARCHAR(500) DEFAULT '' COMMENT '摘要',
    content LONGTEXT NOT NULL COMMENT '正文',
    category VARCHAR(50) NOT NULL COMMENT '分类名称，外键关联 forum_category.name',
    video_url VARCHAR(500) DEFAULT '' COMMENT '视频地址',
    cover_url VARCHAR(500) DEFAULT '' COMMENT '封面地址',
    view_count INT NOT NULL DEFAULT 0 COMMENT '浏览量',
    like_count INT NOT NULL DEFAULT 0 COMMENT '点赞数',
    comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数',
    pinned TINYINT NOT NULL DEFAULT 0 COMMENT '管理员置顶：0 否 1 是',
    hidden TINYINT NOT NULL DEFAULT 0 COMMENT '管理员下架：0 正常 1 已下架',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 1 已删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '发布时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_post_user_id (user_id),
    KEY idx_post_category (category),
    KEY idx_post_created_at (created_at),
    KEY idx_post_governance (deleted, hidden, pinned, created_at),
    KEY idx_post_updated_at (updated_at),
    CONSTRAINT fk_post_category FOREIGN KEY (category) REFERENCES forum_category (name)
        ON UPDATE CASCADE ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '论坛帖子';

CREATE TABLE IF NOT EXISTS forum_comment (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '评论 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '评论者 ID',
    parent_id BIGINT NULL COMMENT '父评论 ID，NULL 表示顶级评论',
    content VARCHAR(1000) NOT NULL COMMENT '评论内容',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 1 已删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '评论时间',
    PRIMARY KEY (id),
    KEY idx_comment_post_id (post_id),
    KEY idx_comment_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '论坛评论';

CREATE TABLE IF NOT EXISTS forum_post_like (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '点赞记录 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '点赞用户 ID',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_like_post_user (post_id, user_id),
    KEY idx_like_user_id (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子点赞';

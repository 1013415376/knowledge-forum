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

CREATE TABLE IF NOT EXISTS forum_post (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '作者 ID',
    title VARCHAR(200) NOT NULL COMMENT '标题',
    summary VARCHAR(500) DEFAULT '' COMMENT '摘要',
    content LONGTEXT NOT NULL COMMENT '正文',
    category VARCHAR(50) NOT NULL DEFAULT '其他' COMMENT '分类',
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
    KEY idx_post_updated_at (updated_at)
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

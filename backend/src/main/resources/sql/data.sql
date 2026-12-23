-- 知享 · 知识分享论坛 演示数据（INSERT IGNORE 保证重复启动幂等）
-- 演示账号：admin / 123456，demo / 123456，momo / 123456（密码均为真实 BCrypt 哈希）

INSERT IGNORE INTO forum_user (id, username, password, nickname, avatar, bio, created_at) VALUES
(1, 'admin', '$2a$10$PkVdZ2cE3KSILzA.XROG.ucRN028qgnNXICL00AZ4ADvZZnGEi9PG', '站长小知', '', '知享论坛站长，热爱分享后端与架构知识。', '2026-12-01 09:00:00'),
(2, 'demo', '$2a$10$PC6kfKjD9PHF15jRMlPQUejXa8X5jaGZBrffYRrW1jyyKaqk.kHcG', '极客阿明', '', '全栈开发者，持续学习中。', '2026-12-01 09:05:00'),
(3, 'momo', '$2a$10$gipyi9VQJDk.RIoCvJIEheK2DwiZVsCGA3wWYIvF4IiZTYgOU1a2u', '前端喵', '', '前端工程师，喜欢 Vue 与动画。', '2026-12-01 09:10:00');

-- 角色码直接对应 Spring Security 的 ROLE_* authority；SELECT 回填使旧库升级后已有账号也能继续登录使用。
INSERT IGNORE INTO forum_role (id, code, name) VALUES
(1, 'ROLE_USER', '普通用户'),
(2, 'ROLE_ADMIN', '管理员');

INSERT IGNORE INTO forum_user_role (user_id, role_id)
SELECT u.id, r.id FROM forum_user u INNER JOIN forum_role r ON r.code = 'ROLE_USER';

INSERT IGNORE INTO forum_user_role (user_id, role_id)
SELECT u.id, r.id FROM forum_user u INNER JOIN forum_role r ON r.code = 'ROLE_ADMIN' WHERE u.username = 'admin';

-- 分类是运行时数据，下列记录只是开箱演示的初始分类；管理员可在后台增删改、排序。
-- 必须先于帖子插入，全新数据库的 forum_post.category 外键需要引用已存在的名称。
INSERT IGNORE INTO forum_category (id, name, emoji, color_start, color_end, sort_order) VALUES
(1, '后端开发', '⚙️', '#0f766e', '#14b8a6', 1),
(2, '前端开发', '🎨', '#2563eb', '#38bdf8', 2),
(3, '人工智能', '🤖', '#7c3aed', '#d946ef', 3),
(4, '数据库', '🗄️', '#b45309', '#f59e0b', 4),
(5, '运维部署', '🚀', '#ea580c', '#fb923c', 5),
(6, '算法', '🧮', '#4f46e5', '#818cf8', 6),
(7, '其他', '📚', '#64748b', '#94a3b8', 7);

INSERT IGNORE INTO forum_post (id, user_id, title, summary, content, category, video_url, cover_url, view_count, like_count, comment_count, deleted, created_at, updated_at) VALUES
(1, 1, 'Spring Boot 3 + MyBatis-Plus 实战笔记', '从项目搭建、统一响应到分页与逻辑删除，记录我在知享论坛后端开发中的实战经验。', '最近在做一个知识分享论坛的后端，技术栈选的是 Spring Boot 3 + MyBatis-Plus + MySQL + Redis。

一、项目搭建
使用 spring-boot-starter-parent 3.4.0，配合 mybatis-plus-spring-boot3-starter。统一响应体封装成 Result<T>，成功返回 code=0，异常由全局异常处理器转换成对应的 HTTP 状态码和中文提示。

二、分页与逻辑删除
由于离线环境没有缓存 jsqlparser，分页没有使用 PaginationInnerInterceptor，而是手写 selectCount + LIMIT offset, size。删除采用逻辑删除，查询时由 MyBatis-Plus 自动拼接 deleted = 0 条件。

三、缓存与浏览量
帖子详情用 Redis 缓存，TTL 30 分钟。浏览量先在 Redis 里 INCR，再由定时任务每 60 秒累加回数据库，这样既减轻了数据库压力，也不会丢失浏览数据。

一点体会：把缓存放在独立的 Service Bean 中，可以避免 Spring AOP 自调用导致 @Cacheable 失效。', '后端开发', '', '', 120, 2, 3, 0, '2026-12-01 10:00:00', '2026-12-01 10:00:00'),
(2, 2, 'Vue 3 组合式 API 学习路线分享', '整理一条从 ref 与 reactive 到路由、状态管理与工程化的 Vue 3 学习路线，适合刚入门的前端同学。', '作为一个从选项式 API 迁移到组合式 API 的开发者，整理了一条比较平滑的学习路线。

1. 先理解响应式基础
ref 与 reactive 的区别、toRefs 的使用，以及 computed 和 watch 的适用场景。

2. 组件通信
props 与 emits、v-model、provide 与 inject，再加上插槽，基本可以覆盖大部分业务场景。

3. 路由与状态管理
vue-router 4 的组合式 API，配合轻量的 reactive store，小项目完全不需要引入 Pinia。

4. 工程化
用 Vite 搭建项目，开发时通过代理把 /api 与 /uploads 转发到后端 8080 端口，生产环境再交给 Nginx 统一处理。

学习建议：每学一个知识点就动手写一个可运行的小例子，比只看文档有效得多。', '前端开发', '', '', 86, 2, 2, 0, '2026-12-02 14:30:00', '2026-12-02 14:30:00'),
(3, 3, '大模型应用开发入门：从 Prompt 到 Agent', '从 Prompt 设计、检索增强、工具调用到 Agent 编排，分享大模型应用入门的几个关键步骤与踩坑经验。', '大模型应用开发听起来门槛很高，但入门阶段其实可以拆成几个清晰的步骤。

一、Prompt 设计
明确角色、任务、输入和输出格式。少样本示例往往比长篇描述更有效，输出格式尽量结构化，方便后续程序解析。

二、检索增强
把知识库切片、向量化后存入向量数据库，回答前先做相似度检索，再把检索结果拼进上下文，这样能显著减少模型幻觉。

三、工具调用
为模型提供函数清单和参数 schema，让它决定何时调用外部工具。实际项目里要做好参数校验和失败重试。

四、Agent 编排
把规划、执行、反思串成循环，并设置最大步数与超时。先能跑通，再逐步优化成本和时延。

附带的视频是一个示例视频，可以直接在帖子详情页播放。', '人工智能', 'https://www.w3schools.com/html/mov_bbb.mp4', '', 243, 3, 0, 0, '2026-12-03 20:15:00', '2026-12-03 20:15:00');

INSERT IGNORE INTO forum_post_like (id, post_id, user_id, created_at) VALUES
(1, 1, 2, '2026-12-01 10:30:00'),
(2, 1, 3, '2026-12-01 11:30:00'),
(3, 2, 1, '2026-12-02 15:00:00'),
(4, 2, 3, '2026-12-02 16:30:00'),
(5, 3, 1, '2026-12-03 21:00:00'),
(6, 3, 2, '2026-12-03 21:30:00'),
(7, 3, 3, '2026-12-03 22:00:00');

INSERT IGNORE INTO forum_comment (id, post_id, user_id, parent_id, content, deleted, created_at) VALUES
(1, 1, 2, NULL, '写得很清楚，尤其是分页那部分，离线环境没有 jsqlparser 确实要自己处理 👍', 0, '2026-12-01 11:00:00'),
(2, 1, 3, NULL, '缓存放在独立的 Bean 这个提醒太关键了，我之前就被自调用坑过 😄', 0, '2026-12-01 12:10:00'),
(3, 1, 1, 2, '哈哈，踩过一次坑就记住了，欢迎多交流。', 0, '2026-12-01 13:00:00'),
(4, 2, 3, NULL, '路线很实用，正在按这个顺序学 Vue 3 ✨', 0, '2026-12-02 16:00:00'),
(5, 2, 1, NULL, 'Vite 代理 /uploads 的配置能再展开讲讲吗？', 0, '2026-12-02 18:20:00');

# 知享 · 知识分享论坛 — 项目规格与接口契约（多 AI 协作基准）

## 1. 目标与范围
在 `D:\dev\code\learnCode\knowledge-forum` 创建一个前后端分离的知识分享论坛：
- 后端：Spring Boot + Redis + MyBatis-Plus + MySQL + Elasticsearch，端口 `8080`
- 前端：Vue 3 + Vite + Vue Router + Axios，端口 `5173`
- 核心功能：用户注册/登录/退出、发布/编辑/删除知识帖（普通正文 + Markdown）、动态分类与搜索、帖子详情、视频上传与播放、点赞、收藏、评论（Emoji 与一级回复）、关注用户、站内通知、举报与审核、个人中心（资料、我的内容、阅读历史、草稿箱）、管理员帖子治理后台（置顶、下架、回收站、恢复与批量操作）以及动态分类管理。
- 第一轮扩展范围（已实现）：个人中心、收藏、关注/粉丝、关注动态流、阅读历史、通知中心、Markdown 技术写作与实时预览、草稿箱（手动/自动保存、恢复、发布消耗）、举报及管理审核、Elasticsearch 7 关键词语义搜索与故障回退。对象存储暂不接入，媒体仍使用本地上传；Refresh Token、邮箱找回、标签/专栏与 AI 推荐不在本轮。
- 项目定位：知识分享论坛（技术/学习知识帖子，支持图文 + 视频）

## 2. 运行环境（已确认）
- Java 21，Maven 3.9.9；Maven 本地仓库 `D:\dev\maven\apache-maven-3.9.9-bin\apache-maven-3.9.9\warehouse`；**无外网**，构建用 `mvn -o`（离线）。
- Node 20.18，npm 11；npm 缓存已有所需包；**无外网**，安装用 `npm install --offline --no-audit --no-fund`。
- MySQL 9.0.1 @ localhost:3306，用户名 `root`，密码 `root`（已确认可连）。数据库名 `knowledge_forum`，JDBC URL 带 `createDatabaseIfNotExist=true`。
- Redis @ localhost:6379，database 0，无密码（已确认 6379 可连接）。
- Elasticsearch 7.14.0 @ `http://localhost:9200`（本机 Docker Desktop，无认证），索引 `knowledge_forum_posts_v1`；可用环境变量 `ELASTICSEARCH_URL` 覆盖。ES 是搜索加速层，不是强依赖：不可用时关键词搜索自动回退 MySQL。
- 目录权限：`D:\dev\code\learnCode\knowledge-forum` 受 Windows 沙箱限制，普通写入可能被拒绝；写文件/编辑/运行构建命令时请使用 `sandbox_permissions: "danger-full-access"` 并在 justification 中用中文说明（例如：在 D:\dev\code\learnCode\knowledge-forum 下创建项目文件）。
- 本机为 Windows；Git 提交与推送必须先获得用户明确允许。提交信息用中文（可保留 Conventional Commits 前缀）。

## 3. 后端技术栈与依赖（离线可用）
- 父 POM：`org.springframework.boot:spring-boot-starter-parent:3.4.0`，Java 21
- 依赖：
  - `org.springframework.boot:spring-boot-starter-web`
  - `org.springframework.boot:spring-boot-starter-data-redis`
  - `org.springframework.boot:spring-boot-starter-validation`
  - `com.baomidou:mybatis-plus-spring-boot3-starter:3.5.12`
  - `com.mysql:mysql-connector-j`（版本由 BOM 管理，缓存有 9.1.0）
  - `org.springframework.boot:spring-boot-starter-security`（无状态过滤器链、`BCryptPasswordEncoder`、方法级对象归属校验所需的认证主体）
  - `com.auth0:java-jwt:4.4.0`（签发/验证 HS256 JWT；不自写签名算法，正常会话无状态、不依赖 Redis 存储）
  - `org.springframework.boot:spring-boot-starter-test`（test scope，含 JUnit 5 / Mockito，用于安全过滤器单元测试）
  - `org.springframework.boot:spring-boot-starter-data-elasticsearch`（第一轮搜索加速：Spring Data 仓库管理文档写入/删除，`ElasticsearchOperations` 管理索引 mapping 与生命周期，官方类型化 `ElasticsearchClient` 发送 `SearchRequest` 检索；不手写 Elasticsearch HTTP/JSON/响应解析。请求关闭 `_source` 与部分结果，并检查 `timed_out`、`terminated_early` 和分片失败后回退 MySQL；真实 ES 7.14 已联调，事务提交后索引、失败回退）
  - 第一轮新增依赖均已缓存：前端 `marked 15.0.12`、`highlight.js 11.11.1`、`dompurify 3.2.4`；后端无额外数据库迁移框架，使用幂等 SQL/启动迁移。
- **不要使用** `PaginationInnerInterceptor`/jsqlparser（3.5.12 对应 jsqlparser 未缓存）。分页用手写 `LIMIT offset, size` + `selectCount`。
- GroupId `com.knowledgeforum`，主类 `com.knowledgeforum.KnowledgeForumApplication`。
- 使用 Lombok（`org.projectlombok:lombok`，optional，版本由 Spring Boot BOM 管理）：实体/DTO/统一响应使用 `@Data`、`@AllArgsConstructor`、`@NoArgsConstructor` 等，日志使用 `@Slf4j`。
- 后端代码需包含充分的中文注释（类级、public 方法、关键流程），方便接手项目的新人快速熟悉代码；说明设计原因、状态规则、权限边界和失败条件，而不是复述代码字面。
- 构建命令：`mvn clean package` / `mvn test` / `mvn spring-boot:run`。构建目标兼容 JDK 17，实际运行用 JDK 21；若本地缓存的 Surefire 组件不齐，不要强制离线而掩盖测试失败。不要留下未停止的 smoke test 进程。

## 4. 数据库设计（MySQL，utf8mb4）
表：`forum_user`、`forum_role`、`forum_user_role`、`forum_category`、`forum_post`、`forum_comment`、`forum_post_like`；第一轮新增 `forum_post_favorite`、`forum_user_follow`、`forum_post_history`（阅读历史）、`forum_post_draft`（草稿与正文格式）、`forum_notification`、`forum_report`。关系表用唯一键防重复，用户/帖子计数以数据库事务维护，历史 upsert 以用户+帖子唯一约束。
- `forum_user`: id BIGINT PK AUTO_INCREMENT, username VARCHAR(50) NOT NULL UNIQUE, password VARCHAR(100) NOT NULL, nickname VARCHAR(50) NOT NULL, avatar VARCHAR(255) DEFAULT '', bio VARCHAR(255) DEFAULT '', created_at DATETIME DEFAULT CURRENT_TIMESTAMP
- `forum_category`: id BIGINT PK AUTO_INCREMENT, name VARCHAR(50) NOT NULL UNIQUE, emoji VARCHAR(16) NOT NULL, color_start CHAR(7) NOT NULL, color_end CHAR(7) NOT NULL, sort_order INT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP；索引 idx_category_sort(sort_order, id)。分类注册表的唯一数据源，颜色为 `#RRGGBB`。
- `forum_post`: id PK AI, user_id BIGINT NOT NULL, title VARCHAR(200) NOT NULL, summary VARCHAR(500) DEFAULT '', content LONGTEXT NOT NULL, `content_format VARCHAR(16) NOT NULL DEFAULT 'PLAIN'`（`PLAIN` 或 `MARKDOWN`）, category VARCHAR(50) NOT NULL DEFAULT '其他', video_url VARCHAR(500) DEFAULT '', cover_url VARCHAR(500) DEFAULT '', view_count INT NOT NULL DEFAULT 0, like_count INT NOT NULL DEFAULT 0, comment_count INT NOT NULL DEFAULT 0, pinned TINYINT NOT NULL DEFAULT 0（管理员置顶）, hidden TINYINT NOT NULL DEFAULT 0（管理员下架）, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP；索引 user_id, category, created_at, idx_post_governance(deleted, hidden, pinned, created_at), idx_post_updated_at(updated_at)；约束 fk_post_category FOREIGN KEY (category) REFERENCES forum_category(name) ON UPDATE CASCADE ON DELETE RESTRICT。
- `forum_comment`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, parent_id BIGINT NULL, content VARCHAR(1000) NOT NULL, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP；索引 post_id, user_id
- `forum_post_like`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, UNIQUE KEY uk_like_post_user (post_id, user_id)
- `forum_role`: id BIGINT PK AUTO_INCREMENT, code VARCHAR(50) NOT NULL UNIQUE（Spring Security 角色码，以 `ROLE_` 开头）, name VARCHAR(50) NOT NULL。
- `forum_user_role`: user_id BIGINT NOT NULL, role_id BIGINT NOT NULL, PRIMARY KEY (user_id, role_id), KEY idx_user_role_role_id (role_id)；一个用户可有多个角色。
- 第一轮状态表：`forum_post_favorite(post_id,user_id,created_at, UNIQUE(post_id,user_id))`、`forum_user_follow(follower_id,followee_id,created_at, UNIQUE(follower_id,followee_id))`、`forum_post_history(user_id,post_id,last_read_at, UNIQUE(user_id,post_id))`、`forum_post_draft(id,user_id,title,summary,content,category,video_url,cover_url,content_format DEFAULT 'MARKDOWN',created_at,updated_at)`、`forum_notification(id,recipient_id,actor_id,type,post_id,comment_id,content,is_read,created_at)`、`forum_report(id,reporter_id,target_type,target_id,reason,detail,status,resolution,handled_by,handled_at,created_at)`；完整字段与约束以 `backend/src/main/resources/sql/schema.sql` 为准。草稿最多 20 条/用户；通知含 LIKE/COMMENT/REPLY/FOLLOW/SYSTEM 等，取消点赞/关注或删除评论会撤回相应通知；举报状态 PENDING/RESOLVED/DISMISSED。
- 逻辑删除：`deleted`（0 正常 1 删除），MyBatis-Plus `@TableLogic` + 全局配置。
- 初始化与旧库迁移：`spring.sql.init.mode=always`，`classpath:sql/schema.sql` 与 `classpath:sql/data.sql`，使用 `CREATE TABLE IF NOT EXISTS` 和 `INSERT IGNORE` 保证幂等；`forum_category` 必须先于 `forum_post` 建立，`data.sql` 先写入 7 个默认分类再写入示例帖。`CREATE TABLE IF NOT EXISTS` 不会为旧表加列或改外键，因此 `config/PostSchemaMigration`（`@Component`、`@DependsOnDatabaseInitialization`、`InitializingBean`）在启动时查询 `information_schema`：补齐 `pinned`、`hidden`、`content_format` 和索引，并幂等创建第一轮新表；对旧帖中未被默认分类覆盖的值，将空白或「全部」归入「其他」，其余未知值保留名称并使用通用 emoji/中性灰渐变补建，避免静默丢失旧分类；随后仅在约束缺失时添加 `fk_post_category`。重复启动无副作用，旧帖子默认未置顶、未下架，正文按 `PLAIN` 处理。仅新增结构不写入演示垃圾；媒体仍为本地 `backend/uploads`，无对象存储。
- 种子数据：
  - 7 个动态分类（显示顺序/排序值）：后端开发 ⚙️ `#0F766E → #14B8A6`(1)、前端开发 🎨 `#2563EB → #38BDF8`(2)、人工智能 🤖 `#7C3AED → #D946EF`(3)、数据库 🗄️ `#B45309 → #F59E0B`(4)、运维部署 🚀 `#EA580C → #FB923C`(5)、算法 🧮 `#4F46E5 → #818CF8`(6)、其他 📚 `#64748B → #94A3B8`(7)。
  - 用户：`admin`/`123456`（昵称 站长小知）、`demo`/`123456`（极客阿明）、`momo`/`123456`（前端喵），密码用 BCrypt 哈希（真实可登录）。种子/迁移幂等写入角色 `ROLE_USER`（普通用户）与 `ROLE_ADMIN`（管理员）；所有既有用户补齐普通用户角色，`admin` 额外拥有管理员角色。新注册用户在同一事务内只授予 `ROLE_USER`。
  - 3 篇示例帖：ID 1 后端开发（Spring Boot 3 + MyBatis-Plus 实战笔记）、ID 2 前端开发（Vue 3 组合式 API 学习路线分享）、ID 3 人工智能（大模型应用开发入门：从 Prompt 到 Agent，video_url 使用示例视频 `https://www.w3schools.com/html/mov_bbb.mp4`）。内容含换行分段。
  - 示例评论（含 emoji，如 `👍`、`😄`，至少一条 parent_id 回复）。

## 5. 后端 API 契约（所有接口前缀 `/api`）
统一响应：成功 `{ "code": 0, "message": "success", "data": ... }`；失败返回对应 HTTP 状态码（400/401/403/404/409/413/500）且响应体 `{ "code": <HTTP状态码>, "message": "中文提示", "data": null }`。
日期时间字段（LocalDateTime）JSON 格式统一 `yyyy-MM-dd HH:mm:ss`（Asia/Shanghai）。
认证：请求头 `Authorization: Bearer <JWT>`。当前实现由 `auth0/java-jwt` 签发 HMAC-SHA256 JWT，`iss=knowledge-forum`、`aud=knowledge-forum-api`、`sub` 为数字用户 ID、带随机 `jti`、`iat`、`exp`；默认 TTL `app.jwt.ttl=7d`，不在 JWT 中放密码、角色或用户资料。密钥来自 `app.jwt.secret`，必须至少 32 个 UTF-8 字节；本地开发可用 application.yml 的占位默认值，生产必须由环境变量 `JWT_SECRET` 覆盖为强随机值，泄露或轮换密钥会使全部旧令牌验签失败。正常登录不写 Redis 会话快照；Redis 仅保存退出拒绝名单 `forum:jwt:revoked:{jti}`，值为 `"1"`，TTL 为令牌剩余有效期。验证顺序为：固定算法验签并用库校验 `iss/aud/exp` 及必需声明 → 查询 Redis 拒绝名单（只有明确返回未撤销才继续，`null`/异常 fail-closed）→ 按 `sub` 读取仍存在的用户 → 每次请求从 `forum_user_role` 实时查角色。**角色不写入 JWT/Redis 快照**：角色为空、令牌无效/被撤销或用户已删按匿名处理；降权、角色撤销、删除用户立即生效。切换 JWT 后旧 `forum:token:*` 随机令牌不再接受，旧键到期后自然消失。

### 数据对象
- `UserVO`: `{ id, username, nickname, avatar, bio, roles }`。`roles` 只是本次响应给前端的按钮能力提示；注册、登录、`/api/auth/me` 可返回，帖子/评论的作者信息不返回角色。不得信任客户端传来的 roles。
- `PostListVO`: `{ id, title, summary, category, coverUrl, videoUrl, author: UserVO, viewCount, likeCount, commentCount, pinned: Boolean, contentFormat: "PLAIN"|"MARKDOWN", createdAt }`；`pinned` 为管理员置顶标记，仅对有效且展示中的帖子有意义
- `PostDetailVO`: 在 PostListVO 基础上加 `{ content, liked: boolean, favorited: boolean, favoriteCount }`（收藏字段供详情按钮状态；未登录为 false；作者关注状态由公开用户资料接口取得）
- `CommentVO`: `{ id, postId, parentId, content, author: UserVO, createdAt }`（parentId 为 null 表示顶级评论）
- `PageResult<T>`: `{ records: T[], total, page, size, pages }`
- `AdminPostVO`: `{ id, title, summary, category, coverUrl, author: UserVO, viewCount, likeCount, commentCount, pinned, hidden, deleted, status, createdAt, updatedAt }`。`status` 按 deleted → `deleted`、hidden → `hidden`、否则 `published` 派生；`pinned` 是独立标记，有效且置顶时仍为 `published`。管理列表刻意不返回正文，摘要为空时从正文截取。
- `AdminPostStatsVO`: `{ total, published, pinned, hidden, deleted, totalViews, totalLikes, totalComments }`；`total` 为未删除总数（published + hidden，pinned 是其子集），`deleted` 为回收站数量；累计浏览/点赞/评论仅统计未删除帖子。
- `PostFlagsRequest`: `{ pinned?: Boolean, hidden?: Boolean }`，至少一个字段，包装类型区分未提交与 false。`BatchPostActionRequest`: `{ ids: Long[](1–100、非空去重), action: PIN|UNPIN|HIDE|UNHIDE|DELETE|RESTORE }`。`BatchActionResult`: `{ action, affected }`。
- `CategoryVO`: `{ id, name, emoji, colorStart, colorEnd, sortOrder }`；公开注册表不包含引用计数或审计时间。`AdminCategoryVO`: 公开字段加 `{ postCount, createdAt, updatedAt }`，`postCount` 统计引用该名称的全部帖子（包括下架、回收站）。
- `CategoryRequest`: `{ name(必填≤50，拒「全部」且唯一), emoji(必填≤16), colorStart(必填 `^#[0-9a-fA-F]{6}$`), colorEnd(同), sortOrder(可空，0–9999) }`；后端 trim 名称与 emoji，颜色统一转大写，缺省排序取当前最大值 +1。
- `UserProfileVO`: `{ user: UserVO, postCount, followerCount, followingCount, receivedLikeCount, following, self }`；资料更新 `ProfileUpdateRequest`: `{ nickname(必填 1–50), bio(≤255), avatar(≤255) }`；社交切换返回 `FollowResultVO { following, followerCount }`、`FavoriteResultVO { favorited, favoriteCount }`；`UserVO` 永不包含密码。
- `DraftVO`: `{ id, title, summary, content, category, videoUrl, coverUrl, contentFormat, createdAt, updatedAt }`；`DraftSummaryVO` 不含正文；`DraftRequest` 允许所有字段为空以保存半成品（文本字段 trim、正文原样保留、格式只允许 PLAIN/MARKDOWN，默认 MARKDOWN），发布时才套用正式帖子校验；每用户最多 20 条，超出报 400，不自动删除旧草稿。
- `NotificationVO`: `{ id, type, actor: UserVO|null, postId, commentId, content, read, createdAt }`；`UnreadCountVO`: `{ count }`；`type` 为 LIKE/COMMENT/REPLY/FOLLOW/SYSTEM 等，`actor` 尽量解析最新用户资料/头像，阅读对象删除后由前端降级展示。
- `ReportRequest`: `{ targetType: "POST"|"COMMENT", targetId, reason(必填≤50), detail(≤500) }`；`ReportActionRequest`: `{ action: "DELETE"|"DISMISS", note(≤500) }`；`ReportVO`: `{ id, targetType, targetId, reason, detail, status, resolution, reporter, targetAuthor, targetTitle, targetSnippet, postId, handledBy, handledAt, createdAt }`；`ReportStatsVO`: `{ pending, resolved, dismissed, total }`。状态：PENDING→RESOLVED（核实删除成功）/DISMISSED（驳回），重复处置 409；同一举报人对同一目标已有 PENDING 时重复提交 409；创建举报在事务内先锁举报人行再查重，防并发重复。
- 第一轮个人列表 VO：`UserCommentVO`: `{ id, content, postId, postTitle, parentId, createdAt }`；`ReadingHistoryVO`: `{ post: PostListVO, viewedAt }`；我的收藏/点赞/作品与公开用户作品复用 `PostListVO`。

### 接口清单
1. `POST /api/auth/register` body `{ username, password, nickname }`（username 3-20 字母数字下划线，password 6-32，nickname 1-20）→ 在同一事务写入账户与 `ROLE_USER` 关联后自动登录，返回 `{ token, user: UserVO }`。用户名重复抛 409；响应不含密码或哈希。
2. `POST /api/auth/login` body `{ username, password }` → `{ token, user: UserVO }`。未知用户名与错误密码统一返回 401 和同一句「用户名或密码错误」，不暴露账号是否存在。
3. `POST /api/auth/logout`（必须携带有效令牌，匿名 401）→ data null，将当前 JWT 的 `jti` 写入 Redis 拒绝名单直到其原 `exp`；无效/过期令牌直接忽略，重复退出幂等。只撤销当前这一枚令牌，同账号其他设备的 JWT 不受影响；服务端不维护正常会话，单枚丢失令牌的提前全量召回需轮换密钥。
4. `GET /api/auth/me`（需登录）→ UserVO。
5. `GET /api/posts?page=1&size=9&category=&keyword=&sort=latest`（无需登录）→ `PageResult<PostListVO>`。`category` 为空或 `全部` 不过滤；`keyword` 模糊匹配 title/summary/content：第一轮先走 Elasticsearch，索引只含公开可见（未删/未下架）文档；关键词+分类组合时必须同时满足，带关键词且 sort 为 `relevance`（或非 latest/hot/views 的相关排序）时按 ES 相关性排序，`latest/hot/views` 仍按数据库字段排序；ES 不可用/超时/结果窗口不完整自动回退 MySQL LIKE（回退时保持安全可见性，不接受非法 sort）。`sort`: `latest`（created_at desc，默认）、`hot`、`views`；size 上限 50；MySQL 侧始终以 deleted=0 AND hidden=0 过滤，并把 pinned 有效帖排在同排序普通帖之前；summary 为空时由 content 截取（纯文本/剥离 Markdown 后前 120 字符）；空正文/草稿不能查询。
6. `GET /api/posts/categories` → 动态 `List<CategoryVO>`，按 `sort_order ASC, id ASC`。初始含上述 7 个默认分类；不再返回固定字符串数组或后端硬编码的「全部」，前端注册表负责在最前插「全部」筛选项。发布/更新帖子时 `category` 仍必填，由 `PostService` 调用 `CategoryService.requireAssignable` 验证非空、不是「全部」且存在于当前注册表。
7. `GET /api/posts/{id}`（可选登录）→ `PostDetailVO`；不存在、已删或已下架统一 404（不泄露下架内容）。每次成功访问浏览量 +1（Redis 计数，见第 6 节）。若带有效 token，`liked` 表示当前用户是否点赞。公开评论读取/发表、点赞等资源操作同样把已下架或已删除帖子视为不存在。
8. `POST /api/posts`（需登录）body `{ title(必填 ≤200), summary(≤500), content(必填 ≤50000), category(必填), videoUrl(≤500), coverUrl(≤500), contentFormat(可空 "PLAIN"|"MARKDOWN") }` → 新建 PostDetailVO（liked=false）；省略格式新帖默认 PLAIN。创建/更新事务提交后索引 ES；索引失败不回滚数据库写。
9. `PUT /api/posts/{id}`（需登录，仅作者可改）body 同上 → 更新后的 PostDetailVO。非作者一律 403，管理员也不能代改。编辑已有帖省略 contentFormat 保留原格式，显式传入才切换；Markdown 正文在服务端按纯文本约束与安全边界存储，展示端统一清洗。
10. `DELETE /api/posts/{id}`（需登录，作者或管理员）→ data null；逻辑删除帖子并维护计数/缓存。其他登录用户 403。
11. `POST /api/posts/{id}/like`（需登录）→ 切换点赞，返回 `{ liked: boolean, likeCount: number }`；用事务保证 like_count 同步；处理重复键并发。
12. `GET /api/posts/{postId}/comments`（无需登录）→ `List<CommentVO>`，按 created_at ASC 排序（不含已删除），每条带 author。
13. `POST /api/posts/{postId}/comments`（需登录）body `{ content(必填 ≤1000), parentId(可空) }` → 新建 CommentVO；校验帖子存在；若 parentId 存在须属于同帖且未删除；仅支持一级回复：若父评论本身是回复，则归并到其根评论 id；同步 forum_post.comment_count +1。
14. `DELETE /api/comments/{id}`（需登录，评论作者或管理员）→ data null；逻辑删除评论并把 forum_post.comment_count -1（不小于 0），其他登录用户 403。
15. `POST /api/upload`（需登录，multipart/form-data，字段名 `file`，可带 `type=image|video`；类型也可由 content-type/扩展名推断）→ `{ url: "/uploads/yyyy/MM/<uuid>.<ext>", type: "image"|"video", originalName, size }`。图片限制 5MB（jpg/jpeg/png/gif/webp），视频限制 200MB（mp4/webm/ogg/mov）；不合规抛 400/413。保存目录 `app.upload-dir`（默认 `./uploads`），按年月子目录。`/uploads/**` 通过 ResourceHandler 静态映射到该目录。Spring multipart max-file-size 200MB, max-request-size 210MB。

### 管理员接口（全部要求实时 `ROLE_ADMIN`）
16. `GET /api/admin/posts?page=1&size=10&keyword=&category=&status=all&sort=latest` → `PageResult<AdminPostVO>`。`size` 限制 1–50；`status`: `all`(默认)/`published`/`pinned`/`hidden`/`deleted`；`sort`: `latest`(默认，created_at)/`updated`(updated_at)/`hot`(like_count,comment_count,view_count)/`views`(view_count)；未知 status/sort 回退默认值，`category` 空或「全部」不过滤，keyword 匹配标题/摘要/内容/作者名。治理查询可显式读取 hidden、deleted 记录。
17. `GET /api/admin/posts/stats` → `AdminPostStatsVO`。统计口径见数据对象，不包含回收站对有效数量和累计互动的抬高。
18. `PUT /api/admin/posts/{id}/flags` body `PostFlagsRequest` → 更新后的 `AdminPostVO`。至少一个字段；`pinned` 与 `hidden` 独立可同时为 true；不存在的 id 返回 404；回收站记录不能直接 flags，返回 400「回收站中的帖子请先恢复再操作」。从 flags 改变 `hidden` 影响公开可见性；恢复后保留原标记。成功后 `evict(id)` 失效帖子详情缓存。
19. `DELETE /api/admin/posts/{id}` → data null，把帖子移入回收站（逻辑删除，点赞/评论数据不物理删除）；不存在 404；已在回收站 400「帖子已经在回收站中」；成功后失效详情缓存。
20. `POST /api/admin/posts/{id}/restore` → `AdminPostVO`；只恢复在回收站的帖子，否则 400「帖子不在回收站中」/不存在 404；恢复保留 pinned/hidden 和互动数据，成功后失效缓存。
21. `POST /api/admin/posts/batch` body `BatchPostActionRequest` → `BatchActionResult`。`ids` 非空、最多 100、元素非空；同请求重复 id 去重，`affected` 是去重后处理数量。支持 PIN/UNPIN/HIDE/UNHIDE/DELETE/RESTORE；整批在单事务执行，任何 id 不存在、状态不允许或 action 非法则整批回滚并抛 404/400，不会部分提交；成功后逐项 evict 详情缓存。幂等语义：已置顶再 PIN 等重复标记操作只保留最终状态，不重复暴露错误；DELETE/RESTORE 对错误当前状态拒绝。

### 动态分类管理接口（全部要求实时 `ROLE_ADMIN`）
22. `GET /api/admin/categories` → `List<AdminCategoryVO>`，按 `sort_order ASC, id ASC`，含每个分类的引用帖子数与创建/更新时间，供 `/admin/categories` 工作台使用。公开读取是 `GET /api/posts/categories`，两者不共用含管理字段的响应对象。
23. `POST /api/admin/categories` body `CategoryRequest` → 新 `AdminCategoryVO`。权限与校验失败分别 403/400；名称重复（规范化后）返回 409，不覆盖旧分类；新增不影响现有帖子和缓存。
24. `PUT /api/admin/categories/{id}` body `CategoryRequest` → 更新后的 `AdminCategoryVO`。不存在 404、重名 409；名称修改利用外键 `ON UPDATE CASCADE` 同步 `forum_post.category`，并在更新前取得引用帖子 id，成功后逐篇 `PostCacheService.evict`，避免旧详情继续返回旧名称/旧配色。emoji、颜色、排序也即时反映到公开注册表。
25. `DELETE /api/admin/categories/{id}` → 成功 `data: null`。不存在 404；仍有任意状态帖子引用（`postCount > 0`）返回 409 并携带中文引用数量提示；只剩一个分类时返回 400，至少保留一个可用选项；只有无引用且非末尾分类才物理删除。前端对已知有引用项禁用删除，但后端不依赖前端状态。

### 第一轮新增接口（全部 `/api` 前缀；除公开主页/列表外需有效 JWT）
26. `GET /api/me/profile` → `UserProfileVO`；`PUT /api/me/profile` body `ProfileUpdateRequest` → 最新资料；昵称/头像更新会体现在后续帖子作者资料并触发相关通知查看最新用户信息，退出登录等旧令牌语义不变。
27. `GET /api/me/posts`、`/api/me/likes`、`/api/me/favorites`、`/api/me/comments`、`/api/me/history`：分页 `page,size`；分别返回我发布的帖子、点赞列表、收藏列表、我的评论（`UserCommentVO`）、阅读历史（`ReadingHistoryVO`），仅本人数据，不因他人下架/删除而暴露隐藏正文。
28. `GET /api/users/{id}` → 公开 `UserProfileVO`；`GET /api/users/{id}/posts` 分页公开可见作品；`GET /api/users/{id}/followers`、`/following` 分页列表。`POST /api/users/{id}/follow` 切换关注 → `FollowResultVO`；不能关注自己 400；关注者/被关注者行锁串行化防重复通知，取消关注同时撤回该 FOLLOW 通知（已读也撤回），并发安全。
29. `POST /api/posts/{id}/favorite` 切换收藏 → `FavoriteResultVO`；仅公开有效帖可操作，重复/取消幂等；收藏计数以数据库为准。关注/收藏/阅读不修改原帖正文。
30. `GET /api/drafts?page=&size=` → 我的草稿摘要分页（只本人）；`POST /api/drafts` → `DraftVO`（保存草稿，可指定 `contentFormat`，默认 MARKDOWN）；`GET/PUT/DELETE /api/drafts/{id}` → 获取/更新/删除自己的草稿（他人按 404）；每用户最多 20 条，满了需先删除；发布正式帖时在同一数据库事务消耗源草稿（发布失败回滚不丢草稿）。保存草稿不会创建正式帖/索引文档。
31. `GET /api/notifications?page=&size=&unreadOnly=` → `PageResult<NotificationVO>`（仅接收者为当前用户）；`GET /api/notifications/unread-count` → `UnreadCountVO`；`PUT /api/notifications/{id}/read`、`PUT /api/notifications/read-all`（幂等，不存在/他人 404；全部已读返回本次更新数量）；`DELETE /api/notifications/{id}` 仅本人删除。生成事件：评论/一级回复、点赞/取消点赞、关注/取关、举报处理结果等；系统通知 actor 可空。前端铃铛以 unread-count 为准，列表页另查询一次未读列表用于页签计数。
32. `POST /api/reports` → 创建 PENDING 举报（仅可举报可见的他人帖子/评论，自举报 400，目标不存在/不可见 404；同人同目标已有 PENDING 返回 409）；`GET /api/reports/mine?page=&size=` → 我的举报分页及状态/处理结果。举报创建不会自动删除内容；评论举报目标父帖已删/下架时按不可见规则处理。
33. `GET /api/admin/reports?page=&size=&status=&targetType=` → `PageResult<ReportVO>`；`GET /api/admin/reports/stats` → `ReportStatsVO`；`PUT /api/admin/reports/{id}/handle` body `ReportActionRequest` → 最新 ReportVO。仅 PENDING 可处理、重复/不存在 409/404；DELETE 通过 CAS 结案 RESOLVED，再复用管理员删除流程逻辑删除目标（帖子进入回收站、评论逻辑删除并维护计数/缓存/索引；目标已不可见视为已达成，仍结案），记录 resolution/handledBy/handledAt，通知举报人，并在帖子/评论确实被处理时通知内容作者；DISMISS 仅结案 DISMISSED、记录备注，不触碰内容、不通知被举报者；两动作均通知举报人，通知失败不回滚审核。所有 `/api/admin/reports/**` 实时 ROLE_ADMIN 门禁，管理员不能借举报审核修改正文。
34. `GET /api/posts/following?page=1&size=10&category=&sort=latest` → `PageResult<PostListVO>`。必须携带有效用户 JWT（匿名或非 `ROLE_USER` 均不可访问，且 `SecurityConfig` 的规则必须位于公开 `GET /api/posts/*` 之前）；不接受客户端传入用户 ID，作者范围完全来自 `UserContext` 的当前用户。只返回当前用户关注的其他作者未删除、未下架帖子，排除自己的作品；支持动态分类精确筛选与 `latest/hot/views` 排序，未知排序和 `relevance` 回退 `latest`，置顶帖子优先；空关注/无匹配返回规范的 `total=0,pages=0,records=[]`，越界页码返回空页且分页上限用 long 计算，避免整数溢出。该接口只读、不改变原帖，也不要求 Elasticsearch。

### 安全/鉴权细节（当前实现）
- `SecurityConfig` 启用无状态 Spring Security：关闭 CSRF（认证仅 Bearer 头、不靠 Cookie 会话）、HttpBasic、表单登录与默认 `/logout`；`SessionCreationPolicy.STATELESS`。`SecurityFilterChain` 按路径/方法做默认拒绝的粗粒度门禁：只匿名开放 `POST /api/auth/login|register`、只读的帖子/分类注册表/详情/评论 GET、上传资源 GET/HEAD 和 OPTIONS 预检；`/api/admin/**` 必须有效认证且 authority 含 `ROLE_ADMIN`（匿名 401，普通用户 403），其规则位于普通 `/api/**` 需 `ROLE_USER` 之前；其他 `/api/**` 需要有效认证并具备 `ROLE_USER`，其余未知路径拒绝。`AdminPostService`、`CategoryService` 每个公开方法入口另调用 `UserContext.requireAdmin()` 做业务层纵深校验。公开分类列表只暴露展示字段，分类管理列表、新增、修改、删除都在 `/api/admin/categories/**` 管理员门禁之后。
- `JwtAuthenticationFilter` 从 `Authorization: Bearer ...` 提取纯 JWT，先委派 `AuthService` 做签名、issuer/audience、过期、拒绝名单与用户存在性验证，再查询数据库实时角色写入 `SecurityContext`；只有角色非空才认证，只清理本过滤器建立的上下文。`JwtTokenService` 集中处理算法/声明/密钥强度校验（弱密钥或非正 TTL 启动失败），`AuthService` 对签发、退出和令牌状态做业务封装。无令牌/格式错/验签失败/过期→匿名，由授权规则返回 401；已认证但资源归属不符→业务层 403。Redis 拒绝名单返回 `null`/抛异常、数据库或角色查询运行时异常均清空/不建立认证并按未登录处理，**绝不 fail-open**。
- 入口/拒绝处理统一输出 `{code,message,data:null}` 的 JSON 401/403。`UserContext` 只读取当前 Spring Security 认证主体，不再依赖可绕过的 MVC 拦截器或自填请求头；控制器需要认证时取主体，登录/退出状态由过滤器链强制。
- 对象级授权必须留在服务层：帖子更新/删除、评论删除等先加载未删资源，再以当前认证用户的有效 ID 对比作者 ID；管理员保留删除他人帖子/评论的内容治理能力，并可通过专门管理接口设置置顶/下架/回收站/恢复，但不可修改他人帖子正文或冒充作者。已删除资源对普通接口返回 404，重复 DELETE 不暴露内容；管理列表例外是在独立 ROLE_ADMIN 门禁下明确查询回收站。不得只依赖前端隐藏按钮。
- 角色来自数据库 `forum_role.code`，不是请求参数/自报字段；更新角色后无需重新登录才生效。页面只将 `/auth/me` 或登录/注册返回的 `roles` 当展示提示：`ROLE_ADMIN` 可看到「管理后台」导航入口（桌面「管理后台」、移动「帖子管理后台」）和他人内容的管理员删除按钮，普通用户只看到自己的操作，并且前端守卫 `requiresAdmin` 会把误入 `/admin/posts` 的普通用户送回首页；菜单隐藏/路由守卫只是体验优化，API 仍独立拒绝。
- 密码仅以 BCrypt 哈希保存/校验，不记录明文日志，不返回响应；未知账号与错误密码的失败信息一致。
- `@EnableCaching` + 自定义 `RedisCacheManager`（JSON 序列化，TTL 30 分钟，禁用 null 缓存）用于帖子详情缓存 `postDetail`，key 为帖子 id。由于详情含当前用户相关 `liked`，缓存中只保存不含 liked 的基础详情（liked 默认 false 或由外层根据当前用户设置），同时缓存公开的 `pinned`；下架使公开读取失效/不可用，旧缓存不能继续暴露。创建/更新/删除帖子、管理员置顶/下架/移入回收站/恢复、点赞、增删评论、浏览量落库时清理对应缓存。分类改名还会清除该分类下所有引用帖的详情缓存；分类注册表本身不使用 Redis，只查询 MySQL 以保证管理端变更即时一致。注意 Spring 代理自调用问题：缓存方法放在独立 Bean（如 PostCacheService）；管理 API 不新增 Redis 缓存。
- 浏览量：`GET /api/posts/{id}` 时 Redis `INCR forum:post:views:{id}`并把 id 加入 set `forum:post:views:dirty`；详情返回的 viewCount = 缓存/数据库基础值 + Redis 中待落库增量。定时任务每 60 秒把增量累加回数据库并清缓存（同步时注意先 get 后 delete，删除 dirty 标记）。启动类开启 `@EnableScheduling`。
- CORS：允许 `http://localhost:5173`（或 allowedOriginPatterns("*")、无 credentials）对 `/api/**`。
- 密码 BCrypt；日志不打印密码；不返回密码字段。
- 全局异常处理：BusinessException、MethodArgumentNotValidException/BindException、HttpMessageNotReadableException、MaxUploadSizeExceededException、其他 Exception 统一转统一响应格式，控制台可打印堆栈。
- **第一轮权限边界**：公开只读新增 `GET /api/users/{id}`、`/api/users/{id}/posts`、`/api/users/{id}/followers`、`/api/users/{id}/following`；`GET /api/posts/following` 必须登录且具有 `ROLE_USER`，规则先于公开帖子通配规则匹配，控制器只从认证上下文取当前用户。其余 `/api/me/**`、`/api/drafts/**`、`/api/notifications/**`、`/api/reports/**`、`/api/posts/{id}/favorite`、`/api/users/{id}/follow` 都需有效 JWT + ROLE_USER（/api/admin/reports/** 需实时 ROLE_ADMIN）。个人资料、草稿、收藏/历史、通知、关注动态永远按 `UserContext` 当前用户过滤，不能通过请求参数读改别人数据；公开主页不暴露邮箱/密码。举报可读仅本人；管理举报接口服务层再次 `UserContext.requireAdmin()`。
- **通知/举报一致性**：评论/回复在事务内生成通知，点赞/取消点赞维护 LIKE 通知，关注事务内行锁防重复，取关撤回 FOLLOW 通知（已读也撤回）；阅读历史 upsert。通知写入故障不阻断主业务。举报创建锁举报人行防并发重复；审核 CAS 只允许 PENDING 结案，DELETE 复用 `PostService.delete(adminId)` / `CommentService.delete(adminId)`，帖子进入回收站、评论逻辑删除，失败抛异常整体回滚；通知在提交成果之后旁路发送，失败不回滚审核。
- **搜索同步边界**：`PostSearchService` 在启动时幂等创建 `knowledge_forum_posts_v1` 并 `reindexAll()` 公开可见帖子；新增/编辑/删除/管理员下架恢复置顶/评论数或点赞数变化/浏览量落库/分类改名时，索引更新登记到事务 afterCommit（无事务立即执行）。ES 请求失败只 warn 限频不回滚业务；读搜索连接失败/超时/结果异常回退 MySQL LIKE。搜索只做加速，不改变权威数据在 MySQL。分类改名提交后逐篇 `indexPost`，回滚不发索引请求、单篇失败不阻断改名。分类改名实时验收覆盖新名+关键词立即命中、旧名不再命中。
- **Markdown 安全**：后端把 Markdown 原文存 `content`，格式字段只允许 PLAIN/MARKDOWN；摘要生成剥离 Markdown 标记避免展示原始符号/脚本。前端渲染 `marked` 后用 `DOMPurify` 清洗，`highlight.js` 负责代码高亮，代码块复制；禁止 `javascript:` 等危险链接；不信任用户提交的原始 HTML。旧 PLAIN 内容继续按原纯文本换行渲染。

### 后端包结构（当前实现）
- `com.knowledgeforum`: 旧基线类全部保留；第一轮在 `controller` 新增 `MeController, UserController, FavoriteController, DraftController, NotificationController, ReportController, AdminReportController`，在 `service` 新增 `PostSearchService, UserSocialService, DraftService, NotificationService, ReportService`，`mapper` 新增 `FavoriteMapper, UserFollowMapper, ReadingHistoryMapper, PostDraftMapper, NotificationMapper, ReportMapper`；`entity` 新增 `Favorite, UserFollow, ReadingHistory, PostDraft, Notification, Report`；`dto` 新增 `UserProfileVO, ProfileUpdateRequest, FollowResultVO, FavoriteResultVO, DraftRequest, DraftVO, DraftSummaryVO, UserCommentVO, ReadingHistoryVO, NotificationVO, UnreadCountVO, ReportRequest, ReportActionRequest, ReportVO, ReportStatsVO`；`PostListVO` 增 `contentFormat`、`PostDetailVO` 增 `favorited/favoriteCount`、`Post` 增 `contentFormat`。`PostSearchService` 负责 ES 索引/查询/同步，`PostCacheService.toPostListVO` 统一列表摘要映射。`CategoryService` 构造注入 `PostSearchService`，仅名称实际变化时刷新受影响帖文档。关注动态由 `PostService.listFollowing` 提供，复用公开列表的可见性、置顶优先、排序和 VO 映射，但作者范围以关注关系子查询限定并排除自己。
- 第一轮测试：在旧 5 类基础上新增 `PostCacheServiceSummaryTest(3), PostSearchServiceTest(11), PostSearchCountRefreshTest(3), NotificationServiceFollowNotificationTest(7), UserSocialServiceFollowNotificationTest(4), ReportServiceCreateConcurrencyTest(5), PostServiceFollowingFeedTest(6), PostFollowingSecurityTest(6)`，并更新 `CategoryServiceTest(12)`；`src/test/java` 合计 13 个测试类、**93 项**通过（0 失败/0 错误/0 跳过）。搜索测试覆盖官方类型化 `SearchRequest` 的权重、过滤、排序和分页、不获取 `_source`、禁止部分结果、`timed_out`/`terminated_early`/分片失败回退、`WAIT_UNTIL` 刷新、真实事务提交/回滚边界、异常静默降级、可见性与分页；真实 ES 的中文索引、日期 mapping、同步与回退另由真实 API/浏览器联调验证。关注流单测覆盖关注关系范围、排除自己、隐藏/删除、分类/排序/分页与空态；安全测试真实经过 SecurityConfig 过滤器链覆盖匿名单、伪令牌、错误角色、参数转发和公开帖子读取不回归。旧的 `AuthInterceptor`、`RedisBearerTokenFilter` 及旧测试已删除，不保留双重登录解析。
- application.yml 配置见第 2 节环境与第 4 节；Redis: `spring.data.redis.host=localhost, port=6379, database=0, timeout=3s`。认证配置 `app.jwt.secret`（`${JWT_SECRET:...}`，至少 32 字节）、`app.jwt.ttl`（`7d`）；仓库内默认密钥仅用于本地开发，非生产密钥。当前工作区本地 `server.port` 可因运行环境设为其他端口（当前 yml 为 8081），修改后需同步前端代理/启动脚本。
- 上传 URL 与静态资源映射要兼容后端 8080 与前端 Vite 代理 `/uploads`。

## 6. 前端规格（Vue 3 + Vite）
- 基线依赖：`vue: 3.5.11`、`vue-router: 4.4.5`、`axios: 1.7.7`；devDependencies `vite: 5.4.8`、`@vitejs/plugin-vue: 5.1.4`。第一轮增加 `marked: 15.0.12`、`highlight.js: 11.11.1`、`dompurify: 3.2.4`（版本与锁文件见 `frontend/package.json`）。仍不用 Pinia；使用轻量 reactive store。`npm run build` 成功（仅有既有动态导入 warning，不影响产物）。
- `vite.config.js`: port 5173，proxy `/api` 与 `/uploads` → `http://localhost:8080`，changeOrigin true。
- 视觉：现代清爽知识社区风格，自定义 CSS（设计变量、渐变 Hero、卡片、圆角、轻阴影、响应式适配移动端）；品牌名「知享」或「知享论坛」，标语「分享知识，连接思考」。分类图标与封面渐变色来自后端注册表，不保留写死在前端的分类枚举或重复配色表。分类渐变的文字颜色必须按 WCAG 相对亮度从白色 `#ffffff` 和深墨色 `#0f172a` 中自动选择对比度更高且达到小字 AA 4.5:1 的方案；`PostCard`、`PostDetailView`、`AdminCategoriesView` 共用 `categoryTextTone()`/`categoryInk()`，不能为浅色渐变直接写死白字。不要引入外部字体/图片 CDN。
- 路由：`/` HomeView、`/post/:id` PostDetailView、`/editor` PostEditorView 新建、`/editor/:id` PostEditorView 编辑已发布帖、`/drafts/:id` PostEditorView 编辑草稿、`/user/:id` UserProfileView 公开主页、`/me` UserCenterView、`/notifications` NotificationsView（三者需登录）、`/admin/posts` AdminPostsView、`/admin/categories` AdminCategoriesView、`/admin/reports` AdminReportsView（三者 `requiresAdmin`：仅实时 `ROLE_ADMIN`，普通用户回首页并提示，匿名先去登录）、`/login`、`/register`、通配 404。
- 状态/请求：`src/store/auth.js` 用 reactive 管理 token/user，localStorage 持久化；axios 实例 baseURL `/api`，请求拦截器附带 Bearer token，响应拦截器返回 `response.data.data`，失败时读取 `error.response.data.message` 并提示。401 会话恢复由拦截器集中处理且并发幂等：在清理 token 前捕获当前路由完整 `fullPath`（排除 `/login`、`/register`），置 `auth.redirectingToLogin` 标记后清理登录态，再跳转 `/login?redirect=<原地址>`；其余并发 401 不重复导航覆盖回跳目标。首页 `auth.token` watcher 在重定向标记存在时不得把关注流地址归一化成默认发现页，因此过期令牌也能在重新登录后回到原 `feed/category/sort/page`；主动退出和恢复失败均清除标记，不扩大任何权限。
- 组件/页面：
  - Navbar：logo、搜索框（回车/点击跳 `/?q=关键词`）、首页/发布入口、仅管理员可见的桌面「管理后台」与移动菜单「帖子管理后台」（链到 `/admin/posts`）、登录/注册或用户昵称+下拉（发布/退出），移动端可用；退出管理入口消失。
  - HomeView：Hero 标题副标题 + 大搜索框；登录用户可在「发现 / 关注动态」之间切换（游客点击关注动态提示登录并回跳），关注动态读取 `GET /api/posts/following` 且只在无关键词时生效，切换时保留分类/排序/页码并同步 `route.query.feed=following`；提交关键词回到全站发现搜索。关注流有独立空态：未关注任何人为 `no-following`，已关注但暂无公开作品为 `no-posts`；请求用序号防止陈旧响应及慢速 `/me/profile` 覆盖新状态。分类 chips（来自 `/api/posts/categories`）；排序 tabs 最新(latest)/热门(hot)/最多浏览(views)；帖子卡片网格（封面图或分类渐变占位、视频角标、标题、摘要、作者头像/昵称、浏览/点赞/评论数、时间）；后端返回置顶帖优先，PostCard 在封面左下显示橙色「置顶」角标；分页；loading/empty/error 状态；读取 route.query.q。分类栏在启用分类不超过 7 个时全部直出；超过时只直出「全部」+ 前 6 个常用分类（合计 7 个标签），其余进入带数量的「更多分类」按钮和下拉浮层，选中长尾分类后临时替换最后一个直出标签以保持当前筛选可见。浮层列出全部可选分类、支持名称/emoji 搜索与无结果空态，打开时聚焦搜索框，支持 ESC、外部点击、路由切换关闭，关闭后焦点回到触发按钮；390px 下为两列且不越过视口。Hero 热门快捷入口最多保留 6 个。隐藏/下架帖不会出现在公开列表中。
  - PostDetailView：返回按钮；分类、标题、作者信息、时间、浏览/点赞/评论；有 videoUrl 时 `<video controls preload="metadata">` 播放（poster 可用 coverUrl）；无视频有封面时显示封面；content 用 `white-space: pre-wrap` 渲染保留换行；点赞按钮（未登录点击提示登录）；复制链接；作者本人显示编辑/删除；管理员对他人内容只显示「删除（管理员）」，普通非作者不显示编辑/删除；评论区标题+数量；主评论输入框带 Emoji 按钮和选择面板；登录用户可发评论、回复（一级回复）、删除自己的评论，管理员可删除他人评论；未登录显示登录提示；评论按顶级最新在前、回复按时间正序；emoji 直接以 Unicode 字符发送与展示。管理员按钮判断来自 `auth.isAdmin`，后端仍独立判定权限。
  - PostEditorView：新建/编辑复用；字段：标题、分类下拉、摘要（可选）、正文 textarea（至少 300px 高，提示支持换行）、视频上传（`accept="video/mp4,video/webm,video/ogg,video/quicktime"`，显示上传进度条、预览/移除，也支持粘贴外部视频 URL）、封面上传（图片，预览/移除）；提交调用创建/更新接口，成功后跳转详情；编辑时加载详情并校验本人。
  - LoginView / RegisterView：清爽卡片表单；登录页提示演示账号 `admin / 123456`、`demo / 123456`；注册含用户名、昵称、密码、确认密码；成功后自动登录并跳转 redirect 或首页。
  - EmojiPicker（独立组件，弹出网格，约 80-120 个常用 emoji，支持插入到 textarea 光标位置）并在主评论/回复两个输入框复用。Toast 提示组件。
  - AdminPostsView：独立管理员工作台页面（深色渐变 hero、紫色主色、金色置顶/红色危险点缀，沿用全局设计变量和 AppIcon）；头部提供「分类管理」入口跳转 `/admin/categories`；概览五张可点击状态卡（有效帖子/已发布/已置顶/已下架/回收站）+ 累计浏览/点赞/评论；搜索、分类、状态页签、排序（latest/updated/hot/views）、分页；管理表格/移动卡片列出标题摘要、作者分类、浏览点赞评论、置顶/下架/发布状态、更新时间与行内操作；支持单选/全选/批量 PIN/UNPIN/HIDE/UNHIDE/DELETE/RESTORE，危险操作走 ConfirmModal，Toast 回执，loading/空/错误状态与刷新；操作后同步刷新列表和概览，桌面与 390px 移动视口不产生页面级横向滚动。分类筛选项来自动态注册表，不维护本地写死选项。
  - AdminCategoriesView：独立动态分类工作台（深色渐变 hero、三张概览卡：分类总数/已关联帖子/待使用分类；按排序展示实时渐变色预览、emoji、名称、引用数、排序、起止色值、最近更新时间）。默认卡片网格；可切换为紧凑列表并记住本机偏好（`knowledge-forum:admin-category-view`，刷新后保持）。两种视图上方都有搜索框，按名称、emoji 或色值即时过滤，匹配数显示为「找到 N 个匹配分类，共 M 个」；无结果 dedicated 空态可一键清空并归还输入焦点，概览统计始终为全量。列表行展示小色块、排序、色值、帖子数、更新时间和管理操作，不可删除时显示原因；390px 三个轨道并将操作与原因另起一行，页面无横向溢出。新增/编辑弹层包含名称、emoji 输入与快捷选择、排序值 0–9999、起止颜色拾色器/文本输入及推荐配色、实时封面预览、中文行内校验；名称软性建议 2–8 字（1 字/偏长给温和提示但仍允许保存至后端 50 字上限），不用硬拦截误伤合理长名称。取色时实时按 WCAG 对比度显示「x.xx:1」和清晰/一般/偏低等反馈，8 组推荐渐变均与白字达 4.5:1 以上；浅色渐变自动改用深墨色文字，预览与保存后的页面采用同一算法。引用数大于 0 的卡片/行禁用删除并说明原因。删除走统一 ConfirmModal；保存/删除后同步更新注册表、列表与概览。支持 `prefers-reduced-motion`。
  - 接口封装：`src/api/http.js`、`src/api/index.js`（导出 `authApi, postApi, userApi, draftApi, notificationApi, reportApi, commentApi, uploadApi, adminApi`）；统一 axios Bearer 与错误处理。`postApi` 支持搜索/排序/动态分类/点赞/收藏及 `following` 登录关注流；`userApi` 公开主页/关注/关注列表及 `me` 当前资料；`draftApi`、`notificationApi`、`reportApi` 对应第一轮契约；`adminApi` 包含旧管理接口与举报列表/统计/处理。另有 `store/auth.js` 的 `redirectingToLogin` 恢复标记、`store/notifications.js`、`store/toast.js`，组件 `Navbar, PostCard, CompactPostCard, MarkdownEditor, MarkdownContent, ReportDialog, UserAvatar, ConfirmModal, ToastHost, EmojiPicker` 等。
- **第一轮新增/增强页面（当前实现）**：
  - Navbar：登录后显示通知铃铛与未读数；通过 `store/notifications.js` 统一轮询（60 秒）、窗口聚焦/可见时刷新，登录、退出、换号或游客状态不泄漏未读数；个人菜单新增个人中心、公开主页、通知中心等入口，管理员另有举报管理。首页搜索支持 `keyword` 与「相关度/最新/最热/最多浏览」排序，提交新关键词默认相关度；搜索展示关键词摘要/高亮并说明命中数。不额外建设搜索热词记录或搜索历史服务。
  - `PostDetailView` + `MarkdownContent`：兼容旧 PLAIN（`white-space: pre-wrap` 原样换行）；MARKDOWN 经 `marked → DOMPurify 白名单 → v-html`，`highlight.js` 高亮 fenced code、语言标识与一键复制（反馈「已复制」）；支持标题、粗斜体、删除线、列表、任务列表、引用、表格、行内代码、安全链接与图片；危险协议（如 `javascript:`）被移除。新增点赞旁收藏切换、作者关注、查看作者主页、举报入口；自己的评论可删除，管理员可删除他人违规内容；浏览详情写入个人阅读历史。作者/管理员按钮仍只是体验层，后端独立校验。
  - `PostEditorView` + `MarkdownEditor`：标题、动态分类、摘要、正文格式（Markdown/纯文本）、视频与封面；Markdown 提供语法工具栏、编辑/预览模式与移动端布局，代码高亮/表格/任务列表预览，支持快捷键（Ctrl/Cmd+S 保存草稿、Ctrl/Cmd+Shift+P 发布等）。支持创建后草稿 ID 同步至 `/drafts/:id`（刷新可恢复）、离开/定时自动保存、未保存离开提醒、显式保存草稿；「发布帖子」成功后同一事务消耗草稿，再进入详情；纯文本模式不解释 Markdown 标记。新帖默认 MARKDOWN，旧帖缺失格式按 PLAIN 处理。
  - `UserCenterView`（`/me`）：个人资料头部、编辑昵称/简介（头像字段继续兼容现有上传/URL 规则）、发布/获赞/粉丝/关注计数、进入通知中心与公开主页；六个业务页签：我的帖子、我的评论、我的点赞、我的收藏、阅读历史、草稿箱；对应分页、空态、错误/重试、取消收藏/删除自己的评论/继续编辑或删除草稿，草稿还有「继续写作」引导。小屏采用可滚动页签/卡片，不产生页面级横向溢出。
  - `UserProfileView`（`/user/:id`）：公开显示昵称、头像、简介、加入时间（仅在数据存在时显示）、发布数/获赞/粉丝/关注数；作品/粉丝/关注三个页签，作者本人看到「编辑资料/进入个人中心」，其他登录用户可关注/取消关注，游客点击提示登录；用户不存在/不可见给干净空态。
  - `NotificationsView`（`/notifications`）：全部/未读页签、总未读计数、标记单条已读、全部已读、单条删除、分页；评论、回复、点赞、关注、举报处理系统通知分类图标与文案，点击按业务关联跳转原帖/评论/用户；读取后铃铛同步，空/错/加载态与移动端适配。只显示当前用户数据。
  - `AdminReportsView`（`/admin/reports`）：与现有管理后台一致的深色渐变 hero 与紫色主色；统计卡（待处理/已处理/已驳回/全部），状态页签（待处理/已处理/已驳回/全部）、类型筛选（帖子/评论）、分页；举报卡展示目标摘要/正文、举报人、原因、补充说明、状态、处理人和备注；PENDING 可「核实并处理」或「驳回」，确认副作用说明（DELETE 会逻辑删除目标并通知举报人/内容作者；DISMISS 只结案）与可选处理备注；操作后刷新列表/统计，toast、空/错/加载态、移动端无横向溢出。
  - `AdminPostsView` 的分类下拉项显示分类名称并明确提示新自定义分类可即时筛选；`AdminCategoriesView` 改名后同步刷新公开首页、选中的分类标签、历史帖显示、帖子编辑器选项和 ES 索引；自定义浅色渐变在公开卡片/详情/管理预览均使用与 WCAG 对比度一致的墨色文字。
- 构建产物验证：`npm run build` 成功；运行时检查由本地 Vite + 真实 Chrome 完成。第一轮验收至少覆盖：个人中心资料/收藏/历史/评论/草稿、关注/点赞/评论/举报通知与已读、举报提交/管理审核、Markdown 安全渲染/高亮/复制/草稿→发布、ES 搜索/回退与分类改名后的实时检索、桌面与 390px 手机布局、管理端旧功能及分类长名/浅色可读性回归。关注动态流另以真实 API + Chromium 验证 55 项：空/非空关注流、只含被关注作者的公开作品（排除自己/下架/删除）、置顶优先与各排序、未知排序回退、分类筛选、分页越界夹紧、下架与取关即时移除、游客登录回跳、两种空态、过期 JWT 返回 401 时保留完整 `feed/category/sort` 回跳地址并在重新登录后恢复关注流，以及 390px 无横向溢出。

## 7. 其他交付
- 根目录 `README.md`：项目简介、功能（含管理员工作台）、技术栈、目录结构、环境要求、数据库/Redis/MySQL 配置与旧库迁移、启动步骤（后端 `mvn spring-boot:run` 或 jar，前端 `npm install --offline` + `npm run dev`）、演示账号与角色、普通+管理 API 摘要、安全边界与验收（含管理页面逐项路径）、视频/评论 Emoji 功能说明、常见问题（权限、Redis、离线构建）；`mvn test` 运行全量单元测试。
- `scripts/start-backend.ps1`、`scripts/start-frontend.ps1`（或 .bat）便于一键启动；不要自动安装额外软件。
- 可选的 `docker-compose.yml`（mysql + redis）仅作部署参考，不要求运行。
- 根 `.gitignore`（backend/target、frontend/node_modules、frontend/dist、uploads、.idea 等）。
- 所有文件 UTF-8 无 BOM。

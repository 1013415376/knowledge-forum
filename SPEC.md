# 知享 · 知识分享论坛 — 项目规格与接口契约（多 AI 协作基准）

## 1. 目标与范围
在 `D:\dev\code\learnCode\knowledge-forum` 创建一个前后端分离的知识分享论坛：
- 后端：Spring Boot + Redis + MyBatis-Plus + MySQL，端口 `8080`
- 前端：Vue 3 + Vite + Vue Router + Axios，端口 `5173`
- 核心功能：用户注册/登录/退出、发布/编辑/删除知识帖、动态分类与搜索、帖子详情、视频上传与播放、点赞、评论（支持 Emoji 选择器及一级回复回复）、评论删除、管理员帖子治理后台（置顶、下架、回收站、恢复与批量操作）以及动态分类管理（在线新增、改名、emoji、渐变配色、排序与受引用保护的删除）
- 项目定位：知识分享论坛（技术/学习知识帖子，支持图文 + 视频）

## 2. 运行环境（已确认）
- Java 21，Maven 3.9.9；Maven 本地仓库 `D:\dev\maven\apache-maven-3.9.9-bin\apache-maven-3.9.9\warehouse`；**无外网**，构建用 `mvn -o`（离线）。
- Node 20.18，npm 11；npm 缓存已有所需包；**无外网**，安装用 `npm install --offline --no-audit --no-fund`。
- MySQL 9.0.1 @ localhost:3306，用户名 `root`，密码 `root`（已确认可连）。数据库名 `knowledge_forum`，JDBC URL 带 `createDatabaseIfNotExist=true`。
- Redis @ localhost:6379，database 0，无密码（已确认 6379 可连接）。
- 目录权限：`D:\dev\code\learnCode\knowledge-forum` 受 Windows 沙箱限制，普通写入可能被拒绝；写文件/编辑/运行构建命令时请使用 `sandbox_permissions: "danger-full-access"` 并在 justification 中用中文说明（例如：在 D:\dev\code\learnCode\knowledge-forum 下创建项目文件）。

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
- **不要使用** `PaginationInnerInterceptor`/jsqlparser（3.5.12 对应 jsqlparser 未缓存）。分页用手写 `LIMIT offset, size` + `selectCount`。
- GroupId `com.knowledgeforum`，主类 `com.knowledgeforum.KnowledgeForumApplication`。
- 使用 Lombok（`org.projectlombok:lombok`，optional，版本由 Spring Boot BOM 管理）：实体/DTO/统一响应使用 `@Data`、`@AllArgsConstructor`、`@NoArgsConstructor` 等，日志使用 `@Slf4j`。
- 后端代码需包含充分的中文注释（类级、public 方法、关键流程），方便接手项目的新人快速熟悉代码；说明设计原因、状态规则、权限边界和失败条件，而不是复述代码字面。
- 构建命令：`mvn clean package` / `mvn test` / `mvn spring-boot:run`。构建目标兼容 JDK 17，实际运行用 JDK 21；若本地缓存的 Surefire 组件不齐，不要强制离线而掩盖测试失败。不要留下未停止的 smoke test 进程。

## 4. 数据库设计（MySQL，utf8mb4）
表：`forum_user`、`forum_role`、`forum_user_role`、`forum_category`、`forum_post`、`forum_comment`、`forum_post_like`。
- `forum_user`: id BIGINT PK AUTO_INCREMENT, username VARCHAR(50) NOT NULL UNIQUE, password VARCHAR(100) NOT NULL, nickname VARCHAR(50) NOT NULL, avatar VARCHAR(255) DEFAULT '', bio VARCHAR(255) DEFAULT '', created_at DATETIME DEFAULT CURRENT_TIMESTAMP
- `forum_category`: id BIGINT PK AUTO_INCREMENT, name VARCHAR(50) NOT NULL UNIQUE, emoji VARCHAR(16) NOT NULL, color_start CHAR(7) NOT NULL, color_end CHAR(7) NOT NULL, sort_order INT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP；索引 idx_category_sort(sort_order, id)。分类注册表的唯一数据源，颜色为 `#RRGGBB`。
- `forum_post`: id PK AI, user_id BIGINT NOT NULL, title VARCHAR(200) NOT NULL, summary VARCHAR(500) DEFAULT '', content LONGTEXT NOT NULL, category VARCHAR(50) NOT NULL DEFAULT '其他', video_url VARCHAR(500) DEFAULT '', cover_url VARCHAR(500) DEFAULT '', view_count INT NOT NULL DEFAULT 0, like_count INT NOT NULL DEFAULT 0, comment_count INT NOT NULL DEFAULT 0, pinned TINYINT NOT NULL DEFAULT 0（管理员置顶）, hidden TINYINT NOT NULL DEFAULT 0（管理员下架）, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP；索引 user_id, category, created_at, idx_post_governance(deleted, hidden, pinned, created_at), idx_post_updated_at(updated_at)；约束 fk_post_category FOREIGN KEY (category) REFERENCES forum_category(name) ON UPDATE CASCADE ON DELETE RESTRICT
- `forum_comment`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, parent_id BIGINT NULL, content VARCHAR(1000) NOT NULL, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP；索引 post_id, user_id
- `forum_post_like`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, UNIQUE KEY uk_like_post_user (post_id, user_id)
- `forum_role`: id BIGINT PK AUTO_INCREMENT, code VARCHAR(50) NOT NULL UNIQUE（Spring Security 角色码，以 `ROLE_` 开头）, name VARCHAR(50) NOT NULL。
- `forum_user_role`: user_id BIGINT NOT NULL, role_id BIGINT NOT NULL, PRIMARY KEY (user_id, role_id), KEY idx_user_role_role_id (role_id)；一个用户可有多个角色。
- 逻辑删除：`deleted`（0 正常 1 删除），MyBatis-Plus `@TableLogic` + 全局配置。
- 初始化与旧库迁移：`spring.sql.init.mode=always`，`classpath:sql/schema.sql` 与 `classpath:sql/data.sql`，使用 `CREATE TABLE IF NOT EXISTS` 和 `INSERT IGNORE` 保证幂等；`forum_category` 必须先于 `forum_post` 建立，`data.sql` 先写入 7 个默认分类再写入示例帖。`CREATE TABLE IF NOT EXISTS` 不会为旧表加列或改外键，因此 `config/PostSchemaMigration`（`@Component`、`@DependsOnDatabaseInitialization`、`InitializingBean`）在启动时查询 `information_schema`：补齐 `pinned`、`hidden` 和索引；对旧帖中未被默认分类覆盖的值，将空白或「全部」归入「其他」，其余未知值保留名称并使用通用 emoji/中性灰渐变补建，避免静默丢失旧分类；随后仅在约束缺失时添加 `fk_post_category`。重复启动无副作用，旧帖子默认未置顶、未下架。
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
- `PostListVO`: `{ id, title, summary, category, coverUrl, videoUrl, author: UserVO, viewCount, likeCount, commentCount, pinned: Boolean, createdAt }`；`pinned` 为管理员置顶标记，仅对有效且展示中的帖子有意义
- `PostDetailVO`: 在 PostListVO 基础上加 `{ content, liked: boolean }`
- `CommentVO`: `{ id, postId, parentId, content, author: UserVO, createdAt }`（parentId 为 null 表示顶级评论）
- `PageResult<T>`: `{ records: T[], total, page, size, pages }`
- `AdminPostVO`: `{ id, title, summary, category, coverUrl, author: UserVO, viewCount, likeCount, commentCount, pinned, hidden, deleted, status, createdAt, updatedAt }`。`status` 按 deleted → `deleted`、hidden → `hidden`、否则 `published` 派生；`pinned` 是独立标记，有效且置顶时仍为 `published`。管理列表刻意不返回正文，摘要为空时从正文截取。
- `AdminPostStatsVO`: `{ total, published, pinned, hidden, deleted, totalViews, totalLikes, totalComments }`；`total` 为未删除总数（published + hidden，pinned 是其子集），`deleted` 为回收站数量；累计浏览/点赞/评论仅统计未删除帖子。
- `PostFlagsRequest`: `{ pinned?: Boolean, hidden?: Boolean }`，至少一个字段，包装类型区分未提交与 false。`BatchPostActionRequest`: `{ ids: Long[](1–100、非空去重), action: PIN|UNPIN|HIDE|UNHIDE|DELETE|RESTORE }`。`BatchActionResult`: `{ action, affected }`。
- `CategoryVO`: `{ id, name, emoji, colorStart, colorEnd, sortOrder }`；公开注册表不包含引用计数或审计时间。`AdminCategoryVO`: 公开字段加 `{ postCount, createdAt, updatedAt }`，`postCount` 统计引用该名称的全部帖子（包括下架、回收站）。
- `CategoryRequest`: `{ name(必填≤50，拒「全部」且唯一), emoji(必填≤16), colorStart(必填 `^#[0-9a-fA-F]{6}$`), colorEnd(同), sortOrder(可空，0–9999) }`；后端 trim 名称与 emoji，颜色统一转大写，缺省排序取当前最大值 +1。

### 接口清单
1. `POST /api/auth/register` body `{ username, password, nickname }`（username 3-20 字母数字下划线，password 6-32，nickname 1-20）→ 在同一事务写入账户与 `ROLE_USER` 关联后自动登录，返回 `{ token, user: UserVO }`。用户名重复抛 409；响应不含密码或哈希。
2. `POST /api/auth/login` body `{ username, password }` → `{ token, user: UserVO }`。未知用户名与错误密码统一返回 401 和同一句「用户名或密码错误」，不暴露账号是否存在。
3. `POST /api/auth/logout`（必须携带有效令牌，匿名 401）→ data null，将当前 JWT 的 `jti` 写入 Redis 拒绝名单直到其原 `exp`；无效/过期令牌直接忽略，重复退出幂等。只撤销当前这一枚令牌，同账号其他设备的 JWT 不受影响；服务端不维护正常会话，单枚丢失令牌的提前全量召回需轮换密钥。
4. `GET /api/auth/me`（需登录）→ UserVO。
5. `GET /api/posts?page=1&size=9&category=&keyword=&sort=latest`（无需登录）→ `PageResult<PostListVO>`。`category` 为空或 `全部` 不过滤；`keyword` 模糊匹配 title/summary/content；`sort`: `latest`（created_at desc，默认）、`hot`（like_count desc, comment_count desc, view_count desc）、`views`（view_count desc）；size 上限 50；只查未删除且未下架（deleted=0 AND hidden=0）的帖子，并把 pinned 有效帖排在同排序普通帖之前（置顶组内仍按所选排序）；列表 author 批量查询组装；summary 为空时由 content 截取前 120 字符生成。
6. `GET /api/posts/categories` → 动态 `List<CategoryVO>`，按 `sort_order ASC, id ASC`。初始含上述 7 个默认分类；不再返回固定字符串数组或后端硬编码的「全部」，前端注册表负责在最前插「全部」筛选项。发布/更新帖子时 `category` 仍必填，由 `PostService` 调用 `CategoryService.requireAssignable` 验证非空、不是「全部」且存在于当前注册表。
7. `GET /api/posts/{id}`（可选登录）→ `PostDetailVO`；不存在、已删或已下架统一 404（不泄露下架内容）。每次成功访问浏览量 +1（Redis 计数，见第 6 节）。若带有效 token，`liked` 表示当前用户是否点赞。公开评论读取/发表、点赞等资源操作同样把已下架或已删除帖子视为不存在。
8. `POST /api/posts`（需登录）body `{ title(必填 ≤200), summary(≤500), content(必填 ≤50000), category(必填), videoUrl(≤500), coverUrl(≤500) }` → 新建 PostDetailVO（liked=false）。
9. `PUT /api/posts/{id}`（需登录，仅作者可改）body 同上 → 更新后的 PostDetailVO。非作者一律 403，管理员也不能代改。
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

### 后端包结构（当前实现）
`com.knowledgeforum`: `KnowledgeForumApplication`; `common`(Result, PageResult, BusinessException, GlobalExceptionHandler, UserContext 含 requireAdmin); `config`(SecurityConfig, WebConfig, RedisCacheConfig, JacksonConfig, SchedulingConfig, PostSchemaMigration); `security`(JwtTokenService, JwtAuthenticationFilter, RoleCodes); `controller`(AuthController, PostController, CommentController, UploadController, AdminPostController, AdminCategoryController); `dto`(LoginRequest, RegisterRequest, AuthResponse, PostRequest, CommentRequest, PostListVO, PostDetailVO, CommentVO, UserVO, LikeResult, UploadResult, AdminPostVO, AdminPostStatsVO, PostFlagsRequest, BatchPostActionRequest, BatchActionResult, CategoryVO, AdminCategoryVO, CategoryRequest); `entity`(User, Post, Comment, PostLike, Category); `mapper`(UserMapper, PostMapper, CommentMapper, PostLikeMapper, UserRoleMapper, AdminPostMapper, CategoryMapper); `service`(AuthService, PostService, PostCacheService, CommentService, UploadService, ViewCountService, AdminPostService, CategoryService); `task`(ViewCountSyncTask)；`src/test/java` 下有 `security/JwtTokenServiceTest` 7 项、`security/JwtAuthenticationFilterTest` 7 项、`service/AuthServiceJwtTest` 8 项、`service/AdminPostServiceTest` 14 项与 `service/CategoryServiceTest` 10 项，全量 46 项通过。旧的 `AuthInterceptor`、`RedisBearerTokenFilter` 及其旧测试已删除，不保留双重且可能不一致的登录解析。
- application.yml 配置见第 2 节环境与第 4 节；Redis: `spring.data.redis.host=localhost, port=6379, database=0, timeout=3s`。认证配置 `app.jwt.secret`（`${JWT_SECRET:...}`，至少 32 字节）、`app.jwt.ttl`（`7d`）；仓库内默认密钥仅用于本地开发，非生产密钥。当前工作区本地 `server.port` 可因运行环境设为其他端口（当前 yml 为 8081），修改后需同步前端代理/启动脚本。
- 上传 URL 与静态资源映射要兼容后端 8080 与前端 Vite 代理 `/uploads`。

## 6. 前端规格（Vue 3 + Vite）
- 依赖精确版本（离线 npm 缓存已验证）：`vue: 3.5.11`、`vue-router: 4.4.5`、`axios: 1.7.7`；devDependencies `vite: 5.4.8`、`@vitejs/plugin-vue: 5.1.4`。不要用 Element Plus/Pinia。用 `npm install --offline --no-audit --no-fund`。`npm run build` 必须成功。
- `vite.config.js`: port 5173，proxy `/api` 与 `/uploads` → `http://localhost:8080`，changeOrigin true。
- 视觉：现代清爽知识社区风格，自定义 CSS（设计变量、渐变 Hero、卡片、圆角、轻阴影、响应式适配移动端）；品牌名「知享」或「知享论坛」，标语「分享知识，连接思考」。分类图标与封面渐变色来自后端注册表，不保留写死在前端的分类枚举或重复配色表。分类渐变的文字颜色必须按 WCAG 相对亮度从白色 `#ffffff` 和深墨色 `#0f172a` 中自动选择对比度更高且达到小字 AA 4.5:1 的方案；`PostCard`、`PostDetailView`、`AdminCategoriesView` 共用 `categoryTextTone()`/`categoryInk()`，不能为浅色渐变直接写死白字。不要引入外部字体/图片 CDN。
- 路由：`/` HomeView、`/post/:id` PostDetailView、`/editor` PostEditorView（需登录）、`/editor/:id` PostEditorView 编辑（需登录）、`/admin/posts` AdminPostsView、`/admin/categories` AdminCategoriesView（两者均 `requiresAdmin`：仅实时 `ROLE_ADMIN` 可进入，普通用户回首页并提示，匿名先去登录）、`/login` LoginView、`/register` RegisterView、通配 404。
- 状态/请求：`src/store/auth.js` 用 reactive 管理 token/user，localStorage 持久化；axios 实例 baseURL `/api`，请求拦截器附带 Bearer token，响应拦截器返回 `response.data.data`，失败时读取 `error.response.data.message` 并提示；401 时清理登录态并跳转登录。
- 组件/页面：
  - Navbar：logo、搜索框（回车/点击跳 `/?q=关键词`）、首页/发布入口、仅管理员可见的桌面「管理后台」与移动菜单「帖子管理后台」（链到 `/admin/posts`）、登录/注册或用户昵称+下拉（发布/退出），移动端可用；退出管理入口消失。
  - HomeView：Hero 标题副标题 + 大搜索框；分类 chips（来自 `/api/posts/categories`）；排序 tabs 最新(latest)/热门(hot)/最多浏览(views)；帖子卡片网格（封面图或分类渐变占位、视频角标、标题、摘要、作者头像/昵称、浏览/点赞/评论数、时间）；后端返回置顶帖优先，PostCard 在封面左下显示橙色「置顶」角标；分页；loading/empty/error 状态；读取 route.query.q。分类栏在启用分类不超过 7 个时全部直出；超过时只直出「全部」+ 前 6 个常用分类（合计 7 个标签），其余进入带数量的「更多分类」按钮和下拉浮层，选中长尾分类后临时替换最后一个直出标签以保持当前筛选可见。浮层列出全部可选分类、支持名称/emoji 搜索与无结果空态，打开时聚焦搜索框，支持 ESC、外部点击、路由切换关闭，关闭后焦点回到触发按钮；390px 下为两列且不越过视口。Hero 热门快捷入口最多保留 6 个。隐藏/下架帖不会出现在公开列表中。
  - PostDetailView：返回按钮；分类、标题、作者信息、时间、浏览/点赞/评论；有 videoUrl 时 `<video controls preload="metadata">` 播放（poster 可用 coverUrl）；无视频有封面时显示封面；content 用 `white-space: pre-wrap` 渲染保留换行；点赞按钮（未登录点击提示登录）；复制链接；作者本人显示编辑/删除；管理员对他人内容只显示「删除（管理员）」，普通非作者不显示编辑/删除；评论区标题+数量；主评论输入框带 Emoji 按钮和选择面板；登录用户可发评论、回复（一级回复）、删除自己的评论，管理员可删除他人评论；未登录显示登录提示；评论按顶级最新在前、回复按时间正序；emoji 直接以 Unicode 字符发送与展示。管理员按钮判断来自 `auth.isAdmin`，后端仍独立判定权限。
  - PostEditorView：新建/编辑复用；字段：标题、分类下拉、摘要（可选）、正文 textarea（至少 300px 高，提示支持换行）、视频上传（`accept="video/mp4,video/webm,video/ogg,video/quicktime"`，显示上传进度条、预览/移除，也支持粘贴外部视频 URL）、封面上传（图片，预览/移除）；提交调用创建/更新接口，成功后跳转详情；编辑时加载详情并校验本人。
  - LoginView / RegisterView：清爽卡片表单；登录页提示演示账号 `admin / 123456`、`demo / 123456`；注册含用户名、昵称、密码、确认密码；成功后自动登录并跳转 redirect 或首页。
  - EmojiPicker（独立组件，弹出网格，约 80-120 个常用 emoji，支持插入到 textarea 光标位置）并在主评论/回复两个输入框复用。Toast 提示组件。
  - AdminPostsView：独立管理员工作台页面（深色渐变 hero、紫色主色、金色置顶/红色危险点缀，沿用全局设计变量和 AppIcon）；头部提供「分类管理」入口跳转 `/admin/categories`；概览五张可点击状态卡（有效帖子/已发布/已置顶/已下架/回收站）+ 累计浏览/点赞/评论；搜索、分类、状态页签、排序（latest/updated/hot/views）、分页；管理表格/移动卡片列出标题摘要、作者分类、浏览点赞评论、置顶/下架/发布状态、更新时间与行内操作；支持单选/全选/批量 PIN/UNPIN/HIDE/UNHIDE/DELETE/RESTORE，危险操作走 ConfirmModal，Toast 回执，loading/空/错误状态与刷新；操作后同步刷新列表和概览，桌面与 390px 移动视口不产生页面级横向滚动。分类筛选项来自动态注册表，不维护本地写死选项。
  - AdminCategoriesView：独立动态分类工作台（深色渐变 hero、三张概览卡：分类总数/已关联帖子/待使用分类；按排序展示实时渐变色预览、emoji、名称、引用数、排序、起止色值、最近更新时间）。默认卡片网格；可切换为紧凑列表并记住本机偏好（`knowledge-forum:admin-category-view`，刷新后保持）。两种视图上方都有搜索框，按名称、emoji 或色值即时过滤，匹配数显示为「找到 N 个匹配分类，共 M 个」；无结果 dedicated 空态可一键清空并归还输入焦点，概览统计始终为全量。列表行展示小色块、排序、色值、帖子数、更新时间和管理操作，不可删除时显示原因；390px 三个轨道并将操作与原因另起一行，页面无横向溢出。新增/编辑弹层包含名称、emoji 输入与快捷选择、排序值 0–9999、起止颜色拾色器/文本输入及推荐配色、实时封面预览、中文行内校验；名称软性建议 2–8 字（1 字/偏长给温和提示但仍允许保存至后端 50 字上限），不用硬拦截误伤合理长名称。取色时实时按 WCAG 对比度显示「x.xx:1」和清晰/一般/偏低等反馈，8 组推荐渐变均与白字达 4.5:1 以上；浅色渐变自动改用深墨色文字，预览与保存后的页面采用同一算法。引用数大于 0 的卡片/行禁用删除并说明原因。删除走统一 ConfirmModal；保存/删除后同步更新注册表、列表与概览。支持 `prefers-reduced-motion`。
  - 接口封装：`src/api/http.js`、`src/api/index.js`（authApi, postApi, commentApi, uploadApi, adminApi）；upload 使用 FormData 字段 `file` + `onUploadProgress`，可传 `type=video|image`；`postApi.categories` 读取公开动态注册表，`adminApi` 提供管理列表、统计、flags、delete、restore、batch 以及 categories/createCategory/updateCategory/removeCategory，沿用统一 http 拦截器的 Bearer 与错误处理。
- 构建产物验证：`npm run build`；如需运行时检查可启动 dev server 但需自行停止，不长期占用端口。页面验收至少覆盖：推荐配色与自定义浅/中色对比度反馈、长名称仍可保存、长尾分类选中与搜索/ESC/外部点击、浅色渐变在管理卡片/公开卡片/详情页自动使用深墨色、管理列表搜索/空态/偏好刷新保持与390px无横向溢出。

## 7. 其他交付
- 根目录 `README.md`：项目简介、功能（含管理员工作台）、技术栈、目录结构、环境要求、数据库/Redis/MySQL 配置与旧库迁移、启动步骤（后端 `mvn spring-boot:run` 或 jar，前端 `npm install --offline` + `npm run dev`）、演示账号与角色、普通+管理 API 摘要、安全边界与验收（含管理页面逐项路径）、视频/评论 Emoji 功能说明、常见问题（权限、Redis、离线构建）；`mvn test` 运行全量单元测试。
- `scripts/start-backend.ps1`、`scripts/start-frontend.ps1`（或 .bat）便于一键启动；不要自动安装额外软件。
- 可选的 `docker-compose.yml`（mysql + redis）仅作部署参考，不要求运行。
- 根 `.gitignore`（backend/target、frontend/node_modules、frontend/dist、uploads、.idea 等）。
- 所有文件 UTF-8 无 BOM。

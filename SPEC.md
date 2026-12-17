# 知享 · 知识分享论坛 — 项目规格与接口契约（多 AI 协作基准）

## 1. 目标与范围
在 `D:\dev\code\learnCode\knowledge-forum` 创建一个前后端分离的知识分享论坛：
- 后端：Spring Boot + Redis + MyBatis-Plus + MySQL，端口 `8080`
- 前端：Vue 3 + Vite + Vue Router + Axios，端口 `5173`
- 核心功能：用户注册/登录/退出、发布/编辑/删除知识帖、分类与搜索、帖子详情、视频上传与播放、点赞、评论（支持 Emoji 选择器及一级回复回复）、评论删除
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
  - `org.springframework.security:spring-security-crypto`（仅用于 BCryptPasswordEncoder，不用 Spring Security 过滤器链）
  - `org.springframework.boot:spring-boot-starter-test`（test scope，可选）
- **不要使用** `PaginationInnerInterceptor`/jsqlparser（3.5.12 对应 jsqlparser 未缓存）。分页用手写 `LIMIT offset, size` + `selectCount`。
- GroupId `com.knowledgeforum`，主类 `com.knowledgeforum.KnowledgeForumApplication`。
- 使用 Lombok（`org.projectlombok:lombok`，optional，版本由 Spring Boot BOM 管理）：实体/DTO/统一响应使用 `@Data`、`@AllArgsConstructor`、`@NoArgsConstructor` 等，日志使用 `@Slf4j`。
- 后端代码需包含充分的中文注释（类级、public 方法、关键流程），方便接手项目的新人快速熟悉代码。
- 构建命令：`mvn -o -DskipTests clean package` 必须成功；不要启动长期后台服务（如需 smoke test，测试后必须停止进程）。

## 4. 数据库设计（MySQL，utf8mb4）
表：`forum_user`、`forum_post`、`forum_comment`、`forum_post_like`。
- `forum_user`: id BIGINT PK AUTO_INCREMENT, username VARCHAR(50) NOT NULL UNIQUE, password VARCHAR(100) NOT NULL, nickname VARCHAR(50) NOT NULL, avatar VARCHAR(255) DEFAULT '', bio VARCHAR(255) DEFAULT '', created_at DATETIME DEFAULT CURRENT_TIMESTAMP
- `forum_post`: id PK AI, user_id BIGINT NOT NULL, title VARCHAR(200) NOT NULL, summary VARCHAR(500) DEFAULT '', content LONGTEXT NOT NULL, category VARCHAR(50) NOT NULL DEFAULT '其他', video_url VARCHAR(500) DEFAULT '', cover_url VARCHAR(500) DEFAULT '', view_count INT NOT NULL DEFAULT 0, like_count INT NOT NULL DEFAULT 0, comment_count INT NOT NULL DEFAULT 0, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP；索引 user_id, category, created_at
- `forum_comment`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, parent_id BIGINT NULL, content VARCHAR(1000) NOT NULL, deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP；索引 post_id, user_id
- `forum_post_like`: id PK AI, post_id BIGINT NOT NULL, user_id BIGINT NOT NULL, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, UNIQUE KEY uk_like_post_user (post_id, user_id)
- 逻辑删除：`deleted`（0 正常 1 删除），MyBatis-Plus `@TableLogic` + 全局配置。
- 初始化：`spring.sql.init.mode=always`，`classpath:sql/schema.sql` 与 `classpath:sql/data.sql`，使用 `CREATE TABLE IF NOT EXISTS` 和 `INSERT IGNORE` 保证幂等。
- 种子数据：
  - 用户：`admin`/`123456`（昵称 站长小知）、`demo`/`123456`（极客阿明）、`momo`/`123456`（前端喵），密码用 BCrypt 哈希（真实可登录）。
  - 3 篇示例帖：ID 1 后端开发（Spring Boot 3 + MyBatis-Plus 实战笔记）、ID 2 前端开发（Vue 3 组合式 API 学习路线分享）、ID 3 人工智能（大模型应用开发入门：从 Prompt 到 Agent，video_url 使用示例视频 `https://www.w3schools.com/html/mov_bbb.mp4`）。内容含换行分段。
  - 示例评论（含 emoji，如 `👍`、`😄`，至少一条 parent_id 回复）。

## 5. 后端 API 契约（所有接口前缀 `/api`）
统一响应：成功 `{ "code": 0, "message": "success", "data": ... }`；失败返回对应 HTTP 状态码（400/401/403/404/409/413/500）且响应体 `{ "code": <HTTP状态码>, "message": "中文提示", "data": null }`。
日期时间字段（LocalDateTime）JSON 格式统一 `yyyy-MM-dd HH:mm:ss`（Asia/Shanghai）。
认证：请求头 `Authorization: Bearer <token>`。token 为 UUID，存 Redis key `forum:token:{token}`，值为 UserVO 的 JSON，TTL 7 天。

### 数据对象
- `UserVO`: `{ id, username, nickname, avatar, bio }`
- `PostListVO`: `{ id, title, summary, category, coverUrl, videoUrl, author: UserVO, viewCount, likeCount, commentCount, createdAt }`
- `PostDetailVO`: 在 PostListVO 基础上加 `{ content, liked: boolean }`
- `CommentVO`: `{ id, postId, parentId, content, author: UserVO, createdAt }`（parentId 为 null 表示顶级评论）
- `PageResult<T>`: `{ records: T[], total, page, size, pages }`

### 接口清单
1. `POST /api/auth/register` body `{ username, password, nickname }`（username 3-20 字母数字下划线，password 6-32，nickname 1-20）→ 自动登录，返回 `{ token, user: UserVO }`。用户名重复抛 409。
2. `POST /api/auth/login` body `{ username, password }` → `{ token, user: UserVO }`。错误 400/401 中文提示。
3. `POST /api/auth/logout`（需登录）→ data null，删除 Redis token。
4. `GET /api/auth/me`（需登录）→ UserVO。
5. `GET /api/posts?page=1&size=9&category=&keyword=&sort=latest`（无需登录）→ `PageResult<PostListVO>`。`category` 为空或 `全部` 不过滤；`keyword` 模糊匹配 title/summary/content；`sort`: `latest`（created_at desc，默认）、`hot`（like_count desc, comment_count desc, view_count desc）、`views`（view_count desc）；size 上限 50；只查未删除帖；列表 author 批量查询组装；summary 为空时由 content 截取前 120 字符生成。
6. `GET /api/posts/categories` → 字符串数组 `["全部","后端开发","前端开发","人工智能","数据库","运维部署","算法","其他"]`。
7. `GET /api/posts/{id}`（可选登录）→ `PostDetailVO`；不存在/已删 404。每次访问浏览量 +1（Redis 计数，见第 6 节）。若带有效 token，`liked` 表示当前用户是否点赞。
8. `POST /api/posts`（需登录）body `{ title(必填 ≤200), summary(≤500), content(必填 ≤50000), category(必填), videoUrl(≤500), coverUrl(≤500) }` → 新建 PostDetailVO（liked=false）。
9. `PUT /api/posts/{id}`（需登录，仅作者可改）body 同上 → 更新后的 PostDetailVO。非作者 403。
10. `DELETE /api/posts/{id}`（需登录，仅作者）→ data null；逻辑删除帖子。
11. `POST /api/posts/{id}/like`（需登录）→ 切换点赞，返回 `{ liked: boolean, likeCount: number }`；用事务保证 like_count 同步；处理重复键并发。
12. `GET /api/posts/{postId}/comments`（无需登录）→ `List<CommentVO>`，按 created_at ASC 排序（不含已删除），每条带 author。
13. `POST /api/posts/{postId}/comments`（需登录）body `{ content(必填 ≤1000), parentId(可空) }` → 新建 CommentVO；校验帖子存在；若 parentId 存在须属于同帖且未删除；仅支持一级回复：若父评论本身是回复，则归并到其根评论 id；同步 forum_post.comment_count +1。
14. `DELETE /api/comments/{id}`（需登录，仅评论作者）→ data null；逻辑删除评论并 forum_post.comment_count -1（不小于 0）。
15. `POST /api/upload`（需登录，multipart/form-data，字段名 `file`，可带 `type=image|video`；类型也可由 content-type/扩展名推断）→ `{ url: "/uploads/yyyy/MM/<uuid>.<ext>", type: "image"|"video", originalName, size }`。图片限制 5MB（jpg/jpeg/png/gif/webp），视频限制 200MB（mp4/webm/ogg/mov）；不合规抛 400/413。保存目录 `app.upload-dir`（默认 `./uploads`），按年月子目录。`/uploads/**` 通过 ResourceHandler 静态映射到该目录。Spring multipart max-file-size 200MB, max-request-size 210MB。

### 安全/鉴权细节
- `AuthInterceptor` 拦截 `/api/**`：尝试读取 Bearer token，从 Redis 取出 UserVO 放入 `UserContext`（ThreadLocal），afterCompletion 必须清理。无 token 或无效不主动报错；控制器需要登录处调用 `UserContext.requireUser()`/`requireUserId()`，未登录抛 BusinessException(401,"请先登录")。
- `@EnableCaching` + 自定义 `RedisCacheManager`（JSON 序列化，TTL 30 分钟，禁用 null 缓存）用于帖子详情缓存 `postDetail`，key 为帖子 id。由于详情含当前用户相关 `liked`，缓存中只保存不含 liked 的基础详情（liked 默认 false 或由外层根据当前用户设置）。创建/更新/删除帖子、点赞、增删评论、浏览量落库时清理对应缓存。注意 Spring 代理自调用问题：缓存方法放在独立 Bean（如 PostCacheService）。
- 浏览量：`GET /api/posts/{id}` 时 Redis `INCR forum:post:views:{id}`并把 id 加入 set `forum:post:views:dirty`；详情返回的 viewCount = 缓存/数据库基础值 + Redis 中待落库增量。定时任务每 60 秒把增量累加回数据库并清缓存（同步时注意先 get 后 delete，删除 dirty 标记）。启动类开启 `@EnableScheduling`。
- CORS：允许 `http://localhost:5173`（或 allowedOriginPatterns("*")、无 credentials）对 `/api/**`。
- 密码 BCrypt；日志不打印密码；不返回密码字段。
- 全局异常处理：BusinessException、MethodArgumentNotValidException/BindException、HttpMessageNotReadableException、MaxUploadSizeExceededException、其他 Exception 统一转统一响应格式，控制台可打印堆栈。

### 后端包结构建议
`com.knowledgeforum`: `KnowledgeForumApplication`; `common`(Result, PageResult, BusinessException, GlobalExceptionHandler, UserContext); `config`(WebConfig, AuthInterceptor, RedisCacheConfig, SchedulingConfig); `controller`(AuthController, PostController, CommentController, UploadController); `dto`(LoginRequest, RegisterRequest, AuthResponse, PostRequest, CommentRequest, PostListVO, PostDetailVO, CommentVO, UserVO, LikeResult, UploadResult); `entity`(User, Post, Comment, PostLike); `mapper`(UserMapper, PostMapper, CommentMapper, PostLikeMapper); `service`(AuthService, PostService, PostCacheService, CommentService, UploadService, ViewCountService); `task`(ViewCountSyncTask)。
- application.yml 配置见第 2 节环境与第 4 节；Redis: `spring.data.redis.host=localhost, port=6379, database=0, timeout=3s`。
- 上传 URL 与静态资源映射要兼容后端 8080 与前端 Vite 代理 `/uploads`。

## 6. 前端规格（Vue 3 + Vite）
- 依赖精确版本（离线 npm 缓存已验证）：`vue: 3.5.11`、`vue-router: 4.4.5`、`axios: 1.7.7`；devDependencies `vite: 5.4.8`、`@vitejs/plugin-vue: 5.1.4`。不要用 Element Plus/Pinia。用 `npm install --offline --no-audit --no-fund`。`npm run build` 必须成功。
- `vite.config.js`: port 5173，proxy `/api` 与 `/uploads` → `http://localhost:8080`，changeOrigin true。
- 视觉：现代清爽知识社区风格，自定义 CSS（设计变量、渐变 Hero、卡片、圆角、轻阴影、响应式适配移动端）；品牌名「知享」或「知享论坛」，标语「分享知识，连接思考」。使用 emoji 作为分类图标/点缀。不要引入外部字体/图片 CDN（封面占位用 CSS 渐变）。
- 路由：`/` HomeView、`/post/:id` PostDetailView、`/editor` PostEditorView（需登录）、`/editor/:id` PostEditorView 编辑（需登录）、`/login` LoginView、`/register` RegisterView、通配 404。
- 状态/请求：`src/store/auth.js` 用 reactive 管理 token/user，localStorage 持久化；axios 实例 baseURL `/api`，请求拦截器附带 Bearer token，响应拦截器返回 `response.data.data`，失败时读取 `error.response.data.message` 并提示；401 时清理登录态并跳转登录。
- 组件/页面：
  - Navbar：logo、搜索框（回车/点击跳 `/?q=关键词`）、首页/发布入口、登录/注册或用户昵称+下拉（发布/退出），移动端可用。
  - HomeView：Hero 标题副标题 + 大搜索框；分类 chips（来自 `/api/posts/categories`）；排序 tabs 最新(latest)/热门(hot)/最多浏览(views)；帖子卡片网格（封面图或分类渐变占位、视频角标、标题、摘要、作者头像/昵称、浏览/点赞/评论数、时间）；分页；loading/empty/error 状态；读取 route.query.q。
  - PostDetailView：返回按钮；分类、标题、作者信息、时间、浏览/点赞/评论；有 videoUrl 时 `<video controls preload="metadata">` 播放（poster 可用 coverUrl）；无视频有封面时显示封面；content 用 `white-space: pre-wrap` 渲染保留换行；点赞按钮（未登录点击提示登录）；复制链接；作者本人显示编辑/删除；评论区标题+数量；主评论输入框带 Emoji 按钮和选择面板；登录用户可发评论、回复（一级回复）、删除自己的评论；未登录显示登录提示；评论按顶级最新在前、回复按时间正序；emoji 直接以 Unicode 字符发送与展示。
  - PostEditorView：新建/编辑复用；字段：标题、分类下拉、摘要（可选）、正文 textarea（至少 300px 高，提示支持换行）、视频上传（`accept="video/mp4,video/webm,video/ogg,video/quicktime"`，显示上传进度条、预览/移除，也支持粘贴外部视频 URL）、封面上传（图片，预览/移除）；提交调用创建/更新接口，成功后跳转详情；编辑时加载详情并校验本人。
  - LoginView / RegisterView：清爽卡片表单；登录页提示演示账号 `admin / 123456`、`demo / 123456`；注册含用户名、昵称、密码、确认密码；成功后自动登录并跳转 redirect 或首页。
  - EmojiPicker（独立组件，弹出网格，约 80-120 个常用 emoji，支持插入到 textarea 光标位置）并在主评论/回复两个输入框复用。Toast 提示组件。
- 接口封装：`src/api/http.js`、`src/api/index.js`（authApi, postApi, commentApi, uploadApi）；upload 使用 FormData 字段 `file` + `onUploadProgress`，可传 `type=video|image`。
- 构建产物验证：`npm run build`；如需运行时检查可启动 dev server 但需自行停止，不长期占用端口。

## 7. 其他交付
- 根目录 `README.md`：项目简介、功能、技术栈、目录结构、环境要求、数据库/Redis/MySQL 配置、启动步骤（后端 `mvn -o spring-boot:run` 或 jar，前端 `npm install --offline` + `npm run dev`）、演示账号、API 摘要、视频/评论 Emoji 功能说明、常见问题（权限、Redis、离线构建）。
- `scripts/start-backend.ps1`、`scripts/start-frontend.ps1`（或 .bat）便于一键启动；不要自动安装额外软件。
- 可选的 `docker-compose.yml`（mysql + redis）仅作部署参考，不要求运行。
- 根 `.gitignore`（backend/target、frontend/node_modules、frontend/dist、uploads、.idea 等）。
- 所有文件 UTF-8 无 BOM。
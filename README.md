# 知享 · 知识分享论坛

> 分享知识，连接思考。

「知享」是一个前后端分离的知识分享论坛：用户可以在社区发布 Markdown / 图文与视频知识帖，按动态分类浏览与全文检索，点赞、收藏、评论（支持 Emoji 与一级回复）、关注作者、接收站内通知、举报违规内容，并在个人中心管理资料、收藏、草稿、阅读历史与自己的内容；管理员另有帖子治理、动态分类、举报处理工作台。

- 前端：<http://localhost:5173>
- 后端 API：<http://localhost:8080/api>
- 完整需求与接口契约见 [SPEC.md](SPEC.md)。

---

## 一、项目简介

论坛定位为技术/学习类知识分享社区，内容支持 Markdown、代码高亮与复制、表格、任务列表、安全链接等；搜索由 Elasticsearch 加速并在不可用时自动回退 MySQL 模糊查询。后端使用 Spring Boot 3.4 + MyBatis-Plus + MySQL + Redis，前端使用 Vue 3 + Vite + Vue Router + Axios，全部采用自定义 CSS 实现现代清爽的知识社区风格，不依赖 Element Plus、Pinia 或外部字体/图片 CDN。

---

## 二、功能特性

- **用户与权限**：注册、登录、退出、自动登录；密码使用 BCrypt 哈希存储；登录/注册成功后签发 HMAC-SHA256 JWT（默认 7 天），服务端不保存正常会话副本，Redis 只记录已退出令牌的 `jti` 拒绝名单。角色存在 MySQL（`ROLE_USER`、`ROLE_ADMIN`），不写进 JWT；权限由后端 Spring Security 无状态过滤器链按数据库实时角色判定，页面按钮只是能力提示。
- **知识帖**：发布、编辑、删除（逻辑删除）；仅作者本人可编辑或删除自己的帖子，管理员不能代改他人内容；支持标题、摘要、正文、分类、视频、封面。管理员另有集中治理入口，不会绕过作者身份边界去篡改正文。
- **管理员帖子工作台**：`admin` 登录后可从桌面导航「管理后台」或移动菜单「帖子管理后台」进入 `/admin/posts`。顶部显示有效帖子、已发布、已置顶、已下架、回收站数量及累计浏览/点赞/评论；支持按标题/内容/作者搜索、分类、状态页签、排序与分页，以及查看互动数据、置顶/取消置顶、下架/重新上架、移入回收站/恢复、批量操作和危险操作确认。下架帖子仅管理员可见；回收站恢复保留原置顶/下架标记与评论数据。
- **动态分类管理**：分类不再是写死的枚举。`forum_category` 是唯一数据源，管理员从帖子工作台的「分类管理」或 `/admin/categories` 进入独立工作台，可新增、改名、替换 emoji、设置渐变起止色（`#RRGGBB` 实时预览）与排序值（越小越靠前），并可删除未被任何帖子引用的分类（系统至少保留一个）。编辑弹层会实时计算渐变色与文字的对比度，缺少展示余量的低对比度配色会给出提示，浅色渐变则自动切换为深色文字，使首页筛选、帖子卡片、详情页和管理后台保持一致可读。首页、发布页下拉、卡片/详情外观以及管理后台筛选统一读取后端注册表；分类变更后无需重新构建或刷新页面即可看到新元数据，帖子数据通过受外键保护的分类名称随改名级联。
- **浏览与发现**：分类筛选（「全部」加后台当前启用的分类，初始为后端开发/前端开发/人工智能/数据库/运维部署/算法/其他）、关键词搜索（标题/摘要/正文）、最新/热门/最多浏览排序、分页、响应式卡片网格。当启用分类超过 7 个时，首页只直接展示「全部」和前 6 个常用分类，其余收入可搜索的「更多分类」浮层；当前选中的长尾分类会保留为可见标签，浮层支持按名称或 emoji 搜索、空态以及键盘 ESC 关闭。公开列表只展示未删除且未下架的内容，管理员置顶的有效帖子优先出现在前面，并在封面显示橙色「置顶」标记。
- **帖子详情**：正文保留换行分段展示；视频使用浏览器原生播放器播放（支持封面 poster）；无视频时显示封面；浏览量通过 Redis 计数并定时回写。已下架或已进入回收站的帖子对普通用户按不存在处理，不能打开详情、点赞或评论。
- **点赞**：登录用户可切换点赞/取消点赞，点赞数同步更新，重复点赞有唯一键约束兜底。
- **评论**：支持 Emoji 选择器、一级回复（对回复再回复会归并到根评论）；评论作者和管理员可以删除评论，评论数同步维护。
- **视频与图片上传**：图片 ≤ 5MB（jpg/jpeg/png/gif/webp），视频 ≤ 200MB（mp4/webm/ogg/mov）；按年月目录存储，带上传进度与预览；也支持直接填写外部视频地址。
- **统一接口与体验**：统一响应体、中文错误提示、受保护接口统一返回 401/403 JSON、无凭证 Cookie 的无状态 CORS、加载/空数据/错误状态、Toast 提示、移动端适配。
- **初始化与旧库升级**：数据库与表由后端启动时的 SQL 脚本自动创建/初始化，种子数据幂等，内置演示账号、7 个有主题色和 emoji 的初始分类及示例帖；既有数据库启动时会幂等补齐 `pinned`、`hidden` 字段和索引，并把旧帖使用的分类迁入 `forum_category`、最终建立外键，不要求手工删库。
- **个人中心**：登录后可编辑昵称、简介与头像，查看自己的资料、关注/粉丝/获赞统计；「我的帖子、我的评论、我的点赞、我的收藏、阅读历史、草稿箱」分栏查看，公开用户主页可浏览作者资料和已发布文章。
- **收藏、关注与阅读历史**：帖子可收藏/取消收藏；可关注/取消关注作者并查看粉丝、关注列表；登录用户可在首页切换「发现 / 关注动态」，只浏览自己关注的作者公开发布的帖子，并可按分类和排序筛选；登录用户打开有效帖子会记录阅读历史（同一帖子最近阅读时间去重更新），取消关注会同步撤回该关注产生的 FOLLOW 通知（未读与已读一并撤回，与取消点赞撤回 LIKE 通知一致）。
- **站内通知**：评论、一级回复、点赞、关注及管理员处理结果等事件写入通知中心；导航铃铛显示未读数量，支持单条已读、全部已读、删除，历史通知仍可查看。普通新增互动通知合并同事件重复写入，避免并发重复。
- **Markdown 技术写作**：发布/编辑页可在「普通正文」与「Markdown」间切换，提供 Markdown 格式工具栏、编辑/预览切换、预览渲染、标题、粗体/斜体/删除线、行内代码、围栏代码高亮与语言标签、引用、表格、任务列表、链接、图片语法与正文图片上传。服务端/展示端使用 `marked` + `highlight.js` + `DOMPurify` 清洗渲染并限制危险链接协议；详情页支持代码一键复制。旧普通正文继续原样保留换行，两种格式并存。
- **草稿箱**：登录用户可保存/更新 Markdown 草稿，编辑器可手动或自动保存草稿，新建草稿保存后同步到 `/drafts/{id}`、刷新可恢复，草稿列表可回到编辑或删除；发布成功会在同一事务写入正式帖子并消耗源草稿，不会残留「幽灵草稿」。草稿仅作者可见，每用户最多 20 条（达到上限需先删除旧草稿）；编辑已有帖子不会覆盖原帖直到明确保存。
- **Elasticsearch 搜索**：本地 Elasticsearch 7.14（`http://localhost:9200`）为默认搜索加速层，索引 `knowledge_forum_posts_v1` 仅保存公开可见文档。后端接入 `spring-boot-starter-data-elasticsearch`：由它的 Spring Data 仓库负责文档写入/删除，由 `ElasticsearchOperations` 管理索引 mapping 与生命周期，并用同一 starter 自动配置的官方类型化 `ElasticsearchClient` 发送 `SearchRequest`（不手写 HTTP、拼接 JSON 或解析响应）。检索不拉取 `_source`、禁止部分结果，并显式判定 `timed_out` / `terminated_early`；分片失败、统计不精确或命中窗口超限也回退。支持中文、英文、大小写不敏感和 `category` 过滤；带关键词且非 `latest` 时默认按相关性排序，`latest` 保留时间排序。新增、编辑、评论数/点赞数变化、浏览数同步、下架/恢复、置顶变更等通过事务提交后同步；ES 不可用、超时或结果不完整时自动回退 MySQL LIKE，搜索故障不影响发帖读取。
- **举报与社区治理**：登录用户可举报帖子或评论并选择原因、补充说明，提交后返回处理状态；「我的举报」可查看进度。管理员 `/admin/reports` 工作台可筛选待处理/已处理/驳回、查看目标摘要与举报人、驳回或确认处理；确认处理会复用管理员逻辑删除流程（帖子移入回收站、评论逻辑删除）并同步计数/索引，结果写入站内通知。同一用户对同一目标已有待处理举报时不重复创建，数据库锁串行化并发举报。

---

## 三、技术栈

### 后端

| 组件 | 版本 / 说明 |
| --- | --- |
| Java | 21 |
| Spring Boot | 3.4.0（`spring-boot-starter-web`、`spring-boot-starter-security`、`spring-boot-starter-data-redis`、`spring-boot-starter-validation`） |
| MyBatis-Plus | 3.5.12（`mybatis-plus-spring-boot3-starter`，不使用分页拦截器，分页手写 `LIMIT offset, size`） |
| MySQL | 9.0.1（JDBC 驱动 `mysql-connector-j`，版本由 Spring Boot BOM 管理） |
| Redis | 本地 `localhost:6379`，数据库 0，无密码 |
| Elasticsearch | 本地 `http://localhost:9200`（Docker Desktop，7.14.0）；索引 `knowledge_forum_posts_v1`，可用 `ELASTICSEARCH_URL` 覆盖；非强依赖，故障自动回退 MySQL |
| 认证与密码 | Spring Security 无状态 `SecurityFilterChain` + 自定义 `JwtAuthenticationFilter`；`java-jwt 4.4.0` 签发/验证 HS256 JWT（密钥由 `JWT_SECRET` 配置）；Redis 仅用于退出拒绝名单；`BCryptPasswordEncoder` 加密密码；数据库实时角色映射为 authority |
| 代码简化 | Lombok（版本由 Spring Boot BOM 管理，仅编译期生效；IDEA 需安装并启用 Lombok 插件） |
| 构建 | Maven 3.9.9，离线模式 `mvn -o` |
| 端口 | `application.yml` 当前为 `8081`；本机验收/Vite 代理使用 `--server.port=8080` 覆盖启动 |
| 主类 | `com.knowledgeforum.KnowledgeForumApplication` |

### 前端

| 组件 | 版本 / 说明 |
| --- | --- |
| Vue | 3.5.11（组合式 API，不使用 Pinia） |
| Vue Router | 4.4.5 |
| Axios | 1.7.7 |
| Markdown 与安全渲染 | `marked` 15.0.12、`highlight.js` 11.11.1、`DOMPurify` 3.2.4 |
| Vite | 5.4.8，`@vitejs/plugin-vue` 5.1.4 |
| 样式 | 自定义 CSS（设计变量、渐变 Hero、卡片、圆角、轻阴影、响应式） |
| 端口 | 5173，Vite 代理 `/api`、`/uploads` → `http://localhost:8080` |
| 依赖安装 | `npm install --offline --no-audit --no-fund`（离线缓存） |

---

## 四、目录结构

```text
knowledge-forum/
├─ SPEC.md                       # 项目规格与接口契约
├─ README.md                     # 本文档
├─ docker-compose.yml            # 可选：MySQL 8 + Redis 7 部署参考（本地直装用户无需使用）
├─ .gitignore
├─ scripts/
│  ├─ common.ps1                 # 启动脚本公共函数（端口/依赖/日志检查）
│  ├─ start-backend.ps1          # 启动后端（jar 或 mvn -o spring-boot:run）
│  ├─ start-frontend.ps1         # 启动前端 Vite 开发服务器
│  ├─ start-all.ps1              # 一键后台启动前后端
│  ├─ stop-all.ps1               # 停止由脚本后台启动的前后端
│  ├─ .run/                      # 运行时生成的 PID 文件（已忽略）
│  └─ logs/                      # 运行时生成的启动日志（已忽略）
├─ backend/
│  ├─ pom.xml                    # Spring Boot 3.4.0 父 POM；当前 artifactId=knowledge-forum, version=1.0.0, java.version=17
│  ├─ target/                    # 构建产物（已忽略）
│  ├─ uploads/                   # 运行时上传目录（已忽略）
│  └─ src/
│     ├─ main/java/com/knowledgeforum/
│     │  ├─ KnowledgeForumApplication.java
│     │  ├─ common/              # Result、PageResult、BusinessException、GlobalExceptionHandler、UserContext
│     │  ├─ config/              # SecurityConfig、WebConfig、RedisCacheConfig、JacksonConfig、SchedulingConfig、PostSchemaMigration
│     │  ├─ controller/          # Auth/Post/Comment/Upload、Draft/Me/Favorite/User/Notification/Report、AdminPost/AdminCategory/AdminReport
│     │  ├─ dto/                 # 通用响应与管理 DTO，以及 DraftVO、PostRequest、UserProfileVO、NotificationVO、ReportVO 等
│     │  ├─ entity/              # User、Post、Comment、PostLike、Category，以及 PostDraft、Favorite、UserFollow、ReadingHistory、Notification、Report
│     │  ├─ mapper/              # 对应实体 Mapper，以及 AdminPostMapper、ReportMapper 等聚合查询 Mapper
│     │  ├─ security/            # JwtTokenService（签发/验签）、JwtAuthenticationFilter（JWT + 实时角色 → SecurityContext）
│     │  ├─ service/             # 原有认证/帖子/评论/管理/分类服务；新增 PostSearchService、DraftService、UserSocialService、NotificationService、ReportService
│     │  └─ task/                # ViewCountSyncTask（浏览量落库、详情缓存与搜索索引同步）
│     ├─ main/resources/
│     │  ├─ application.yml      # 端口、数据源、Redis、上传目录等配置
│     │  └─ sql/
│     │     ├─ schema.sql        # 建表脚本（CREATE TABLE IF NOT EXISTS）；含草稿、收藏、关注、历史、通知、举报及帖子 content_format
│     │     └─ data.sql          # 种子数据（INSERT IGNORE）
│     └─ test/java/com/knowledgeforum/            # security/ 与 service/ 单元测试（认证、治理、分类、通知、社交、检索、摘要、举报并发）
└─ frontend/
   ├─ package.json
   ├─ package-lock.json
   ├─ vite.config.js             # 端口 5173，代理 /api 与 /uploads
   ├─ index.html
   ├─ node_modules/              # 依赖（已忽略）
   ├─ dist/                      # 构建产物（已忽略）
   └─ src/
      ├─ api/                    # http.js、index.js（authApi、postApi、commentApi、uploadApi、draftApi、meApi、userApi、notificationApi、reportApi、adminApi 等）
      ├─ store/                  # auth.js（reactive + localStorage）
      ├─ components/             # Navbar、EmojiPicker、ToastHost、MarkdownContent、MarkdownEditor、CommentComposer、ReportDialog、UserAvatar 等
      ├─ utils/                  # category.js（动态分类注册表）、format.js、redirect.js
      ├─ views/                  # 原有首页/编辑器/详情/管理页；新增 UserCenterView、UserProfileView、NotificationsView、AdminReportsView 等
      ├─ router/
      └─ assets/ 或 styles/      # 自定义 CSS
```

> 实际目录以仓库当前实现为准；后端包名、类名与上述 SPEC 建议保持一致。

### 后端新人阅读顺序

1. `KnowledgeForumApplication.java` 和 `config/`：先看 `SecurityConfig`、`security/JwtTokenService`、`security/JwtAuthenticationFilter`、`WebConfig`、`RedisCacheConfig`、`JacksonConfig`，理解默认拒绝规则、JWT 签发/验签、Redis 撤销检查、实时角色校验、统一 JSON 401/403、时间格式、缓存和静态资源映射；`PostSchemaMigration` 负责旧库的治理字段、索引、分类回填和外键升级。
2. `src/main/resources/sql/schema.sql`、`data.sql` 与 `entity/`、`mapper/`：掌握业务表、`forum_category` 与帖子分类外键、`forum_role` / `forum_user_role` 关联表、旧库升级回填，以及 MyBatis-Plus 逻辑删除、唯一约束和并发更新。`AdminPostMapper` 的治理查询有意显式写 `deleted` 条件，以便查看和恢复回收站中的记录，不影响普通查询的逻辑删除边界。
3. `controller/` → `service/`：按接口从 `AuthController`、`PostController`、`CommentController`、`UploadController` 往下追；核心流程集中在 `AuthService`、`PostService`、`PostCacheService`、`CommentService`、`UploadService`、`ViewCountService`。管理后台沿 `AdminPostController` → `AdminPostService` → `AdminPostMapper` 阅读，关注状态校验、批量事务、统计口径和 `evict` 缓存失效；分类沿 `CategoryService` → `CategoryMapper` 以及 `PostSchemaMigration` 阅读，关注名称外键、引用保护、删除边界和改名后的详情缓存失效。
4. 公共层 `common/` 和 `dto/`：`Result`/`PageResult` 是统一响应格式，`UserContext` 从本次请求的 Spring Security 主体读取当前用户，`requireAdmin` 在业务层再次断言管理员身份；`GlobalExceptionHandler` 负责异常转统一 HTTP 状态。
5. 关键 Redis key：`forum:jwt:revoked:<jti>`（已退出 JWT 的拒绝标记，TTL 对齐该令牌的剩余有效期，最长 7 天）、`postDetail::<id>`（帖子详情缓存，含 `pinned` 等公开字段，30 分钟）、`forum:post:views:<id>`（待落库浏览量）、`forum:post:views:dirty`（待同步帖子集合）。管理后台的置顶、下架、删除和恢复都会失效对应详情缓存；分类改名会失效引用该分类的全部帖子详情缓存，分类本身始终读数据库，没有新增管理缓存 key。

> 后端实体、DTO、统一响应和异常处理已使用 Lombok（`@Data`、`@NoArgsConstructor`、`@AllArgsConstructor`、`@Slf4j` 等）。在 IDE 中需要安装并启用 Lombok 插件，否则源码里看不到自动生成的 getter/setter，但不影响 Maven 编译。

---

## 五、环境要求

| 软件 | 版本 | 说明 |
| --- | --- | --- |
| JDK | **21** | 需配置 `JAVA_HOME`，且 `java` 在 PATH 中；后端 `pom.xml` 当前将 `java.version` 设为 `17`（便于在本机 `JAVA_HOME` 指向 JDK 17 时也能构建），产物可直接运行在 Java 21 上；启动脚本要求 Java 17+，低于 21 时会给出警告 |
| Maven | **3.9.9** | 离线仓库位于 `D:\dev\maven\apache-maven-3.9.9-bin\apache-maven-3.9.9\warehouse`（以本机 settings.xml 配置为准） |
| Node.js | **20.18**（含 npm 11） | `node`、`npm` 需在 PATH 中；依赖已缓存，本地安装使用 `--offline` |
| MySQL | **9.0.1**（localhost:3306） | 用户名 `root`，密码 `root`，数据库 `knowledge_forum`（自动创建） |
| Redis | 本地 localhost:6379，database 0，无密码 | 用于 JWT `jti` 退出拒绝名单、帖子详情缓存、浏览量计数；正常登录会话和角色都不存 Redis |
| Elasticsearch | 7.14.0，`http://localhost:9200`（Docker Desktop 可选启动） | 帖子全文检索、分类过滤；未启动或异常时自动回退 MySQL，不影响登录、发帖、评论、点赞等非搜索功能 |
| 操作系统 | Windows 10/11 | 启动脚本为 PowerShell（Windows PowerShell 5.1 与 PowerShell 7+ 均可） |
| 网络 | **无外网** | Maven 用 `-o`，npm 用 `--offline`；依赖均已预置 |

> 环境已确认可用；项目不要求安装 Docker（`docker-compose.yml` 仅作可选部署参考）。

---

## 六、本地配置说明

### 1. MySQL

- 地址：`localhost:3306`，用户名 `root`，密码 `root`。
- 数据库：`knowledge_forum`。JDBC URL 带有 `createDatabaseIfNotExist=true`，首次启动会自动建库。
- 表：`forum_user`、`forum_role`、`forum_user_role`、`forum_category` 以及 `forum_post`、`forum_comment`、`forum_post_like`，字符集 `utf8mb4`（支持 Emoji）。角色表与用户角色关联表由 `schema.sql` 自动创建，`data.sql` 幂等写入 `ROLE_USER` / `ROLE_ADMIN`，并为升级后的既有用户补齐普通用户角色、为 `admin` 补齐管理员角色。
- **数据库、表与种子数据由 SQL 初始化脚本自动创建**：后端启动时 `spring.sql.init.mode=always`，依次执行 `classpath:sql/schema.sql` 与 `classpath:sql/data.sql`；脚本使用 `CREATE TABLE IF NOT EXISTS`、`INSERT IGNORE`，可重复执行。
- **管理员字段与旧库升级**：`forum_post` 含 `pinned`（置顶）和 `hidden`（下架）两个 `TINYINT NOT NULL DEFAULT 0` 标记，并建有 `idx_post_governance(deleted, hidden, pinned, created_at)` 与 `idx_post_updated_at(updated_at)`。`schema.sql` 服务新库；既有数据库启动时由 `PostSchemaMigration` 查询 `information_schema`，仅对缺失的列/索引执行 `ALTER TABLE`，重复启动无副作用，已有帖子默认不置顶、不下架。
- **分类表与引用完整性**：`forum_category` 以 `name` 为唯一键，包含 `emoji`、`color_start`、`color_end`、`sort_order`、`created_at`、`updated_at`；`forum_post.category` 通过 `fk_post_category` 引用它，`ON UPDATE CASCADE / ON DELETE RESTRICT`。`PostSchemaMigration` 会为旧库创建分类表、把旧帖使用的未知分类补进表并赋予通用中性配色，再把缺失的默认分类补齐，最后在缺少外键时建立约束。删除分类前业务层仍会检查引用数量并拒绝删除最后一个分类；物理删除由外键 `RESTRICT` 再做一次数据库兜底，改名时同步失效该分类下帖子详情缓存。
- 默认连接配置写在 `backend/src/main/resources/application.yml` 中，若本机 MySQL 密码或端口不同，请修改该文件（保持 DB 名 `knowledge_forum` 即可）。

### 2. Redis

- 地址：`localhost:6379`，database `0`，无密码。
- 用途：已退出 JWT 的拒绝名单（`forum:jwt:revoked:{jti}`，值 `"1"`，TTL 只到该令牌原有过期时刻）、帖子详情缓存（`postDetail`，TTL 30 分钟）、浏览量增量（`forum:post:views:{id}` 与 `forum:post:views:dirty`）。正常登录不写 Redis，每次访问先验签再查拒绝名单；Redis 异常时按未登录 fail-closed。
- 配置项位于 `application.yml` 的 `spring.data.redis.*`（host/port/database/timeout=3s）。

### 3. Elasticsearch

- 本机可先启动 Docker Desktop 中的 Elasticsearch，`GET http://localhost:9200/` 检查服务；当前验收实例版本为 7.14.0。默认使用 `http://localhost:9200`，不需要额外账号密码。
- 后端启动时由 `PostSearchService` 幂等创建名为 `knowledge_forum_posts_v1` 的索引并执行一次全量公开帖重建；只管理自己的索引，不触碰同集群其他业务索引。可用环境变量 `ELASTICSEARCH_URL` 覆盖地址。
- 搜索是查询加速层：ES 故障、超时、`total` 超过结果窗口或候选不完整时自动走 MySQL 模糊匹配。搜索索引按事务提交后同步；分类改名也会刷新受影响帖子，避免「关键词 + 分类」使用旧分类或漏检。
- 不启动 ES 也能运行基础论坛与发帖；只是搜索回退数据库，大型数据下性能较低。

### 4. 后端配置

`backend/src/main/resources/application.yml` 关键项（默认值）：

| 配置 | 默认值 |
| --- | --- |
| `server.port` | `8081`（仓库当前配置）；如需与默认 Vite 代理的 `8080` 对接，启动时附加 `--server.port=8080` |
| `spring.datasource.url` | `jdbc:mysql://localhost:3306/knowledge_forum?createDatabaseIfNotExist=true&...` |
| `spring.datasource.username / password` | `root` / `root` |
| `spring.data.redis.host / port / database` | `localhost` / `6379` / `0` |
| `spring.elasticsearch.uris` | `${ELASTICSEARCH_URL:http://localhost:9200}`：交给 Spring Boot 自动配置的官方 Java Client；另设连接超时 1200ms、读取超时 5s，仅搜索用、非必需启动依赖 |
| `spring.servlet.multipart.max-file-size` | `200MB` |
| `spring.servlet.multipart.max-request-size` | `210MB` |
| `app.upload-dir` | `./uploads`（相对后端工作目录，即 `backend/uploads`） |
| `app.jwt.secret` | `${JWT_SECRET:...}`：HS256 签名密钥，至少 32 个 UTF-8 字节；仓库内置值只供本地开发，生产必须用环境变量 `JWT_SECRET` 覆盖为强随机值 |
| `app.jwt.ttl` | `7d`：新签发 JWT 的有效期；修改它只影响之后签发的令牌。紧急撤销单个令牌请走退出接口；更换 `JWT_SECRET` 会使全部旧令牌验签失败，可用于批量吊销 |

> 若以其他工作目录启动后端，`./uploads` 会相对该目录解析；脚本启动时固定在后端目录（`backend/`）下运行，因此上传文件默认位于 `backend/uploads/`。

### 5. 前端配置

- `frontend/vite.config.js`：开发端口 `5173`，代理 `/api` 与 `/uploads` 到 `http://localhost:8080`（`changeOrigin: true`）。
- 请求基地址为 `/api`，通过代理访问后端；生产部署时需自行将 `/api`、`/uploads` 反向代理到后端 8080。

---

## 七、启动步骤

### 方式一：一键脚本（推荐，后台启动）

项目根目录执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1
```

脚本会：

1. 检查 Java、Maven、端口 8080/5173，以及 MySQL(3306)、Redis(6379) 是否可达（不可达时给出警告，但不安装任何软件）；Elasticsearch 是可选的搜索加速层，不启动时自动回退 MySQL；
2. 后台启动后端：有可运行 jar 时 `java -jar`，否则 `mvn -o spring-boot:run`；
3. 后台启动前端：缺少依赖时自动执行 `npm install --offline --no-audit --no-fund`，然后 `npm run dev`；
4. 等待端口就绪并输出访问地址。

启动成功后可访问：

- 前端：<http://localhost:5173>
- 后端 API：<http://localhost:8080/api>

其它常用命令：

```powershell
# 强制离线构建后端后再启动
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -Build

# 强制用 mvn -o spring-boot:run 启动后端
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -UseMaven

# 禁止前端脚本自动执行 npm install
powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1 -NoInstall

# 停止脚本后台启动的前后端（结束进程树）
powershell -ExecutionPolicy Bypass -File .\scripts\stop-all.ps1

# 只启动后端 / 只启动前端（默认前台运行，Ctrl+C 停止）
powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -Build
powershell -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -UseMaven
powershell -ExecutionPolicy Bypass -File .\scripts\start-frontend.ps1
```

脚本参数：

| 脚本 | 参数 |
| --- | --- |
| `start-backend.ps1` | `-Port`（默认 8080）、`-Build`（先离线打包）、`-UseMaven`（强制 Maven 运行）、`-Background`（后台）、`-WaitSeconds` |
| `start-frontend.ps1` | `-Port`（默认 5173）、`-Background`（后台）、`-NoInstall`（不自动离线安装依赖）、`-WaitSeconds` |
| `start-all.ps1` | `-BackendPort`、`-FrontendPort`、`-Build`、`-UseMaven`、`-NoInstall` |
| `stop-all.ps1` | 无参数，按 `scripts\.run\*.pid` 结束进程树 |

说明：

- 后台模式的日志写入 `scripts\logs\backend.out.log`、`backend.err.log`、`frontend.out.log`、`frontend.err.log`；PID 写入 `scripts\.run\backend.pid`、`frontend.pid`。
- 脚本**不会自动安装 Java、Maven、Node、MySQL、Redis 等软件**，只调用本机已有工具；唯一可能的自动操作是离线恢复项目自身的 npm 依赖（可用 `-NoInstall` 关闭）。
- 脚本以 ASCII 英文输出，兼容 Windows PowerShell 5.1 与 PowerShell 7+。
- 如果后端改用非 8080 端口，还需同步修改 `frontend/vite.config.js` 的代理目标。

### 方式二：手动启动

#### 1) 启动 MySQL 与 Redis

确保本机 MySQL 9（3306）与 Redis（6379）已启动。（或使用可选 Docker Compose，见第十节，二选一。）搜索建议同时启动 Docker Desktop 中的 Elasticsearch（9200）；未启动时其余功能可用，搜索自动回退 MySQL。

#### 2) 启动后端

```powershell
cd D:\dev\code\learnCode\knowledge-forum\backend

# 离线构建（首次或代码变更后）
mvn -o clean package -DskipTests

# 运行 jar（当前 pom.xml：artifactId=knowledge-forum，version=1.0.0）
# application.yml 当前监听 8081；--server.port=8080 让默认 Vite 代理直接对接
java -jar target\knowledge-forum-1.0.0.jar --server.port=8080

# 或者不打包，直接运行
mvn -o spring-boot:run
```

> jar 文件名以 `backend\pom.xml` 的 `artifactId` 与 `version` 为准，当前为 `knowledge-forum-1.0.0.jar`；若后续版本号调整，构建后可用 `Get-ChildItem .\target\*.jar` 确认。启动脚本会自动选择 `backend\target\` 下最新的可运行 jar，不必手填文件名。

上述命令覆盖后日志会显示 Tomcat 监听 `8080`；若省略参数则使用 `application.yml` 当前值 `8081`，需同步修改前端代理。首次启动会自动建库、建表并写入种子数据，并对 Elasticsearch 执行幂等建索引与全量重建。后端工作目录为 `backend/`，因此上传文件保存在 `backend/uploads/`。

#### 3) 启动前端

```powershell
cd D:\dev\code\learnCode\knowledge-forum\frontend

# 离线安装依赖（首次，或 node_modules 缺失时）
npm install --offline --no-audit --no-fund

# 启动开发服务器
npm run dev
```

浏览器访问 <http://localhost:5173>。

#### 4) 前端构建验证（可选）

```powershell
cd D:\dev\code\learnCode\knowledge-forum\frontend
npm run build
```

构建产物位于 `frontend/dist/`（已忽略，不提交）。

---

## 八、演示账号

后端首次启动时由 `data.sql` 写入，密码均为 `123456`（BCrypt 哈希，真实可登录）：

| 用户名 | 密码 | 昵称 | 角色 |
| --- | --- | --- | --- |
| `admin` | `123456` | 站长小知 | `ROLE_USER`、`ROLE_ADMIN` |
| `demo` | `123456` | 极客阿明 | `ROLE_USER` |
| `momo` | `123456` | 前端喵 | `ROLE_USER` |

登录页也会提示演示账号。`admin` 同时拥有 `ROLE_USER` 与 `ROLE_ADMIN`，可验收管理员删除他人帖子/评论、`/admin/posts` 帖子治理以及 `/admin/categories` 动态分类管理；`demo`、`momo` 或新注册账号是普通用户，看不到管理入口，直接调用管理接口也会被拒绝。初始有 7 个分类：后端开发 ⚙️、前端开发 🎨、人工智能 🤖、数据库 🗄️、运维部署 🚀、算法 🧮、其他 📚，各自带不同的渐变色与排序值。示例帖共 3 篇（后端开发、前端开发、人工智能），初始均未置顶、未下架；其中人工智能示例帖带有示例视频地址 <https://www.w3schools.com/html/mov_bbb.mp4>；示例评论包含 `👍`、`😄` 等 Emoji 以及一条回复。

---

## 九、核心 API 摘要

- 基础路径：`http://localhost:8080/api`（前端通过 Vite 代理访问 `/api`）。
- 认证方式：请求头 `Authorization: Bearer <JWT>`。JWT 使用 HMAC-SHA256，包含 `iss=knowledge-forum`、`aud=knowledge-forum-api`、`sub`（用户 ID）、`jti`、`iat`、`exp`，默认 7 天；不含密码或角色。登录/注册成功返回 `{ token, user }`；退出将当前 `jti` 写入限时 Redis 拒绝名单。后端每次请求先验签，再确认未被撤销且用户仍存在，最后实时查询数据库角色（降权/删用户立即生效）。
- 统一响应（成功）：`{ "code": 0, "message": "success", "data": ... }`；失败使用对应 HTTP 状态码（400/401/403/404/409/413/500），响应体为 `{ "code": <HTTP状态码>, "message": "中文提示", "data": null }`。
- 时间字段格式：`yyyy-MM-dd HH:mm:ss`（Asia/Shanghai）。
- CORS：`WebConfig` 为 `/api/**` 与 `/uploads/**` 设置 `allowedOriginPatterns("*")`，但 `allowCredentials(false)`；认证只靠前端显式加上的 `Authorization: Bearer` 头，不靠会自动携带的 Cookie，因此第三方站点无法凭浏览器会话读取或代发已登录请求。上线时如已有固定域名，可把来源收紧为该域名白名单。

| 模块 | 方法 | 路径 | 需登录 | 说明 |
| --- | --- | --- | --- | --- |
| 认证 | POST | `/api/auth/register` | 否 | 注册并自动登录；body `{ username, password, nickname }`；用户名重复返回 409 |
| 认证 | POST | `/api/auth/login` | 否 | 登录；body `{ username, password }`；返回 `{ token, user }`；错误账号或密码统一 401 和同一句中文提示 |
| 认证 | POST | `/api/auth/logout` | 是 | 退出登录，将当前 JWT 的 `jti` 加入 Redis 拒绝名单至其自然过期；不影响同账号其他设备的令牌，重复退出幂等 |
| 认证 | GET | `/api/auth/me` | 是 | 获取当前登录用户 `UserVO` |
| 帖子 | GET | `/api/posts` | 否 | 公开分页列表；参数 `page`、`size`(默认 9，上限 50)、`category`（空或「全部」不过滤）、`keyword`（标题/摘要/正文模糊匹配）、`sort`（`latest` 默认 / `hot` / `views`）；只含未删除且未下架帖子，置顶帖优先展示 |
| 帖子 | GET | `/api/posts/categories` | 否 | 动态分类注册表 `CategoryVO[]`，按 `sortOrder`、`id` 升序；每项为 `{ id, name, emoji, colorStart, colorEnd, sortOrder }`，不泄漏管理字段与引用统计；前端自行在最前面拼「全部」筛选项 |
| 帖子 | GET | `/api/posts/{id}` | 可选 | 公开帖子详情 `PostDetailVO`；不存在、已删或已下架统一 404；每次访问浏览量 +1（Redis 计数）；带有效 Token 时 `liked` 表示当前用户是否已点赞 |
| 帖子 | POST | `/api/posts` | 是 | 发布帖子；body `{ title(≤200,必填), summary(≤500), content(≤50000,必填), category(必填), videoUrl(≤500), coverUrl(≤500) }` |
| 帖子 | PUT | `/api/posts/{id}` | 是 | 编辑帖子（仅作者，否则 403）；body 同发布 |
| 帖子 | DELETE | `/api/posts/{id}` | 是 | 删除帖子（逻辑删除）；仅作者或管理员，其他登录用户 403 |
| 点赞 | POST | `/api/posts/{id}/like` | 是 | 切换点赞；返回 `{ liked, likeCount }` |
| 评论 | GET | `/api/posts/{postId}/comments` | 否 | 评论列表 `CommentVO[]`，按创建时间升序，不含已删除 |
| 评论 | POST | `/api/posts/{postId}/comments` | 是 | 发表评论/回复；body `{ content(≤1000,必填), parentId(可空) }`；仅一级回复，回复回复会归并到根评论；帖子评论数 +1 |
| 评论 | DELETE | `/api/comments/{id}` | 是 | 删除评论（逻辑删除）；仅评论作者或管理员，其他登录用户 403；帖子评论数 -1（不小于 0） |
| 上传 | POST | `/api/upload` | 是 | `multipart/form-data`，字段 `file`，可选 `type=image|video`；返回 `{ url, type, originalName, size }`；图片 ≤ 5MB，视频 ≤ 200MB |
| 静态资源 | GET | `/uploads/**` | 否 | 映射到 `app.upload-dir`，返回已上传的图片/视频 |
| 管理后台 | GET | `/api/admin/posts` | 管理员 | 治理列表 `PageResult<AdminPostVO>`；`page`(默认 1)、`size`(默认 10，范围 1–50)、`keyword`（标题/内容/作者）、`category`、`status`（`all` 默认 / `published` / `pinned` / `hidden` / `deleted`）、`sort`（`latest` 默认 / `updated` / `hot` / `views`）；未知状态或排序回落默认值 |
| 管理后台 | GET | `/api/admin/posts/stats` | 管理员 | 概览 `AdminPostStatsVO`：有效帖子、已发布、已置顶、已下架、回收站及累计浏览/点赞/评论；有效帖子不含回收站，累计互动也只统计未删除内容 |
| 管理后台 | PUT | `/api/admin/posts/{id}/flags` | 管理员 | body `{ pinned?: boolean, hidden?: boolean }`，至少提交一个字段；置顶/取消置顶或下架/重新上架互不覆盖，返回更新后的 `AdminPostVO`；两种标记可同时存在，恢复时保留 |
| 管理后台 | DELETE | `/api/admin/posts/{id}` | 管理员 | 将帖子移入回收站（逻辑删除，保留点赞/评论数据）；不存在 404，已在回收站 400 |
| 管理后台 | POST | `/api/admin/posts/{id}/restore` | 管理员 | 从回收站恢复并返回 `AdminPostVO`，保留原置顶/下架标记；不存在 404，不在回收站 400 |
| 管理后台 | POST | `/api/admin/posts/batch` | 管理员 | body `{ ids: number[]（1–100，去重）, action: "PIN"｜"UNPIN"｜"HIDE"｜"UNHIDE"｜"DELETE"｜"RESTORE" }`，返回 `{ action, affected }`；整批在同一事务，任一帖子不存在或状态不允许则全部回滚并返回对应 400/404，不会部分成功 |
| 管理后台 | GET | `/api/admin/categories` | 管理员 | 分类管理列表 `AdminCategoryVO[]`，按 `sortOrder`、`id` 升序；公开字段之外含 `postCount`（含已下架与回收站中被引用的帖子）、`createdAt`、`updatedAt` |
| 管理后台 | POST | `/api/admin/categories` | 管理员 | 新增分类，body `{ name, emoji, colorStart, colorEnd, sortOrder? }`；校验名称非空且 ≤50、不能为「全部」且不可重名，emoji 非空且 ≤16，颜色为 `#RRGGBB`（保存时统一大写），排序值 0–9999，缺省取当前最大值 +1；返回 `AdminCategoryVO`，重名 409 |
| 管理后台 | PUT | `/api/admin/categories/{id}` | 管理员 | 编辑分类，body 同新增；找不到 404，重名 409；改名会通过外键级联更新所有引用帖（包括下架/回收站）并失效对应帖子详情缓存，返回 `AdminCategoryVO` |
| 管理后台 | DELETE | `/api/admin/categories/{id}` | 管理员 | 删除未被引用的非末尾分类并返回成功；找不到 404，仍有帖子引用返回 409 且提示引用数量，仅剩一个分类返回 400；页面对不能删除的项禁用按钮并说明原因 |

### 第一轮新增 API（个人中心、草稿、Markdown、社交互动、关注动态、通知、举报）

除公开用户主页与作品列表外，下表接口都要求有效 JWT；`/api/admin/reports/**` 与原有管理接口一样要求实时 `ROLE_ADMIN`。

| 模块 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| 个人资料 | GET / PUT | `/api/me/profile` | 获取我的资料卡（含帖子/关注/粉丝/获赞统计与关注状态）；PUT body `{ nickname(必填≤50), bio(≤255), avatar(≤255) }` 更新资料并返回最新资料卡 |
| 我的内容 | GET | `/api/me/posts`、`/api/me/likes`、`/api/me/favorites`、`/api/me/comments`、`/api/me/history` | 分页 `page,size`；分别返回我发布的帖子、点赞、收藏、评论（带帖子摘要/标题）、阅读历史（带帖子与最近阅读时间） |
| 公开主页 | GET | `/api/users/{id}`、`/api/users/{id}/posts` | 公开用户资料卡与已发布帖子；资料含 `following`（当前登录用户是否已关注）与 `self` |
| 关注 | POST | `/api/users/{id}/follow` | 切换关注；返回 `{ following, followerCount }`；不能关注自己，关注者行锁串行化并生成/撤回 FOLLOW 通知 |
| 关注列表 | GET | `/api/users/{id}/followers`、`/api/users/{id}/following` | 分页查看粉丝/关注列表 |
| 关注动态 | GET | `/api/posts/following?page=1&size=9&category=&sort=latest` | 必须登录；仅返回当前用户关注作者的公开有效帖（排除自己及下架/回收站内容），支持分类及 `latest/hot/views` 排序，置顶帖优先；`sort=relevance` 回退为 `latest`；返回 `PageResult<PostListVO>` |
| 收藏 | POST | `/api/posts/{id}/favorite` | 对有效公开帖切换收藏；返回 `{ favorited, favoriteCount }`；仅作者可见的草稿或下架/回收站帖不可操作 |
| 草稿 | GET / POST | `/api/drafts` | 列出当前用户草稿摘要（不含完整正文）；创建草稿 body 同编辑请求，可只填部分字段，返回完整 `DraftVO` |
| 草稿 | GET / PUT / DELETE | `/api/drafts/{id}` | 获取/更新/删除自己的草稿；他人草稿按不存在处理；每用户最多 20 条；所有字段可先留空保存半成品，正文格式只接受 PLAIN/MARKDOWN |
| 通知 | GET | `/api/notifications?page=1&size=20&unreadOnly=false` | 我的通知分页，返回 `PageResult<NotificationVO>`；`type` 可为 LIKE / COMMENT / REPLY / FOLLOW / SYSTEM 等 |
| 通知 | GET | `/api/notifications/unread-count` | 返回 `{ count }`；导航铃铛未读角标与后端一致 |
| 通知 | PUT | `/api/notifications/{id}/read`、`/api/notifications/read-all` | 单条已读/全部已读；全部已读返回本次标记数量 |
| 通知 | DELETE | `/api/notifications/{id}` | 删除自己的通知，不能删除他人通知 |
| 举报 | POST | `/api/reports` | body `{ targetType: POST|COMMENT, targetId, reason(必填≤50), detail(≤500) }`；对可见的他人帖子/评论创建 `PENDING` 举报；同一用户重复待处理 409，自举报等业务校验失败返回 400 |
| 举报 | GET | `/api/reports/mine?page=1&size=10` | 查看我提交的举报及当前状态、处理结果 |
| 举报治理 | GET | `/api/admin/reports?page=1&size=10&status=&targetType=` | 管理分页；`status` 可空/ALL/PENDING/RESOLVED/DISMISSED，`targetType` 可空/POST/COMMENT |
| 举报治理 | GET | `/api/admin/reports/stats` | 返回 `{ pending, resolved, dismissed, total }` 供工作台概览与页签计数 |
| 举报治理 | PUT | `/api/admin/reports/{id}/handle` | body `{ action: DELETE|DISMISS, note(≤500) }`；仅 PENDING 可处理：DELETE 结案 RESOLVED 并复用管理员删除流程逻辑删除目标（帖子进入回收站、评论逻辑删除），DISMISS 驳回；返回最新 `ReportVO`，重复处理 409；两种动作都通知举报人，DELETE 且目标作者既非举报人也非操作管理员时另通知作者 |

第一轮修改后的帖子契约：`PostListVO` 增加 `contentFormat`；`PostRequest` 可传 `{ contentFormat: "PLAIN"|"MARKDOWN" }`，省略时新帖默认 PLAIN，编辑已有 Markdown 帖省略该字段则保留原格式。`GET /api/posts` 的 `keyword` 仍匹配标题/摘要/正文，但存在关键词且 `sort` 非 `latest`/`hot`/`views` 时由搜索层按相关性排序，数据库回退不支持 `relevance` 时自动按默认排序；`category` 可与 `keyword` 组合，结果始终受公开可见性保护。`GET /api/posts/following` 是登录用户的个性化发现流：安全配置在公开 `/api/posts/*` 规则之前要求 `ROLE_USER`，查询只取关注关系中的其他作者且始终叠加公开可见条件；仅无关键词的发现流支持该视图，输入关键词会回到全站搜索。草稿、通知、举报、个人资料与阅读历史的增量表在首次启动/升级时幂等创建；旧库帖子自动补 `content_format` 默认值。

主要返回对象：

- `UserVO`：`{ id, username, nickname, avatar, bio, roles }`（不返回密码；`roles` 仅作页面能力提示，登录/注册和 `/api/auth/me` 从数据库实时填充，不写进 JWT 或 Redis）
- `PostListVO`：`{ id, title, summary, category, coverUrl, videoUrl, author, viewCount, likeCount, commentCount, pinned, contentFormat, createdAt }`（`pinned` 是公开列表排序与「置顶」角标依据）
- `PostDetailVO`：在 `PostListVO` 基础上增加 `{ content, liked }`
- `CommentVO`：`{ id, postId, parentId, content, author, createdAt }`（`parentId` 为 `null` 表示顶级评论）
- `PageResult<T>`：`{ records, total, page, size, pages }`
- `AdminPostVO`：管理列表行，含 `id, title, summary, category, coverUrl, author, viewCount, likeCount, commentCount, pinned, hidden, deleted, status, createdAt, updatedAt`。`status` 优先表示 `deleted`（回收站），否则 `hidden` 为已下架，否则为 `published`；`pinned` 可同时为 true。为控制载荷不返回正文，摘要为空时由正文生成摘要。
- `AdminPostStatsVO`：`{ total, published, pinned, hidden, deleted, totalViews, totalLikes, totalComments }`，其中 `total = published + hidden`（前者含已置顶的有效帖，`pinned` 是其中子集），`deleted` 单列。
- `PostFlagsRequest`、`BatchPostActionRequest`、`BatchActionResult`：管理治理请求/结果，见上表；“回收站中的帖子请先恢复再操作”，对回收站记录调用 flags 返回 400。
- `CategoryVO`：`{ id, name, emoji, colorStart, colorEnd, sortOrder }`；公开列表、首页筛选、发布/编辑页下拉以及 `PostCard`/详情分类色彩统一来自它。
- `AdminCategoryVO`：在 `CategoryVO` 基础上增加 `{ postCount, createdAt, updatedAt }`；引用计数用于页面显示「N 篇帖子」和解释为什么删除被禁用。
- `UserProfileVO`：`{ user: UserVO, postCount, followerCount, followingCount, receivedLikeCount, following, self }`；`UserVO` 仍不包含密码。
- `DraftVO`：`{ id, title, summary, content, category, videoUrl, coverUrl, contentFormat, createdAt, updatedAt }`；`DraftSummaryVO` 不含 `content`。
- `NotificationVO`：`{ id, type, actor: UserVO|null, postId, commentId, content, read, createdAt }`。
- `ReportVO`：`{ id, targetType, targetId, reason, detail, status, resolution, reporter, targetAuthor, targetTitle, targetSnippet, postId, handledBy, handledAt, createdAt }`；状态为 `PENDING / RESOLVED / DISMISSED`，管理处理后的 `resolution/handledBy/handledAt` 记录审计信息。

> 列表摘要（summary）为空时由正文截取前 120 字符自动生成；更多细节（校验规则、缓存与浏览量同步策略等）以 `SPEC.md` 为准。

### 管理后台页面与治理语义

- **入口与守卫**：`admin` 登录后，桌面导航显示「管理后台」，移动端折叠菜单显示「帖子管理后台」，均进入 `/admin/posts`。路由要求 `requiresAdmin`，普通用户误入会被送回首页并提示无权限；该守卫只改善前端体验，真正授权在 Spring Security 与 Service 两层。
- **工作台能力**：深色渐变管理员工作台头部、五张状态统计卡（有效帖子/已发布/已置顶/已下架/回收站）和累计浏览、点赞、评论；搜索框匹配标题/摘要/内容/作者；分类、状态页签、排序 `latest/updated/hot/views`、分页；表格列出互动数据、状态、置顶/下架标记与更新时间；行内和批量操作覆盖置顶、取消置顶、下架、重新上架、删除、恢复。删除/下架等危险操作经统一确认弹窗，结果用 Toast 反馈，空态、加载态、错误态齐全，移动端卡片化布局不产生页面横向溢出。
- **可见性**：公开列表/详情/评论/点赞只接受未删除且未下架帖子；下架后首页消失、直达详情 404，已有点赞和评论不丢失；再次上架后恢复展示。置顶只改变公开列表优先级并显示角标，不伪造互动数据。管理员工作台仍可查看已下架和回收站内容；恢复不会自动发布或清除原有 pinned/hidden 标记。
- **一致性与缓存**：置顶/下架/删除/恢复、批量完成后失效对应 `postDetail::<id>` 缓存；管理员统计与列表以数据库为准。批量动作在单个事务内执行，失败不会留下半完成状态。`AdminPostServiceTest` 覆盖查询筛选排序、统计口径、置顶/下架幂等、回收站恢复、缓存失效、批量去重与状态错误、越权兜底等 14 项。

### 动态分类工作台与同步语义

- **入口**：`admin` 在帖子工作台头部点「分类管理」，或直接访问 `/admin/categories`（同样受 `requiresAdmin` 路由守卫；后端所有 `/api/admin/categories/**` 都要求实时 `ROLE_ADMIN`，匿名 401、普通用户 403，Service 入口再次 `requireAdmin()`）。
- **页面能力**：顶部概览显示分类总数、被引用的帖子数、尚未使用的分类数。分类可按卡片或紧凑列表查看并记住本机偏好，列表会展示色值、引用数、更新时间与锁定原因；搜索框可按名称、emoji 或色值即时过滤，并提供匹配数量、空态与清空搜索。新增/编辑弹层支持名称、emoji 快捷选择、排序、渐变起止色选色器与手输 `#RRGGBB` 的标准化大写色值、推荐配色与实时封面预览；重名、非法颜色、空名称、越界排序均有中文行内校验。名称会给出 2–8 字的软性可读性建议（仍允许保存到后端上限 50 字），配色会按 WCAG 相对亮度公式显示实时对比度：达到 4.5:1 为清晰，不足时建议加深背景或换用全部通过白字 AA 的 8 组推荐配色；浅色渐变自动改用深墨色文字。删除使用统一确认弹窗并说明不可恢复。
- **删除保护**：引用计数覆盖该分类下所有状态的帖子（正常、置顶、下架、回收站）；有引用时前端禁用删除，后端仍独立返回 409 并给出数量，调整这些帖子分类后才允许删除。至少保留一个分类，避免发布页没有可选值。外键 `ON DELETE RESTRICT` 是最后一道一致性保护。
- **运行时注册表**：`frontend/src/utils/category.js` 用 Vue 响应式状态缓存后端列表，并从同一个注册表派生 emoji、渐变与文字墨色（`categoryMeta()`、`categoryGradient()`、`categoryTextTone()`、`categoryInk()`）。前者用相对亮度比较深墨色 `#0f172a` 与白色的对比度，仅在深色方案达 AA 且更清晰时自动切换；`PostCard`、`PostDetailView`、`AdminCategoriesView` 共用同一判定，不再为浅色渐变直接叠白字。`App.vue` 启动时只发一次加载请求；首页筛选、发布/编辑表单和管理表筛选都消费它；管理员创建/改名后更新该注册表，跨页面立即生效，无需改前端代码或重新构建。直接刷新任何页面仍会重新拉取后端数据。
- **一致性与迁移**：分类名称是帖子与分类之间的业务外键（`forum_post.category → forum_category.name`）；改名在同一数据库更新中级联到全部帖子并逐篇清除详情缓存，提交后刷新受影响帖的 ES 文档。历史帖子若带旧分类，迁移会动态补建缺失分类并回填关系，不会把未知旧分类静默改成「其他」。`CategoryServiceTest` 12 项覆盖权限、规范化、重名校验、删除保护、改名清缓存及索引刷新等。

### 安全边界与可见效果

- **默认拒绝与管理员门禁**：Spring Security 过滤器链只匿名开放注册/登录、帖子列表/分类/详情/评论的 GET 读取，以及上传资源 GET/HEAD；`/api/admin/**` 必须通过有效 JWT 认证且实时角色含 `ROLE_ADMIN`，匿名返回 401，普通登录用户返回 403；Service 入口再用 `UserContext.requireAdmin()` 断言，形成路径规则与业务层双层防护。其余 `/api/**` 都需要有效会话，新增接口不会默认裸奔。
- **退出即失效且仅撤销当前令牌**：`POST /api/auth/logout` 自己也需要有效令牌；成功后把该 JWT 的 `jti` 写入 Redis 拒绝名单直到原 `exp`，再使用旧令牌立即 401；同账号其他设备/其他用户的令牌不受影响。无状态 JWT 不支持服务端单方面召回一枚尚未过期的丢失令牌，确需全量失效时应轮换签名密钥。
- **对象级权限**：普通用户只能修改或删除自己的帖子、删除自己的评论；管理员可删除他人违规内容、通过治理接口维护运营标记，但不能编辑正文或冒用作者身份。服务层用当前认证主体 ID 与资源作者 ID 比较，管理接口独立授权，前端隐藏按钮或路由守卫不是安全边界。
- **认证与密码**：HttpBasic、表单登录、默认 `/logout` 均关闭，`SessionCreationPolicy.STATELESS`。JWT 验签失败、签名被篡改、过期、签发者/受众不符或缺少 `jti` 的令牌按未登录处理且不查 Redis/数据库；Redis 拒绝名单无明确答复、Redis 或数据库/角色查询异常时失败关闭（fail-closed）。切换到 JWT 后旧版 `forum:token:*` 随机令牌不再被接受，已登录用户需重新登录。密码只以 BCrypt 哈希入库，响应不含 `password` 字段。
- **页面提示**：`admin` 登录后能看到「管理后台」入口，并在别人的帖子和评论上看到「删除（管理员）」，自己的内容仍是普通「编辑 / 删除」；普通账号看不到管理入口或越权按钮，直接调接口同样返回 401/403。

---

## 十、视频上传、Markdown 写作与评论 Emoji 使用说明

### 1. 视频 / 封面上传

**在页面上操作（发布/编辑帖子）：**

1. 登录后点击导航栏「发布」进入 `/editor`（编辑已有帖子为 `/editor/:id`）。
2. 在「视频上传」区域点击选择文件，或直接粘贴外部视频 URL。
3. 上传过程显示进度条；完成后可预览、移除。封面图同样支持上传图片、预览、移除。
4. 提交后自动跳转帖子详情页，详情页使用浏览器原生 `<video controls preload="metadata">` 播放，有封面时作为 `poster`。

**限制与存储：**

| 类型 | 大小上限 | 允许格式（扩展名） | 请求方式 |
| --- | --- | --- | --- |
| 图片（封面） | 5MB | jpg / jpeg / png / gif / webp | `POST /api/upload`，字段 `file`，可带 `type=image` |
| 视频 | 200MB | mp4 / webm / ogg / mov | `POST /api/upload`，字段 `file`，可带 `type=video` |

- 类型可由 `type` 字段指定，也可由 `Content-Type` / 扩展名推断。
- 超限返回 413，类型不合规返回 400；Spring multipart 上限为 `max-file-size=200MB`、`max-request-size=210MB`。
- 文件保存到 `app.upload-dir`（默认 `./uploads`，即 `backend/uploads/`）下的 `yyyy/MM/` 子目录，文件名为 UUID + 扩展名。
- 返回的 URL 形如 `/uploads/2024/12/<uuid>.mp4`；后端通过静态资源映射 `/uploads/**` 提供访问，前端 Vite 代理 `/uploads` 到后端 8080，因此开发环境可直接播放。
- 上传接口需要登录；未登录调用返回 401。
- 若部署在 Nginx 等反向代理之后，需要把请求体上限调到 200MB 以上（例如 `client_max_body_size 210m;`），并同时代理 `/uploads`。

**示例：用 PowerShell 直接调用上传接口：**

```powershell
$token = '<登录后拿到的 token>'
$form = @{ file = Get-Item .\demo.mp4; type = 'video' }
Invoke-RestMethod -Uri 'http://localhost:8080/api/upload' -Method Post -Headers @{ Authorization = "Bearer $token" } -Form $form
```

### 2. 评论 Emoji

- 评论输入区（主评论输入框与回复输入框）均带有 Emoji 按钮，点击后弹出 EmojiPicker 网格面板，约 80–120 个常用 Emoji。
- 点击面板中的 Emoji 会插入到 textarea 的**当前光标位置**（而不是末尾），可连续插入多个。
- Emoji 以 Unicode 字符直接发送与展示（如 `👍`、`😄`），不做 shortcode 转换，也不依赖外部图片或字体 CDN。
- 数据库使用 `utf8mb4` 字符集，评论内容限制 ≤ 1000 字符，可正常保存与显示 Emoji。
- 回复仅支持一级：对某条回复再次回复时，后端会把 `parentId` 归并为其根评论 ID；前端按「顶级评论最新在前、回复按时间正序」展示。
- 评论作者可删除自己的评论，管理员可删除其他用户的评论（均为逻辑删除，评论数同步减少）；未登录时评论区显示登录提示。

### 3. Markdown 技术写作与草稿箱

1. 登录后点击导航的「发布」进入 `/editor`。正文工具栏可选择「普通正文」或「Markdown」；Markdown 模式提供编辑/实时预览双栏，支持标题、强调、删除线、行内代码、围栏代码块（带语言高亮及复制）、引用、表格、任务列表、链接与图片语法，预览和详情共用同一安全渲染组件。
2. 编辑器支持插入图片到正文并上传到现有 `/api/upload`；平台不接入对象存储，图片仍存本地 `backend/uploads`。媒体上传受原有大小和类型限制。
3. 新建内容时可手动「保存草稿」或等待自动保存；保存后 URL 同步为 `/drafts/{id}`，刷新可恢复。草稿箱只列当前用户草稿，可继续编辑或删除；每用户最多 20 条，达到上限需先清理。
4. 发布时在事务内创建正式帖子并消耗源草稿，随后跳详情；编辑已有帖子不会自动覆盖，只有明确提交才更新。切换草稿、编辑页或离开未保存表单时有未保存确认与异步路由竞态保护。
5. 渲染安全：Markdown 输出经 `DOMPurify` 净化，脚本、事件处理器、危险 URI 协议等不会执行；`javascript:` 等危险链接会降级处理。历史 `PLAIN` 帖子保持原本的换行文本展示，与 Markdown 内容共存。
6. Elasticsearch 仅作关键词搜索的加速层。若停掉 ES 后搜索仍应正常：后端捕获连接失败并回退 MySQL；恢复 ES 后可直接使用，必要时重启后端触发幂等全量重建。

---

## 十一、数据库初始化与重置

- 表结构：`forum_user`、`forum_role`、`forum_user_role`、`forum_category`、`forum_post`、`forum_comment`、`forum_post_like`，以及第一轮新增的 `forum_post_favorite`、`forum_user_follow`、`forum_post_history`、`forum_post_draft`、`forum_notification`、`forum_report`。`forum_post.deleted` 表示是否进入回收站（0 正常、1 已删除），`pinned`、`hidden` 是管理员设置的独立运营标记，默认都为 0；`content_format` 保存 `PLAIN` 或 `MARKDOWN`，旧帖升级后默认 `PLAIN`。点赞、收藏、关注等关系有唯一键兜底，用户角色组合有联合主键防重复授权。
- 每次后端启动都会执行 `schema.sql`、`data.sql`（幂等），种子用户和示例帖不会重复插入；`PostSchemaMigration` 对旧库幂等补列/补索引并创建新增表，不会清空或重新置位既有帖子，也不需要手动删库。只有在列缺失时才执行 `ADD COLUMN`，只有索引缺失时才执行 `ADD INDEX`，MySQL 启动时查询 `information_schema` 判定。新增的草稿/社交/通知/举报表只由运行与测试使用，不写入演示垃圾数据。
- 如删除过示例帖/示例数据，重启后端**不会**恢复（`INSERT IGNORE` 不会覆盖已存在的 ID，逻辑删除的数据仍存在）。需要完全重置时：

```sql
DROP DATABASE IF EXISTS knowledge_forum;
```

然后重启后端，重新自动建库、建表并写入种子数据。也可以只清空业务表后重启（`DELETE FROM forum_post_like; DELETE FROM forum_comment; DELETE FROM forum_post; DELETE FROM forum_user;`）；若已启用第一轮功能，还需按外键顺序清理草稿、收藏、关注、历史、通知、举报表，**不要**用开发调试清理 SQL 误删种子用户、帖子、种子点赞/评论或其他业务数据。

- 浏览量：访问详情时 Redis `INCR forum:post:views:{id}` 并将 id 加入 `forum:post:views:dirty`；定时任务每 60 秒把增量累加回 `forum_post.view_count` 并清理缓存，再刷新该帖搜索文档，避免用旧计数覆盖。Redis 数据丢失只会影响尚未落库的浏览量增量，不影响帖子与其他数据。

### 安全相关测试

- **后端单元测试**（Mockito 隔离外部服务，并用真实 Spring 事务生命周期验证搜索旁路；不写入真实 MySQL、Redis 或 ES）：在 `backend/` 执行 `mvn -o test`。当前共 13 个测试类、**93 项**全部通过（0 失败、0 错误、0 跳过）：
  - 认证与边界：`JwtTokenServiceTest` 7、`JwtAuthenticationFilterTest` 7、`AuthServiceJwtTest` 8；覆盖 HS256 声明/篡改/过期、实时角色校验、Redis 拒绝名单 fail-closed、撤销当前 `jti` 等。
  - 管理治理：`AdminPostServiceTest` 14、`CategoryServiceTest` 12；后者包含改名后逐篇刷新 ES 的新增单测（真实 `TransactionTemplate` + 不可达 ES 端口：仅提交后逐篇回表刷新，ES 失败不回滚，分类事务回滚时不读帖子、不发索引请求）。
  - 第一轮新增：`PostCacheServiceSummaryTest` 3（普通/富文本摘要）、`PostSearchServiceTest` 11（官方类型化 `SearchRequest` 的权重、过滤、排序与分页、不取 `_source`、关闭部分结果、`timed_out`/`terminated_early`/分片失败回退、`WAIT_UNTIL` 刷新、真实事务提交/回滚边界、失败静默降级、可见性与分页等）、`PostSearchCountRefreshTest` 3（点赞/评论/浏览计数落库后同步搜索文档）、`NotificationServiceFollowNotificationTest` 7（关注通知生成、去重、撤回等）、`UserSocialServiceFollowNotificationTest` 4（关注/取关通知与通知生命周期）、`ReportServiceCreateConcurrencyTest` 5（举报幂等、审核、并发创建串行化等）、`PostServiceFollowingFeedTest` 6（关注流可见性、排序、分类、分页越界及无关注空态）、`PostFollowingSecurityTest` 6（关注流必须登录、拒绝匿名/非用户角色且不误伤公开帖子读取）。
- **前后端构建**：`backend/` 下 `mvn -o package`（带单测）或 `mvn -o -DskipTests package`（CI 已先跑测试时）；`frontend/` 下 `npm run build`。本次最终 jar 与前端构建均成功。
- **原有安全/管理页面验收**：启动后先以 `demo` 登录，在别人的帖子上应没有编辑/删除入口，导航没有「管理后台」，直接访问 `/admin/posts` 被送回首页，携带普通用户 JWT 请求 `/api/admin/posts` 返回 403；再用 `admin` 登录，应看到管理入口，别人的帖子和评论出现「删除（管理员）」而编辑入口仍不显示。进入管理后台可逐项验证搜索、筛选与排序、置顶（首页置顶角标且排在前面）、下架（首页消失且普通用户请求详情 404）、回收站删除/恢复（恢复保留标记与互动数据）、批量操作及空态；移动端菜单可进入后台且页面无横向溢出。退出后用旧令牌请求 `/api/auth/me` 应为 401。也可用浏览器开发者工具查看登录响应：`admin` 的 `user.roles` 包含 `ROLE_ADMIN`，新注册用户只有 `ROLE_USER`。
- **第一轮页面/接口实测**：本次在真实 Chromium + 实际 MySQL/Redis/ES 上完成旧功能 37 项浏览器端到端验收、旧功能 134 项 API 回归、关注动态流专项 55 项真实 API/浏览器验收及分类改名实时索引验收，全部通过。专项覆盖空关注流、仅显示被关注作者的公开帖子、排除自己/下架/回收站内容、置顶优先与 `latest/hot/views` 排序、未知排序回退、分类筛选、分页夹紧、下架后即时移除、取关后即时消失、两种关注流空态、游客登录回跳，以及过期令牌返回 401 时仍保留完整的 `feed/category/sort` 地址；桌面与 390px 移动布局均验证。其余验收覆盖：注册/登录后编辑个人资料、他人主页/关注、发帖点赞/收藏/评论/一级回复/通知（未读角标、单条与全部已读、筛选删除）、草稿自动保存/刷新恢复/转发布/已发布帖子不进草稿、Markdown 编辑/预览/HTML 清洗/危险链接处理/代码高亮复制、搜索命中/中文/大小写/分类组合/相关度排序、举报弹窗/我的举报/管理端处理与驳回、管理员帖子治理与分类 CRUD。分类改名后，新分类名+关键词立即命中，旧名不再误命中；ES 文档经 afterCommit 更新。测试后已清理全部临时数据，数据库种子与 ES 文档数量恢复基线。

---

## 十二、可选 Docker Compose 部署（MySQL 8 + Redis 7）

`docker-compose.yml` 仅作为**可选**部署参考，**不要求本地运行**；本地已直装 MySQL 9 与 Redis 时**二选一**，不要同时启动，否则 3306/6379 端口冲突。

- 镜像：`mysql:8.0`、`redis:7`；仅包含基础设施，不包含后端与前端（二者仍按本 README 在本机启动）。
- 数据库：root / root，库 `knowledge_forum`（utf8mb4）；Redis 无密码、database 0；与 `application.yml` 默认配置一致。
- 表与种子数据仍由后端启动时的 SQL 脚本自动创建/初始化，Compose 只预建空库。
- 数据持久化在命名卷 `knowledge-forum-mysql-data`、`knowledge-forum-redis-data` 中。

```powershell
# 在项目根目录执行（需要 Docker Desktop / Docker Engine + Compose 插件）
docker compose up -d
docker compose ps
docker compose logs -f
docker compose down          # 停止并保留数据
docker compose down -v       # 停止并删除数据卷（清空数据，谨慎）
```

若不使用 Docker，请忽略本节，保持本机 MySQL 9 与 Redis 运行即可。

---

## 十三、常见问题（FAQ）

### 1. Windows 工作区权限 / 写入被拒绝

- **现象**：在 `D:\dev\code\learnCode\knowledge-forum` 下写文件、执行 `mvn` / `npm` 时提示「拒绝访问」「Access is denied」「EPERM」「无法创建文件」等。
- **原因**：目录 ACL 受限、终端/自动化环境处于只读沙箱，或 IDE 以其他用户身份运行。
- **处理**：
  - 用对项目目录有写权限的当前用户终端（PowerShell/IDE）操作；
  - 右键目录 → 属性 → 安全 → 编辑，为当前用户授予「修改/写入」权限，然后重开终端；
  - 若使用受限沙箱（如 AI/自动化终端），需要对该目录放宽写权限后再执行写文件或构建命令，写入后再恢复；
  - 不要把项目放在 `C:\Program Files` 等受保护目录或需要管理员权限的路径下；
  - 执行 `.ps1` 脚本被策略拦截时，使用 `powershell -ExecutionPolicy Bypass -File .\scripts\start-all.ps1`，或执行 `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`。

### 2. Redis 未启动

- **现象**：后端启动失败或登录/注册/详情接口返回 500，日志出现 `RedisConnectionFailureException`、`Unable to connect to Redis`、`Connection refused: localhost:6379`；`start-backend.ps1` 也会给出 WARN 提示。
- **检查**：

```powershell
Test-NetConnection localhost -Port 6379
# 或
redis-cli -h localhost -p 6379 ping     # 期望返回 PONG
```

- **启动**：Windows 服务方式 `Start-Service Redis`（服务名以本机为准），或直接运行 `redis-server`；使用 Docker 时 `docker compose up -d redis`。
- 配置要求：`localhost:6379`、database `0`、无密码，如本机不同请改 `application.yml` 的 `spring.data.redis.*`。

### 3. 端口被占用（8080 / 5173）

- **检查占用者**：

```powershell
Get-NetTCPConnection -LocalPort 8080 -State Listen | Select-Object LocalPort,OwningProcess
Get-NetTCPConnection -LocalPort 5173 -State Listen | Select-Object LocalPort,OwningProcess
# 或
netstat -ano | findstr :8080
```

- **处理**：结束占用进程 `taskkill /PID <PID> /F`（或 `Stop-Process -Id <PID> -Force`）；若是脚本后台启动的旧实例，直接运行 `.\scripts\stop-all.ps1`。
- **换端口**：后端 `.\scripts\start-backend.ps1 -Port 8081`（手动时为 `java -jar target\xxx.jar --server.port=8081` 或 `mvn -o spring-boot:run -Dspring-boot.run.arguments=--server.port=8081`）；前端 `.\scripts\start-frontend.ps1 -Port 5174`。**注意**：后端端口变化时需同步修改 `frontend/vite.config.js` 的代理目标，否则前端请求 `/api`、`/uploads` 会 502/404。

### 4. 离线构建失败

- **Maven**：必须使用 `mvn -o`（离线）；确保 Maven 的本地仓库指向已缓存依赖的目录（本环境为 `D:\dev\maven\apache-maven-3.9.9-bin\apache-maven-3.9.9\warehouse`，可在 `settings.xml` 的 `<localRepository>` 配置，或临时加 `-Dmaven.repo.local=...`）。若报 `Cannot access central in offline mode` 或找不到 `mybatis-plus-spring-boot3-starter:3.5.12`、`spring-boot-starter-parent:3.4.0` 等，说明本地仓库不完整，应核对仓库路径/账号，而不是去掉 `-o`（本环境无外网）。
  ```powershell
  cd backend
  mvn -o -DskipTests clean package
  mvn -v   # 确认使用的是 Maven 3.9.9 与 Java 21
  ```
  注意：项目不使用 MyBatis-Plus 的 `PaginationInnerInterceptor`/jsqlparser，分页为手写 SQL，因此不需要额外依赖。
- **npm**：必须使用 `npm install --offline --no-audit --no-fund`；若报 `ENOTCACHED` / `cache miss`，说明本机 npm 缓存缺少对应包（`vue@3.5.11`、`vue-router@4.4.5`、`axios@1.7.7`、`vite@5.4.8`、`@vitejs/plugin-vue@5.1.4`），需在可联网环境执行一次 `npm cache add` / `npm install` 填充缓存后再离线安装；不要删除 `package-lock.json`。
- 启动脚本内部固定使用离线参数，不会尝试联网下载。

### 5. 数据库连接失败 / 演示账号无法登录

- 确认 MySQL 服务已启动且 `localhost:3306` 可连、`root/root` 可登录；可用 `mysql -uroot -proot -e "SELECT VERSION();"` 验证。
- JDBC URL 需包含 `createDatabaseIfNotExist=true`，且（MySQL 8/9 默认认证插件下）建议包含 `allowPublicKeyRetrieval=true&useSSL=false`；如登录报 `Public Key Retrieval is not allowed`，在 `application.yml` 的 JDBC URL 中补充该参数。
- 首次启动会自动执行 `schema.sql`、`data.sql`；若启动日志里有 SQL 错误，按日志修复后重启。演示账号登录失败时，先确认 `forum_user` 表中有 `admin`、`demo`、`momo` 三条记录；必要时按第十一节重置数据库并重启后端。
- 若后端启动日志出现 `Unknown database`，通常是 JDBC URL 未带 `createDatabaseIfNotExist=true` 或 root 账号无建库权限。

### 6. 上传失败（400 / 413）

- 400：文件类型不在允许范围（图片 jpg/jpeg/png/gif/webp，视频 mp4/webm/ogg/mov）或字段名不是 `file`。
- 413：超过大小限制（图片 5MB、视频 200MB），或反向代理的请求体上限过小。
- 无法写入：确认 `app.upload-dir`（默认 `backend/uploads`）目录存在且当前用户有写权限。
- 上传接口需登录，未登录返回 401。

### 7. 页面能打开但接口报错 / Emoji 乱码

- 前端 5173 能打开但接口 404/502：确认后端已在 8080 启动、Vite 代理配置正确、后端端口未被修改。
- Emoji 乱码：确认 MySQL 库/表/连接均为 `utf8mb4`（初始化脚本已默认），不要手动改库字符集为 `utf8`/`latin1`。
- 跨域：开发环境通过 Vite 代理访问，无需额外配置；若直接跨域访问 8080，后端已配置允许 `http://localhost:5173`。

---

## 十四、说明

- 本文档依据 [SPEC.md](SPEC.md) 编写。后端 `pom.xml` 当前为 `artifactId=knowledge-forum`、`version=1.0.0`，对应 jar 为 `backend\target\knowledge-forum-1.0.0.jar`；`scripts/` 下的启动脚本会自动探测 jar 与端口，不依赖固定文件名，后续版本号调整无需改脚本。配置项默认值以实际 `backend/src/main/resources/application.yml` 为准。
- 项目所有文本文件均使用 UTF-8（无 BOM）编码；PowerShell 脚本为纯 ASCII，以兼容 Windows PowerShell 5.1。
- 不应提交 `backend/target/`、`frontend/node_modules/`、`frontend/dist/`、`uploads/`、`*.log` 以及 IDE 配置，详见根目录 `.gitignore`。

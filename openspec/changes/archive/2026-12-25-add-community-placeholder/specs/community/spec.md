# Spec Delta: community

> 全新 capability。本 delta 全部为 **ADDED**（home 的 R4/R5 不改，仅被复用）。

## ADDED Requirements

### Requirement: 社区占位落地页可公开访问（F1）

系统 SHALL 在未登录状态下渲染 `/community` 落地页，展示"Coming soon"说明与 waitlist 邮箱收集表单，en 默认 / zh 辅助双语。

#### Scenario: 游客访问 /community
- **WHEN** 匿名用户 GET `/community`
- **THEN** 返回 200，页面含 Coming soon 文案、一个 email 输入框与提交控件，且不要求登录、不请求任何私有数据

### Requirement: waitlist 邮箱收集并按唯一索引去重（F1）

系统 SHALL 提供公开端点 `POST /api/v1/community/waitlist`，接收 `{ email }`：合法邮箱写入 `community_waitlist`；`email` 列带唯一索引；对已存在的邮箱幂等成功（不重复入库、不返回 4xx/5xx）；非法或缺失邮箱按字段校验失败处理。成功封套为 `{code:"OK", message:"success", data}`。

#### Scenario: 首次提交合法邮箱
- **WHEN** 未登录 POST `/api/v1/community/waitlist`，body `{"email":"traveler@example.com"}`
- **THEN** 返回 201，`community_waitlist` 新增一行（email 该值，createdAt 为 UTC），`data` 不含邮箱之外的隐私字段

#### Scenario: 重复提交同一邮箱（去重）
- **WHEN** 再次 POST 同一 `{"email":"traveler@example.com"}`
- **THEN** 返回 200（幂等），`community_waitlist` 行数不增加，`code` 仍为 `OK`，不产生唯一约束 500

#### Scenario: 邮箱格式非法
- **WHEN** POST body `{"email":"not-an-email"}`
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 含字段 `email`，不入库

#### Scenario: 缺失 email
- **WHEN** POST body `{}`
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 含字段 `email`

### Requirement: 种子帖只读详情复用 home，不新建端点（F2）

社区 SHALL 复用 home 既有 `GET /api/v1/posts/{id}`（home R5）与前端 `/posts/[id]` 只读页作为种子帖详情数据源；本 change 不新增详情端点、不改该端点、不下线它。运营预置帖即 home 交付的 `posts` 表 + `db/seed/V6__seed_posts.sql`（12 条，落在草案 10–20 区间），首页热帖榜（home R4 `hotPosts`）读取后点击进入 `/posts/{id}`。

#### Scenario: 首页热帖榜渲染种子帖并进入只读详情
- **WHEN** 首页读取 `GET /api/v1/home/sections` 的 `hotPosts.items`，随后访问其中一条种子帖 `/posts/{seedId}`
- **THEN** `hotPosts.items` 非空（含 ≥10 条来自 V6 种子的 `{postId,title,excerpt,replyCount,publishedAt}`）；`/posts/{seedId}` 返回 200 并渲染 title/bodyMd（数据走 home R5，防探测三态 404 由 home R5 保证，本 change 不重复实现）

### Requirement: comments 与 post_tags 结构本期预建，下期无需 ALTER（F3）

系统 SHALL 在本 change 建 `comments` 与 `post_tags` 两张表（本期无读写方），其列集足以支撑下期的评论 CRUD/回复与帖子标签，使 `posts` 表下期无需 `ALTER`。

#### Scenario: 迁移后结构逐列断言
- **WHEN** 执行 V13 迁移后读取 `information_schema`
- **THEN** `comments` 含 `id`(CHAR(36) PK)、`postId`(FK→posts.id)、`userId`(FK→users.id)、`bodyMd`(MEDIUMTEXT)、`verified`(BOOLEAN 默认 false)、`createdAt`、`updatedAt`；`post_tags` 含复合主键 `(postId, tagId)` 且 `postId`→posts.id、`tagId`→tags.id，另有 `idx_tag(tagId)`；`SchemaMigrationTest` 逐列断言通过

### Requirement: AI 转帖 CTA 保持置灰并指向 /community（§3.5）

AI 助手侧的社区转帖 CTA SHALL 在本期保持禁用（置灰），其提示口径指向 `/community`；不实现真实"一键转帖"写库。

#### Scenario: 转帖 CTA 置灰且引导到占位页
- **WHEN** 问答结果触发社区 CTA（`AskPanel` `community=true`）
- **THEN** 渲染 `disabled` 的按钮，文案含"Coming soon"，并（如带链接）指向 `/community`；点击不产生任何写请求

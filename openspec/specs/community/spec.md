# Capability: community — 旅游社区 P1 占位层（已生效行为）

> 合流自 archive/2026-12-25-add-community-placeholder（tasks §1–§4）。
> 测试锚点：backend `SchemaMigrationTest`（V13 三表逐列 + 唯一键大小写不敏感 + 四条 FK + 复合 PK）、
> `community/WaitlistTest`（7）、`community/WaitlistRateLimitTest`（1）、`contract/ResponseShapeWhitelistTest`
> （201/200 两态键集）+ `contract.snapshot.json`；frontend `tests/community.test.ts`（6）、
> `tests/community-bff.test.ts`（4）、`tests/copy.test.ts`（en/zh 键集相等）。
> 契约背景：A1–A6；`specs/home` R4（`hotPosts`）/R5（`GET /api/v1/posts/{id}` 只读详情）——本能力**复用不改**；
> `specs/bff-credentials`（写请求须带 `x-bff-client`）；`specs/auth` 的 `EmailNormalizer`（trim+lowercase+NFC）。
> 生成输入：产品草案「旅游社区 P1」（2026-12-25）。草案与落地事实的裁决：F2 详情路径为 `/posts/{id}`
> （非草案的 `/community/{post_id}`），社区帖表即 V5 的 `posts`（不新建帖表）。

## 1. 模块边界

**In Scope：** ①`/community` 公开落地页（Coming soon 说明 + waitlist 表单，en 默认/zh 辅助）
②`POST /api/v1/community/waitlist`（本期唯一新端点，也是本期后端唯一匿名写面）③`V13` 预建
`community_waitlist`/`comments`/`post_tags` 三表（后两张本期无读写方，纯为下期免 `ALTER`）
④AI 助手的社区转帖 CTA 保持置灰并引导到 `/community`。
**Out of Scope（下期）：** 帖子/评论/标签的读写路径、登录发帖、真实"一键转帖"写库、关注/私信/通知、
UGC 审核。
**复用且不改（`add-home-feed` 交付）：** `posts` 表（V5）+ `db/seed/V6__seed_posts.sql`（12 条运营预置帖）+
`GET /api/v1/posts/{id}`（home R5）+ 前端 `/posts/[id]` 只读页。
**依赖：** home（帖子数据与详情端点）、auth（邮箱归一与校验判据）、bff-credentials（BFF 写门）。

## Requirements

### Requirement: R1 社区占位落地页可公开访问（F1）

系统 SHALL 在未登录状态下渲染 `/community` 落地页，展示"Coming soon"说明与 waitlist 邮箱收集表单，
en 默认 / zh 辅助双语。

#### Scenario: S1.1 游客访问 /community
- **WHEN** 匿名用户 GET `/community`
- **THEN** 返回 200，页面含 Coming soon 文案、一个 email 输入框与提交控件，且不要求登录、不请求任何私有数据

### Requirement: R2 waitlist 邮箱收集并按唯一索引去重（F1）

系统 SHALL 提供公开端点 `POST /api/v1/community/waitlist`，接收 `{ email }`：合法邮箱写入
`community_waitlist`；`email` 列带唯一索引；对已存在的邮箱幂等成功（不重复入库、不返回 4xx/5xx）；
非法或缺失邮箱按字段校验失败处理。成功封套为 `{code:"OK", message:"success", data}`。

去重的事实源是 DB 唯一索引（`uq_waitlist_email`，MySQL `..._0900_ai_ci` 故大小写不敏感）；应用层
`existsByEmail` 只是常态快路径，并发撞键 SHALL 归一为幂等成功而非 5xx。`data` SHALL 只含
`alreadyOnList` 一键，SHALL NOT 回显邮箱。

#### Scenario: S2.1 首次提交合法邮箱
- **WHEN** 未登录 POST `/api/v1/community/waitlist`，body `{"email":"traveler@example.com"}`
- **THEN** 返回 201，`community_waitlist` 新增一行（email 该值，`createdAt` 为 UTC），`data` 为
  `{alreadyOnList:false}`，不含邮箱之外的隐私字段

#### Scenario: S2.2 重复提交同一邮箱（去重）
- **WHEN** 再次 POST 同一 `{"email":"traveler@example.com"}`
- **THEN** 返回 200（幂等），`community_waitlist` 行数不增加，`code` 仍为 `OK`、`data` 为
  `{alreadyOnList:true}`，不产生唯一约束 500

#### Scenario: S2.3 邮箱格式非法
- **WHEN** POST body `{"email":"not-an-email"}`
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 含字段 `email`，不入库

#### Scenario: S2.4 缺失 email
- **WHEN** POST body `{}`
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 含字段 `email`

#### Scenario: S2.5 白名单外字段与坏 JSON
- **WHEN** POST body 带 `email` 之外的字段，或 body 不是 JSON 对象
- **THEN** 分别返回 400 `UNKNOWN_FIELD`（`fieldErrors` 指向该字段名）与 400 `MALFORMED_REQUEST`

#### Scenario: S2.6 匿名写面的成本护栏
- **WHEN** 同一 IP 在一分钟内提交次数超过 `app.rate-limit.waitlist-per-min`（默认 10）
- **THEN** 返回 429 `RATE_LIMITED` + `Retry-After`，被拒请求不落库

### Requirement: R3 种子帖只读详情复用 home，不新建端点（F2）

社区 SHALL 复用 home 既有 `GET /api/v1/posts/{id}`（home R5）与前端 `/posts/[id]` 只读页作为种子帖详情
数据源；本能力不新增详情端点、不改该端点、不下线它。运营预置帖即 home 交付的 `posts` 表 +
`db/seed/V6__seed_posts.sql`（12 条，落在草案 10–20 区间），首页热帖榜（home R4 `hotPosts`）读取后点击进入
`/posts/{id}`。

#### Scenario: S3.1 首页热帖榜渲染种子帖并进入只读详情
- **WHEN** 首页读取 `GET /api/v1/home/sections` 的 `hotPosts.items`，随后访问其中一条种子帖 `/posts/{seedId}`
- **THEN** `hotPosts.items` 非空（含 ≥10 条来自 V6 种子的 `{postId,title,excerpt,replyCount,publishedAt}`）；
  `/posts/{seedId}` 返回 200 并渲染 `title`/`bodyMd`（数据走 home R5，防探测三态 404 由 home R5 保证，
  本能力不重复实现）

### Requirement: R4 comments 与 post_tags 结构本期预建，下期无需 ALTER（F3）

系统 SHALL 建 `comments` 与 `post_tags` 两张表（本期无读写方），其列集足以支撑下期的评论 CRUD/回复与
帖子标签，使 `posts` 表下期无需 `ALTER`。`comments` 本期按扁平建（不预加 `parentId`），回复树属下期裁决。

#### Scenario: S4.1 迁移后结构逐列断言
- **WHEN** 执行 V13 迁移后读取 `information_schema`
- **THEN** `comments` 含 `id`(CHAR(36) PK)、`postId`(FK→`posts.id`)、`userId`(FK→`users.id`)、
  `bodyMd`(MEDIUMTEXT)、`verified`(BOOLEAN 默认 false)、`createdAt`、`updatedAt`，另有 `idx_comment_post(postId, createdAt)`；
  `post_tags` 含复合主键 `(postId, tagId)` 且 `postId`→`posts.id`、`tagId`→`tags.id`，另有 `idx_pt_tag(tagId)`；
  `SchemaMigrationTest` 逐列断言通过

### Requirement: R5 AI 转帖 CTA 保持置灰并指向 /community

AI 助手侧的社区转帖 CTA SHALL 保持禁用（置灰），其提示口径指向 `/community`；不实现真实"一键转帖"写库。

#### Scenario: S5.1 转帖 CTA 置灰且引导到占位页
- **WHEN** 问答结果触发社区 CTA（`AskPanel` `community=true`）
- **THEN** 渲染 `disabled` 的按钮，文案含"Coming soon"，并（如带链接）指向 `/community`；点击不产生任何写请求

# Capability: community — 旅游社区 P1 占位层（已生效行为）

> 合流自 archive/2026-12-25-add-community-placeholder（tasks §1–§4）与
> archive/2026-12-25-add-community-engagement（V14 + R6–R10 + MODIFIED R4）与
> archive/2026-12-25-add-post-engagement-ui（R11 + MODIFIED R3：详情页参与面交互与六条 BFF 登记）与
> archive/2026-12-26-add-post-list-stats-pagination（R12：`GET /api/v1/posts` 列表读面，
> 游标机制提 `common/CursorService`，零迁移零新码零新桶零新配置）与
> archive/2026-12-26-add-post-list-sorting（R13：`sort` 三取值可选排序 + MODIFIED R12 的
> 排序句与游标适用范围；聚合排序经 `LEFT JOIN` 派生表复用既有谓词常量，零迁移零新码零新桶零新配置）。
> 测试锚点：backend `SchemaMigrationTest`（V13/V14 逐列 + 唯一键大小写不敏感 + 外键 + 复合 PK）、
> `community/WaitlistTest`（7）、`community/WaitlistRateLimitTest`（1）、`community/CommentTest`（9）、
> `community/CommentRateLimitTest`（2）、`community/VoteTest`（6）、`community/FavoriteTest`（5）、
> `community/EngagementTest`（2）、`community/EngagementRateLimitTest`（2）、
> `contract/ResponseShapeWhitelistTest`（精确键集）+ `contract.snapshot.json`；frontend `tests/community.test.ts`（6）、
> `tests/community-bff.test.ts`（4）、`tests/engagement.test.ts`（37）、`tests/engagement-bff.test.ts`（23）、
> `tests/copy.test.ts`（en/zh 键集相等）、`common/CursorServiceTest`（6，含逐字节黄金串）、
> `community/PagingTest`（3）、`community/FeedAggregateTest`（4）、`community/PostsFeedTest`（14，
> 含 R13 三排序序/沉底破平/组合拒绝/校验分流）、`tests/posts-feed-bff.test.ts`（9，含 sort 透传钉）、
> `tests/posts.test.ts`（17，含 feed 封装与 sort 拼串）。
> 契约背景：A1–A6；`specs/home` R4（`hotPosts`）/R5（`GET /api/v1/posts/{id}`，本能力已为其新增三个实时计数）；
> `specs/bff-credentials`（写请求须带 `x-bff-client`）；`specs/auth` 的 `EmailNormalizer`（trim+lowercase+NFC）。
> 生成输入：产品草案「旅游社区 P1」（2026-12-25）。草案与落地事实的裁决：F2 详情路径为 `/posts/{id}`
> （非草案的 `/community/{post_id}`），社区帖表即 V5 的 `posts`（不新建帖表）。

## 1. 模块边界

**In Scope：** ①`/community` 公开落地页（Coming soon 说明 + waitlist 表单，en 默认/zh 辅助）
②`POST /api/v1/community/waitlist`（公开写面，去重由唯一索引裁决）③`V13` 预建
`community_waitlist`/`comments`/`post_tags` 三表，其中 `V14` 为 `comments` 增 `parentCommentId`/`deletedAt`
并建 `post_votes`/`post_favorites` ④帖子详情页的三个后端参与面：评论发布/回复/顶层与回复分页/作者软删、
投票（一人一票、赞踩互斥、可撤回、实时聚合）、收藏（幂等 + 我的收藏 + 我的状态）⑤AI 助手的社区转帖
CTA 保持置灰并引导到 `/community`。**后端参与面（R6–R10）与前端交互层（R11）分两个 change 交付**：
前者落端点与迁移，后者落 `posts/[id]` 的三个客户端组件与六条 BFF 登记。
**Out of Scope（下期）：** 帖子/标签的读写路径、登录发帖、真实"一键转帖"写库、关注/私信/通知、
UGC 审核（R11 的公开上线闸门）。
**复用且不改（`add-home-feed` 交付）：** `posts` 表（V5）+ `db/seed/V6__seed_posts.sql`（12 条运营预置帖）+
`GET /api/v1/posts/{id}`（home R5，本能力另立 change 为其增三计数、未改 `posts` 列）+ 前端 `/posts/[id]` 页
（R11 前是只读页，现只在其上挂参与面组件，帖内容本身仍不可编辑）。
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

社区 SHALL 复用 home 既有 `GET /api/v1/posts/{id}`（home R5）与前端 `/posts/[id]` 页作为种子帖详情
数据源；本能力不新增详情端点、不改该端点、不下线它。运营预置帖即 home 交付的 `posts` 表 +
`db/seed/V6__seed_posts.sql`（12 条，落在草案 10–20 区间），首页热帖榜（home R4 `hotPosts`）读取后点击进入
`/posts/{id}`。

**"只读"的范围自 `add-post-engagement-ui` 起收紧为帖子内容本身**：页面对 `posts` 行没有编辑/删除能力，
但参与面（投票 R9、收藏 R10、评论 R6–R8）可写，且参与面取数一律经 BFF（凭据只在 `HttpOnly` Cookie 里）。
三计数（`commentCount/upCount/downCount`）来自 home R5 的详情读面，页面 SHALL 直接消费而非另发请求。

#### Scenario: S3.1 首页热帖榜渲染种子帖并进入只读详情
- **WHEN** 首页读取 `GET /api/v1/home/sections` 的 `hotPosts.items`，随后访问其中一条种子帖 `/posts/{seedId}`
- **THEN** `hotPosts.items` 非空（含 ≥10 条来自 V6 种子的 `{postId,title,excerpt,replyCount,publishedAt}`）；
  `/posts/{seedId}` 返回 200 并渲染 `title`/`bodyMd`（数据走 home R5，防探测三态 404 由 home R5 保证，
  本能力不重复实现）

#### Scenario: S3.2 参与面接线不动详情读面
- **WHEN** 详情页渲染完成（含三计数与三个参与面组件）
- **THEN** 对 `GET /api/v1/posts/{id}` 的请求次数仍为 1（三计数从该响应取，不为计数另发请求）；
  该端点的响应形状与 home R5 一致，`posts` 表列集零变化；页面没有任何编辑/删除帖子的入口

### Requirement: R4 comments 与 post_tags 结构本期预建，下期无需 ALTER（F3）

系统 SHALL 建 `comments` 与 `post_tags` 两张表，其列集足以支撑评论的读写与帖子标签，使 `posts`
表无需 `ALTER`。`comments` 自 `add-community-engagement` 起含 `parentCommentId`（可空，自引用 FK）
与 `deletedAt`（可空，软删除位）；回复树与软删除**不需要**再动 `posts`。

> 原口径"下期无需 ALTER"仅对 `posts` 成立：V13 当时按扁平形状落 `comments`，本 change 需要
> 回复树与软删除，故对 `comments` 本身做了一次 `V14` ALTER（dev 库该表当时 0 行，无回填成本）。
> 该句保留在标题里作为历史痕迹，以本段为准。

#### Scenario: S4.1 迁移后结构逐列断言
- **WHEN** 执行 V13 + V14 迁移后读取 `information_schema`
- **THEN** `comments` 含 `id`(CHAR(36) PK)、`postId`(FK→`posts.id`)、`userId`(FK→`users.id`)、
  `bodyMd`(MEDIUMTEXT，API 侧投影名为 `content`)、`parentCommentId`(CHAR(36) NULL，FK→`comments.id`)、
  `verified`(BOOLEAN 默认 false)、`createdAt`、`updatedAt`、`deletedAt`(DATETIME(3) NULL)，
  另有 `idx_comment_post(postId, createdAt)` 与 `idx_comment_parent(parentCommentId, createdAt)`；
  `post_tags` 含复合主键 `(postId, tagId)` 且 `postId`→`posts.id`、`tagId`→`tags.id`，另有
  `idx_pt_tag(tagId)`；`SchemaMigrationTest` 逐列断言通过，且 V13 原有七列零变化

### Requirement: R5 AI 转帖 CTA 保持置灰并指向 /community

AI 助手侧的社区转帖 CTA SHALL 保持禁用（置灰），其提示口径指向 `/community`；不实现真实"一键转帖"写库。

#### Scenario: S5.1 转帖 CTA 置灰且引导到占位页
- **WHEN** 问答结果触发社区 CTA（`AskPanel` `community=true`）
- **THEN** 渲染 `disabled` 的按钮，文案含"Coming soon"，并（如带链接）指向 `/community`；点击不产生任何写请求

### Requirement: R6 评论发布与回复（线程结构）

系统 SHALL 提供 `POST /api/v1/posts/{id}/comments`（需 Bearer），接收 `{ content, parentCommentId? }`：
`content` 为 trim 后 1–2000 码点的字符串；`parentCommentId` 缺省或 `null` 即**顶层评论**，非 null 即
该评论的**回复**，且必须存在、未软删、且属于同一 `postId`。成功返回 201 与评论投影
`{id, postId, parentCommentId, content, authorId, createdAt, updatedAt}`；`authorId` 取自 JWT `sub`，
请求侧注入一律拒收。评论作者 SHALL NOT 在响应中出现 `email` 或任何派生显示名（全站无 displayName
事实源）。

#### Scenario: S6.1 发布顶层评论
- **WHEN** 已登录用户 POST `{"content":"Visa 卡可以直接绑 Alipay。"}` 到 `/api/v1/posts/{seedId}/comments`
- **THEN** 返回 201，落库行 `parentCommentId` 为 NULL、`userId` 为 JWT `sub`、`verified` 为 0，
  响应投影含该 `id` 与 `createdAt`

#### Scenario: S6.2 回复一条评论
- **WHEN** POST `{"content":"亲测可用","parentCommentId":"<顶层评论 id>"}`
- **THEN** 返回 201，落库行 `parentCommentId` 等于该 id，且其 `postId` 由路径裁定（不由请求体注入）

#### Scenario: S6.3 回复目标非法
- **WHEN** POST 的 `parentCommentId` 不存在、已软删、或指向另一帖的评论
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors[].field` 为 `parentCommentId`，不入库
  （SHALL NOT 用 404，以免说出"该评论 id 存在但不属于本帖"）

#### Scenario: S6.4 content 校验矩阵
- **WHEN** `content` 缺失 / 空串 / 全空白 / 超过 2000 码点 / 不是字符串
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors[].field` 为 `content`，不入库

#### Scenario: S6.5 帖子不可评论的三态同形
- **WHEN** 路径里的 `{id}` 是 `offline` 帖、不存在的 id、或非法 id 形状
- **THEN** 三种情况返回**字节一致**的 404 `POST_NOT_FOUND`（与 home S5.2 同机理，不新造码）

#### Scenario: S6.6 未登录与字段白名单
- **WHEN** 无 Bearer 提交；或 body 带 `content`/`parentCommentId` 之外的字段；或 body 不是 JSON 对象
- **THEN** 分别返回 401、400 `UNKNOWN_FIELD`（`fieldErrors` 指向该字段名）、400 `MALFORMED_REQUEST`

### Requirement: R7 评论查询：按帖查顶层分页、按父查回复分页

系统 SHALL 提供两个匿名可读的查询：`GET /api/v1/posts/{id}/comments?page&size` 返回该帖**顶层**
（`parentCommentId IS NULL`）且**未软删**的评论分页；`GET /api/v1/comments/{parentId}/replies?page&size`
返回该评论下**未软删**的回复分页。两者封套固定为 `{list, total, page, size}`，`list` 项为 R6 的投影，
排序 `createdAt ASC`；`page` 从 1 起，`size` 默认 20、上限 50（越界按 articles 同一口径收敛或拒绝）。
回复查询的 `parentId` SHALL 先过存在性与形状判定：父评论不存在或形状非法 ⇒ 404 `COMMENT_NOT_FOUND`
（与 R8 及 articles 侧同码同形，SHALL NOT 返回 200 空页）；父体已软删时行仍在，按 R8/S8.4 其回复仍可读（200，不随父体一并销毁）。

#### Scenario: S7.1 顶层列表不含回复与已删项
- **WHEN** 某帖下有 2 条顶层评论（其中 1 条已软删）与 3 条回复，GET 顶层列表
- **THEN** 返回 200，`list` 长度 1、`total` 为 1，`list` 内无 `parentCommentId` 非 null 的项

#### Scenario: S7.2 按父评论查回复
- **WHEN** GET `/api/v1/comments/{顶层评论 id}/replies?page=1&size=20`
- **THEN** 返回 200，`list` 为该父评论下未软删回复，按 `createdAt ASC`，`total` 为回复总数

#### Scenario: S7.3 分页参数越界
- **WHEN** `size=0` / `size=999` / `page=abc`
- **THEN** 分别按 `VALIDATION_FAILED`（`field=page|size`）或收敛到上限 50 处理，且响应键集仍为
  `{list,total,page,size}`

#### Scenario: S7.4 父评论不存在或形状非法
- **WHEN** GET `/api/v1/comments/{不存在或非法形状 id}/replies`
- **THEN** 404 `COMMENT_NOT_FOUND`（与作者删评后的形态一致；不再 200 空页）；父体已软删但行仍在时回复仍 200（R8/S8.4）

### Requirement: R8 评论软删除（作者本人，可审计）

系统 SHALL 提供 `DELETE /api/v1/comments/{id}`（需 Bearer）：仅评论作者可删，成功置 `deletedAt`
为当前 UTC 时刻并返回 204，**不做物理删除**；重复删除返回 404（该行已视为不可寻址）。
非作者删除返回 403 `FORBIDDEN`。软删的顶层评论 SHALL 从顶层列表消失，但其回复仍可按 R7 被读到。

#### Scenario: S8.1 作者软删自己的评论
- **WHEN** 作者 DELETE 自己的评论
- **THEN** 返回 204；`comments` 该行仍在表内且 `deletedAt` 非空；再 GET 顶层列表看不到它

#### Scenario: S8.2 非作者删除被拒
- **WHEN** 另一个已登录用户 DELETE 该评论
- **THEN** 返回 403 `FORBIDDEN`，该行 `deletedAt` 仍为 NULL

#### Scenario: S8.3 不存在或已删
- **WHEN** DELETE 一个不存在、非法形状或已软删的评论 id
- **THEN** 返回 404 `COMMENT_NOT_FOUND`（三种情况字节一致，不泄露"曾存在"）

#### Scenario: S8.4 被删评论的回复仍可读
- **WHEN** 顶层评论已软删，GET `/api/v1/comments/{它}/replies`
- **THEN** 返回 200 与其未删回复（回复的上下文不因父体被删而蒸发）

### Requirement: R9 投票：一人一票、赞踩互斥、可撤、实时聚合

系统 SHALL 提供 `PUT /api/v1/posts/{id}/vote`（需 Bearer，body `{value}`，`value ∈ {up, down}`）
与 `DELETE /api/v1/posts/{id}/vote`。同一用户对同一帖 SHALL 至多一行 `post_votes`
（事实源为复合主键 `(userId, postId)`）：再次 PUT 即改票，赞与踩互斥切换；DELETE 撤回。
投票计数 SHALL 由明细实时聚合得出，`posts` 表 SHALL NOT 新增计数列。投票不产生内容，
故其限流桶（`engagement-per-min`，userId 键）独立于评论桶。

#### Scenario: S9.1 首次点赞
- **WHEN** 已登录用户 PUT `{"value":"up"}`
- **THEN** 返回 200 `{value:"up"}`，`post_votes` 该 (userId, postId) 一行、`value=up`

#### Scenario: S9.2 改点踩（互斥切换）
- **WHEN** 同一用户再 PUT `{"value":"down"}`
- **THEN** 返回 200 `{value:"down"}`，该用户该帖**仍只有一行**且 `value=down`（不出现 up+down 两行）

#### Scenario: S9.3 撤回与幂等
- **WHEN** 同一用户 DELETE 投票；随后再 DELETE 一次
- **THEN** 两次均返回 204，第一次后明细行消失，第二次不因"本来没有票"而报错

#### Scenario: S9.4 取值与凭据
- **WHEN** `value` 缺失或非 `up|down`；或请求无 Bearer
- **THEN** 分别返回 400 `VALIDATION_FAILED`（`field=value`）与 401；帖子三态同 R6 S6.5

#### Scenario: S9.5 详情读到的实时计数
- **WHEN** 3 个用户投 `up`、1 个用户投 `down` 后 GET `/api/v1/posts/{id}`
- **THEN** 响应 `upCount` 为 3、`downCount` 为 1；两数与 `post_votes` 明细一致，与静态
  `replyCount` 无任何换算关系（见 home R5 与本 change D4）

### Requirement: R10 收藏帖子与"我的收藏"列表

系统 SHALL 提供 `POST /api/v1/posts/{id}/favorite`（首次 201、重复 200 幂等，`data` 仅
`{alreadyFavorited}`）、`DELETE /api/v1/posts/{id}/favorite`（幂等 204）与
`GET /api/v1/users/me/favorites?page&size`（需 Bearer，`{list,total,page,size}`，项为
`{postId,title,excerpt,replyCount,publishedAt,favoritedAt}`，按 `favoritedAt DESC`）。
收藏关系 SHALL 以复合主键 `(userId, postId)` 为事实源；列表 SHALL 剔除 `status='offline'` 的帖子，
且 `total` 与列表同 JOIN 口径（不得出现 total 大于可见项总数的分页错觉）。本期收藏目标 SHALL 仅支持帖子。

#### Scenario: S10.1 首次收藏与幂等
- **WHEN** 已登录用户先 POST 一次、再 POST 一次同一帖
- **THEN** 分别返回 201（`alreadyFavorited:false`）与 200（`alreadyFavorited:true`），表内该组合仍 1 行

#### Scenario: S10.2 取消收藏幂等
- **WHEN** DELETE 收藏；随后再 DELETE 一次
- **THEN** 两次均 204

#### Scenario: S10.3 我的收藏分页与下线帖剔除
- **WHEN** 用户收藏 3 帖（其 1 帖后转为 `offline`），GET 我的收藏 `page=1&size=20`
- **THEN** `list` 长度 2、`total` 为 2（下线帖不出现在列表也不计入 total），项内含 `favoritedAt`

#### Scenario: S10.4 我的状态端点
- **WHEN** 已登录用户 GET `/api/v1/posts/{id}/engagement`
- **THEN** 返回 200 `{myVote:"up"|"down"|null, favorited:boolean}`，恰好反映该用户自己的状态；
  无 Bearer 时 401

### Requirement: R11 详情页参与面交互（投票 / 收藏 / 评论）

前端 `/posts/[id]` SHALL 提供投票按钮组、收藏按钮与评论区三个客户端组件，全部经 BFF
（`/api/bff/**`，凭据在 `HttpOnly` Cookie）访问 R6–R10 已交付的端点；投票与收藏 SHALL 乐观更新
（先改 UI 再发请求，失败**整体回滚**到点击前状态），且 SHALL NOT 解析后端 `message` 文本——
错误文案一律按 `code`（必要时按 `fieldErrors[].field`）从前端字典取（A1）。
游客 SHALL 能读全部计数与评论内容，点任一写入口 SHALL 跳 `/login?next=/posts/{id}` 且
SHALL NOT 产生乐观更新或写请求。

> **上线闸门（A4，随本 Requirement 长期生效）**：评论是公开 UGC，内容审核未接线前
> **不得公开生产部署**。本 change 只交付交互层与 BFF 通路，审核须由独立的
> `add-content-moderation` change 在后端写侧落地——前端不接受"本地先审"作为替代方案。

#### Scenario: S11.1 已登录投票：即时高亮 + 服务端一人一行
- **WHEN** 已登录用户在 `upCount=3 / downCount=1` 的详情页点 👍
- **THEN** 点击同一帧内 UI 变为 `upCount=4` 且 👍 带 `aria-pressed="true"`；随后发出
  `PUT /api/bff/posts/{id}/vote`（body `{"value":"up"}`），落定后 `data.value === "up"` 与 UI 一致；
  `post_votes` 内该 `(userId, postId)` 恰一行

#### Scenario: S11.2 赞↔踩互斥切换只改计数，不产生第二行
- **WHEN** 已投 `up` 的用户接着点 👎
- **THEN** UI 即时变为 `up-1 / down+1` 且高亮从 👍 移到 👎；`post_votes` 仍恰一行且
  `value='down'`（服务端 upsert 覆盖同一行，前端不发 `DELETE`）

#### Scenario: S11.3 同侧再点即撤票
- **WHEN** 已投 `up` 的用户再点一次 👍
- **THEN** UI 即时 `up-1` 且两按钮均非按下态；发出 `DELETE /api/bff/posts/{id}/vote`，
  服务端 204 后状态保持；该用户对该帖无投票行

#### Scenario: S11.4 写请求失败必须回滚（乐观更新的账单）
- **WHEN** 点击后请求以失败落定（上游不可达 / 5xx / 4xx）
- **THEN** 计数与高亮**回到点击前那份状态**（不是"再 ±1 抵消"），并显示一条按 `code` 映射的
  文案；不残留中间态，`upCount` 在回滚过程中 SHALL NOT 为负

#### Scenario: S11.5 游客点写入口走深链登录
- **WHEN** 未登录用户点 👍/👎/收藏/评论提交
- **THEN** 跳转 `/login?next=/posts/{id}`（经 `safeNext` 校验的站内路径）；本次点击
  不产生 `PUT/POST/DELETE` 请求，UI 计数不变

#### Scenario: S11.6 收藏幂等不演成失败
- **WHEN** 用户点收藏（首次）后立刻再点一次
- **THEN** 图标在 `Bookmark`（空心）与 `BookmarkCheck`（填充）间切换；首次 `POST` → 201、
  第二次 200 且 `data.alreadyFavorited === true`，两者都是成功（同一 UI 终态、无错误提示）；
  再点一次走 `DELETE` → 204 回到空心，`post_favorites` 恒 ≤1 行

#### Scenario: S11.7 顶层评论分页"加载更多"
- **WHEN** 某帖有 25 条未删顶层评论，用户打开详情页并点一次"加载更多"
- **THEN** 首屏请求 `GET /api/bff/posts/{id}/comments?page=1&size=20` 渲染 20 条；
  "加载更多"仍可见（`已加载 20 < total 25`），点击后请求 `page=2` 并**追加**剩余 5 条（不重排、
  不重复），追加分页到底后入口消失；顺序为 `createdAt ASC`

#### Scenario: S11.8 回复按需展开
- **WHEN** 某条顶层评论显示"查看 3 条回复"而用户尚未点击
- **THEN** 页面**不发**该条的回复请求；点击后才请求 `GET /api/bff/comments/{parentId}/replies?page=1&size=20`
  并就地展开（避免一进来按评论数打满请求）

#### Scenario: S11.9 发布与回复以服务端回包入库
- **WHEN** 已登录用户提交 `{content}` 顶层评论，或提交带 `parentCommentId` 的回复
- **THEN** 请求 `POST /api/bff/posts/{id}/comments` → 201 且 `data` 为服务端单条
  `{id,postId,parentCommentId,content,authorId,createdAt,updatedAt}`；前端把**这一条**追加进对应列表
  （不自造 `id`/`createdAt`），输入框清空；回复的 `parentCommentId` 与所点条目一致

#### Scenario: S11.10 删除只对作者可见且立即消失
- **WHEN** 评论的 `authorId` 等于当前 `me.id` → 该条目显示删除入口；否则不显示
- **THEN** 点击后 `DELETE /api/bff/comments/{id}` → 204，条目从列表移除（顶层评论消失时其
  回复入口一并消失）；后端若仍判 `403 FORBIDDEN`（前端判据被绕过）则按 `code` 给文案且不移除条目

#### Scenario: S11.11 限流拒绝不改写已显示的事实
- **WHEN** 写请求命中后端限流（评论 10/min、vote+favorite 共用 60/min）返回 429 `RATE_LIMITED`
- **THEN** UI 回滚（S11.4 同径）并显示"慢一点"类文案；SHALL NOT 显示倒计时秒数
  （`apiFetch` 不透出 `Retry-After`，本期不改其形状）

#### Scenario: S11.12 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `frontend/tests/engagement.test.ts`（投票/收藏/分页纯 reducer、回滚、钳位、
  错误码→文案键、路径构造）、`frontend/tests/engagement-bff.test.ts`（六条 BFF 登记的
  `auth`/`write` 参数、游客可达性、`encodeURIComponent` 后的上游 URL、方法与 204 透传）、
  `frontend/tests/copy.test.ts`（en/zh 键集严格相等）全绿，`npm run typecheck` 通过；
  三个组件的渲染与交互不属自动门禁（vitest 无 DOM 环境，理由见 design D2），由浏览器活体取证覆盖

### Requirement: R12 帖子列表读面：游标/offset 双分页 + 三个实时计数

系统 SHALL 提供 `GET /api/v1/posts` 作为社区帖的列表读面：匿名可访问，只出 `status <> 'offline'`
的帖，**默认排序**为 `publishedAt DESC, id DESC`（`id` 是 `DATETIME(3)` 撞值时的确定破平位；
可选排序见 R13，本端点的游标位置仅在默认排序下有效）；列表项在
既有帖列表投影（`postId/title/excerpt/publishedAt`）之上 SHALL 追加三个实时聚合计数
`commentCount`（顶层且未软删的评论数，与 R7 顶层列表逐条件同口径）、`upCount`（`value='up'` 的票数，
与 R9 一人一行同口径）、`favoriteCount`（`post_favorites` 内该帖的行数，与 R10 同一事实源），三者
SHALL 为数字且无值时为 `0`（SHALL NOT 为 `null` 或缺键）。列表项 SHALL NOT 含 V5 静态种子列
`replyCount`（与实时 `commentCount` 并排等于让读者挑一个错的去读），也 SHALL NOT 含 `authorType`、
`downCount` 或 `bodyMd`。分页 SHALL 同时支持游标模式（`cursor` + `size`）与传统 offset 模式
（`page` + `size`）：游标 SHALL 复用 `common/CursorService`（HMAC-SHA256 签名 + 规范 base64url 校验
+ 15min 过期 + 绑定槽，本端点两槽固定为 `("posts","")`），篡改 / 非规范编码 / 过期 / 跨面复用一律
400 `INVALID_CURSOR`（聚合排序 × 游标的组合拒绝同判词同码，见 R13 S13.5）；`size` 缺省 20、
超上限 **100 钳制**（不报错），`page`/`size` 非法值走
`VALIDATION_FAILED`；本端点 SHALL NOT 改变评论/回复/我的收藏三个既有分页的 50 上限。响应 SHALL 走
成功封套 `{code,message,data}`，`data` 为 `{list,total,page,size,nextCursor}`。本端点不新增表、列、
索引、错误码、配置项或限流桶。

> 排序键取 `publishedAt` 而非需求原词 `createdAt`：现库 12 行 `posts` 的 `createdAt` 全部等于同一刻
> （`2026-12-24 04:00:00.000`，批量种子），以它排序则游标首槽恒为常量、顺序实际全由 `id` 决定，
> 而列表显示的日期只有 `publishedAt` 在变——排序与显示不同向即"看起来乱序"。用户已裁决改 `publishedAt`。

#### Scenario: S12.1 游客首屏（offset 默认参数）
- **WHEN** 未携带任何凭据 `GET /api/v1/posts`
- **THEN** 返回 200（`PERMIT_ALL_GET` 里的 `/api/v1/posts/*` 按 Ant 语义匹配不到零尾段路径，本路径
  须自行登记为公开读，漏登记即 401）；`data` 恰为 `{list,total,page,size,nextCursor}`、`page=1`、
  `size=20`；每个列表项恰含 `{postId,title,excerpt,publishedAt,commentCount,upCount,favoriteCount}`
  七键，`excerpt` 与热帖流 R4 同为 `HomeService.excerpt` 的 160 码点口径

#### Scenario: S12.2 三个计数与详情/明细逐条件同口径
- **WHEN** 某帖有 3 条顶层评论（其中 1 条挂了 2 条回复、另 1 条已软删）、2 人投 `up`、1 人投 `down`、
  4 人收藏，随后读列表
- **THEN** 该帖项为 `commentCount=2`（3 顶层 − 1 软删；回复不计入顶层数，与 R7 列表条数一致）、
  `upCount=2`（`down` 不并入）、`favoriteCount=4`；同数据下 `GET /api/v1/posts/{id}` 的
  `commentCount`/`upCount` 与列表项相等（同一份谓词，两份实现迟早漂）

#### Scenario: S12.3 offline 帖对外不存在
- **WHEN** 库内 5 帖有 1 帖转 `offline`，读列表任意一页
- **THEN** `list` 不含该帖且 `total=4`（与详情 R5 的 offline→404 同向：下线即对外不存在）

#### Scenario: S12.4 游标翻页与 offset 逐条同序、不重叠不漏项
- **WHEN** 同一数据集上先 `GET /api/v1/posts?size=5` 取到 `nextCursor`，再 `GET /api/v1/posts?cursor={c}&size=5`，
  并与 `GET /api/v1/posts?page=2&size=5` 对比
- **THEN** 游标页与 `page=2` 页的 `postId` 序列逐项相同，且与首页 `postId` 无交集
  （`publishedAt DESC, id DESC` 是唯一全序；两列复合是为撞值处有确定性破平位，单列游标在撞值处
  必跳行或重行）；构造两行 `publishedAt` 逐毫秒相同的帖即为此场景的钉子

#### Scenario: S12.5 到底与空页
- **WHEN** 游标已到末尾一页，或某条件下一页本就 0 条
- **THEN** 返回 200、`list=[]`（或不足 `size`）、`nextCursor=null`（不是空串、不是缺键）、
  `total` 仍为真实总数；列表端点 SHALL NOT 因"这一页空"返回 404

#### Scenario: S12.6 坏游标是用法错误，不伪装成数据结束
- **WHEN** `cursor` 签名不符、base64url 非规范编码（改尾组填充位）、已过 15min TTL，或是别的面
  （guides 的 `city/tag`、qa 的 `userId/stream`）签出的游标被复用到本端点
- **THEN** 四种成因一律 400 `INVALID_CURSOR` + 同一文案（区分成因即给探测面；该码 400 早已登记
  `error-codes.md`，本 change 零新码）；SHALL NOT 返回 500、SHALL NOT 回退成第一页或降级为 offset
  （静默回第一页会让客户端以为已翻到底，把指针错误伪装成数据结束）；"过期即回第一页重取"是
  **消费方**的处置，本 change 无前端消费方，故只登记规则不实现

#### Scenario: S12.7 cursor 与 page 同时给以 cursor 为准
- **WHEN** `GET /api/v1/posts?cursor={c}&page=3&size=5`
- **THEN** 按游标位置取页且响应 `page=null`（响应自己声明"本次不是 offset 模式"），请求不因参数
  冗余被拒；`total` 仍为真实总数

#### Scenario: S12.8 size 上限 100 钳制，非法值才报错
- **WHEN** 依次请求 `size=500`、`size=0`、`size=abc`、`page=0`
- **THEN** `size=500` 返回 200 且实际 `size=100`（钳制而非拒绝）；后三者各返回 400 `VALIDATION_FAILED`
  且 `fieldErrors[].field` 分别为 `size`/`size`/`page`（与 R7/R10.3 分页参数逐字同码同文案）；
  评论/回复/我的收藏三个分页读面的 50 上限不受影响

#### Scenario: S12.9 计数按页批量取，不逐行发 SQL
- **WHEN** 一页返回 100 条
- **THEN** 三个计数仍逐条正确（本页有帖但无票/无藏/无评论的补 `0`），且取数按本页 `postId` 集合以
  `WHERE postId IN (…) GROUP BY postId` 各一条聚合完成（逐帖调用详情用的单帖聚合 = 一屏 300 枪，
  会把公开读桶当场打穿）

#### Scenario: S12.10 限流与可缓存性同详情口径
- **WHEN** 同一 IP 在一分钟内打满 `contentReadLimiter`（120/min，登录态键为 `u:<sub>`）
- **THEN** 返回 429 `RATE_LIMITED` + `Retry-After`；正常响应带 `Cache-Control: public, max-age=0,
  s-maxage=60`，即**接受**计数最长陈旧 60 秒（写侧刚投票后刷列表可能是旧数，换取 CDN 可缓存）

#### Scenario: S12.11 游标机制收敛对 guides 与 qa 零行为变化
- **WHEN** HMAC 游标机制从 `guides/GuideCursorService` 与 `qa/ChatCursorService` 两份逐字重复
  提到 `common/CursorService`（两个不透明绑定槽，payload 五段结构不变）
- **THEN** 同一绑定下新代码签出的游标与旧实现**逐字节相同**，部署不会作废在途游标；guides 列表
  翻页与 qa 会话/消息翻页的既有集成用例一字不改保持全绿

#### Scenario: S12.12 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `community/PostsFeedTest`（七键形状、三计数同口径与补 0、offline 剔除、游标↔offset 同序
  等价、撞值破平、到底、`size` 钳制与非法值分流、既有三分页仍 50）、`common/CursorServiceTest`
  （原 `guides/GuideCursorTest` 四条往返/过期/绑定/篡改原样搬位，全绿即零行为变化）全绿；
  `contract/ResponseShapeWhitelistTest` 钉住列表项七键与容器五键的精确键集，`contract.snapshot.json`
  的 paths 与 operations 各 +1；`frontend/tests/posts-feed-bff.test.ts` 钉住 BFF 登记的 `auth:false`、
  零尾段路径与查询串透传

### Requirement: R13 帖子列表可选排序：最新发布 / 最多点赞 / 最多评论

系统 SHALL 为 `GET /api/v1/posts` 提供 `sort` 查询参数，取值恰三个：`publishedAt`（缺省，
最新发布）、`upCount`（最多点赞）、`commentCount`（最多评论）；三者的方向恒 DESC，破平位恒为
`publishedAt DESC, id DESC`（`upCount`/`commentCount` 排序时）。`sort` 取其余值 SHALL 返回 400
`VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（既有码复用，本 change SHALL NOT 新增错误码）。
聚合排序的序 SHALL NOT 来自物化计数列或 V5 静态 `replyCount`，而 SHALL 与列表项展示值、详情
计数**同一份谓词**（`upCount`=`value='up'` 票数、`commentCount`=顶层且未软删评论数），即
**按什么排就按什么显示**。游标位置 SHALL 只在默认排序（`sort` 缺省或 `publishedAt`）下有效：
`cursor` 与聚合排序同时出现 SHALL 返回 400 `INVALID_CURSOR`（同一文案，不降级为 offset，
理由与 S12.6 跨面复用同源——游标是该排序全序上的坐标，`(publishedAt,id)` 坐标在聚合序上无意义）。
聚合排序 SHALL 只支持 offset 模式（`page`+`size`），其响应 `nextCursor` 恒为 `null`
（本排序无游标位，SHALL NOT 伪造一个看似可用的坐标）。分页封套、列表项七键、`size` 缺省 20 /
钳 100、offline 剔除与 `total` 口径 SHALL 不因本 change 改变；游标绑定槽 SHALL 不变，
部署不作废在途游标。本端点不新增表、列、索引、错误码、配置项或限流桶。

> 需求原词三处口径沿用既有裁决：默认排序键 `createdAt` → `publishedAt`（R12 裁决①：批量种子
> 令 `createdAt` 全同刻，排序与显示不同向）；`upVoteCount` → `upCount`（R12 裁决②：计数名沿用
> 后端既有口径）。`sort` 取值即响应里的字段名——"按什么排、按什么显示、参数就叫什么"三者
> 同一事实源，不另起 `newest/mostLiked/mostCommented` 第三套名。

#### Scenario: S13.1 缺省排序与 R12 逐字节一致
- **WHEN** 不带 `sort` 或以 `sort=publishedAt` 请求任意一页
- **THEN** 响应与 R12 交付形态逐字段一致（`postId` 序列、游标行为、五键/七键全不动）；
  R12 既有 `PostsFeedTest` 用例**一字不改**保持全绿——默认排序零漂移由旧用例本身钉住，
  不另写"新默认 == 旧默认"的对照用例

#### Scenario: S13.2 sort=upCount：票数降序、无票沉底、破平确定
- **WHEN** 构造 A（2 票 `up`）、B（1 票，`publishedAt` 较新）、C（无票但最新发布）、
  D（1 票，与 B 同票数），请求 `sort=upCount&size=20`
- **THEN** 序列为 A、B、D（同票按 `publishedAt DESC`，B 较新在前）、C（无票按 0 沉底，
  沉底帖不因"最新发布"插队）；每个列表项的 `upCount` 展示值即其排序基数（同一条 SQL 的
  `COALESCE(agg,0)`，SHALL NOT 出现"按 2 排却显示 1"）

#### Scenario: S13.3 sort=commentCount：顶层未删同口径
- **WHEN** 某帖有 3 条顶层评论（1 条挂 2 条回复、1 条已软删），另一帖仅 1 条顶层评论，
  请求 `sort=commentCount`
- **THEN** 前者按 `commentCount=2`（3 − 1 软删；回复不计入，与 R7/R12 S12.2 逐条件同口径）
  排在按 1 排的另一帖之前；排序聚合与每页三计数展示聚合 SHALL 引用同一谓词常量
  （单条 SQL 与整表派生表只是取数范围不同，谓词字面量 SHALL NOT 出现第二份）

#### Scenario: S13.4 offline 剔除与 total 三排序同形
- **WHEN** 同一数据集含 1 条 `offline` 帖，分别以三种 `sort` 读列表
- **THEN** 三者 `list` 均不含该帖且 `total` 同为可读帖数（WHERE 同一条，排序只换 ORDER BY；
  换排序就换可见性即"排序参数变成了权限开关"）

#### Scenario: S13.5 聚合排序拒绝游标，不降级
- **WHEN** `GET /api/v1/posts?sort=upCount&cursor={c}`（`{c}` 为任意合法游标，含默认排序签出的）
- **THEN** 400 `INVALID_CURSOR` + 与 S12.6 同一文案（组合非法是用法错误，与签名不符同形，
  不区分"是游标坏了还是排序不配"）；SHALL NOT 忽略 `cursor` 静默走 offset（那会把指针错误
  伪装成第一页）；`sort` 缺省时同一游标照常可用，**部署前后在途游标不作废**（绑定槽
  `("posts","")` 与 payload 五段结构均不动）

#### Scenario: S13.6 聚合排序 offset 页 nextCursor 恒 null
- **WHEN** `GET /api/v1/posts?sort=commentCount&page=1&size=5`（库内明显不止 5 条可读帖）
- **THEN** 200 且 `data.nextCursor=null`——本排序没有游标位，NULL 在此表示"本面不发游标"
  而非"到底"（默认排序下 null=到底 的 S12.5 语义不受影响；消费方要续聚合排序的页，
  工具是 `page`，不是从上一页响应里抠坐标）；`page=1`、`total` 仍为真实总数

#### Scenario: S13.7 非法 sort 值是校验错误，不是 500 也不是回落默认
- **WHEN** 依次请求 `sort=views`、`sort=`（空串）、`sort=upCount desc`
- **THEN** 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（与 `page`/`size` 非法值
  同码同封套）；SHALL NOT 回落到默认排序（拼错的参数静默生效为另一语义，比报错难查得多）；
  `size`/`page` 的缺省 20 / 钳 100 / 非法值分流在三排序下一致

#### Scenario: S13.8 聚合排序的跨页漂移不承诺，口径同"每榜固定 Top N"
- **WHEN** 用户在聚合排序第 1 页与第 2 页之间，某第 2 页的帖被投出一票
- **THEN** 该帖 MAY 出现在第 1 页（序真的变了）——聚合排序是榜单语义，与 MVP
  「每榜固定 Top N」同判：不承诺跨请求快照一致；`Cache-Control: public, max-age=0,
  s-maxage=60` 与默认排序同口径（计数最长陈旧 60 秒换 CDN 可缓存）

#### Scenario: S13.9 形状零漂移：契约门只该看见一个参数
- **WHEN** 重生成 `contract.snapshot.json` 并跑 `contract.*`
- **THEN** 差集仅 `/api/v1/posts` 的 `parameters` 新增 `sort`（`paths`/`operations` 计数不变）；
  `ResponseShapeWhitelistTest` 的五键/七键**一字不改**仍绿——排序改变的是行的顺序，
  不是行的形状

#### Scenario: S13.10 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `community/PostsFeedTest`（三排序序、沉底、破平、`INVALID_CURSOR` 组合拒绝、
  `VALIDATION_FAILED field=sort`、`nextCursor=null`、三排序 offline 同形）全绿；
  `frontend/tests/posts.test.ts`（`postsFeedQuery` 的 `sort` 拼串：缺省不发、显式必发）与
  `frontend/tests/posts-feed-bff.test.ts`（`sort` 查询串经 BFF 原样透传）全绿

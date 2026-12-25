# Capability: community — 旅游社区 P1 占位层（已生效行为）

> 合流自 archive/2026-12-25-add-community-placeholder（tasks §1–§4）与
> archive/2026-12-25-add-community-engagement（V14 + R6–R10 + MODIFIED R4）与
> archive/2026-12-25-add-post-engagement-ui（R11 + MODIFIED R3：详情页参与面交互与六条 BFF 登记）。
> 测试锚点：backend `SchemaMigrationTest`（V13/V14 逐列 + 唯一键大小写不敏感 + 外键 + 复合 PK）、
> `community/WaitlistTest`（7）、`community/WaitlistRateLimitTest`（1）、`community/CommentTest`（9）、
> `community/CommentRateLimitTest`（2）、`community/VoteTest`（6）、`community/FavoriteTest`（5）、
> `community/EngagementTest`（2）、`community/EngagementRateLimitTest`（2）、
> `contract/ResponseShapeWhitelistTest`（精确键集）+ `contract.snapshot.json`；frontend `tests/community.test.ts`（6）、
> `tests/community-bff.test.ts`（4）、`tests/engagement.test.ts`（37）、`tests/engagement-bff.test.ts`（23）、
> `tests/copy.test.ts`（en/zh 键集相等）。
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

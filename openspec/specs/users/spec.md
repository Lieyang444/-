# Capability: users — 个人中心、消息通知与站内信（已生效行为）

> 合流自 archive/2026-12-27-add-user-module（新建能力 R1–R4，2026-12-27 用户「批准并实现」，design 裁决：头像 URL＋复用 `tags` 10 个固定 slug、帖子/文章/景点赞·评论·收藏全量通知且不自扰、双人唯一会话＋用户搜索选人 REST 轮询、单 change 落地）。
> 数据面为 V25：`users` 三加列（`nickname`/`bio`/`avatarUrl`）＋ `user_interest_tags`（FK→`users`/`tags(slug)`）＋ `notifications`（多态 `targetId` 不建 FK）＋ `dm_conversations`（规范化字典序 `userA < userB`，`UNIQUE (userA,userB)`）＋ `dm_messages`（FK 全 RESTRICT）。
> 测试锚点：backend `usermodule/UserProfileTest`、`usermodule/NotificationTest`、`usermodule/DirectMessageTest`、`contract/ResponseShapeWhitelistTest`（12 端点精确响应键集）、`contract/OpenApiContractSnapshotTest`（结构化差集 `paths 64→73 / operations 87→99`，既有操作与状态码变化 0）、`support/SchemaMigrationTest`（V25 列/索引/唯一键/FK/ENUM）；frontend `tests/user-module.test.ts`、`tests/user-module-bff.test.ts`（12 端点 1:1、匿名 401、写门 403）、`tests/copy.test.ts`；活体探针（临时端口 `:8090`，用完即停）实得三子功能端到端 200/201/204、通知 2→1→0、私信历史与未读 1→0，测试数据已清净。
> 契约背景：全局约定 A1–A6；`specs/auth`（`AuthContext.require().sub()` 为唯一归属来源，`auth` R5 `/api/v1/auth/me` 与 R6 `trip-profile` 零改动）；`specs/bff-credentials`（浏览器 JS 全程不可见 token，写请求 `x-bff-client: 1`）；`specs/api-contract` R6（扁平成功体不构成违规，零新增全站封套）；`specs/error-codes.md`（新增 `NOTIFICATION_NOT_FOUND`/`CONVERSATION_NOT_FOUND` 两码，`USER_UNKNOWN` 为 `fieldErrors[].code` 附加码，`TAG_UNKNOWN` 同码复用）。限流：个人中心与通知复用 `authWriteLimiter`/`authReadLimiter`，私信独立 `dmWriteLimiter`（30/min/u）与 `dmReadLimiter`（120/min/u）。

## Requirements

### Requirement: R1 个人中心 SHALL 提供头像、昵称、简介与固定目录兴趣标签的读写
后端 SHALL 在 V25 给 `users` 加 `nickname VARCHAR(40) NULL`、`bio VARCHAR(300) NULL`、`avatarUrl VARCHAR(500) NULL`，并建 `user_interest_tags(userId, tagSlug)`（复合 PK，FK 分别指向 `users(id)` 与 `V3` 的 `tags(slug)`，固定标签目录复用既有 10 个 slug，零新目录表）。所有端点需登录，归属只取 `AuthContext.require().sub()`，SHALL NOT 接受 `userId`/`email`/`role` 等身份字段（400 `UNKNOWN_FIELD`），SHALL NOT 改动 `specs/auth` R5 `/api/v1/auth/me` 或 R6 `trip-profile` 的形状。
- `GET /api/v1/users/me/profile` → 200 `{nickname, bio, avatarUrl, interestTags}`，未填时标量 `null`、标签 `[]`，恒四键（未建档不用 404）；
- `PATCH /api/v1/users/me/profile` 白名单恰 `{nickname, bio, avatarUrl, interestTags}`（Merge Patch 语义：缺 key 不改，标量显式 `null` 清空，`interestTags: []` 清空），返回同形状；`nickname` trim 后 1–40 码点、`bio` trim 后 ≤300 码点、`avatarUrl` 为空或 `^https://` 且 ≤500 码点、`interestTags` ≤10 项且逐项属于 `tags.slug`（越界 `fieldErrors[].code=TAG_UNKNOWN`）；非法值一律 400 `VALIDATION_FAILED` 并带 `fieldErrors`；
- `GET /api/v1/users/search?q=` → 200 `{items:[{id,nickname,avatarUrl}]}`，`q` trim 后 1–40 码点、最多 20 行、按 `nickname` 匹配、排除当前用户；`q` 非法 → 400 `VALIDATION_FAILED`（`field=q`）。写/读分别受 `authWriteLimiter`/`authReadLimiter` 约束（超限 429 `RATE_LIMITED` + `Retry-After`）。

#### Scenario: S1.1 个人资料读写与清空
- **WHEN** 登录用户先 `GET /profile` 再 `PATCH {nickname:"阿岚", bio:"爱逛博物馆", avatarUrl:"https://example.com/a.png", interestTags:["museums","landmarks"]}`，随后 `PATCH {bio:null, interestTags:[]}` 并再 `GET`
- **THEN** 首次 GET 恒四键 `{nickname:null,bio:null,avatarUrl:null,interestTags:[]}`；第一次 PATCH 200 回显所写且标签按 `slug` 升序；第二次 PATCH 200 后 `bio`/`interestTags` 清空而 `nickname`/`avatarUrl` 保留；`user_interest_tags` 行数与回显一致

#### Scenario: S1.2 字段校验与归属边界
- **WHEN** PATCH 传 `nickname:"   "`、`bio` 超 300 码点、`avatarUrl:"http://x"`、`interestTags:["unknown-tag"]`、`userId:"other"` 或坏 JSON；或未登录调用三端点
- **THEN** 依次得到 400 `VALIDATION_FAILED`（`field` 定位）、400 `VALIDATION_FAILED`（`fieldErrors[].code=TAG_UNKNOWN`）、400 `UNKNOWN_FIELD`、400 `MALFORMED_REQUEST`、401 `AUTH_REQUIRED`；`users` 表无越权写入

#### Scenario: S1.3 用户搜索选人
- **WHEN** 登录用户以 `?q=阿` 搜索，库中含自己与另外 25 个昵称含「阿」的用户
- **THEN** 200 `{items:[...]}` 长度 20，每项恰三键 `{id,nickname,avatarUrl}`，不含自己；`?q=` 或 `?q` 超 40 码点 → 400 `VALIDATION_FAILED`（`field=q`）

### Requirement: R2 消息通知 SHALL 汇总三类互动并支持已读/未读
后端 SHALL 在 V25 建 `notifications(id, recipientId, actorId, type, targetType, targetId, readAt, createdAt)`（`recipientId`/`actorId` FK→`users(id)`，KEY `(recipientId, readAt, createdAt DESC, id DESC)`）。`type` 集合恰 `POST_VOTE`、`POST_COMMENT`、`POST_FAVORITE`、`ARTICLE_VOTE`、`ARTICLE_COMMENT`、`ARTICLE_FAVORITE`、`ATTRACTION_COMMENT`、`ATTRACTION_FAVORITE`；`targetType` 为 `post|article|attraction`。社区帖、文章、景点的投票/评论/收藏写成功后 SHALL 按确定性收件人规则投递通知（`actorId == recipientId` 时跳过）：帖子/文章的投票与收藏取内容 `authorId`、评论在回复时取被回复评论的 `userId` 否则取内容 `authorId`；景点无作者归属，其回复取被回复景点评论的 `userId`，顶层评论与收藏取经 `attraction_posts` 关联且 `status<>'offline'` 的帖作者（去重、≤20，无关联则不投递）。通知写失败仅记日志、SHALL NOT 改变主写端点响应或状态码。所有通知端点需登录且仅能访问本人通知：
- `GET /api/v1/notifications?page&size&unreadOnly` → 200 `{list,total,page,size}`，按 `createdAt DESC, id DESC`，项恰九键 `{id,type,actorId,actorNickname,actorAvatarUrl,targetType,targetId,read,createdAt}`（`read` 为布尔，等价 `readAt != null`）；`unreadOnly=true` 仅未读，其它非空值 → 400 `VALIDATION_FAILED`（`field=unreadOnly`）；页参走 `common/Paging`（缺省 1/20、size>50 钳制、非法 400）；
- `GET /api/v1/notifications/unread-count` → 200 `{unreadCount}`；
- `POST /api/v1/notifications/{id}/read` → 204 空体且幂等，非本人/不存在/非法形状同形 404 `NOTIFICATION_NOT_FOUND`；
- `POST /api/v1/notifications/read-all` → 204 空体，仅把本人 `readAt IS NULL` 的行置为当前时间。

#### Scenario: S2.1 三类互动产生通知且不自扰
- **WHEN** 用户 B 对 A 的帖子点赞+评论+收藏、对 A 的文章点赞+评论+收藏、对 A 的景点评论+收藏，并对自己的帖子点赞，随后 A 查通知列表与未读数
- **THEN** A 收到恰 8 条通知，`type` 与 `targetType` 对应八种互动且无 `B→B` 自通知；列表项恰九键且含 `actorNickname`/`actorAvatarUrl`、`read=false`；`unreadCount=8`；`unreadOnly=true` 返回同样 8 条

#### Scenario: S2.2 单条与全部已读
- **WHEN** A 对其中一条 `POST /{id}/read` 两次，再 `POST /read-all`，然后重复 `POST /read-all`
- **THEN** 单条两次均 204 且该条 `read=true`、`unreadCount=7`；`read-all` 两次均 204，此后 `unreadCount=0`、`unreadOnly=true` 的 `list=[]`

#### Scenario: S2.3 归属与边界
- **WHEN** B 以 A 的通知 id 调 `POST /{id}/read`，或以随机 UUID / `not-a-uuid` 调之；或传 `unreadOnly=yes` / `page=abc`
- **THEN** 前三者均 404 `NOTIFICATION_NOT_FOUND` 且响应字节一致；后两者 400 `VALIDATION_FAILED`（`field` 分别为 `unreadOnly`/`page`）；未登录调用任一端点 → 401 `AUTH_REQUIRED`

### Requirement: R3 站内信 SHALL 提供双人唯一会话与文字私信
后端 SHALL 在 V25 建 `dm_conversations(id, userA, userB, lastMessagePreview, lastMessageAt, createdAt)`（`UNIQUE (userA, userB)`，恒字典序 `userA < userB`，FK→`users(id)`）与 `dm_messages(id, conversationId, senderId, body, readAt, createdAt)`（FK→`users(id)`、`dm_conversations(id)`，FK 全 RESTRICT）。所有端点需登录，仅会话双方可读写：
- `POST /api/v1/dm/conversations` `{recipientId}` → 201 首次 / 200 既有，响应 `{id, peerId, peerNickname, peerAvatarUrl, lastMessagePreview, lastMessageAt, unreadCount}`；`recipientId` 不存在 → 400 `VALIDATION_FAILED`（`fieldErrors[].code=USER_UNKNOWN`），等于自己 → 400 `VALIDATION_FAILED`（`field=recipientId`）；
- `GET /api/v1/dm/conversations?page&size` → 200 `{list,total,page,size}`，按 `lastMessageAt DESC, id DESC`（NULL 排最后），项与上同形，`unreadCount` = 对方发来且 `readAt IS NULL` 的条数；
- `GET /api/v1/dm/conversations/{id}/messages?page&size` → 200 `{list,total,page,size}`，按 `createdAt ASC, id ASC`，项恰六键 `{id,conversationId,senderId,body,readAt,createdAt}`；分页走 `common/Paging`；
- `POST /api/v1/dm/conversations/{id}/messages` `{body}` → 201 消息六键并更新会话 `lastMessagePreview`（截 200 码点）与 `lastMessageAt`；UTF-8 原 body >64KB → 413 `PAYLOAD_TOO_LARGE` 先于 JSON 解析；`body` trim 后 1–2000 码点，非法 → 400 `VALIDATION_FAILED`（`field=body`）；
- `POST /api/v1/dm/conversations/{id}/read` → 204 空体，仅把对方发来的未读消息置 `readAt`，幂等。
非会话参与方、未知或非法形状会话 id 在所有 `{id}` 端点均同形 404 `CONVERSATION_NOT_FOUND`；写/读分别受新增独立桶 `dmWriteLimiter`（30/min/u）与 `dmReadLimiter`（120/min/u）约束（超限 429 `RATE_LIMITED` + `Retry-After`）。

#### Scenario: S3.1 唯一会话、双向私信与已读
- **WHEN** A 以 `recipientId=B` 创建会话两次，A 发「你好」、B 发「一起逛」，A 查会话列表与历史，再 `POST /read`，B 查会话列表
- **THEN** 首次 201、第二次 200 且返回同一 `id`（`dm_conversations` 恰一行）；两条消息各 201 且 `body` 原样回显；A 的会话项 `unreadCount=1`、B 的会话项 `unreadCount=1`；A 查历史按时间升序恰两条；A 标已读后 A 的 `unreadCount=0` 而 B 的仍为 1

#### Scenario: S3.2 输入校验与归属防探测
- **WHEN** A 以不存在的 `recipientId` 或自己创建会话；发 `body` 为空/>2000 码点/64KB 超体/坏 JSON/带 `senderId`；或第三人 C 对 A-B 会话读历史、发消息、标已读，或以随机 UUID 读历史
- **THEN** 依次得到 400 `VALIDATION_FAILED`（`USER_UNKNOWN`）、400 `VALIDATION_FAILED`（`field=recipientId`）、400 `VALIDATION_FAILED`（`field=body`）、413 `PAYLOAD_TOO_LARGE`、400 `MALFORMED_REQUEST`、400 `UNKNOWN_FIELD`；C 的三条与随机 UUID 均 404 `CONVERSATION_NOT_FOUND` 且三者字节一致；未登录 → 401 `AUTH_REQUIRED`

### Requirement: R4 BFF 与前端 SHALL 1:1 登记并呈现三子功能
前端 SHALL 对 R1–R3 的 12 条后端端点 1:1 登记 `/api/bff/*` 路由并复用 `forward`（浏览器 JS 全程不可见令牌，`specs/bff-credentials` 不变）。`/profile` 页 SHALL 在既有行程档案之外提供「个人资料」表单（头像 URL、昵称、简介、固定目录兴趣标签多选）；SHALL 提供 `/notifications`（互动通知列表、未读标记、全部已读、空态）与 `/messages`（用户搜索发起会话、会话列表、历史记录、发送文字、标记已读）。文案遵循 A1：`copy/{en,zh}.ts` 键集一致，locale 首帧恒 `FALLBACK`、挂载后再升级，不产生 SSR 水合失配；后端不可用或空态时显示词典提示，不白屏、不造假数据。

`/profile` 两表单 SHALL 把「未登录」与「加载不出来」呈现为不同事实：会话缺失（`/auth/me` 与档案 GET 返回 401 族）显示登录提示与指向 `/login` 的链接；上游故障/网络失败（非 401）显示 `profile.unavailable` / `profilePublic.unavailable` 与 `form.retry` 重试入口，重试成功回到就绪态，重试失败停留同一文案——SHALL NOT 用登录提示掩盖加载失败。

两表单的输入校验 SHALL 落到被判定失败的**具体字段**：本地校验失败（不发请求）与后端 `fieldErrors`（`auth` S6.4/S6.5/S6.6、R1 的 `TAG_UNKNOWN`）SHALL 归一为字段 → 词典键映射，在对应控件下方显示该文案并置 `aria-invalid`（`code` 有专用键用专用键，否则 `form.err.field`）；顶层 `auth.err.VALIDATION_FAILED`（"请检查标出的字段。"）SHALL 仅在至少一个字段被如此标出时出现。昵称/简介/头像 URL 输入 SHALL 带与 R1 同口径的 `maxLength`（40/300/500 码点）。入境日期可填窗口（`auth` S6.5：今日−90d ～ 今日+365d）SHALL 以常驻词典提示 `profile.entryDateHint` 表达，SHALL NOT 依赖原生 `min`/`max` 约束校验气泡（其文案不经 `copy/{en,zh}.ts`）。

`trip_profiles` 四列无清空语义（`auth` S6.3：显式 `null` 不触碰该列），故行程档案 SHALL NOT 提供可操作的假清空：某列已有值时其占位空选项 SHALL `disabled`（选项集与数量恒定，不隐藏），并常驻显示 `profile.noClearHint`。两表单 SHALL 共用同一套样式与地标结构：页面级 `<main>` 包住两个 `<section aria-labelledby>`，标题/正文/输入/按钮/提示同源同一 CSS 模块（不再使用页内内联样式或全站 `main` 宽度）。

#### Scenario: S4.1 BFF 1:1 与鉴权边界
- **WHEN** 登录态经 BFF 依次调个人资料 GET/PATCH、用户搜索、通知四端点与私信五端点；匿名经 BFF 调同一组端点
- **THEN** 登录态各端点状态与后端一致且响应不含 `accessToken`/`refreshToken`；匿名一律 401 `AUTH_REQUIRED`，缺 `x-bff-client: 1` 的写请求得 403 `BFF_CLIENT_REQUIRED`

#### Scenario: S4.2 三页面呈现与双语
- **WHEN** 登录用户访问 `/profile`、`/notifications`、`/messages`，以中文浏览器首帧加载并发送/标读交互
- **THEN** `/profile` 呈现可编辑的个人资料与既有行程档案；`/notifications` 展示通知与未读标记并可一键已读；`/messages` 可搜索用户发起会话、查看历史与发送文字；首帧 FALLBACK(en)、挂载后 zh 无失配；空态/不可用显示词典文案

#### Scenario: S4.3 状态区分与字段级校验
- **WHEN** 已登录用户访问 `/profile` 而档案 GET 返回 5xx，随后点重试；又在个人资料表单提交空昵称 + 301 码点简介 + `http://` 头像 URL；再把已有城市改选为占位空选项
- **THEN** 失败期显示 `profile.unavailable` / `profilePublic.unavailable` 与 `form.retry`（不出现"登录后…"字样），重试后回到就绪态；提交时空昵称得 `form.err.required`、301 码点简介与 `http://` 头像 URL 各得 `form.err.field` 且各自 `aria-invalid="true"`、不发 PATCH；城市下拉的占位空选项为 `disabled` 且表单内可见 `profile.noClearHint`

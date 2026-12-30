# Capability: articles — 文章的读写与参与面（已生效行为）

> 合流自 archive/2026-12-26-add-article-engagement（V20 三表 + R1–R8，全量新建本能力）。
> 测试锚点：backend `SchemaMigrationTest`（17，V20 三表逐列 + 复合 PK 一人一票 + FK 全 RESTRICT）、
> `post/PostCrudTest`（10，含 S1.7 删除连带清理）、`post/ArticleEngagementCountsTest`（5，R7 三计数 +
> 空页短路）、`post/ArticleCommentTest`（9，R2/R3/R4）、`post/ArticleEngagementTest`（9，R5/R6 + 三面门同形）、
> `post/ArticleRateLimitTest`（7，R8 三桶 + 预算隔离双向钉 + 限流排在门前）、
> `contract/ResponseShapeWhitelistTest`（13，读面十二键 / 评论七键 / `{value}` / `{alreadyFavorited}` /
> `{myVote,favorited}` + 三面 `DELETE` 204 空体）+ `contract.snapshot.json`（九端点）+ `OpenApiContractTest`（9）；
> `common/PagingTest`（3，`Paging` 自 `community` 提为 `common`，零口径变更）。
> 契约背景：全局约定见下；`specs/api-contract`（封套与错误体机理）、`specs/community`（参与面逐条判例来源）、
> `specs/error-codes.md`（本能力**零新增顶层码**，只补 `ARTICLE_NOT_FOUND`/`COMMENT_NOT_FOUND` 的产生方列）。
> R 号位：新能力自带 R1 起跳，与 `community` R6–R13、`home` R5 等跨能力条款不撞号。
> R1 是**既有事实的回写**（五个 CRUD 端点自 `spec 后端 CRUD（post 模块）` 起就在跑、从未归档），
> 除 S1.7 删除连带清理外零代码改动。
>
> 全局约定（本能力所有场景共享，机理与 `specs/api-contract`、`specs/community` 同源，不重复论证）：
> - 封套恒 `{code, message, data}`；错误体 `{code, message, fieldErrors?, traceId?}`；
>   时间 ISO 8601 UTC 含毫秒；id 为 CHAR(36) UUIDv7；长度按 Unicode 码点计。
> - **表边界**：本能力只碰 `articles`（V12）与 V20 三表；`posts`（V5）与 `comments`/`post_votes`/
>   `post_favorites`（V13/V14）属 `community`，两套表勿混（`V13__community.sql:3-4` 原文）。
>   因此文章侧任何"文章不存在/不可见"一律 `ARTICLE_NOT_FOUND`，**永不复用 `POST_NOT_FOUND`**。
> - 判定次序：**限流先于门，门先于字段校验**。① 限流在 controller（`ArticleRateLimitGate`）——拒一个已耗尽
>   配额的调用方不该为它查库，也不给"拿随机 id 打 `{id}`"留免限流的查库面（与 posts `VoteController:41-44`
>   实序同形，钉于 `ArticleRateLimitTest.rateLimitPrecedesArticleGate`）；② 体解析（MALFORMED/UNKNOWN_FIELD）
>   与文章可见性无关，排在门前不构成 oracle；③ 门（`ArticleAccessGate`）先于一切依赖文章状态的判定：
>   路径 `{id}` 非法形状 / 不存在 / `status='draft'` 三态返回**字节一致**的 404 `ARTICLE_NOT_FOUND`
>   （draft 存在性零泄露，同 home S5.2 机理）。
> - 请求体一律手动解析：坏 JSON / 非对象 → 400 `MALFORMED_REQUEST`；白名单外字段 → 400 `UNKNOWN_FIELD`。
> - 写侧凭据 `Authorization: Bearer` → 无凭据 401 `AUTH_REQUIRED`；`authorId`/`userId` 只从 JWT `sub`
>   派生，请求侧注入一律拒收。
> - A4：`article_comments.verified` 列存在但本期无写入方，评论面在审核接线前不得公开生产部署。

## 1. 模块边界

**In Scope：** ①`articles` 五个 CRUD 端点的现行契约（R1，回写）②文章评论的发布/回复/分页/作者软删
（R2–R4）③文章投票（一人一票、赞踩互斥、可撤）与收藏（幂等）与"我的状态"（R5–R6）
④文章列表项与详情的三个实时计数（R7）⑤三条公开读的匿名放行登记与三把独立限流桶（R8）
⑥发帖 AI 写作辅助 `POST /api/v1/ai/assist`（R9：四 kind 建议、零落库、采纳由用户决定）
与编辑面的写作过程提示层、作者侧开关（R10：零模型调用、零配额、不参与发帖门）。
**Out of Scope：** BFF 登记（后端 only 的原口径对 assist 的调用面仍然适用）与前端的渲染实现细节与
视觉样式——R9 S9.9/S9.10 与 R10 收的是**可判定的前端行为口径**（纯函数输入输出、状态迁移、
源码断言），不覆盖组件实现与视觉细节；articles 版"我的收藏"列表；`downCount` 外露；
作者删他人评论；`articles` 加 `publishedAt`/`slug`/`sort`；`post` 包改名；posts 侧任何端点。
**复用且不改：** `common/BodyFields`、`common/ApiException`、`common/Uuid7`、`common/PageResult`、
`SlidingWindowRateLimiter` + `RateLimitGate`；`common/Paging`（本 change 由 `community/Paging`
提升而来，口径零变更）。

## Requirements

### Requirement: R1 文章的读写 CRUD（既有事实回写）

系统 SHALL 提供 `GET /api/v1/articles`、`GET /api/v1/articles/{id}`（二者匿名可读，仅
`status='published'`）、`POST /api/v1/articles`、`PUT /api/v1/articles/{id}`、
`DELETE /api/v1/articles/{id}`（三者需 Bearer）。写体白名单恰为 `{title, content, coverImage, tags, status}`；
`authorId` 取自 JWT `sub`，`id` 由服务层赋 UUIDv7，创建缺省 `status='draft'`。
公开读的 DTO 键集为 `{id, authorId, title, content, coverImage, tags, status, createdAt, updatedAt}`
（R7 为其在**读面**追加三个计数键，写回显仍为此九键）；列表容器为 `{list, total, page, size}`，
排序 `createdAt DESC, id DESC`，`page` 从 1 起、`size` 缺省 20、超上限 50 **钳制**而非报错，
非法值走 400 `VALIDATION_FAILED`。`PUT` 的判定序为字段校验 → 404（不存在）→ 403（非作者）。
`DELETE` 成功返回 204 空体，并 SHALL 在同一事务内**连带清理该文章的 `article_comments`/
`article_votes`/`article_favorites` 明细**（三表外键指向 `articles`，物理删文章必须先清明细；
本仓库 FK 一律 RESTRICT，无 `ON DELETE CASCADE` 先例）。

#### Scenario: S1.1 匿名列表只出 published
- **WHEN** 库内有 1 篇 published 与 1 篇 draft，游客 GET `/api/v1/articles`
- **THEN** 返回 200，`total` 为 1，`list` 项键集为 R7 的十二键，`list` 内不含 draft 的 id

#### Scenario: S1.2 draft 与不存在与非法形状三态同形
- **WHEN** 分别 GET `/api/v1/articles/{draft 的 id}`、`/api/v1/articles/{不存在的 uuid}`、`/api/v1/articles/abc`
- **THEN** 三者返回**字节一致**的 404 `ARTICLE_NOT_FOUND`（draft 存在性零泄露）

#### Scenario: S1.3 创建默认 draft 并绑作者
- **WHEN** 已登录用户 POST `{"title":"签证新政","content":"正文"}`
- **THEN** 返回 201，`data.authorId` 等于 JWT `sub`、`data.status` 为 `draft`、写回显**恰九键**（无计数键）

#### Scenario: S1.4 写体白名单与坏体
- **WHEN** body 含 `authorId`（越权注入）；或 body 不是合法 JSON 对象
- **THEN** 分别返回 400 `UNKNOWN_FIELD`（`fieldErrors[].field` 为该字段名）与 400 `MALFORMED_REQUEST`

#### Scenario: S1.5 非作者改删被拒
- **WHEN** 另一已登录用户 PUT 或 DELETE 他人的文章
- **THEN** 返回 403 `FORBIDDEN`，数据零变化

#### Scenario: S1.6 分页参数口径
- **WHEN** `size=999` / `page=0` / `page=abc`
- **THEN** 分别钳制为 50、400 `VALIDATION_FAILED`（`field=page`）、400 `VALIDATION_FAILED`（`field=page`）；
  响应键集仍为 `{list,total,page,size}`

#### Scenario: S1.7 删除文章连带清理参与面明细
- **WHEN** 某文章有 1 条评论、1 条回复、1 条投票、1 条收藏，作者 DELETE `/api/v1/articles/{id}`
- **THEN** 返回 204；随后 `articles`/`article_comments`/`article_votes`/`article_favorites` 中该文章
  相关行数全为 0（无孤儿行、无外键违例导致的 500）；再 GET 详情 404 `ARTICLE_NOT_FOUND`

### Requirement: R2 文章评论的发布与回复

系统 SHALL 提供 `POST /api/v1/articles/{id}/comments`（需 Bearer），体白名单恰为
`{content, parentCommentId}`：`content` 为 trim 后 1–2000 码点的字符串；`parentCommentId` 缺省或
`null` 即顶层评论，非 null 即回复，且必须**存在、未软删、且属于路径所指同一文章**。
成功返回 201 与评论投影 `{id, articleId, parentCommentId, content, authorId, createdAt, updatedAt}`
（列名 `content` 即响应键名；posts 侧 `bodyMd→content` 的映射不适用于本表）。
评论 SHALL NOT 在响应中出现作者邮箱或任何派生显示名。

#### Scenario: S2.1 发布顶层评论
- **WHEN** 已登录用户 POST `{"content":"这段路线实测过。"}` 到 `/api/v1/articles/{publishedId}/comments`
- **THEN** 返回 201，落库行 `parentCommentId` 为 NULL、`userId` 为 JWT `sub`、`verified` 为 0，
  投影含该 `id` 与 `articleId`（`articleId` 由路径裁定）

#### Scenario: S2.2 回复一条评论
- **WHEN** POST `{"content":"亲测有效","parentCommentId":"<顶层评论 id>"}`
- **THEN** 返回 201，落库行 `parentCommentId` 等于该 id

#### Scenario: S2.3 回复目标非法走字段级 400 而非 404
- **WHEN** `parentCommentId` 不存在 / 已软删 / 属于另一篇文章
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors[].field` 为 `parentCommentId`，不入库
  （SHALL NOT 用 404，以免说出"这条评论存在但不属于本文"）

#### Scenario: S2.4 content 校验矩阵
- **WHEN** `content` 缺失 / 空串 / 全空白 / 超 2000 码点 / 不是字符串
- **THEN** 400 `VALIDATION_FAILED`，`fieldErrors[].field` 为 `content`，不入库

#### Scenario: S2.5 文章不可评的三态同形
- **WHEN** `{id}` 为 draft 文章 / 不存在的 id / 非法 id 形状
- **THEN** 三者返回字节一致的 404 `ARTICLE_NOT_FOUND`（且绝不为 `POST_NOT_FOUND`）

#### Scenario: S2.6 凭据与白名单
- **WHEN** 无 Bearer 提交；或 body 带白名单外字段；或 body 非 JSON 对象
- **THEN** 分别 401 `AUTH_REQUIRED`、400 `UNKNOWN_FIELD`、400 `MALFORMED_REQUEST`

### Requirement: R3 文章评论查询：按文章查顶层分页、按父查回复分页

系统 SHALL 提供两个匿名可读端点：`GET /api/v1/articles/{id}/comments?page&size` 返回该文章
**顶层**（`parentCommentId IS NULL`）且**未软删**的评论分页；
`GET /api/v1/article-comments/{id}/replies?page&size` 返回该评论下**未软删**的回复分页。
两者容器恒 `{list, total, page, size}`、项为 R2 的七键投影、排序 `createdAt ASC, id ASC`；
`page`/`size` 由 `common/Paging` 裁决（缺省 1/20、`size` 超 50 钳制、非法值 400 `field=参数名`）。
回复面 SHALL NOT 因父评论已软删而拒绝返回其回复（保住回复的上下文）。

#### Scenario: S3.1 顶层列表排除回复与软删
- **WHEN** 某文章有 2 条顶层（其 1 条已软删）与 3 条回复，GET 顶层列表
- **THEN** 200，`list` 长度 1、`total` 为 1，项内 `parentCommentId` 均为 null

#### Scenario: S3.2 按父查回复且父已软删仍可读
- **WHEN** 顶层评论 X 已软删、其下有 2 条未删回复，GET `/api/v1/article-comments/{X}/replies`
- **THEN** 返回 200，`list` 长度 2、`total` 为 2（回复不因父体软删而蒸发）

#### Scenario: S3.3 匿名可读
- **WHEN** 游客（无任何凭据、无 `x-bff-client`）GET 上述两条读面
- **THEN** 均返回 200 而非 401（`SecurityConfig.PERMIT_ALL_GET` 显式登记，Ant 语义匹配不到多尾段）

#### Scenario: S3.4 文章三态同形与父评论不存在
- **WHEN** 顶层列表的 `{id}` 为 draft/不存在/非法形状；或回复面的 `{id}` 为不存在的评论
- **THEN** 前者三态字节一致 404 `ARTICLE_NOT_FOUND`；后者 404 `COMMENT_NOT_FOUND`

#### Scenario: S3.5 分页越界
- **WHEN** `size=0` / `size=999` / `page=abc`
- **THEN** `size=0` 与 `page=abc` 走 400 `VALIDATION_FAILED`（`field` 为对应参数名）；
  `size=999` 钳制为 50，容器键集仍为四键

### Requirement: R4 文章评论软删除（仅作者本人）

系统 SHALL 提供 `DELETE /api/v1/article-comments/{id}`（需 Bearer）：仅评论作者可删；成功置
`deletedAt` 为当前 UTC 时刻并返回 204 空体，**不做物理删除**；非作者返回 403 `FORBIDDEN`；
对"不存在 / 非法 id 形状 / 已软删"三态返回**字节一致**的 404 `COMMENT_NOT_FOUND`。
被软删的顶层评论 SHALL 从 R3 顶层列表与 R7 计数中消失，但其回复仍按 R3 可读。

#### Scenario: S4.1 作者软删
- **WHEN** 作者 DELETE 自己的评论
- **THEN** 204；该行仍在表内且 `deletedAt` 非空；再 GET 顶层列表看不到它，文章 `commentCount` 减 1

#### Scenario: S4.2 非作者被拒
- **WHEN** 另一已登录用户 DELETE 该评论
- **THEN** 403 `FORBIDDEN`，`deletedAt` 仍为 NULL

#### Scenario: S4.3 三态同形
- **WHEN** DELETE 一个不存在的 id、一个非法形状的 id、一条已软删的评论
- **THEN** 三者返回字节一致的 404 `COMMENT_NOT_FOUND`（重复删不报 410/500，也不说出它曾存在）

#### Scenario: S4.4 无凭据
- **WHEN** 无 Bearer DELETE
- **THEN** 401 `AUTH_REQUIRED`，数据零变化

### Requirement: R5 文章投票：一人一票、赞踩互斥、可撤回

系统 SHALL 提供 `PUT /api/v1/articles/{id}/vote`（需 Bearer，体白名单恰为 `{value}`，
`value ∈ {up, down}`）与 `DELETE /api/v1/articles/{id}/vote`（需 Bearer）。同一用户对同一文章
SHALL 至多一行 `article_votes`——事实源即复合主键 `(userId, articleId)`，改票由
`ON DUPLICATE KEY UPDATE value=VALUES(value)` 在同一行覆盖，长不出第二行。
PUT 成功返回 200 `{value}`；DELETE 成功返回 204 空体，且对"本来没有票"同样返回 204（幂等）。
计数不落 `articles` 列，一律由明细实时聚合（见 R7）。

#### Scenario: S5.1 首次点赞
- **WHEN** 已登录用户 PUT `{"value":"up"}`
- **THEN** 200 `{value:"up"}`，`article_votes` 该组合恰一行、`value=up`

#### Scenario: S5.2 改点踩仍是同一行
- **WHEN** 同一用户再 PUT `{"value":"down"}`
- **THEN** 200 `{value:"down"}`，该组合**仍只有一行**且 `value=down`（不出现 up+down 两行）

#### Scenario: S5.3 撤回与幂等
- **WHEN** DELETE 投票；随后再 DELETE 一次
- **THEN** 两次均 204；第一次后明细行消失，第二次不因"本来没有票"而报错

#### Scenario: S5.4 取值、凭据与白名单
- **WHEN** `value` 缺失或为 `maybe`；无 Bearer；体带 `value` 之外的字段
- **THEN** 分别 400 `VALIDATION_FAILED`（`field=value`）、401 `AUTH_REQUIRED`、400 `UNKNOWN_FIELD`；
  文章三态同 S2.5

### Requirement: R6 文章收藏与我的状态

系统 SHALL 提供 `POST /api/v1/articles/{id}/favorite`（需 Bearer，首次 201、重复 200 幂等，
`data` 恰为 `{alreadyFavorited}`）、`DELETE /api/v1/articles/{id}/favorite`（需 Bearer，幂等 204）
与 `GET /api/v1/articles/{id}/engagement`（需 Bearer，`data` 恰为 `{myVote, favorited}`，
`myVote ∈ {"up","down",null}`）。收藏关系以复合主键 `(userId, articleId)` 为事实源；
首次/重复的区分 SHALL NOT 由 affected rows 裁决（Connector/J `CLIENT_FOUND_ROWS` 下"命中但未变"
也报 1），而由 EXISTS 预读裁决。本期不提供 articles 版"我的收藏"列表。

#### Scenario: S6.1 首次收藏与重复收藏
- **WHEN** 已登录用户连续两次 POST 收藏同一文章
- **THEN** 分别 201 `{alreadyFavorited:false}` 与 200 `{alreadyFavorited:true}`，表内该组合仍 1 行

#### Scenario: S6.2 取消收藏幂等
- **WHEN** DELETE 收藏；随后再 DELETE 一次
- **THEN** 两次均 204；收藏明细消失，`favoriteCount` 相应减少

#### Scenario: S6.3 我的状态只反映自己
- **WHEN** 甲投 `up` 并收藏，乙 GET `/api/v1/articles/{id}/engagement`
- **THEN** 乙收到 200 `{myVote:null, favorited:false}`；甲收到 `{myVote:"up", favorited:true}`

#### Scenario: S6.4 engagement 需凭据
- **WHEN** 游客 GET `/api/v1/articles/{id}/engagement`
- **THEN** 401 `AUTH_REQUIRED`（该端点不属公开读）

#### Scenario: S6.5 文章三态同形
- **WHEN** 三面任一（favorite PUT/DELETE、engagement GET）的 `{id}` 为 draft/不存在/非法形状
- **THEN** 三者返回字节一致的 404 `ARTICLE_NOT_FOUND`

### Requirement: R7 文章列表与详情的三个实时计数

系统 SHALL 在 `GET /api/v1/articles` 的每个列表项与 `GET /api/v1/articles/{id}` 的详情里，
于既有九键之后追加 `commentCount`、`upCount`、`favoriteCount` 三个键（读面十二键），
三者 SHALL 恒为数字（无数据时为 `0`，不缺键、不为 null）。口径：`commentCount` 只数
**顶层且未软删**的评论（与 R3 顶层列表逐条件同谓词，回复与软删不计）；`upCount` 只数
`value='up'`（**踩数不外露**，无 `downCount` 键）；`favoriteCount` 数全部收藏行。
`articles` 表 SHALL NOT 新增计数列。列表页 SHALL 按本页 id 集合做一次 `IN (:ids) GROUP BY articleId`
批量聚合，禁 N+1；id 集合为空时 SHALL NOT 发出该 SQL（`IN ()` 是语法错误）。
批量聚合与单篇详情 SHALL 共用同一份 WHERE——同一篇文章在两处读到的三个数必须相等。
写回显（`POST` 201 / `PUT` 200）SHALL 保持九键。

#### Scenario: S7.1 三口径逐条可核
- **WHEN** 某文章有 2 条顶层（其 1 条软删）+ 3 条回复、3 票 `up` + 2 票 `down`、4 条收藏，GET 详情
- **THEN** `commentCount` 为 1、`upCount` 为 3、`favoriteCount` 为 4（回复不计、`down` 不计）

#### Scenario: S7.2 无参与面时补零不缺键
- **WHEN** GET 一篇没有任何评论/票/收藏的文章详情
- **THEN** 200，十二键齐全且三个计数均为 `0`（不是 null、不缺键）

#### Scenario: S7.3 批量与单篇同源
- **WHEN** 列表页含 5 篇文章，逐篇 GET 详情
- **THEN** 每篇文章在列表项与详情读到的三个数两两相等

#### Scenario: S7.4 空页不发聚合 SQL
- **WHEN** GET `/api/v1/articles?page=999`（越页，`list` 为空）
- **THEN** 返回 200 且 `list` 为 `[]`、容器四键不变（不得出现 `IN ()` 语法错误导致的 500）

#### Scenario: S7.5 写回显不带计数
- **WHEN** 对一篇已有 5 条评论的文章 PUT 改标题
- **THEN** 200 的回显恰为九键（无计数键），随后 GET 详情 `commentCount` 为 5

### Requirement: R8 文章公开读的匿名放行与三把独立限流桶

系统 SHALL 在 `SecurityConfig.PERMIT_ALL_GET` 显式登记 `/api/v1/articles/*/comments` 与
`/api/v1/article-comments/*/replies`（Ant 语义匹配不到多尾段，漏登记即游客 401）；写侧
（POST 评论、DELETE 评论、投票、收藏）SHALL NOT 出现在任何匿名清单内。
系统 SHALL 使用三把**独立**限流桶，键为登录态 `u:<sub>`、游客 `ip:<连接源地址>`
（由容器 RemoteIpValve/TRUSTED_PROXIES 判定；业务层统一走 `common/ClientIp.of`，见 security-hardening R2）：
`article-read`（120/分，覆盖列表、详情、评论列表、回复列表四条公开读）、
`article-comment`（10/分，覆盖 POST 评论与 DELETE 评论）、
`article-engagement`（60/分，覆盖 vote PUT/DELETE、favorite POST/DELETE、engagement GET）。
三桶阈值经 `app.rate-limit.article-*-per-min` 配置。三桶与 posts 侧 `commentLimiter`/
`engagementLimiter` 及 auth 全局桶**预算互不挤占**。超限返回 429 `RATE_LIMITED` 并带 `Retry-After` 头。

#### Scenario: S8.1 游客可读两条多尾段读面
- **WHEN** 游客 GET 评论列表与回复列表
- **THEN** 均 200（不因未登记而 401）

#### Scenario: S8.2 评论桶打满
- **WHEN** 同一用户在 1 分钟内发第 11 条评论
- **THEN** 429 `RATE_LIMITED` + `Retry-After`；第 10 条仍 201；评论桶不影响投票/收藏桶

#### Scenario: S8.3 参与桶打满
- **WHEN** 同一用户 1 分钟内第 61 次落在投票/收藏/engagement 任一面
- **THEN** 429 `RATE_LIMITED`，而同时发评论仍 201（两桶独立）

#### Scenario: S8.4 读桶打满覆盖四条公开读
- **WHEN** 同一键（游客同一 IP 或同一登录用户）1 分钟内第 121 次请求落在四条公开读任一面
- **THEN** 429；其余三条公开读同键同窗内同样 429（同桶证据）

#### Scenario: S8.5 与 posts 侧预算隔离
- **WHEN** 同一用户先把 posts 评论桶（`comment-per-min`）打满，再发文章评论
- **THEN** 文章评论仍 201（两资源不共用桶，拒共桶判例同 `add-todo-list`）

#### Scenario: S8.6 键维度区分
- **WHEN** 游客 A 与游客 B（不同**连接源地址**）各自打读桶；登录用户 U 打满 `u:U`
- **THEN** A 打满不影响 B；游客打满不影响 U（键规则 `ip:` 与 `u:` 互不影响）

### Requirement: R9 发帖 AI 写作辅助（生成标题 / 推荐标签 / 润色），建议不落库、人必须在环

系统 SHALL 提供 `POST /api/v1/ai/assist` 为文章写作提供四类建议，`kind ∈ {title, tags, polish, summary}`，
请求体字段白名单为 `{kind, title, content}`（未登记字段 ⇒ 400 `UNKNOWN_FIELD`，判定先于业务校验）。
该端点 SHALL 要求 access 认证（未登录 ⇒ 401 `AUTH_REQUIRED`），SHALL NOT 出现在任何匿名放行清单内。
该端点 SHALL 是**纯无状态**的：SHALL NOT 写任何业务表、SHALL NOT 创建或修改 `articles` 行、
SHALL NOT 写 `ai_query_log`（该表是问答能力的观测面，复用即污染其配额与观测口径，design D8），
调用审计 SHALL 走应用日志。
系统 SHALL 使用**专属限流桶** `ai-assist-per-min`（默认 20/分，键为登录态 `u:<sub>`），
SHALL NOT 复用 `article-read` / `article-comment` / `article-engagement` 任一桶。
生成物在离开服务端之前 SHALL 全部通过审核（R7 同源 `ModerationService` 语义，fail-closed），
SHALL NOT 把被裁或未能送审的文本回给客户端。
四类建议 SHALL 共用上述全部前置（认证、白名单、限流、输入审、输出审、零落库）；
`summary` SHALL NOT 获得任何一条前置的豁免，也 SHALL NOT 引入新桶、新配置键或新表。

#### Scenario: S9.1 生成标题（条数与单条长度守卫在产出侧）
- **WHEN** 已登录用户 POST `{kind:"title", content:"<8000 码点内的正文>"}`，供应商返回 4 条候选（其中 1 条 240 码点）
- **THEN** 返回 200 且响应键集恰为 `{kind,titles}`；`titles` 长度 ≤3 且**每条 ≤200 码点**（与 R1 的 title 上限同值）；超限那条被丢弃而非原样回传（不得出现"采纳后被自家表单拒收"）

#### Scenario: S9.2 四种 kind 的响应形状各自固定
- **WHEN** 依次请求 `kind=title` / `kind=tags` / `kind=polish` / `kind=summary`（均合法）
- **THEN** 四者响应键集分别恰为 `{kind,titles}` / `{kind,tags}` / `{kind,content}` / `{kind,summary}`；SHALL NOT 出现按 kind 混合的键集（`summary` 请求不得同时回 `content`），也不得携带 `id`/`createdAt` 等暗示落库的键

#### Scenario: S9.3 校验失败零生成调用
- **WHEN** 分别提交：body 含未登记键 `model`；`kind:"tone"`；`content` 为纯空白；`content` 长 8001 码点
- **THEN** 依次 400 `UNKNOWN_FIELD` / `VALIDATION_FAILED`（`fieldErrors[].field=="kind"`，其 `message` 逐一点名四个合法取值含 `summary`）/ `VALIDATION_FAILED`（field=`content`）/ `VALIDATION_FAILED`（field=`content`）；四种情形对供应商的调用次数增量 SHALL 为 0；`kind` 缺失或为 `null` 与 `kind:"tone"` 同判

#### Scenario: S9.4 生成物全部超限按不可用处理，不回传超限文本
- **WHEN** 供应商对 `kind=title` 返回的 3 条候选全部 >200 码点；或对 `kind=polish` 返回 >（输入上限 +200）码点的正文；或对 `kind=summary` 返回 >200 码点的摘要
- **THEN** 502 `LLM_UNAVAILABLE`（生成物不可用），响应体 SHALL NOT 出现任何生成内容片段；SHALL NOT 返回 200 带超限建议；SHALL NOT 以"截断到上限"代替 502（截断回传等于把半句话当成品交给作者）

#### Scenario: S9.5 审核 fail-closed 四态，均未审文本零回显
- **WHEN** ①输入送审被拒；②输入审核端点不可用；③输入通过但**生成物**送审被拒；④生成物送审时端点不可用
- **THEN** ①400 `MODERATION_REJECTED` 且供应商调用次数增量为 0；②503 `MODERATION_UNAVAILABLE`；③400 `MODERATION_REJECTED` 且响应不回显被裁生成内容；④503 `MODERATION_UNAVAILABLE` 且 `titles`/`tags`/`content`/`summary` 四个建议键任一 SHALL NOT 出现在响应体中（四种 kind 各自验一遍，`summary` 不得因"只是摘要"而绕过输出审）

#### Scenario: S9.6 专属桶与写面预算互不挤占（并如实暴露全局耦合）
- **WHEN** 同一用户 1 分钟内第 21 次调用 assist；随后 `POST /api/v1/articles` 发一篇合法文章；另一场景先把全局已认证写预算（`auth-write-per-min`）打满再调 assist
- **THEN** 第 21 次 assist ⇒ 429 `RATE_LIMITED` + `Retry-After`；随后的发文章仍 201（专属桶不外溢到文章面）；而全局写预算打满时 assist 也 429——assist 是 POST，与所有写面共享全局桶是既有 filter 层结构（同 `ask`），本能力 SHALL 如实呈现该耦合而非声称预算完全隔离

#### Scenario: S9.7 零落库（可证伪）
- **WHEN** 连续成功调用四种 kind 各一次，随后逐表统计行数
- **THEN** `articles`、`ai_query_log`、`index_outbox` 三表行数与调用前逐表相等；`GET /api/v1/articles` 列表不因这些调用而变化

#### Scenario: S9.8 推荐标签取值域限定在标签字典内，越界项丢弃而非报错
- **WHEN** 供应商对 `kind=tags` 返回 3 个候选，其中 1 个不在 `tags` 表内；另一场景返回的候选全部不在字典内；再一场景向 `tags` 表新增一个标签后重复提问
- **THEN** 第一种返回 200 且 `tags` 恰含字典内 2 项（长度 ≤5）；第二种返回 200 `{kind:"tags",tags:[]}`（空数组，不发 null、不 5xx、SHALL NOT 由服务端自造标签补位）；第三种该新标签 SHALL 可被推荐（证明取值域来自字典数据而非硬编码清单）

#### Scenario: S9.9 采纳由用户决定，AI 永不代用户发布
- **WHEN** 用户在 `/articles/create` 点击"生成标题/推荐标签/润色"，前端收到建议
- **THEN** 建议 SHALL 呈现在建议区且 `content`/`title`/`tags` 的表单 state SHALL NOT 因"生成"这一动作而改变；只有用户显式点采纳才写入 state；系统 SHALL NOT 自动提交表单、SHALL NOT 自动把 `status` 置为 `published`；提交按钮的禁用条件保持 R1 现状不因 AI 辅助而放宽

#### Scenario: S9.10 摘要无表单落点：只进建议区，采纳也不改任何表单字段
- **WHEN** 用户请求 `kind=summary` 并拿到 `{kind:"summary",summary:"…"}`；随后点该建议的"采纳"、再切换语言或改写正文后重新请求
- **THEN** 摘要 SHALL 只呈现在建议区（可选中复制，供作者自行贴到站外摘要位）；`title`/`content`/`coverImage`/`tags` 四项 state SHALL NOT 因该次请求或该次采纳而改变（`articles` 无摘要列、R1 写体白名单不含 `summary`，写进任一字段都必然被自家 400 `UNKNOWN_FIELD` 拒收）；重新请求 SHALL 以新正文为准重新生成，SHALL NOT 复用上一次结果

### Requirement: R10 写作过程提示层与作者侧开关：零模型调用、零配额、不参与发帖门

系统 SHALL 在 `/articles/create` 编辑面提供**写作过程提示层**：由当前 `title`/`content`/`tags` 计算的
本地启发式提示，随输入即时更新。该层 SHALL NOT 发起任何网络请求（SHALL NOT import 任何 fetch 门面），
SHALL NOT 消耗 `ai-assist-per-min` 或 `auth-write-per-min` 任一配额；判定 SHALL 落在可单测的纯函数
（`F/lib/writing-hints.ts`）内，提示文案 SHALL 走 copy 字典键（中英同源），SHALL NOT 在组件里硬编码。
系统 SHALL 提供**作者侧开关**持久化记住"用/不用 AI 辅助"；关闭态 SHALL NOT 渲染建议区与提示层、
SHALL NOT 发起 assist 请求。
提示与开关 SHALL NOT 改变发帖流程：提交按钮的禁用条件 SHALL 与 R1/S9.9 完全一致，
提示存在与否 SHALL NOT 阻止提交，切换开关 SHALL NOT 改变任何表单字段 state。
本 Requirement 只规范**可判定的行为口径**（纯函数输入输出 + 源码断言 + 状态迁移），
SHALL NOT 约束组件内部实现与视觉样式。

#### Scenario: S10.1 提示层零网络、零配额（可证伪）
- **WHEN** 在编辑页连续输入 20 次正文（每次触发提示重算），全程不点任何"生成"按钮；同时机械检查 `F/lib/writing-hints.ts` 的 import 清单
- **THEN** 对 `/api/bff/ai/assist` 的请求次数增量为 **0**，`ai-assist-per-min` 与 `auth-write-per-min` 计数零变化；该文件 SHALL NOT 出现 `apiFetch`/`fetch(`/`XMLHttpRequest` 任一引用；关闭开关后同样为零请求

#### Scenario: S10.2 提示项值域、阈值与条数上限固定
- **WHEN** 依次构造：无标题且正文 80 码点；正文含一个 900 码点的单一 Markdown 块；`tags` 填 6 项；正文含 `TODO`；以及一篇标题齐、正文 600 码点、标签 3 项、无占位符的稿子
- **THEN** 前四种分别命中 `noTitle`＋`shortBody`（正文 <120 码点）、`longBlock`（单块 >800 码点）、`tooManyTags`（>5，与 assist 的 `MAX_TAGS` 同源）、`placeholder`；第五种返回**空数组**（无问题不发提示，不硬凑一条）；任何输入下返回条数 SHALL ≤4 且 `warn` 排在 `info` 之前；同一输入两次调用返回逐项相等（纯函数，无随机、无时间依赖）

#### Scenario: S10.3 开关只关建议面，不动发帖门（双向钉）
- **WHEN** 同一份合法草稿，在开关**开启**与**关闭**两态下各判一次提交门；随后在关闭态下填写表单再切回开启态
- **THEN** 两态的提交门判定逐次相等（提交按钮禁用条件不因开关而放宽或收紧）；切换 SHALL NOT 改变 `title`/`content`/`coverImage`/`tags` 任一 state；关闭态下建议区与提示层 SHALL NOT 渲染，且已展示的旧建议 SHALL 一并撤下（不留"看不见但仍生效"的残留）；开关选择 SHALL 在重新进入编辑页后仍成立（持久化）

#### Scenario: S10.4 提示只提示，不代作者改一个字
- **WHEN** 提示层给出 4 条提示（含 `shortBody`、`placeholder`）
- **THEN** 所有表单字段 state 与提示出现前逐字段相等；SHALL NOT 因提示而自动调用任何 kind 的生成、自动裁剪正文、自动删除标签或自动提交；每条提示 SHALL 是文案键（渲染走 copy 字典），SHALL NOT 内嵌作者正文片段

### Requirement: R11 coverImage scheme 白名单与写身码点长度口径

写体 `coverImage` 非空时 SHALL 以 `https://` 开头（判据与 `avatarUrl` 同源），违例 400
`VALIDATION_FAILED`（`field=coverImage`）；空串/缺省允许（现状语义不变）。
`title`/`content`/`coverImage` 的长度校验 SHALL 按 Unicode 码点计数（与全仓其余长度判据同口径，
MySQL utf8mb4 `VARCHAR(n)` 按码点计量），SHALL NOT 按 UTF-16 code unit 计数。

#### Scenario: S11.1 非 https scheme 拒绝
- **WHEN** 发帖/改帖 body 含 `"coverImage":"javascript:alert(1)"` 或 `"data:text/html,…"`
- **THEN** 400 `VALIDATION_FAILED`（`field=coverImage`），零落库

#### Scenario: S11.2 https 与缺省通过
- **WHEN** `coverImage` 为 `https://` 前缀且 ≤ 长度上限，或缺省/空串
- **THEN** 写侧行为与既有一致（201/200，DTO 形状不变）

#### Scenario: S11.3 增补平面字符按码点计数
- **WHEN** title 由恰好等于上限数量的 emoji（每枚 2 个 UTF-16 code unit）组成
- **THEN** 通过长度校验（码点计数=上限）；再多一枚才 400——旧口径（UTF-16）会整串误拒

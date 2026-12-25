# Spec Delta: community

> R4 为 **MODIFIED**（V13 的"下期无需 ALTER"承诺已被本 change 的 ALTER 推翻，整块替换）；
> R6–R10 为 **ADDED**。R1/R2/R3/R5 不动。

## MODIFIED Requirements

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

## ADDED Requirements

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

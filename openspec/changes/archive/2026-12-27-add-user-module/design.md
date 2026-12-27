# Design: add-user-module

## D1 迁移号位与表形（V25）

- `users` 加列：`nickname VARCHAR(40) NULL`、`bio VARCHAR(300) NULL`、`avatarUrl VARCHAR(500) NULL`（`CHARACTER SET utf8mb4`），零回填。
- `user_interest_tags`：`(userId CHAR(36), tagSlug VARCHAR(48), createdAt DATETIME(3))`，PK `(userId, tagSlug)`，FK→`users(id)` 与 `tags(slug)`（复用 `V3__content.sql` 的 10 个固定标签目录，零新目录表）。
- `notifications`：`(id CHAR(36), recipientId, actorId, type ENUM(...), targetType ENUM('post','article','attraction'), targetId CHAR(36), readAt DATETIME(3) NULL, createdAt DATETIME(3))`，PK `id`，KEY `(recipientId, readAt, createdAt DESC, id DESC)`，FK `recipientId`/`actorId`→`users(id)`。`targetId` 不建 FK（多态目标，参照已登记的 `ai_query_log.sessionId` 判例）。
- `dm_conversations`：`(id CHAR(36), userA CHAR(36), userB CHAR(36), lastMessagePreview VARCHAR(200) NULL, lastMessageAt DATETIME(3) NULL, createdAt DATETIME(3))`，PK `id`，UNIQUE `(userA, userB)`，KEY `(userA, lastMessageAt)`、`(userB, lastMessageAt)`，FK→`users(id)`。恒 `userA = min(uid1, uid2)`、`userB = max(...)`（字典序），从设计上消灭自会话与双会话。
- `dm_messages`：`(id CHAR(36), conversationId CHAR(36), senderId CHAR(36), body VARCHAR(2000), readAt DATETIME(3) NULL, createdAt DATETIME(3))`，PK `id`，KEY `(conversationId, createdAt, id)`，FK→`users(id)` 与 `dm_conversations(id)`。FK 均 RESTRICT，软删/物理删不在本期。

## D2 个人中心契约与归属

- `GET /api/v1/users/me/profile` → `{nickname, bio, avatarUrl, interestTags}`；未填时 `null`/`[]` 恒有键（同 `trip-profile` S6.1 未建档不用 404 判例）。
- `PATCH` 白名单恰四键，`BodyFields.parse` 单源，显式 `null` 清空可空标量、`interestTags: []` 清空标签；`nickname` trim 后 1–40 码点、`bio` trim 后 ≤300 码点（可空）、`avatarUrl` 必须 `^https://` 且 ≤500 码点（可空）、`interestTags` 数组 ≤10 且逐项存在于 `tags.slug`（越界给 `fieldErrors[].code=TAG_UNKNOWN`）。
- `userId`/`email`/`role` 等 → `UNKNOWN_FIELD`；所有归属只取 `AuthContext.require().sub()`，跨用户编辑设计不可达（同 `trip-profile` S6.7）。
- `GET /api/v1/users/search?q=` 仅返回 `{items:[{id,nickname,avatarUrl}]}`，`q` 1–40 码点、最多 20 行、按 `nickname` 与 `q` LIKE 匹配、排除自己；`q` 为空 → 400 `VALIDATION_FAILED`（`field=q`）。

## D3 通知模型与投递策略

- `type` 集合恰 8 值：`POST_VOTE`、`POST_COMMENT`、`POST_FAVORITE`、`ARTICLE_VOTE`、`ARTICLE_COMMENT`、`ARTICLE_FAVORITE`、`ATTRACTION_COMMENT`、`ATTRACTION_FAVORITE`。`targetType` 对应 `post`/`article`/`attraction`。
- 钩子挂在九个已成功写之后：community `VoteService`/`CommentService`/`FavoriteService`，post `ArticleVoteService`/`ArticleCommentService`/`ArticleFavoriteService`，spotengagement `AttractionEngagementService.createComment/favorite`。
- 收件人裁决（确定性、无随机）：
  - 帖子/文章投票与收藏 → 内容 `authorId`；评论 → 回复取被回复评论的 `userId`，顶层取内容 `authorId`；
  - 景点无 `authorId`，故 `ATTRACTION_COMMENT` 回复取被回复景点评论的 `userId`（顶层）或该景点通过 `attraction_posts` 关联且 `status<>'offline'` 的帖作者（去重、≤20），`ATTRACTION_FAVORITE` 取关联帖作者（去重、≤20）；无关联帖则不通知，不伪造收件人。
  - `recipientId.equals(actorId)` 则跳过；`NotificationService.emit` 捕获一切异常仅记日志，主写路径零新增失败模式。
- `NotificationService.emit(...)` 用 `TransactionTemplate` 独立事务（或主事务提交后执行），任何异常只记日志、不抛给主写路径；主端点响应键集与状态码零变化。读面按 `createdAt DESC, id DESC` 稳定排序，`readAt` 非空即已读；`POST /{id}/read` 归属不符/不存在/非法形状同形 404 `NOTIFICATION_NOT_FOUND`（幂等 204），`read-all` 仅 `UPDATE ... WHERE recipientId=? AND readAt IS NULL`。

## D4 站内信与限流

- `POST /api/v1/dm/conversations` `{recipientId}`：校验 UUID 形状与用户存在性（不存在 → 400 `VALIDATION_FAILED` `fieldErrors.code=USER_UNKNOWN`），`recipientId == self` → 400 `VALIDATION_FAILED`；已存在返回 200，首次 201，响应 `{id, peerId, peerNickname, peerAvatarUrl, lastMessagePreview, lastMessageAt, unreadCount}`。
- `POST /api/v1/dm/conversations/{id}/messages` `{body}`：仅会话两方可读/写，他人/不存在/非法形状同形 404 `CONVERSATION_NOT_FOUND`；`body` trim 后 1–2000 码点；UTF-8 原.body >64KB → 413 `PAYLOAD_TOO_LARGE` 先于 JSON 解析；成功 201 消息 DTO `{id, conversationId, senderId, body, readAt, createdAt}` 并更新会话 `lastMessagePreview`（截 200 码点）与 `lastMessageAt`。
- `GET /api/v1/dm/conversations/{id}/messages` 按 `createdAt ASC, id ASC` 分页，`Paging.of` 共用；`POST .../read` 把对方发给自己的未读消息打 `readAt`（幂等 204）。会话列表按 `lastMessageAt DESC, id DESC`，`unreadCount` 为对方发来的 `readAt IS NULL` 行数（一次 SQL 批量聚合）。
- 限流：个人中心与通知复用 `authWriteLimiter`/`authReadLimiter`（ authenticated 用户预算）；私信新增 `dmWriteLimiter`（30/min/u）与 `dmReadLimiter`（120/min/u），与 auth/comment 预算隔离（articles D8 判例）。所有新端点在 `SecurityConfig` 由 `anyRequest().authenticated()` 兜底，`PERMIT_ALL_GET` 零改动。

## D5 前端、A1 与契约门

- BFF 1:1 登记 12 条新路由（`users/me/profile`、`users/search`、`notifications` 四条、`dm` 六条），复用 `forward`；浏览器 JS 全程不可见 token（`bff-credentials` 不变）。
- `/profile` 增 `PublicProfileForm` 与既有 `ProfileForm` 并存；`/notifications` 与 `/messages` 为新路由，RSC 壳 + 客户端交互岛，locale 初值恒 `FALLBACK`（en）、挂载后 `detectLocale()`，文案由 `copy/{en,zh}.ts` 成对键映射（A1）。
- `SchemaMigrationTest` 钉 V25 列/表/索引/FK；`ResponseShapeWhitelistTest` 钉全部新响应精确键集；`OpenApiContractSnapshotTest` 重生成后以结构化差集确认只有新增路径/操作、既有操作与状态码零变化；`error-codes.md` 只增两行。

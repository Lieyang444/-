# Proposal: add-community-engagement

## Why（为什么现在做）

`add-community-placeholder` 只交付了占位层：`comments`/`post_tags` 是**建了但无读写方**的空表，
帖子详情页（home R5 的 `GET /api/v1/posts/{id}`）是一个只有正文的只读页——游客看完就走，
没有任何可参与的面。而占位层当时刻意把 `comments` 按**扁平**形状落库（V13 无 `parentCommentId`、
无软删除列），归档 spec R4 写的是"下期无需 ALTER"。现在产品要的评论是**带回复的线程 + 软删除**，
这个承诺已经不成立：越晚 ALTER，越要在有真实数据之后做结构变更。所以本期把"能参与"这一层
（评论、投票、收藏）一次性开到后端接口面，同时把 R4 那句失效承诺用 delta 更正掉，
别让下一期再被它误导。

## What Changes（改什么）

- 帖子详情页有了真评论：`POST /api/v1/posts/{id}/comments` 发顶层评论或回复
  （`parentCommentId` 为 null 即顶层，非 null 即回复）；`GET /api/v1/posts/{id}/comments`
  按帖子分页查顶层；`GET /api/v1/comments/{parentId}/replies` 按父评论分页查回复；
  `DELETE /api/v1/comments/{id}` 软删除（作者本人，204）。
- 投票：`PUT /api/v1/posts/{id}/vote`（body `{value:"up"|"down"}`，同人改票即切换赞/踩）、
  `DELETE /api/v1/posts/{id}/vote`（撤回，幂等 204）。**一人一票、赞踩互斥**，计数实时聚合。
- 收藏：`POST /api/v1/posts/{id}/favorite`（首次 201、重复 200 幂等）、
  `DELETE /api/v1/posts/{id}/favorite`（幂等 204）、`GET /api/v1/users/me/favorites`（分页）。
- 帖子详情响应（home R5，匿名可读）**新增三个实时聚合数**：`commentCount`/`upCount`/`downCount`；
  `replyCount` 保持 V6 种子静态值不动（热帖榜排序因此零变化）。另给登录者一个
  `GET /api/v1/posts/{id}/engagement` → `{myVote, favorited}`。
- 数据层 `V14`：`comments` 加 `parentCommentId`（自引用 FK）+ `deletedAt`（软删）+ 回复查索引；
  新建 `post_votes`、`post_favorites`（均 `(userId, postId)` 复合主键）。
- 三个写面全部**需登录**（走 `anyRequest().authenticated()`，`SecurityConfig` 零改动）；
  评论写入按 userId 挂限流桶。

## 非目标（明确不做什么）

- **不做前端/BFF 接线**：本期只交付后端接口面（用户指定"三个后端功能"）。前端
  `posts/[id]` 页仍不渲染评论/投票/收藏；BFF 路由与双语字典随下期接线 change 一起做。
- 不做评论编辑（`updatedAt` 在列但无 PUT 端点）、不做评论排序/热度/折叠、不做@提及与通知。
- 不做管理端删评/审核：`comments.verified` 继续无人写入（默认 0）；UGC 审核不在本期。
- 不做收藏多目标（只收帖子，不做 guide/card）、不做收藏夹分组。
- 不做作者显示名：`users` 只有 `email`、`trip_profiles` 无昵称列，全站**不存在** displayName 事实源，
  故评论作者投影只给 `authorId`（不透明 UUID）。补 displayName 属另立 change。
- 不改 `replyCount` 列、不改热帖榜（home R4）排序、不改 `posts` 表任何列。
- 不碰 `backend/.../post/`（那是 articles CRUD）与 `articles` 表。

## 影响面

- 受影响 specs/capability：`specs/community`（**MODIFIED R4** + ADDED R6–R10）、
  `specs/home`（**MODIFIED R5** 详情响应形状）。`specs/home` R4 与 R5 S5.2/S5.3 其余条款不动。
- 受影响代码/系统：
  - 迁移：`backend/src/main/resources/db/migration/V14__community_engagement.sql`
  - 新包 `backend/.../community/`：`CommentEntity`/`CommentRepository`/`CommentService`/
    `CommentController`、`PostVoteEntity`/`PostFavoriteEntity` + 各自 Repository/Service/Controller
    （+ 响应对象，封套沿用 `post/BaseResponse` 的 `{code,message,data}` 自造式）
  - 改：`home/PostsController`（详情响应 +3 聚合数，防探测三态与缓存口径不动）
  - 改：`config/RateLimitConfig` + `application.yml`（`comment-per-min`、`engagement-per-min` 两桶）
  - 测试基座：`support/AbstractIntegrationTest` 清表加 `post_votes`/`post_favorites`
    （`comments` 已在册）；`support/SchemaMigrationTest` 版本清单加 `"14"` + V14 逐列断言
  - 契约门：`contract/ResponseShapeWhitelistTest` 新形状；`test/resources/openapi/contract.snapshot.json`
    重生成（约 +8 paths / +9 operations）
  - 登记：`openspec/specs/error-codes.md` 新增 `COMMENT_NOT_FOUND`（404）
- 风险与回滚：
  - **ALTER `comments`** 是本期唯一碰已有表的动作。dev 库该表当前 0 行（V13 建表后无读写方），
    加 NULL 列 + 自引用 FK 在空表上无回填成本；回滚 = `DROP TABLE post_votes, post_favorites` +
    `ALTER TABLE comments DROP COLUMN ...`，或直接 dev 库 Flyway clean 重跑（test profile 钉
    `ddl-auto=none`，由迁移确定性重建）。
  - **详情响应加字段**会让 `contract.snapshot.json` 与 home S5.1 的键集断言变化——这是刻意的，
    必须先改 delta 再改快照，不许反向迁就。
  - 自引用 FK 在 MySQL 上是允许的，但**删除父评论**只能是软删（本期没有硬删路径），
    故不会出现 FK 阻塞；`AbstractIntegrationTest` 的逐表 DELETE（FK 关闭）不受影响。
  - 匿名详情新增三个 `COUNT` 子查询：MVP 数据量（12 帖）下无感；索引 `idx_comment_post` 与
    `post_votes` 的 `idx_vote_post` 已备好，且 `GET /api/v1/home/sections` 不走这段（热帖榜 SQL 不动）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-25 指令「提交并实现」；范围即本 proposal 所载，本期后端 only 不改前端）

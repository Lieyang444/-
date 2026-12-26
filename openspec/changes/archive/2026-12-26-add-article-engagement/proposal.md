# Proposal: add-article-engagement

## Why（为什么现在做）

`add-post-list-stats-pagination` 取证时登记了一条后续项（`openspec/changes/README.md:11-16`）：
需求原文把「评论数/点赞数/收藏数」三个计数挂在 `PostListResponse`（即 `GET /api/v1/articles` 列表）上，
但 `comments`/`post_votes`/`post_favorites` 的 `postId` 外键**全部指向 `posts`**
（`V13__community.sql:30`、`V14__community_engagement.sql:26,38`）——对 `articles` 逐条计数恒为 0，
挂上去就是三个装饰性的 0。当时用户裁决分期：只做 `posts` 列表。

这笔债现在到期，而且缺口不止计数：`articles` 有独立的表（V12）、独立的五个 CRUD 端点
（`post/PostController.java:44-74`）、独立的前端列表页与**详情页**
（`frontend/src/app/(posts)/articles/[id]/page.tsx`，41 行，零参与面组件），
唯独没有任何读写参与面的入口。文章能读能写能改能删，读者既不能赞也不能问，
内容运营拿不到任何反馈信号。

逐条对照现状，缺口是**全套**：

| 需求项 | 现状 | 结论 |
|---|---|---|
| 文章评论（发布/回复/软删） | 只有 `comments`，`fk_comment_post` 钉 `posts` | **真缺口** |
| 文章点赞/点踩 | 只有 `post_votes`，`fk_vote_post` 钉 `posts` | **真缺口** |
| 文章收藏 | 只有 `post_favorites`，`fk_fav_post` 钉 `posts` | **真缺口** |
| 列表/详情三计数 | 列表项恰九键（`POST_DTO_KEYS`）、容器恰四键（`post/PageResult.java:6`），零计数键 | **真缺口** |
| 「我的状态」（我投过什么票/收没收藏） | 只有 `GET /api/v1/posts/{id}/engagement` | **真缺口** |

## What Changes（改什么）

- 新迁移 `V20__article_engagement.sql`：`article_comments`（可回复 + 可软删，**一次建齐**，
  不留 ALTER 给下期——V13→V14 的两段式是「下期不能等 ALTER」的应急，本期无此约束）、
  `article_votes`、`article_favorites` 三张表，FK 全部指向 `articles`。
- 九条新端点（语义逐面移植 posts 侧 R6–R10，**独立路径族**，见 design D2）：
  `GET/POST /api/v1/articles/{id}/comments`、`GET /api/v1/article-comments/{id}/replies`、
  `DELETE /api/v1/article-comments/{id}`、`PUT/DELETE /api/v1/articles/{id}/vote`、
  `POST/DELETE /api/v1/articles/{id}/favorite`、`GET /api/v1/articles/{id}/engagement`。
- 读面三计数：`GET /api/v1/articles` 列表项与 `GET /api/v1/articles/{id}` 详情各加
  `commentCount`/`upCount`/`favoriteCount`（九键→十二键，容器四键不动）；
  列表侧按本页 id 集合一次聚合，禁 N+1。
- 三把**独立**限流桶（`article-read` 120/min、`article-comment` 10/min、`article-engagement` 60/min），
  不借 posts 的 `commentLimiter`/`engagementLimiter`（add-todo-list「预算隔离，互相挤占是误伤源」判例）。
- `SecurityConfig.PERMIT_ALL_GET` 显式补两条多尾段路径（Ant 语义匹配不到多尾段，
  `SecurityConfig.java:77-78` 原文警告）。
- 新建 capability `specs/articles`：除本 change 的 delta 外，顺手把已在跑的五个 CRUD 端点
  回写为 R1「既有事实」（零代码改动，只为让 capability 自足——那次变更从未归档，
  `specs/README.md:11-18` 的八项能力里没有 articles）。

## 非目标（明确不做什么）

- **前端零改动（后端 only）**：详情页不渲染三计数与评论列表、不加投票/收藏按钮、
  `frontend/src/lib/engagement.ts:196-204` 的路径函数不分叉、不新增 BFF 路由、
  不动 `docs/tracking-events.md` 埋点。前端另立 change
  （`add-community-engagement`→`add-post-engagement-ui` 的同款分期）。
- **写面响应不加计数键**：`POST` 201 与 `PUT` 200 的回显保持九键。计数是读面投影，
  写回显带计数要么恒 0（PUT 一篇已有 5 条评论的文章时报 0 是假话），要么在写事务里多打三枪聚合。
- **不做 articles 版「我的收藏」列表**：posts 版项键集含 posts 专有的 `replyCount`
  （V5 静态列，articles 无对应物），照搬必假、改名即新键集；等前端有消费方再议。
- **不外露踩数**：只出 `upCount`，`downCount` 不进任何响应（posts 列表同口径，
  `VoteRepository.java:52` 注释「踩数不外露」）；用户自己的 `myVote` 仍可为 `down`。
- **不给文章作者「删任意评论」的权**：评论软删只认评论作者本人（community R8 同口径）；
  作者删他人评论是新语义，需要新错误码与新条款。
- **顶层评论软删不牵连其回复**（community S8.4 判例照搬）。
- 不加 articles 种子（`articles` 表在 dev 与 test 里都是 0 行；造数据是取证动作，不是入库资产）、
  不给 `articles` 加 `publishedAt`/`slug`、不动 posts 侧任何端点、不改 `post` 包名。

## 影响面

- 受影响 specs/capability：**新建 `specs/articles`**（ADDED R1 既有 CRUD 回写 ＋ R2–R8 参与面七条）。
  posts 侧 `specs/community`、`specs/home` **零改动**。
- 受影响代码/系统：`V20__article_engagement.sql`；`post` 包内新增 gate/comment/vote/favorite/engagement
  五族类 + 三仓储 + 两响应类，`PostService`/`PostController` 读面计数 + `PostService#delete` 连带清理；
  `SecurityConfig.PERMIT_ALL_GET` 两行、`RateLimitConfig` 三桶 + `application.yml` 三个阈值键；
  `ResponseShapeWhitelistTest` 新常量 + **同步既有 articles 用例**（详情/列表项九键→十二键，
  写回显仍九键）；`SchemaMigrationTest` 号位列表 + 三表表形；`AbstractIntegrationTest` 清表清单 +3 行；
  OpenAPI 快照重生成；`community/Paging` 提升到 `common/Paging`（import-only 搬家，见 design D6）。
- **两处既有行为的有意变更**：
  1. `DELETE /api/v1/articles/{id}` 由「只删文章」变为**同事务连带清理其评论/投票/收藏**（design D9）。
     不加则三张新表的外键会把带互动的文章删除顶成 500；不动 `@Transactional` 边界、不改响应形状（仍 204）。
  2. `GET /api/v1/articles` 与 `/api/v1/articles/{id}` 今天**不在任何限流桶内**
     （`PostController` 零 `RateLimitGate`）。它们现在每页要打三条聚合，故本 change 把
     articles 的四条公开读面（列表 / 详情 / 评论列表 / 回复列表）纳入新的 `articleReadLimiter`
     （120/min，键规则同 posts：登录态 `u:<sub>`、游客 `ip:<xff 首段>`，`PostsFeedController.java:47-48`）。
     代价：极端轮询者会开始看到 429（此前不会）。
- 风险与回滚：纯加表加端点 + 读面加键，零既有键语义变更；回滚=读面三键与新端点消失，
  表留存、posts 侧无感。键序由白名单层兜（快照层看不见字段，`changes/README.md:67` 实证），
  计数口径由 `FeedAggregateTest` 同款「批量 = 单帖」哨兵兜住不漂。
- **A4 内容审核仍是一票否决项**（`project.md:18,44`）：articles 评论是新增公开 UGC 面，
  与 posts 评论同样落在「内容审核未接线不得公开生产部署」闸门内——沿用已登记的
  `add-content-moderation`，本 change 不接审核、不新开豁免。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现
  （范围四项裁决 2026-12-26 AskUserQuestion：落点=新建 `specs/articles`；深度=后端 only；
  计数=只加到列表项与详情、容器不动；路由与限流=独立路径族 + 独立桶。
  2026-12-26 第二次 AskUserQuestion 批准闸门：「按照你的建议来」= 按 tasks 顺序 1.1 起逐项开工；
  同题要求助手自行启动本机 MySQL 以恢复接口测试基座）

# Proposal: add-post-list-stats-pagination

## Why（为什么现在做）

帖子（`posts`，V5）至今只有两个读面：首页 `hotPosts` 区块（home R4，固定 topN、无翻页）与
`GET /api/v1/posts/{id}` 详情（home R5）。也就是说**社区帖没有列表端点**——`/posts` 前端也只有
`[id]` 一条路由。刚交付的参与面（V14 `comments`/`post_votes`/`post_favorites`，community R6–R11）
让"这条帖有多少评论/点赞/收藏"第一次变成可回答的问题，但它现在**只能在点进详情后才知道**：
列表侧要判断"哪条帖值得点"必须逐帖打详情，一屏 20 条就是 20 枪，直接撞 `contentReadLimiter`
120/min 的桶。同时既有分页只有 offset：`Paging`（community 三读面共用）与 `PostService` 都是
`page/size` + `LIMIT/OFFSET`，深翻时 OffsetIterator 要扫过并丢弃前 N 行，且并发新帖会让同一条
在相邻两页各出现一次或一次都不出现。

## What Changes（改什么）

- 新端点 `GET /api/v1/posts`（匿名可读，只出非 `offline` 帖，排序 `publishedAt DESC, id DESC`），
  列表项在既有帖列表投影（`postId/title/excerpt/publishedAt`）之上**追加三个实时计数**：
  `commentCount`（顶层未删评论，与 community R7 列表逐条件同口径）、`upCount`（`value='up'` 票数，
  同 R9）、`favoriteCount`（`post_favorites` 行数，同 R10）。字段名沿用后端既有口径，不新起
  `upVoteCount`/`bookmarkCount` 两名；id 键沿用既有两处列表投影的 `postId`（不是详情的 `id`）。
- **排序键对需求原词的唯一偏离**：需求写的是「基于 `createdAt`」的游标，但现库 12 行 `posts` 的
  `createdAt` **全是同一刻**（`2026-12-24 04:00:00.000` 批量种子）、只有 `publishedAt` 在逐行递变。
  以 `createdAt` 排序，顺序实际全由 `id` 决定，而列表显示的日期是 `publishedAt`，两者不同向＝
  看起来乱序。经裁决改 `publishedAt`（guides 列表同判例）。
- **游标分页（基于时间列 + id 破平位）**：`?cursor=<opaque>&size=N` 返回该位置之后的下一页，响应回
  `nextCursor`（到底为 `null`）。游标**复用仓库既有机制**（HMAC-SHA256 签名 + 规范 base64url 校验 +
  15min 过期 + 绑定槽，坏游标码 `INVALID_CURSOR` 早已登记）；本 change 顺手把这份已经漂成两份逐字
  重复的机制提到 `common/CursorService`，guides 与 qa 一起收敛（payload 逐字节兼容，不作废在途游标）。
- **offset 分页继续兼容**：`?page=N&size=M` 与既有三读面同形（`page` 从 1 起、非法值走
  `VALIDATION_FAILED`）；本端点 `size` 默认 20、**上限钳到 100**（既有分页面维持 50 不动）。
- 计数取数走**按页批量聚合**（`WHERE postId IN (...) GROUP BY postId` 各一条），不逐行发 SQL。
- BFF 登记 `GET /api/bff/posts`（`auth: false`，游客可达），浏览器侧可达；后端与 DB **零迁移**。

## 非目标（明确不做什么）

- **`articles` 列表（`/api/v1/articles`，`PostListResponse` 字面所属）本期不加计数。**
  `comments`/`post_votes`/`post_favorites` 的 `postId` 外键全部指向 `posts`（V13/V14 DDL 已取证），
  对 `articles`（V12）计数恒为 0；让它有意义要先建 articles 版参与面表与三套读写端点，
  属独立 change（已在 `openspec/changes/README.md` 登记为后续项）。
- 不做前端 `/posts` 列表页、不改首页 `hotPosts` 区块的形状与缓存（含它那份静态 `replyCount`）。
- 列表项不含 `replyCount`（V5 静态种子列，与实时 `commentCount` 并排等于让读者挑一个错的去读）、
  不含 `downCount`、不含 `authorType`（既有两处列表投影都没有它）、不含 `bodyMd` 全文（给
  `excerpt`）、不含"我是否收藏/我投了什么"（个人态仍只在 `GET /posts/{id}/engagement`，R10.4）。
- 不把游标推广到评论/回复/我的收藏三个既有分页；不改 `Paging` 的 50 上限语义。
- 不改 guides 与 qa 的**行为**：`common/CursorService` 是纯搬位（五段 payload 结构不变、同绑定下
  签出的串逐字节相同），两侧既有用例一字不改保持全绿即证明；`specs/guides` 与 `specs/qa` 无 delta。
- 不加 `posts` 的 `(status,publishedAt)` 索引（那是 V15 迁移；今天 12 行 filesort 无感，触发条件
  登记在 design），也不动 `posts.replyCount` 那类既有静态列。
- 不引入新错误码、新限流桶、新配置项、新依赖、新表或新列。

## 影响面

- 受影响 specs/capability：`specs/community`（ADDED R12 帖子列表读面）；`specs/home`、`specs/auth`、
  `specs/guides`、`specs/qa` 零改动（详情 R5、限流桶、`POST_NOT_FOUND` 形状、游标行为条款都不动）。
- 受影响代码/系统：
  - `backend/.../common/CursorService`（新增，由 `guides/GuideCursorService` 与 `qa/ChatCursorService`
    两份逐字重复合并而来，两个不透明绑定槽）＋ 两处调用点改名（`GuidesService`、`ChatHistoryService`）
    ＋ `GuideCursorTest` 搬为 `common/CursorServiceTest`，删掉原两类（净减约 200 行重复）；
  - `backend/.../community/`：新增 `PostsFeedController`/`PostsFeedService`/`PostsFeedResponse`，
    `CommentRepository`/`VoteRepository`/`FavoriteRepository` 各加一个 `IN + GROUP BY` 批量聚合，
    `Paging` 加一个可传上限的重载；
  - `config/SecurityConfig`：`PERMIT_ALL_GET` 增 `"/api/v1/posts"`——现有 `"/api/v1/posts/*"` 按
    Ant 语义**匹配不到零尾段的** `"/api/v1/posts"`，漏登记就是 401；
  - 契约门 `ResponseShapeWhitelistTest` 键集 + `contract.snapshot.json`（paths/operations 各 +1）；
  - `frontend/src/app/api/bff/posts/route.ts` 新增 + `frontend/tests/posts-feed-bff.test.ts`。
  **DB 无迁移**：`posts` 列集零变化，三聚合已取证走 `idx_comment_post(postId,createdAt)`、
  `idx_vote_post(postId)`、`fk_fav_post(postId)`（InnoDB 为外键自建）。
- 风险与回滚：① 计数口径若与详情不一致就会出现"列表说 3 条、详情说 2 条"→ 计数一律**复用
  community 服务的同一份谓词**（同 `home/PostsController` 的既有纪律），并有 S12.2 对照场景钉住；
  ② 游标不是自造格式而是复用既有实现，坏/过期/跨面复用一个码 400 `INVALID_CURSOR`（不外抛 500、
  不降级成第一页——静默回第一页会让客户端以为翻到底）；③ 端点回滚 = 摘掉 `GET /api/v1/posts` 的
  BFF 与安全项登记，既有端点零牵连；游标搬位回滚 = 恢复原两类与原调用点，因 payload 逐字节兼容，
  回滚同样不会作废在途游标。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-25 指令"提交并实现"；期间两次裁决：
      排序/游标键改用 `publishedAt`、游标机制提到 `common/CursorService` 并让 guides 与 qa 一起收敛）

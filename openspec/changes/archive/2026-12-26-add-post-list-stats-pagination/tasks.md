# Tasks: add-post-list-stats-pagination

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 零迁移、零新错误码、零新配置、零新依赖（`CURSOR_SECRET` 与 `INVALID_CURSOR` 均已在册）。

## 1. 游标机制收敛到 common/CursorService（design D3.1，行为零变化）

- [x] 1.1 先在 `guides/GuideCursorTest` 里临时加一条**黄金串**用例并跑出真值：用固定入参
      `create("CN-BJ","history", 2026-12-20T10:11:12.345, "guide-1", exp=1893456000000)` 打印旧实现
      产出的游标串，把该串连同"逐字节兼容"的断言写进新测试文件
      `backend/src/test/.../common/CursorServiceTest.java`（四条搬位用例：往返、过期、绑定、篡改
      + 黄金串 + 跨槽复用） — 验证：`mvn test -Dtest=CursorServiceTest` 红（`common.CursorService` 不存在）
- [x] 1.2 实现 `common/CursorService`：五段 payload `绑定A \u0001 绑定B \u0001 排序键毫秒 \u0001
      行 id \u0001 过期毫秒`、HMAC-SHA256、规范 base64url 校验、常数时间签名比较、15min TTL、
      包内 `create(...,expMillis)` 测试钩子、`CursorPoint(LocalDateTime sortKey, String id)`；
      吃既有 `app.cursor-secret` — 验证：1.1 全绿（含黄金串逐字节相等）
- [x] 1.3 收敛 guides：`GuidesService` 构造参数与 `parse(...)` 调用点改用 `CursorService`
      （`p.publishedAt()` → `p.sortKey()`），删除 `GuideCursorService` 与 `GuideCursorTest`
      — 验证：`mvn test -Dtest='Guide*'` 全绿、`grep -r GuideCursorService backend/src` 零命中
- [x] 1.4 收敛 qa：`ChatHistoryService` 两处调用点改用 `CursorService`（两槽传 `userId`/`stream`），
      删除 `ChatCursorService` — 验证：`mvn test -Dtest='Chat*'` 全绿（**用例一字不改**即零行为变化）

## 2. 分页参数与批量聚合

- [x] 2.1 先写红测试（同包包内单测 `community/PagingTest`）：`of(page,size,maxSize)` 在
      `maxSize=100` 下 `size=500→100`、`size=0`/`size=abc`/`page=0` 各落 `VALIDATION_FAILED` 且
      `fieldErrors[].field` 为 `size`/`size`/`page`；旧签名 `of(page,size)` 仍钳 50
      — 验证：`mvn test -Dtest=PagingTest` 红
- [x] 2.2 实现 `Paging.of(String,String,int maxSize)` 重载（旧签名委托到新值 50，类注释补一句
      "100 只有帖子列表读面在用"） — 验证：2.1 绿 + `CommentTest`/`FavoriteTest` 的分页用例不动仍绿
- [x] 2.3 先写红测试（并入 3.1 的 `PostsFeedTest` 聚合断言，或先建 `community/FeedAggregateTest`
      包内单测）：`CommentRepository`/`VoteRepository`/`FavoriteRepository` 各新增
      `IN (:ids) GROUP BY postId` 批量聚合，无记录的 id 在返回 map 里**缺席**（补 0 由服务层负责）
      — 验证：红
- [x] 2.4 实现三个批量聚合查询，并把与单帖版共用的谓词字面量抽成常量供两处引用
      （`parentCommentId IS NULL AND deletedAt IS NULL`、`value = 'up'`）
      — 验证：2.3 绿 + `CommentTest`/`VoteTest`/`EngagementTest` 全绿（单帖口径未漂）

## 3. 列表端点与契约门

- [x] 3.1 先写红测试 `backend/src/test/.../community/PostsFeedTest.java`（MockMvc，匿名）：
      S12.1 游客首屏 200 + 容器五键 + 项七键（`postId` 不是 `id`）；S12.2 三计数与
      `GET /api/v1/posts/{id}` 逐字段对照；S12.3 offline 剔除且 `total` 同步；S12.4 游标页与
      `page=2` 页 `postId` 序列逐项相同且与首页无交集（含**构造两行同 `publishedAt`** 的撞值破平）；
      S12.5 到底 `nextCursor=null`、空页 200；S12.6 篡改/非规范编码/过期/跨面复用四成因同一
      400 `INVALID_CURSOR`（过期走服务层注入的 exp，集成层等不了 15min）；S12.7 `cursor`+`page`
      同给以 cursor 为准且 `page=null`；S12.8 `size=500→100` 与三类非法值分流
      — 验证：`mvn test -Dtest=PostsFeedTest` 红（404：无 handler）
      — 验证 2026-12-25 红态 8 例（见 3.3 取证）；2026-12-26 MySQL 恢复后复跑 8/8 绿。
- [ ] 3.2 实现 `community/PostsFeedService`：主查询 + keyset WHERE（绑 `LocalDateTime` 对象，
      **不得用 `java.sql.Timestamp`**，guides 有踩坑案）+ `COUNT(*)` + 三聚合补 0 +
      `Paging.of(page,size,100)` + `CursorService.create("posts","",publishedAt,id)`；
      实现 `PostsFeedController`（`contentReadLimiter` 同桶、`Cache-Control: public, max-age=0,
      s-maxage=60`）与 `PostsFeedResponse`（封套 + `Data(Integer page 可空, ..., String nextCursor)`、
      `@JsonPropertyOrder` 钉键序） — 验证：3.1 全绿
      — 验证 2026-12-26：MySQL 恢复后 `mvn test -Dtest=PostsFeedTest` 8/8 绿。
- [x] 3.3 `SecurityConfig.PERMIT_ALL_GET` 增列 `"/api/v1/posts"` — 验证：3.1 的游客 200 用例
      在加行前必 401（先注释掉自证一次），加行后绿；`config` 包既有安全用例全绿
      — 部分取证 2026-12-25：3.1 的红态（handler 尚未实现、安全项尚未登记那次实跑）8 例**全部**落在
      401 `AUTH_REQUIRED` 而非 404，即"零尾段路径被 `anyRequest().authenticated()` 兜住、漏登记即游客 401"
      已由那次红态天然取证，无须再注释一行自证；2026-12-26 MySQL 恢复后 `SecurityConfig` 第 70 行
      `"/api/v1/posts"` 在册，`PostsFeedTest` 游客 200 用例复跑绿。
- [x] 3.4 契约门：`contract/ResponseShapeWhitelistTest` 钉住列表项**七键**与容器**五键**精确键集
      （多键少键都红）；重生成 `backend/src/test/resources/openapi/contract.snapshot.json`
      — 验证：`mvn test -Dtest='contract.*'` 全绿且快照 diff 只有 paths/operations 各 +1
      — 偏离登记 2026-12-26：springdoc 按**类简名**建模型，`PostsFeedResponse` 的内嵌
      `Page`/`Data` 与 `CommentResponse` 的同名内嵌类在 `/v3/api-docs` 里**撞名合并**——快照门实测把三方
      （评论分页两处 + 本列表）并成一个 `Page`、其 `data` 指向评论项 `Data`，三个端点文档形全错，
      `operationId list_3→list_4` 顺移。运行时序列化无恙（键序仍由 `@JsonPropertyOrder` 钉住），
      只有契约文档层被咬。修法：给 `PostsFeedResponse.{Page,Data,Item}` 加 `@Schema(name=…)`
      钉为 `PostsFeedPage/PostsFeedData/PostsFeedItem` 三个唯一简名，快照重生成后原撞名消除、
      评论两处 `data` 复原 `PageResultData`、本端点独立成型。`contract.*` 复跑全绿。

## 4. 前端 BFF

- [x] 4.1 先写红测试 `frontend/tests/posts-feed-bff.test.ts`：`GET /api/bff/posts` 登记为
      `auth:false`（游客可达、不带凭据也打上游）、零尾段路径映射到 `/api/v1/posts`、
      `page`/`size`/`cursor` 查询串**原样透传**（含 cursor 里的 `.` 与 base64url 字符不被改写）、
      后端 400/429 封套与 `Retry-After` 穿透 — 验证：`npm run test -- posts-feed-bff` 红
- [x] 4.2 建 `frontend/src/app/api/bff/posts/route.ts`（复用 `forward`），`frontend/src/lib/posts.ts`
      补 `PostFeedItem`/`PostFeedPage` 类型与 `fetchPostsFeed(page,size,cursor)` 纯函数
      — 验证：4.1 绿 + `npm run typecheck` + `npm run test` + `npx next build` 全绿
      — 验证 2026-12-25：**红态**`npx vitest run posts` → 2 files failed（`posts-feed-bff.test.ts` 模块不存在；
      `posts.test.ts` 内 `postsFeedQuery`/`fetchPostsFeed` 各 3 例 `is not a function`）。实现后同命令 23/23 绿；
      `npm run test` 18 files / 208 例全绿；`npm run typecheck` 零错；`npx next build` 路由表新增
      `ƒ /api/bff/posts`，与 `/api/bff/posts/[id]/{comments,engagement,favorite,vote}` 四条并存不冲突。
      偏离登记：`fetchPostsFeed` 拆出一个可测的纯函数 `postsFeedQuery`（拼串）+ 一个 fetch 包装，
      这样"cursor 存在即不发 page"能被纯函数用例钉住，而不必替 fetch 再造一层 stub。

## 9. 收尾

- [x] 9.1 登记核对：`openspec/specs/error-codes.md` 的 `INVALID_CURSOR` 行补适用面
      （"帖子列表 R12 亦复用；游标机制已提 `common/CursorService`"）；确认**无新码无新桶无新配置**；
      `openspec/specs/database-conventions.md` 等若被引用需同步 — 验证：文档内引用路径全部存在
      — 验证 2026-12-26：`error-codes.md:25` 行已在册（三面共用 + 四成因同一码同一文案，
      来源 change 含本 change，见 commit `9a1177f`）；本 change 零迁移零新桶零新配置，
      唯一新登记即该行适用面；`database-conventions.md` 未被引用（零迁移），无须同步。
- [x] 9.2 `sh scripts/check.sh` 全绿（结构门 + mvn test + tsc + vitest）
      — 验证 2026-12-26：`RESULT: PASS`（exit 0）；后端全量 surefire 合计 **320 跑 / 0 败 / 5 skip**
      （报告时间戳与本次运行对齐），tsc 零错、vitest 全绿；本次含 3.4 的 `@Schema(name=…)` 撞名修复。
- [x] 9.3 活体取证（**先征询用户再起服务**）：起 dev，取①浏览器/curl 打 `/api/bff/posts` 首页与
      `nextCursor` 续页，与 `?page=2` 逐条同序；②手改游标尾字符 → 400 `INVALID_CURSOR` 封套；
      ③`?size=500` 实回 100；④无凭据游客 200（证明安全项已登记）；⑤三计数与详情页对照一致
      — 验证：证据写进本文件对应条目下，取证数据复原
      — 取证 2026-12-26（用户批准后 `sh scripts/dev.sh` 起 8090+3000，全部经 :3000 BFF curl、零凭据）：
      ① `?size=5` 首页 `page=1/size=5/total=12`、容器五键 `list,total,page,size,nextCursor`、
      项七键 `postId,title,excerpt,publishedAt,commentCount,upCount,favoriteCount`；`nextCursor` 续页
      `page=null`、ids `…06..10` 与 `?page=2` **逐位相同**且与首页**零交集**；`cursor`+`page` 同给
      → `page=null`（游标优先，S12.7 活体版）；② 尾字符改 `X` → `400 {"code":"INVALID_CURSOR",
      "message":"Cursor is invalid or expired."}`（经 BFF 封套原样）；③ `?size=500` 实回 `size=100`、
      12 条一页拉全且 `nextCursor=null`（到底）；④ 无 Cookie 游客 200；⑤ 首测三计数全 0 证据太弱，
      **补非零对照**：临时注册 `feedcheck@example.com`（经写门 `x-bff-client: 1`）发 1 评论 +
      1 👍 + 1 收藏 → 列表项 `1/1/1` 与详情 `GET /api/v1/posts/{id}` `commentCount=1, upCount=1`
      一致（详情无 `favoriteCount` 键，收藏以 `POST favorite 201` 与列表计数互证）；
      **数据复原**：comments/post_votes/post_favorites/refresh_tokens/users 五表按外键序删净，
      复核 `users_left=0`、列表计数回 `0/0/0`；dev 服务取证后已停
- [ ] 9.4 三方对照（spec ↔ 测试 ↔ 实现）与自审；`openspec/changes/README.md` 从"进行中"移入
      "已归档"、`openspec/specs/community/spec.md` 合入 R12、目录移入
      `openspec/changes/archive/<date>-add-post-list-stats-pagination/`、两个 README 索引同步
      — 验证：复跑 `sh scripts/check.sh` 全绿 + 全仓无残留旧路径引用
- [ ] 9.5 提交（提案与实现可分两个 commit；提交前确认工作区内**未提交**的
      `add-community-engagement` 后端改动处置方式已问过用户）

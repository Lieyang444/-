# Tasks: add-community-engagement

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。**须先获用户在 proposal.md「批准」处勾选，方可进入实现。**
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 本期**后端 only**：前端 `posts/[id]` 页、BFF 路由、双语字典均不在本清单内（proposal 非目标）。

## 1. 数据层（V14：ALTER comments + 两张关系表）

- [ ] 1.1 先写 `SchemaMigrationTest` 的 V14 断言（版本清单加 `"14"`；`comments` 新增 `parentCommentId:char(36):YES` / `deletedAt:datetime(3):YES`、`fk_comment_parent`、`idx_comment_parent` 且**既有七列零变化**；`post_votes` 逐列（`value:enum('up','down'):NO`、复合 PK、`idx_vote_post`、两条 FK 违例）；`post_favorites` 逐列 + `idx_fav_user` + 复合 PK 重复撞键）——验证：`mvn -q -B -Dtest=SchemaMigrationTest test` 红（列/表不存在）
- [ ] 1.2 写 `V14__community_engagement.sql`（见 design.md DDL 全文）——验证：1.1 转绿；`comments` 原七列列集与索引不受影响（同测覆盖）
- [ ] 1.3 `support/AbstractIntegrationTest` 清表补 `DELETE FROM post_votes` / `DELETE FROM post_favorites`（置于 `comments` 之前）——验证：既有全部测试仍绿（无残留行导致的串扰）

## 2. 评论读写（R6–R8）

- [ ] 2.1 先写 `CommentTest`（发顶层 201 且 `parentCommentId` 为 null / 发回复 201 且父体归属校验 / 顶层分页 `{list,total,page,size}` 排序 `createdAt ASC` / 回复分页 / 软删 204 后不再出现在顶层列表但回复仍可读 / 非作者删 → 403 `FORBIDDEN` / 删不存在或已删 → 404 `COMMENT_NOT_FOUND` / `content` 空·超 2000 码点·非字符串 → 400 `VALIDATION_FAILED`(field=content) / `parentCommentId` 不存在·跨帖·指向已删 → 400(field=parentCommentId) / 白名单外字段 → `UNKNOWN_FIELD` / 坏 JSON 与非对象 → `MALFORMED_REQUEST` / 帖子三态（offline·不存在·非法 id）→ 404 `POST_NOT_FOUND` 字节同形 / 未登录 POST → 401）——验证：`mvn -q -B -Dtest=CommentTest test` 红
- [ ] 2.2 `CommentEntity extends BaseEntity`（`postId`/`userId`/`content`→列 `bodyMd`/`parentCommentId`/`deletedAt`/`verified`）+ `CommentRepository`（顶层分页、回复分页、按帖计数）——验证：2.1 转绿
- [ ] 2.3 `CommentService` + `CommentController` 四条路由（GET 评论 / POST 评论 / GET 回复 / DELETE 评论）；删除走 `deletedAt` 打戳而非物理删；`CommentController` 的 GET 两条进 `SecurityConfig.PERMIT_ALL_GET`——验证：游客可读评论列表与回复、写侧无 token 401
- [ ] 2.4 `comment-per-min` 桶（userId 键，默认 10）+ `RateLimitConfig`/`application.yml` 登记；`CommentRateLimitTest` 一条（`@TestPropertySource` 覆盖阈值为 2 → 第 3 次 429 `RATE_LIMITED` + `Retry-After`，被拒不落库）——验证：该测试绿

## 3. 投票与收藏（R9–R10）

- [ ] 3.1 先写 `VoteTest`（`PUT {value:"up"}` 200 `{value:"up"}` / 再 `PUT {value:"down"}` → 同用户仍**只有 1 行**且 `value=down`（互斥切换）/ `DELETE` 204 / 未投过 `DELETE` 仍 204（幂等）/ 未登录 401 / `value` 非 `up|down` 与缺失 → 400 `VALIDATION_FAILED`(field=value) / 非对象 → `MALFORMED_REQUEST` / 白名单外字段 → `UNKNOWN_FIELD` / 帖子三态 → 404 `POST_NOT_FOUND`）——验证：`mvn -q -B -Dtest=VoteTest test` 红
- [ ] 3.2 `PostVoteEntity`（`@IdClass` 复合 PK，**不继承 BaseEntity**，见 D12）+ Repository（upsert 用 `INSERT ... ON DUPLICATE KEY UPDATE value=VALUES(value)` 原生 SQL + 按帖 `COUNT GROUP BY value`）+ `VoteController`（PUT/DELETE）——验证：3.1 转绿；并发同用户不产生第二行（唯一 PK 断言一条）
- [ ] 3.3 先写 `FavoriteTest`（首次 201 `alreadyFavorited:false` / 重复 200 `alreadyFavorited:true` 且不增行 / `DELETE` 204 / 未收藏 `DELETE` 仍 204 / `GET /users/me/favorites` 分页且**剔除 offline 帖**且 `total` 与列表同 JOIN 口径 / 未登录三端点 401）——验证：`mvn -q -B -Dtest=FavoriteTest test` 红
- [ ] 3.4 `PostFavoriteEntity` + Repository + `FavoriteController`（POST/DELETE/GET me favorites，投影 `{postId,title,excerpt,replyCount,publishedAt,favoritedAt}` 复用 home 热帖流字段口径）——验证：3.3 转绿
- [ ] 3.5 `engagement-per-min` 桶（userId 键，默认 60，覆盖 vote+favorite 两写面）+ 一条 429 测试——验证：该测试绿

## 4. 详情聚合与"我的状态"（home R5 改 + R10）

- [ ] 4.1 先写断言：`GET /api/v1/posts/{id}` 键集在原七个之上**恰增** `commentCount`/`upCount`/`downCount`（三个实时数，与 `replyCount` 静态值可不等，D4），且三态 404 仍字节同形（home S5.2 不回归）——验证：`HomeFeedTest` 相关例转红
- [ ] 4.2 `home/PostsController` 补三段计数查询（走 `idx_comment_post` / `idx_vote_post`；顶层未删评论数、`value` 分组计数）——验证：4.1 转绿，`HomeCacheTest`/`HomeStaleTest` 不回归
- [ ] 4.3 `GET /posts/{id}/engagement` → `{myVote:"up"|"down"|null, favorited:boolean}`（登录；未登录 401）——验证：`EngagementTest` 红→绿
- [ ] 4.4 契约门同步：`ResponseShapeWhitelistTest` 钉评论投影 / `{list,total,page,size}` / `{value}` / `{alreadyFavorited}` / `{myVote,favorited}` 精确键集；重生成 `openapi/contract.snapshot.json` 并**人工核对**新 operations 的 security 块（匿名 GET 无、Bearer 有）——验证：契约套件全绿

## 9. 收尾

- [ ] 9.1 `openspec/specs/error-codes.md` 登记 `COMMENT_NOT_FOUND`（404）[no-test]
- [ ] 9.2 `scripts/check.sh` 全绿
- [ ] 9.3 按 `skills/requesting-code-review/` 自检一遍 diff
- [ ] 9.4 [no-test] 活体取证（起服务前征询）：dev 库 `flyway_schema_history` 到 14 + `information_schema` 逐列核验 ALTER 结果；curl 全链路（发帖评论→回复→顶层分页→软删→投票互斥切换→撤回→收藏幂等→我的列表→详情三数变化）
- [ ] 9.5 归档：deltas 合入 `specs/community`（MODIFIED R4 + ADDED R6–R10）与 `specs/home`（MODIFIED R5），目录移入 `archive/`（见 openspec/AGENTS.md）；`changes/README.md` 与 `specs/README.md` 同步登记

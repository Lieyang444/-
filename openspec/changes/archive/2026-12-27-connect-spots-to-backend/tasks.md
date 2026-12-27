# Tasks: connect-spots-to-backend

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 `[no-test]` 并说明理由。
> 验证入口：`sh scripts/check.sh`（唯一"绿"标准，后端 `mvn test` 需本机 MySQL 3306）。

## 1. 后端数据层与投影

- [x] 1.1 新增 `backend/src/main/resources/db/migration/V22__attraction_engagement.sql`（两表、真外键、复合 PK、软删位与索引，见 design D4）；在 `SchemaMigrationTest` 先写表形/外键断言（红）再落 SQL（绿） — 验证：`cd backend && mvn -B -q -Dtest=SchemaMigrationTest test`
      红态 `FlywayException: No migrations found after version 21`；首版 SQL 因自引用/双向 FK 顺序触发 MySQL 3780，改为后加外键并清 test 库失败迁移记录后转绿；`SchemaMigrationTest` 覆盖版本号 `"22"`、两表列形、5 个真 FK 违例与软删/审核位。
- [x] 1.2 `GuidesService` 列表/详情投影补 `tags: string[]`：先扩展 `GuidesQueryTest` / `ResponseShapeWhitelistTest` 键集断言（红），再实现一次批量查询与详情单条查询（绿，零 N+1） — 验证：`cd backend && mvn -B -q -Dtest=GuidesQueryTest,ResponseShapeWhitelistTest test`
      列表按当前页 slug 一次批量查 `attraction_tags JOIN tags ORDER BY t.slug`，详情单条查；`tags` 钉在 `cityCode` 之后，键序断言同步至 `AttractionRelationsTest` / `ResponseShapeWhitelistTest`。

## 2. 后端景点参与面（TDD 红→绿）

- [x] 2.1 新建 `backend/src/main/java/com/myfirstproject/backend/spotengagement/` 的服务与 DTO 基座：`AttractionEngagementService`（景点存在性/计数/判定序/限流复用，见 design D5/D8）；先写 `AttractionEngagementTest` 红态再实现 — 验证：`mvn -B -q -Dtest=AttractionEngagementTest test`
      服务复用 `contentReadLimiter`/`comment-per-min`/`engagement-per-min` 与 `BodyFields`/`Paging`，判定序 `429 → 413 → MALFORMED → UNKNOWN_FIELD → 404 景点 → 字段校验 → 作者门 → 软删三态`；三套测试类 `AttractionEngagementTest`/`AttractionFavoriteTest`/`AttractionCommentTest` 全绿。
- [x] 2.2 收藏端点 `GET/POST/DELETE /api/v1/attractions/{slug}/favorite` + `GET /api/v1/attractions/{slug}/engagement`：先写 `AttractionFavoriteTest` 红态（201/200 幂等/204、游客 `favorited=false`、未知 slug 404 同形）再实现 — 验证：`mvn -B -q -Dtest=AttractionFavoriteTest test`
      实测 201 首次 / 200 `{alreadyFavorited:true}` / 204 取消；`GET /favorite` 仅作后端查态端点，不进 BFF 登记；条件 201 端点同时显式申报 200 与 201（springdoc 3.3.1 成功码双申报）。
- [x] 2.3 评论端点 `GET/POST /api/v1/attractions/{slug}/comments`、`GET .../comments/{commentId}/replies`、`DELETE /api/v1/attraction-comments/{commentId}`：先写 `AttractionCommentTest` 红态（顶层分页、回复按需、软删三态、非作者 403、跨景点评论 404、限流 429）再实现 — 验证：`mvn -B -q -Dtest=AttractionCommentTest test`
      顶层仅未删顶层按 `createdAt ASC, id ASC` 返回 `CommentDto`，回复按需；软删顶层连带计入 `commentCount` 排除，既有回复仍可从回复面读取（与 `specs/articles` R4 同口径）。
- [x] 2.4 `SecurityConfig.PERMIT_ALL_GET` 补三条多尾段读面（design 接口表），并补匿名/鉴权矩阵断言（红→绿） — 验证：`mvn -B -q -Dtest=OpenApiContractTest test` 中 `bearerAccessJwt` 安全要求逐条核对
      逐条登记 `/api/v1/attractions/*/engagement`、`/api/v1/attractions/*/comments`、`/api/v1/attractions/*/comments/*/replies`；写侧不列，由 `AUTH_REQUIRED` 入口点兜底。

## 3. 后端契约门与文档登记

- [x] 3.1 `ResponseShapeWhitelistTest` 补新端点精确键集与列表/详情 `tags` 键；重生成 `contract.snapshot.json`，以**结构化差集**核对既有路径/方法/状态码未被抹掉（springdoc 3.3.1 成功码双申报） — 验证：`cd backend && mvn -B -q test`，快照差集无既有删除
      快照 `paths 58→63`、`operations 79→89`、消失操作 0、既有操作状态码变化 0；`operationId` 漂移以显式命名消除；白名单钉住 `{favorited,commentCount,favoriteCount}`、`{alreadyFavorited}`、评论三键与分页四键。
- [x] 3.2 `docs/error-codes.md` 仅按实际产生方更新涉及码的"产生方"列，确认顶层错误码零新增；`openspec/specs/guides` 的 R1/R2 投影登记留到归档步骤 — 验证：`git diff -- docs/error-codes.md` 无新增码行
      仅改 6 行既有码的「产生方」列（`FORBIDDEN`/`ATTRACTION_NOT_FOUND`/`PAYLOAD_TOO_LARGE`/`COMMENT_NOT_FOUND`/`RATE_LIMITED`/`AUTH_REQUIRED` 等）；`openspec/specs/error-codes.md` 同步，顶层错误码 0 新增。

## 4. 前端纯函数、词典与真实数据源（TDD 红→绿）

- [x] 4.1 重写 `frontend/src/lib/spots.ts`（`Spot` 对齐真实 DTO、`SpotSort` 改两轨、`getSpotBySlug`、`sortSpots` 以 `slug` 破平、`stepGalleryIndex` 保留）；重写 `tests/spots.test.ts` 与 `tests/spot-detail.test.ts` 为真实 DTO 断言（红）→ 实现（绿）；删除 `lib/mockSpots.ts`、`lib/mockSpotEngagement.ts` — 验证：`cd frontend && npm test --silent`
      新增 `spotFromListDto`/`spotFromDetailDto` 单源映射、真实 `REAL_SPOT_TAGS` 10 slug、排序 `publishedAt-desc|name-asc`；`spots.test.ts` 7 例、`spot-detail.test.ts` 5 例全绿，两个 mock 文件已删。
- [x] 4.2 词典换键：`lib/copy/en.ts` 与 `zh.ts` 删除 8 个 mock `spot.tag.*` 与 `rating`/`mockNotice` 键，补 10 个真实 `spot.tag.*`（`landmarks/temples/palaces/museums/parks/oldtown/family/art/views/shopping`）、`spots.subtitle`/`spotDetail.openHoursTable.*`/`spotDetail.stale` 等；`tests/copy.test.ts` 增补同键断言 — 验证：`npm test --silent` + `npm run --silent typecheck`
      `zh.ts` 的 `Record<CopyKey,string>` 编译期强制 en/zh 同键，`copy.test.ts` 3/3。
- [x] 4.3 新建 `frontend/src/lib/spotApi.ts`（`spotFavoriteAdapter`、`spotCommentAdapter`、`fetchSpotEngagement`）与 `tests/spot-api.test.ts`（红→绿）：构造 BFF 路径、解封套、错误码透传、游客态 — 验证：`npm test --silent`
      `tests/spot-api.test.ts` 5 例覆盖路径构造、收藏两态、评论分页/发布/回复/删除与游客读；后端扁平 JSON 不经 `parseResponse`。
- [x] 4.4 新增 5 组 BFF 路由登记（`app/api/bff/attractions/[slug]/{engagement,favorite,comments,comments/[commentId]/replies}` 与 `app/api/bff/attraction-comments/[commentId]`），在 `tests/engagement-bff.test.ts` 增补路径/auth/write 断言（红→绿） — 验证：`npm test --silent`
      `engagement-bff.test.ts` 由 23 例扩至 29 例，1:1 `forward` 零业务；写门 `x-bff-client: 1` 与匿名 401 均覆盖。

## 5. 前端页面与共享组件接线

- [x] 5.1 共享三组件 `BookmarkButton`/`CommentSection`/`CommentForm` 新增可选 `tracking?: "post" | "spot" | "off"`（默认 `adapter ? "off" : "post"`，见 design D6）；`docs/tracking-events.md` 登记 `spot_favorite`/`spot_comment_post`/`spot_comment_reply`/`spot_comment_delete` — 验证：`npm run --silent typecheck` + `npm test --silent`
      三组件 diff 仅新增 `tracking?` 与按域选事件名；未传时原 `post_*` 调用逐字保留，`lib/track.ts` 新增 4 事件并登记文档。
- [x] 5.2 `app/spots/page.tsx` 改为 `force-dynamic` RSC 经 `serverFetch` 翻完 `/api/v1/attractions` 游标页，映射为 `Spot[]` 交 `SpotList`；`SpotList`/`SpotCard` 去评分、改默认 `publishedAt-desc`、保留城市 chips + 6/批无限滚动与 `generation` 守卫；空结果/上游失败给引导态 — 验证：`npm run --silent typecheck` + `npm run --silent build`
      生产构建 `ƒ /spots`（动态）；上游失败时 `unavailable` 引导态，卡片无评分角标、无 `CN-*` 裸码外显。
- [x] 5.3 `app/spots/[id]/page.tsx` 改为 RSC 经 `serverFetch` 读 `/api/v1/attractions/{slug}`，映射详情为 `Spot`（去示例数据角标、开放时间表格、description 简介、stale 提示），404/未知 → `notFound()`；`SpotGallery` 接真实 `images` — 验证：`npm run --silent typecheck` + `npm run --silent build`
      活体探针发现 `[id]` 动态段的 params 键为 `id` 而非 `slug`，修正解构 `const { id: slug } = await params`；`/spots/the-forbidden-city` 200 含 3 张真实图集与真实 tags，`/spots/does-not-exist` 404。
- [x] 5.4 `SpotEngagement` 改为真实会话岛：`fetchMe()` + `fetchSpotEngagement(slug)`、`needAuth` → `/login?next=/spots/{slug}`、真实 adapter 与 `tracking="spot"` — 验证：`npm run --silent typecheck` + `npm run --silent build`
      RSC 只传可序列化 `slug`/`commentCount`；客户端岛在挂载后并发拉会话与参与面计数，游客写操作跳登录且零写请求。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（含后端全量 `mvn test`、前端 `typecheck`、`vitest`）
      修复 5.3 的 params 键后复跑 **exit 0 / `RESULT: PASS`**（111.4s，第 3 节仅 `connect-spots-to-backend`，第 4 节三项 `[ok]`）；`next-env.d.ts` 构建副产品已恢复。
- [x] 9.2 最小面 SSR 活体探针（`next start` + `curl`，用完即停）：`/spots` 200 且渲染真实数据、无评分/`CN-BJ` 裸码；`/spots/the-forbidden-city` 200 且含真实图集与 tags；`/spots/does-not-exist` 404；`/api/bff/attractions/...` 匿名/登录读与写门按登记返回
      后端 `:8090` + 前端 `:3000` 活体实测：`/spots` 200/27251B（6 张真实卡片、无评分/示例数据角标、`CN-BJ` 仅存于 RSC props 不外显）；`/spots/the-forbidden-city` 200/14577B（4 个 `<img>`＝主图+3 缩略图、`landmarks/museums/palaces`、08:30 开放时间表、门票/地址/Overview）；`/spots/does-not-exist` 404；BFF 匿名三读 200、缺写门头 403 `BFF_CLIENT_REQUIRED`、匿名写 401 `AUTH_REQUIRED`；登录态全链路 201 首次收藏→200 幂等→201 顶层评论→201 回复→204 软删→204 取消收藏，`engagement` 计数随动；探针用户与 V22 行已清净（`ac_left=0 af_left=0 probe_users_left=0`）。两个临时服务已用 TaskStop 停止。
- [x] 9.3 按 `skills/requesting-code-review/` 自检 diff（零新增依赖、既有 `/posts`/`/articles`/`/attractions` 零回归）
      `package.json`/`package-lock.json`/`pom.xml` 零改动；30 个已跟踪文件（`+1267/−475`）＋ 8 组新文件；`SecurityConfig` 仅追加 3 条多尾段公开读；三个共享组件 diff 仅 `tracking?` 与埋点域选择，原调用逐字保留；后端全量 `mvn test` 与契约快照差集（消失操作 0、既有状态码变化 0）确认既有路由零回归。按护栏不自动跑浏览器 E2E。
- [x] 9.4 归档：deltas 合入 `specs/spots` 与 `specs/guides`，目录移入 `changes/archive/2026-12-27-connect-spots-to-backend/`，同步两份 README；两笔提交（实现 + 文档归档）
      `specs/spots` 按 R1–R5/R7 整块替换、R6 不动、追加 R8/R9（9 Requirement / 20 Scenario）；`specs/guides` R1 S1.1 与 R2 S2.1 补 `tags` 投影；归档后 `sh scripts/check.sh` → `RESULT: PASS` 且打印 `(无进行中 change)`；实现与文档归档分两笔提交。

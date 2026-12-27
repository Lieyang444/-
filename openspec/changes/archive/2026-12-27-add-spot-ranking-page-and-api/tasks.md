# Tasks: add-spot-ranking-page-and-api

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 `[no-test]` 并说明理由。
> 验证入口：`sh scripts/check.sh`（唯一"绿"标准，后端 `mvn test` 需本机 MySQL 3306；dev 种子验证需 main profile）。

## 1. 数据层：V23 rating 列与 V24 种子（TDD 红→绿）

- [x] 1.1 `SchemaMigrationTest` 先增 V23 `attractions.rating DECIMAL(2,1) NULL` 与索引存在性断言（红）；新增 `db/migration/V23__attraction_rating.sql` 与 `db/seed/V24__seed_attraction_ratings.sql`（35 条 published slug 确定性评分 4.1–4.9，main profile 专属），转绿 — 验证：`mvn -B -q -Dtest=SchemaMigrationTest test`
      红态 2 处失败（applied 缺 `"23"`、rating 列查询 EmptyResultDataAccess）；修正边界断言 `10.0`（DECIMAL(2,1) 上限 9.9）后 `SchemaMigrationTest` 20/20 绿。dev 库 main profile 实跑 V23/V24，`SELECT COUNT(*) FROM wanderchina.attractions WHERE rating IS NOT NULL` = 35；test profile 仅跑 V23。

## 2. 后端：公开 GET /api/spots/ranking 与契约门（TDD 红→绿）

- [x] 2.1 新增 `SpotRankingTest`（继承 `AbstractIntegrationTest`）写红态断言：三榜排序/八键投影、`top` 边界、未知 query 字段、匿名 200、空态诚实；新增 `spotranking/SpotRankingService.java`、`SpotRankingController.java` 与 `SecurityConfig.PERMIT_ALL_GET` 登记 `"/api/spots/ranking"`，转绿 — 验证：`mvn -B -q -Dtest=SpotRankingTest test`
      红态 4/4 为 401 `AUTH_REQUIRED`；绿态 `SpotRankingTest` 4/4（heat 近 7 天 UTC 窗口 PV 与窗口外/draft 排除、rating 真列与非 NULL/非 published 排除、bookmark 0 收藏空态与实时聚合、type/top 必填与越界/未知字段）。判定序 `429(contentReadLimiter) → UNKNOWN_FIELD → VALIDATION_FAILED(type|top) → 三榜 SQL`；顶层错误码零新增。
- [x] 2.2 契约门同步：重生成 `contract.snapshot.json` 并做结构化差集核对（既有路径/方法/状态码零丢失）；`ResponseShapeWhitelistTest` 钉住 `{type,top,items}` 与八键行；端点 `@ApiResponse` 显式申报 200/400/429 — 验证：`mvn -B -q -Dtest=OpenApiContractSnapshotTest,ResponseShapeWhitelistTest,OpenApiContractTest test`
      `OpenApiConfig.API_PREFIX` 由 `/api/v1/` 放宽至 `/api/` 使公开 `/api/spots/ranking` 同样走响应形状校正与 429 申报；结构化差集 `paths 63→64`、`operations 86→87`、新增 `('/api/spots/ranking','get')` 且响应 `{200,400,429}`、消失操作 0、既有状态码变化 0、快照仅 +55 行零删除；`ResponseShapeWhitelistTest` 新增三榜容器三键/行八键精确断言。

## 3. 前端：纯函数、双语文案与 /spots/ranking 页面（TDD 红→绿）

- [x] 3.1 新增 `frontend/tests/spot-ranking.test.ts`（红）与 `frontend/src/lib/spotRanking.ts`、`copy/{en,zh}.ts` 的 `spotsRanking.*` 键（绿）：`RANKING_TYPES`、`parseRankingType`、`rankingTop`、`spotRankingHref`、`rankTone`（1/2/3=金/银/铜，其余 null）、`formatMetric` — 验证：`cd frontend && npm test --silent && npm run --silent typecheck`
      红态缺模块 `../src/lib/spotRanking`；绿态 `tests/spot-ranking.test.ts` 6/6、`tests/copy.test.ts` 3/3（en/zh 键集一致）。
- [x] 3.2 新增 `SpotRankingTabs.tsx`、`app/spots/ranking/page.tsx` 与 `ranking.module.css`：三 Tab `<Link>` 切换（URL `?type=` 驱动 RSC `serverFetch` 调 `GET /api/spots/ranking?type={type}&top={top}`）、排名序号 + 封面图 + 名称 + 城市 + 对应数据、前三金银铜高亮、整行跳 `/spots/{slug}`、A1 首帧 `FALLBACK` 与空态/不可用提示 — 验证：`cd frontend && npm run --silent typecheck && npm run --silent build`
      `tsc --noEmit` 通过；`npm run build` 路由表出现 `ƒ /spots/ranking`；`next-env.d.ts` 构建副产品已还原。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（后端全量 `mvn test`、前端 `typecheck` / `vitest`）— 验证：`sh scripts/check.sh` → `RESULT: PASS`（115.2s，第 3 节列出 proposal+tasks，第 4 节三项 `[ok]`）。
- [x] 9.2 dev 活体探针：`:8090` 后端 + `:3000` 前端，验证 `GET /api/spots/ranking` 三 `type` 与 `/spots/ranking?type=heat|rating|bookmark` 页面 HTML（排名、金银铜 class、详情链接）；用毕停两服务，探针数据清净
      dev 库 V23/V24 已落、35 条评分；`heat` Top3 `views7d=4/2/2`（the-forbidden-city 居首）、`rating` Top3 `4.9`（chen-clan-ancestral-hall 居首）、`bookmark` 0 收藏诚实 `items: []`。前端三 Tab 均 200，Tab 文案 `Popular/Top rated/Most saved` 齐全、`aria-current="page"` 随 `type` 切换，gold/silver/bronze class 各恰 1 个对应 rank 1/2/3，指标本地化正确，详情链接 `/spots/chen-clan-ancestral-hall` 200，非法 `type=cold` 展示不可用提示。两临时服务已停。
- [x] 9.3 自检 diff（既有契约零丢失、零新增顶层错误码、`home`/`spot` 既有行为零回归、三方对照 spec↔TS↔DTO）
      `openspec/specs/error-codes.md` 与 `openspec/specs/` 实现期零改动；`home` 四键投影与 `spot:ranking:{type}` 缓存代码零改动；后端 SQL 全部参数化（LIMIT ?），无硬编码凭据与调试残留；快照 +55 行零删除。
- [x] 9.4 归档：delta 合入 `specs/spots`（ADDED R10/R11 + MODIFIED R1），目录移入 `changes/archive/2026-12-27-add-spot-ranking-page-and-api/`，同步两份 README；归档后复跑 `sh scripts/check.sh` 确认 `(无进行中 change)`；实现与文档分两笔提交

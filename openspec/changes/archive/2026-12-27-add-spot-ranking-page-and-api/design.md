# Design: add-spot-ranking-page-and-api

## D1 总体链路与裁决落地

```
/spots/ranking?type=rating         (Next RSC, searchParams.type)
  └─ serverFetch GET /api/spots/ranking?type={type}&top=10
       ├─ SecurityConfig.PERMIT_ALL_GET 放行（匿名可读）+ contentReadLimiter
       └─ SpotRankingService.ranking(type, top)
            ├─ heat     → page_view_stats 近 7 天 SUM(pv) + published attractions
            ├─ rating   → attractions.rating（V23 真实列，非 NULL）
            └─ bookmark → attraction_favorites COUNT(*)（V22 表实时聚合）
```

- Tab 切换为 `<Link href="/spots/ranking?type=...">` 驱动的 Next 客户端导航，RSC 按新 `searchParams.type` 重新取数；因此无需 BFF、无需 CORS，也不产生客户端直连 `:8090` 的跨域问题。
- URL 是榜单类型的唯一真源；非法 `type` 由服务端裁决为 400，页面侧退化到默认 `heat` 展示并注明暂不可用，不静默伪造。

## D2 后端数据与接口形状

- V23（`db/migration`）：`ALTER TABLE attractions ADD COLUMN rating DECIMAL(2,1) NULL COMMENT 'Editorial score 1.0-5.0' AFTER coverUrl, ADD KEY idx_attr_rating (status, rating DESC);`。可空列对 draft/offline 与测试库零影响。
- V24（`db/seed`，仅 main profile）：按 35 条 published slug 逐个 `UPDATE ... SET rating = <4.1..4.9>`，评分确定性分布且与 `nameEn` 次序不完全同序，使 `rating` 榜与 `heat` 榜 visibly 不同；不新建评分表、不引入审核流。
- `GET /api/spots/ranking?type={type}&top={top}`：
  - `type` 必填，白名单 `heat|rating|bookmark`；`top` 可省默认 10，整数 1..20；未知 query 字段 → 400 `UNKNOWN_FIELD`，非法取值 → 400 `VALIDATION_FAILED`（`fieldErrors` 定位 `type`/`top`）；匿名/登录按 IP/sub 走 `contentReadLimiter`，超限 429 `RATE_LIMITED`。顶层错误码零新增。
  - 200 响应恰四键 `{type, top, items}`；每项恰八键 `{rank, slug, nameEn, nameZh, cityCode, coverUrl, metricType, metricValue}`：
    - `heat`：`metricType="views7d"`，`metricValue` 为近 7 天 UTC 窗口 `SUM(pv)`（整数），排序 `views7d DESC, nameEn ASC, slug ASC`；
    - `rating`：`metricType="rating"`，`metricValue` 为 `rating` 数值（字符串化小数按 JSON 数字输出），排序 `rating DESC, nameEn ASC, slug ASC`；
    - `bookmark`：`metricType="favoriteCount"`，`metricValue` 为 `attraction_favorites` 行数（整数），排序 `favoriteCount DESC, nameEn ASC, slug ASC`。
  - 三榜均只取 `a.status='published'`；`heat` 无 PV 行、`bookmark` 无收藏、`rating` 无评分时返回 `items: []`（诚实空态，不按发布时间或名称兜底凑数）。
  - **与 home S3.1 的关系**：首页 `hotAttractions` 继续只投 `{attractionId, slug, nameEn, cityCode}`、不外泄 `pv7`；本端点为显式公开热度榜，`views7d` 是其排序依据与「对应数据」，不含任何用户身份数据。两条读面独立，各自契约门分别钉住。
- 缓存裁决：本端点不接 Redis，也不写 `spot:ranking:*` key。既有 `RankingCacheService.getRanking/evict`、`SpotService.getRanking`、5 分钟 TTL 与 admin 四处 `evict("heat")` 逐字不变；新端点数据始终实时，避免首页四键缓存与新榜单八键缓存互相污染。

## D3 前端形状与 A1 词典

- `lib/spotRanking.ts`：`RANKING_TYPES = ["heat","rating","bookmark"]`、`parseRankingType(raw)`（非法→`null`）、`rankingTop(raw)`（默认 10，钳至 1..20）、`spotRankingHref(type, top)`、`rankTone(rank)`（1→`gold`、2→`silver`、3→`bronze`、其余→`null`）、`formatMetric(item, locale)`（按 `metricType` 查 `spotsRanking.metric.*` 并插值）。颜色仅由前端 `rank` 决定，API 不返回展示样式（A1）。
- `SpotRankingTabs.tsx`（`"use client"`）：只收可序列化 `type`/`top`/`items`/`unavailable`；三个 Tab 为 `<Link>`，当前项 `aria-current="page"`；每行外层 `<Link href="/spots/{slug}">` 覆盖排名徽章、封面（空时纸白占位）、`nameZh ?? nameEn` + `nameEn`、`city.{cityCode}` 词典映射与本地化指标。locale 首帧恒 `FALLBACK`、挂载后 `detectLocale()`（与 `SpotList` 同法，防 SSR 水合失配）。
- `app/spots/ranking/page.tsx`：`export const dynamic = "force-dynamic"`，读 `await searchParams`，`parseRankingType` 非法时按 `heat` 请求并把 `unavailable=true`（不静默篡改 URL）；`serverFetch<SpotRankingDto>` 直连后端；上游异常时渲染空态提示，不白屏。
- `copy/{en,zh}.ts` 新增 `spotsRanking.*` 键（en 为主、zh 键集一致）：`eyebrow`、`title`、`subtitle`、`tab.heat`、`tab.rating`、`tab.bookmark`、`metric.views7d`、`metric.rating`、`metric.favoriteCount`、`rank`、`empty`、`unavailable`、`backToSpots`。

## D4 测试与契约门

- 后端集成测试 `SpotRankingTest`（继承 `AbstractIntegrationTest`）：三榜排序/投影/空态、`top` 与 `type` 校验、未知字段、匿名 200、错误码零新增；`SchemaMigrationTest` 同步 V23 列断言。
- 契约门：`OpenApiContractSnapshotTest` 重生成 `contract.snapshot.json` 并做结构化差集核对（既有路径、方法、状态码零丢失，仅新增 `/api/spots/ranking` 200/400/429）；`ResponseShapeWhitelistTest` 钉住 `{type,top,items}` 与八键行。
- 前端单测 `tests/spot-ranking.test.ts` 覆盖纯函数、Top3 色阶、指标本地化与词 Key；`tests/copy.test.ts` 继续守 en/zh 键集一致；JSX 层由 `tsc --noEmit` 与 `npm run build` 守。

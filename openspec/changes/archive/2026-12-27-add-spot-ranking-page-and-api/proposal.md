# Proposal: add-spot-ranking-page-and-api

## Why（为什么现在做）

用户要求「为景点排行榜做前端页面」：在 `/spots/ranking` 提供热门(`heat`) / 高分(`rating`) / 收藏(`bookmark`) 三 Tab 榜单，每行展示排名序号 + 封面图 + 名称 + 城市 + 对应数据，前三名金银铜色高亮，点击跳转景点详情页，数据调 `GET /api/spots/ranking?type={type}&top={top}`。

当前仓库没有该页面，也没有 `/api/spots/ranking`：`attractions` 表无 `rating` 列；现存热门榜只藏在 `/api/v1/home/sections` 的 `hotAttractions` 区块里（近 7 天 PV，公开四键且刻意不含 `pv7`），拿不到封面与分数；V22 的 `attraction_favorites` 表已建但 dev 库 0 行，尚无按景点聚合的收藏榜。用户已就两处关键分歧裁决：**高分榜由后端新增 `rating` 列与种子**，**接口落点为后端新增公开 `GET /api/spots/ranking`**（不借 `/api/v1/home/sections`、不改 BFF）。

## What Changes（改什么）

- 后端 V23 给 `attractions` 加 `rating DECIMAL(2,1) NULL` 与 `(status, rating DESC)` 索引；V24 在 main profile 种子通道按 35 条 published slug 回填确定性评分（1.0–5.0）。test profile 仅跑 V23，接口测试自种评分与收藏，不依赖 dev 种子。
- 后端新增公开只读 `GET /api/spots/ranking?type={heat|rating|bookmark}&top={1..20}`：`SecurityConfig.PERMIT_ALL_GET` 登记，复用 `contentReadLimiter`，顶层错误码零新增；响应 `{type, top, items:[{rank, slug, nameEn, nameZh, cityCode, coverUrl, metricType, metricValue}]}`。
- 前端新增 `frontend/src/app/spots/ranking/page.tsx`（RSC `serverFetch` 按 `searchParams.type` 直连后端 `GET /api/spots/ranking?type={type}&top={top}`）+ `SpotRankingTabs` 客户端展示组件 + `ranking.module.css`：三 Tab 链接切换、排名序号、封面、中英文名、本地化城市、对应数据（近 7 日浏览量 / 评分 / 收藏数）、`rank ≤ 3` 金银铜高亮、每行 `<Link href="/spots/{slug}">` 跳详情；A1 双语词典同步。
- `specs/spots` 合入 ADDED R10（排行榜端点）/ R11（排行榜页面），并 MODIFIED R1 澄清 `rating` 现为真实后端列、仅排行榜消费，仍禁止从其他指标派生假评分。

## 非目标（明确不做什么）

- 不改 `/spots` 列表卡片与 `/spots/[id]` 详情页的字段与视觉（不往列表卡片加评分角标）；不改 `/api/v1/home/sections` 的 `hotAttractions` 四键投影与 `pv7` 不外泄口径（home S3.1/S3.2 逐字不变）。
- 不新增 BFF 路由或 CORS 配置：前端与 `/spots` 同法，RSC `serverFetch` 直连后端，Tab 切换走 Next 客户端导航触发 RSC 取数。
- 不扩展既有 Redis 排行榜缓存（`spot:ranking:{type}` 与 TTL 300s / `evict` 语义原样保留）：本端点为独立读面，避免污染首页四键缓存；若后续需要共享缓存另开 change。
- 不开放评分/收藏的管理写接口；`rating` 本期仅由种子维护，收藏数由 V22 `attraction_favorites` 实时聚合；收藏榜在 0 收藏时诚实返回 `items: []`，不造假。
- 不做前端浏览器 E2E 自动执行（`harness/guardrails.md`）。

## 影响面

- 受影响 specs/capability：`specs/spots`（ADDED R10/R11，MODIFIED R1）；`specs/home` 零改动。
- 受影响代码/系统：`db/migration/V23__attraction_rating.sql`、`db/seed/V24__seed_attraction_ratings.sql`、`SecurityConfig.java`、新增 `spotranking/` 后端包、契约快照与白名单测试；前端 `lib/spotRanking.ts`、`copy/{en,zh}.ts`、新组件与页面及单测。
- 风险与回滚：V23 为可空列 + 新索引，对既有写路径零破坏；V24 仅更新 dev 种子。回滚时移除新端点登记与新页面即可，Drop column 需另立 migration（不做破坏性回滚）。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

# Proposal: connect-spots-to-backend

## Why（为什么现在做）

`/spots` 与 `/spots/[id]` 目前完全跑在 `frontend/src/lib/mockSpots.ts`（15 条离线假数据）与 `mockSpotEngagement.ts`（按 spot id 隔离的内存态）上：刷新即丢收藏和评论，卡片上的评分、8 个标签 slug、中文简介、字符串开放时间在真实后端都不存在，旅游景点的收藏与评论无法持久化，也未接入登录态与埋点。用户 2026-12-27 明确要求「接入真实后端」，并裁决：①参与面也接真后端；②前端对齐真实 DTO（后端不加 rating 等新列）；③参与面新建景点专属表 V22（不搞多态 owner、不借关联帖）。

真实后端已有 34 条 `attractions`（8 城全覆盖）、`/api/v1/attractions` 列表、`/api/v1/attractions/{slug}` 详情、`/api/v1/tags` 10 个真实标签及每条 3 张真实图集（`V17`），但列表/详情投影未输出 `tags`，且只有 `posts` / `articles` 两套参与面表，外键分别钉死 `posts` / `articles`（V20 已给出同形先例与不可复用论证）。

## What Changes（改什么）

- 列表与详情改读真实后端（RSC 经 `serverFetch` 走 `/api/v1/attractions*`，BFF 层已有 `/api/bff/attractions` 并补参与面 1:1 登记），删除 `mockSpots.ts` 与 `mockSpotEngagement.ts` 运行时依赖。
- `Spot` 接口对齐真实 DTO：去 `rating` / `summaryZh` / 字符串 `openHours`，改 `slug`、`tags: string[]`（`/api/v1/tags` 的 10 个真实 slug）、`description`、`openHours: {day,open,close}[] | null`、`coverUrl: string | null`、`stale`；评分排序改为 `publishedAt-desc | name-asc`；卡片去评分角标、详情页开放时间改结构化表格；双语词典同步换键。
- 后端列表卡片与详情投影补 `tags`（批量查询，零 N+1），契约快照与 `ResponseShapeWhitelistTest` 同步。
- **V22** 新建 `attraction_comments` + `attraction_favorites`（真外键指向 `attractions(id)` / `users(id)`，复合 PK `(userId, attractionId)`，软删 + 自引用回复，顶层错误码零新增），新增景点参与面端点与 `SecurityConfig.PERMIT_ALL_GET` 读面放行。
- `SpotEngagement` 客户端岛改用真实会话（`fetchMe`）＋真实 BFF adapter，复用 `BookmarkButton` / `CommentSection` / `CommentForm`，新增 `spot_*` 埋点；游客写入口跳 `/login?next=/spots/{slug}`；既有 `/posts/[id]`、`/articles/[id]`、`/attractions/[slug]` 行为零回归。

## 非目标（明确不做什么）

- 不新增 `rating` 列、评分回填或任何派生"假评分"；不把 `/spots` 合并进 `/attractions`，两路由继续并存。
- 不做景点维度投票（`VoteButtons`）：`/spots/[slug]` 只有收藏与评论，故 V22 不建 `attraction_votes`。
- 不做内容审核对接（A4 上线一票否决项照旧登记：含公开 UGC 的景点评论与 posts/articles 一样，审核未接线前不得公开生产部署）；不做"我的收藏"列表页、通知、管理端景点参与面编辑。
- 不改 BFF 令牌边界与 `server/bff.ts` 核心实现；不改既有 posts/articles 参与面端点、表与契约键集。

## 影响面

- 受影响 specs/capability：`specs/spots`（R1–R5、R7 整块替换；R6 图集不变；ADDED R8/R9）、`specs/guides`（R1 列表卡片与 R2 详情投影各 +`tags` 一键）、`specs/api-contract`（契约基线重生成，规则无变化）。
- 受影响代码/系统：
  - 后端：`V22__attraction_engagement.sql`、`GuidesService`、`SecurityConfig`、新增 `spotengagement` 包（控制器/服务/投影/限流复用）、`contract.snapshot.json`、`ResponseShapeWhitelistTest`、`OpenApiContractTest`、`SchemaMigrationTest`、`error-codes.md` 产生方列。
  - 前端：`lib/spots.ts`、`lib/copy/{en,zh}.ts`、新 `lib/spotApi.ts`、`components/SpotCard.tsx`、`SpotList.tsx`、`SpotGallery.tsx`（仅 locale 首帧口径沿用）、`SpotEngagement.tsx`、共享三组件 `tracking` 可选 prop、`app/spots/page.tsx`、`app/spots/[id]/page.tsx`、BFF 路由登记、词典与 `docs/tracking-events.md`；删 `mockSpots.ts`、`mockSpotEngagement.ts` 并重写 `tests/spots.test.ts` / `tests/spot-detail.test.ts`、新增 `tests/spot-api.test.ts`。
- 风险与回滚：
  - 后端读面 `tags` 投影与新增参与面端点会改变 OpenAPI 快照与白名单键集；按结构化差集逐条核对"既有端点状态码与既有键不丢"（springdoc 3.3.1 只要出现 `@ApiResponse` 就不再自动导出成功码，须显式双申报）。
  - 前端 RSC 改为实时读后端后 `/spots` 从 `○ (Static)` 变 `ƒ`；后端未启动时列表/详情会失败，按 `/attractions` 同款降级策略处理（列表空态、详情 404/错误兜底，不白屏）。
  - 回滚：按两笔提交分别回退实现与文档；V22 迁移未上线时不会产生孤儿表，dev 库已应用则由下一 change 处理（本 change 不做破坏性删表）。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

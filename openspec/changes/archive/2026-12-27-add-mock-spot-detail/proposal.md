# Proposal: add-mock-spot-detail

## Why（为什么现在做）

`add-mock-spot-list`（归档 2026-12-27）交付了 `/spots` 的 15 条 mock 景点与列表交互，
但卡片没有详情落点，只有一张封面图——用户要求「开发景点详情页」的三件事目前全缺：
① 多图轮播（gallery）② 两列布局的基础信息 ③ 复用现有评论与收藏组件。

仓库已有 `CommentSection` / `CommentForm` / `BookmarkButton` 三套成型的参与面 UI，
但它们硬连 `lib/engagement.ts` 的真实 BFF 接口（`/api/bff/posts/{postId}/...`）；
而 `/spots` 是纯 mock 数据、没有真实 `postId` 也没有登录态。
用户（2026-12-27）裁决复用方式＝**给既有组件加可选 mock 适配**：默认参数保持真实 BFF 行为不变，
仅当显式传入 `adapter` 时走本地内存态。这样真正复用同一套 UI 与状态机，
既不复制组件代码，也不破坏 `/posts/[id]` 与 `/articles/[id]` 的既有契约。

## What Changes（改什么）

- **`/spots/[id]` 详情页**（RSC，与 `/attractions/[slug]` 并存）：按 `id` 从 `mockSpots` 取数，
  未知 `id` → `notFound()`；主内容**两列布局**（左多图轮播、右基础信息面板），
  信息面板内再用**两列 `<dl>`** 呈现城市/评分/标签/开放时间/门票/地址/简介（移动单列）。
- **`Spot` 接口扩展**（`lib/spots.ts`）：补 `images: SpotImage[]`（每条 3 张，与既有
  `gallery.ts` 的 `{url, alt}` 同形）、`summaryZh`/`summaryEn`、`openHours`、
  `ticketPriceNote`、`addressEn`；`mockSpots.ts` 15 条假数据每条生成 3 张不同构图的
  本地 SVG data URI（延续离线可渲染约束），并补真实感基础信息。
- **`SpotGallery` 轮播组件**：主图＋上/下一张按钮＋缩略图条＋键盘左右键，索引循环，
  单图隐藏箭头；`stepGalleryIndex(current, total, delta)` 纯函数由 vitest 守。
- **既有参与面组件加可选 `adapter`**：
  - `lib/engagement.ts` 导出 `FavoriteAdapter`、`CommentAdapter` 两个接口（不改任何既有函数）
  - `BookmarkButton` 加 `adapter?: FavoriteAdapter`；`CommentSection` 与 `CommentForm` 加
    `adapter?: CommentAdapter`；不传时原样调 `setFavorite`/`fetchComments`/`postComment` 等，
    传 adapter 时改调 adapter 方法并跳过 `track()`（避免把 mock 的 spot id 混进 `post_*` 埋点）
  - 新增 `lib/mockSpotEngagement.ts`：按 spot id 隔离的内存态实现（收藏切换、顶层评论/回复、
    分页、删除），复用 `lib/engagement.ts` 的纯函数状态机（`appendPage`/`hasMore`/`removeComment`）
- **双语词典**：`spotDetail.*` 成对补进 `copy/{en,zh}.ts`；城市与标签继续复用 `city.CN-*` / `spot.tag.*`。
- **specs/spots**：MODIFIED R1（扩展数据形状）＋ ADDED R5/R6/R7。

## 非目标（明确不做什么）

- **不改 `/attractions/[slug]` 一行**：那是真后端攻略详情页，与本页并存。
- **不接后端、BFF、数据库、登录态**：mock 页用固定演示身份 `meId="mock-spot-viewer"`、
  `signedIn=true`、`onNeedAuth={() => {}}`，评论与收藏只活在浏览器内存，刷新即回到初始态；
  不发任何 `/api/bff/*` 请求，也不跳转登录页。
- **不做投票组件复用**：用户清单只有评论与收藏；`VoteButtons` 仍只服务帖子/文章。
- **不改变既有 BFF 行为与埋点表**：无新事件、无新端点、无新 npm 依赖。
- **不做地图与路线**：按 `project.md` A6，本期也不引 iframe 地图。

## 影响面

- 受影响 specs/capability：`specs/spots`（MODIFIED R1、ADDED R5/R6/R7）；`specs/community` 零改动
  （adapter 为纯前端可选扩展，既有 R11 行为与 Scenario 逐字不变）。
- 受影响代码/系统：
  - 新增 `frontend/src/lib/mockSpotEngagement.ts`、`frontend/src/components/SpotGallery.tsx`、
    `frontend/src/components/SpotEngagement.tsx`、`frontend/src/app/spots/[id]/page.tsx`、
    `frontend/src/app/spots/[id]/detail.module.css`、`frontend/tests/spot-detail.test.ts`
  - 改 `frontend/src/lib/spots.ts`、`frontend/src/lib/mockSpots.ts`、`frontend/src/lib/engagement.ts`、
    `frontend/src/components/{BookmarkButton,CommentSection,CommentForm}.tsx`、
    `frontend/src/lib/copy/{en,zh}.ts`
  - 后端、BFF、数据库、`/attractions`、`/posts/[id]`、`/articles/[id]` 页面代码 **零改动**
- 风险与回滚：
  - 共享组件改动的回归风险：三处都只在 `adapter !== undefined` 分支改调用与跳过 `track`，
    默认分支逐字保留；由既有 `engagement.test.ts` / `engagement-bff.test.ts` 与全量 `check.sh` 守。
  - 内存态刷新即失是 mock 先行的预期行为，UI 上用「示例数据」角标提示，不伪装成已持久化。
  - 回滚：新增文件集中在 `/spots/[id]` 与 `mockSpotEngagement`，共享组件删掉可选 prop 即回到原样。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现
      （2026-12-27 先裁决复用方式＝给既有评论/收藏组件加可选 mock 适配，
      随后明确指令「批准并实现」；按 tasks.md 顺序以 TDD 推进）

# Proposal: add-mock-spot-list

## Why（为什么现在做）

现有 `/attractions` 是 `add-attraction-guides` 交付的**攻略列表**：RSC 直连后端 `/api/v1/attractions`，
城市＋标签筛选、游标「加载更多」，列表项是纯文字链接（`GuideList.tsx:70-89`），而且后端
`specs/guides` R11 明确把排序白名单钉死为 `publishedAt|nameEn`、`sort=rating` 返回 400。
也就是说，brand 首页杂志化改版之后，全站仍没有一页能按"封面图 + 评分 + 城市 + 中英文名 + 标签"
展示景点、并按评分排序、滚动即加载的浏览页。

用户（2026-12-27）要**mock 先行**独立验证这条列表交互与视觉链路，且明确裁决落点为
**新建 `/spots` 路由**（与 `/attractions` 并存，不动既有后端契约与 guides 测试）。
先以本地 15 条假数据把数据形状、筛选/排序/卡片/无限滚动跑通，后续接真数据时只需替换
`mockSpots.ts` 一处数据源，不必在契约未定前牵动后端与 BFF。

## What Changes（改什么）

- **`Spot` TypeScript 接口**（`frontend/src/lib/spots.ts`）：字段覆盖卡片与交互所需——
  `id`、`nameZh`、`nameEn`、`cityCode`、`rating`、`coverUrl`、`tags`，并导出 `CityCode` / `SpotTag`
  稳定联合类型及筛选、排序、分页三组纯函数。
- **`mockSpots.ts`**（`frontend/src/lib/mockSpots.ts`）：15 条景点假数据，覆盖现有 8 个城市、
  评分 4.2–4.9、每条约 2–3 个标签；封面图用本地确定性 SVG data URI 生成（离线可渲染，
  `coverUrl` 保持普通 string，将来换真 URL 不改组件）。
- **`/spots` 列表页**：城市筛选（All＋8 城 chips）＋ 排序（评分高→低 / 评分低→高 / 英文名 A→Z）
  ＋ 响应式卡片网格 ＋ 无限滚动（`IntersectionObserver` 哨兵，每批 6 条；保留可见的
  「Load more」兜底按钮与「已加载全部」终态）。
- **卡片**：封面图＋评分＋城市位置＋中英文名＋标签，视觉沿用首页杂志化的
  纸白/墨黑/朱红与 Bodoni Moda / Archivo 字体（CSS Module 仅作用于 `/spots`）。
- **双语词典**：`spots.*` 与 `spot.tag.*` 成对补进 `frontend/src/lib/copy/{en,zh}.ts`；
  城市名复用既有 `city.CN-*` 键（A1：en 默认、zh 辅助，接口/数据只带稳定 code/slug）。
- **新能力 spec**：`specs/spots/spec.md`（首次成文，R1–R4）。

## 非目标（明确不做什么）

- **不改 `/attractions` 一行**：既有攻略列表、BFF 路由、后端 `/api/v1/attractions` 与
  `guides-bff.test.ts` / `specs/guides` 全部维持归档态；`/spots` 与它并存，互不引用。
- **不接后端、BFF、数据库**：无新端点、无 `apiFetch`、无迁移、无真实景点数据；
  本期全部从 `mockSpots.ts` 读，数据不持久化。
- **不做详情页**：卡片不要求点击跳详情（没有真实 slug/详情数据源，凭空造路由会制造假契约）；
  后续接真数据时再定详情链路。
- **不做 URL 参数同步、搜索、收藏/投票、标签筛选**：用户本次清单只有城市筛选与排序；
  URL 分享态与标签筛选留待接真数据时的 change。
- **不新增 npm 依赖**：SVG 封面与滚动观察均用浏览器/语言原生能力，不引图片库、
  虚拟滚动库或 jsdom/testing-library（见 design D2/D3）。

## 影响面

- 受影响 specs/capability：**全新 capability `specs/spots`**（ADDED R1–R4）；`specs/guides` 零改动。
- 受影响代码/系统：
  - 新增 `frontend/src/lib/spots.ts`、`frontend/src/lib/mockSpots.ts`、
    `frontend/src/components/SpotCard.tsx`、`frontend/src/components/SpotList.tsx`、
    `frontend/src/app/spots/page.tsx`、`frontend/src/app/spots/spots.module.css`、
    `frontend/tests/spots.test.ts`
  - 改 `frontend/src/lib/copy/en.ts`、`frontend/src/lib/copy/zh.ts`（新键成对）
  - 后端、BFF、数据库、既有组件 **零改动**
- 风险与回滚：
  - 全站 `scripts/check.sh` 中 `frontend: tsc --noEmit` 与 `vitest` 会覆盖新文件；
    vitest 无 DOM 环境，JSX 交互（IntersectionObserver、水合）由 typecheck＋代码审查＋人工浏览器验收兜底，
    不新增测试依赖（沿用 `archive/2026-12-25-add-post-engagement-ui` D2 判例）。
  - 回滚：全部新文件集中在 `/spots` 与 `lib/spots*`、词典追加键；删目录＋回退词典两处即净，
    不影响任何既有页面或契约测试。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现
      （2026-12-27 已裁决落点＝新建 `/spots` 路由、与 `/attractions` 并存）

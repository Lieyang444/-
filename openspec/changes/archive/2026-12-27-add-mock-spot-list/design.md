# Design: add-mock-spot-list

## 方案概述

在 `/spots` 新建一条完全本地、mock 驱动的景点浏览链路：`lib/spots.ts` 持有 `Spot` 类型与纯函数，
`lib/mockSpots.ts` 提供 15 条确定性假数据（含本地 SVG 封面），RSC 页面把数据交给客户端组件
`SpotList`，由它承载城市筛选、排序、卡片网格与 `IntersectionObserver` 无限滚动。
后端、BFF、数据库与既有 `/attractions` 一行不动；本期交付的是可独立验收的视图与数据形状，
后续接真数据时只替换数据源。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| D1 落点＝新建 `/spots` 路由 | 改造 `/attractions`；只做组件不挂路由 | 用户 2026-12-27 裁决。`specs/guides` R11 只许 `publishedAt\|nameEn` 排序（显式拒 `rating`），改造既有页会撕掉已归档契约与 `guides-bff` 测试；新路由并存可零风险验证 mock 交互，回滚是单点删目录 |
| D2 纯函数与 JSX 分层 | 全部逻辑塞进组件；引入 jsdom/testing-library 测组件 | 筛选/排序/分页都是纯函数，vitest 可直接钉边界（空结果、并列稳定序、末页不足一批）；vitest 无 DOM 环境，JSX 层由 `tsc --noEmit`＋人工浏览器验收守，不新增依赖（沿用 `add-post-engagement-ui` D2 判例） |
| D3 封面＝本地确定性 SVG data URI | 外部 Unsplash 图片 URL；仓库新增静态图片资产 | `project.md` Important Constraints 要求离线/弱网友好，不引入外部 SaaS 才能跑通的核心链路；SVG data URI 随 `mockSpots.ts` 生成、15 张视觉各异且必渲染，`<img src={spot.coverUrl}>` 与真 URL 同形，将来替换只需改 `coverUrl` 字符串 |
| D4 双语策略＝code/slug＋词典 | Spot 里塞 `cityZh/cityEn` 与 `tagZh/tagEn` | A1 规定 en 默认 / zh 辅助，UI 文案由词典按 code 映射；`cityCode` 直接复用现有 `city.CN-*` 键，`tags` 存稳定 slug 经 `spot.tag.*` 映射；只有景点实体名 `nameZh`/`nameEn` 属于数据本身，随 `Spot` 提供 |
| D5 无限滚动＝哨兵＋兜底按钮 | 仅滚动自动加载；仅「加载更多」按钮 | 纯 IntersectionObserver 在无 IO 环境/键盘导航下不可操作；保留可见的「Load more」按钮作可访问与失败兜底，二者共用同一个 `loadNext()` 幂等入口；筛选或排序变化即重置 `visibleCount=PAGE_SIZE`，哨兵回调带 generation 守卫防过期追加 |
| D6 水合安全＝locale 初值恒 `FALLBACK` | `useState(detectLocale)` | `lib/copy.ts` 与 `changes/README.md` 已登记该坑：SSR 无 `navigator` 得 en，客户端首帧若取 zh 会水合失配并让 React 重建子树、丢事件绑定。新代码一律初值 `FALLBACK`，`useEffect` 挂载后再升级 `detectLocale()` |

## 数据/接口形状

`frontend/src/lib/spots.ts`：

```ts
export const CITY_CODES = ["CN-BJ", "CN-SH", "CN-XA", "CN-CD", "CN-CQ", "CN-HZ", "CN-GZ", "CN-SZ"] as const;
export type CityCode = (typeof CITY_CODES)[number];

export const SPOT_TAGS = ["heritage", "nature", "museum", "architecture", "food", "scenic", "nightlife", "family"] as const;
export type SpotTag = (typeof SPOT_TAGS)[number];

export interface Spot {
  id: string;          // 稳定 slug，如 "great-wall"
  nameZh: string;      // 中文名（实体数据，非 UI 文案）
  nameEn: string;      // 英文名
  cityCode: CityCode;  // 城市位置，映射 city.CN-* 词典
  rating: number;      // 0–5，一位小数
  coverUrl: string;    // 封面图 URL；mock 期为本地 SVG data URI
  tags: SpotTag[];     // 标签稳定 slug，映射 spot.tag.* 词典
}

export type SpotSort = "rating-desc" | "rating-asc" | "name-asc";
export const SPOT_PAGE_SIZE = 6;

export function filterByCity(spots: readonly Spot[], city: CityCode | "ALL"): Spot[];
export function sortSpots(spots: readonly Spot[], sort: SpotSort): Spot[];
export function pageSpots(spots: readonly Spot[], visibleCount: number): Spot[];
export function citiesIn(spots: readonly Spot[]): CityCode[];
```

纯函数约束：均**不修改入参**（返回新数组）；`sortSpots` 用 `id` 作最终破平位，
保证同分/同名时顺序确定、翻页不跳位；`pageSpots` 对 `visibleCount <= 0` 返回 `[]`，
对超出长度返回全部。

`frontend/src/lib/mockSpots.ts`：导出 `export const mockSpots: Spot[]`，恰 15 条，
`id` 唯一、覆盖 `CITY_CODES` 全部 8 城（其中部分城市 2–3 条）、`rating ∈ [4.2, 4.9]`、
每条 2–3 个 `SpotTag`；封面由模块内私有 `svgCover(seed, cityCode)` 生成
`data:image/svg+xml;charset=utf-8,...`（纸白/墨黑/朱红三色＋按 seed 变化的几何构图），
不使用 `btoa`（避免 SSR/Node 与浏览器差异），用 `encodeURIComponent` 编码整段 SVG。

UI 状态（`SpotList.tsx`）：`city: CityCode | "ALL"`（初值 `"ALL"`）、
`sort: SpotSort`（初值 `"rating-desc"`）、`visibleCount: number`（初值 `6`）、
`locale: Locale`（初值 `FALLBACK`，`useEffect` 升级）。派生顺序恒为
`pageSpots(sortSpots(filterByCity(mockSpots, city), sort), visibleCount)`，
不另存一份派生列表，避免状态双源；`hasMore = visibleCount < filtered.length`。

## 新增依赖（如有）

无。`lucide-react` 已在依赖表内（可供图标复用，但本期封面/评分/标签用纯 CSS 与文本即可）。

## 边界与失败模式

- **筛选结果为空**：显示空态提示（按 locale 词典），哨兵与「Load more」按钮均不渲染；
  15 条假数据覆盖全部 8 城，故单城筛选正常不为空，空态仅在数据被替换后可达。
- **末页不足一批**：15 条按 6/6/3 分批；第三批后 `hasMore=false`，渲染「已加载全部」终态，
  IntersectionObserver 立即断开，不重复追加。
- **快速切换城市/排序**：切换时 `setVisibleCount(SPOT_PAGE_SIZE)`，并用递增 generation 计数
  让在途的哨兵回调失效，防止旧筛选条件的一批数据混进新结果。
- **SVG data URI 在 `<img>` 上加载失败**：`<img>` 自带背景色与 `alt={nameEn}`，
  失败时仍显示封面容器与替代文字，不出现破图图标影响网格对齐。
- **locale 水合**：见 D6，首帧恒 en；zh 浏览器挂载后升级为中文，不触发 hydration 失配。

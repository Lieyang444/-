# Design: add-mock-spot-detail

## 方案概述

在 `/spots/[id]` 新建一条 mock 驱动的详情页：RSC 按 `id` 从 `mockSpots` 取数并渲染两列布局
（左 `SpotGallery` 多图轮播、右两列基础信息 `<dl>`＋复用 `BookmarkButton` / `CommentSection`）。
复用方式是给三个既有参与面组件加**可选 `adapter` prop**：不传时逐字保持真实 BFF 调用，
传 `mockSpotEngagement` 时走按 spot id 隔离的内存态、跳过 `post_*` 埋点。
后端、BFF、数据库、`/attractions` 与帖子/文章详情页零改动。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| D1 复用方式＝可选 `adapter` prop | 直接挂既有组件；另写 mock 同款组件；全局 context 拦截 `apiFetch` | 用户 2026-12-27 裁决。直接挂会拿 spot id 打 `/api/bff/posts/{id}/*` 得 404；另写组件复制两套 UI 与状态机；context 隐式拦截影响面过大。可选 prop 让同一组件跑两种数据源，默认分支零行为变化，由既有 `engagement*.test.ts` 守回归 |
| D2 适配器接口放 `lib/engagement.ts` | 新建独立接口文件 | 与既有纯函数状态机同处一文件，`CommentDto`/`PageData` 直接复用，无需跨文件循环依赖；只新增两个 `export interface`，既有函数一字不改 |
| D3 轮播纯函数 `stepGalleryIndex` | 在组件里内联 `(i+1)%n` | vitest 无 DOM（沿用 `spots` D2 判例）；把循环/回退/空数组边界抽成纯函数钉住，JSX 只管渲染与事件 |
| D4 图集沿用 `{url, alt}` 形状 | 在 `Spot` 上加 `coverUrls: string[]` | 与既有 `lib/gallery.ts` 及后端 `attraction.images` 同形，将来接真数据无需改投影；15 条 mock 每条 3 张由 `svgCover(seed, cityCode, variant)` 生成，仍是离线 SVG data URI |
| D5 两列语义同时满足 | 只做页面两列或只做信息两列 | 主内容两列（左轮播右信息面板），信息面板内 `<dl>` 也两列键值，移动断点均收成单列；用户「基础信息展示（两列布局）」两种读法都成立 |
| D6 mock 演示身份与埋点 | 要求登录；照常发 `post_*` 埋点 | mock 先行不接认证与 BFF，固定 `meId="mock-spot-viewer"`、`signedIn=true`、`onNeedAuth={() => {}}`；三个共享组件在 `adapter !== undefined` 时跳过 `track()`，避免把 spot id 混进帖子域事件 |
| D7 adapter 的构造落点＝客户端包装件 `SpotEngagement` | 在 RSC 页面直接 `mockSpotEngagementFor` 并传 prop | **实现期 SSR 探针抓到**：RSC 不能把含方法的对象或 `onNeedAuth` 函数传给 Client Component（Next 报 `Functions cannot be passed directly to Client Components` → /spots/[id] 500）。改为 RSC 只传可序列化 `spotId` 给 `"use client"` 包装件，由它在 `useMemo` 内构造 adapter 并挂载两个共享组件；共享组件的可选 adapter 契约一字不变 |

## 数据/接口形状

`frontend/src/lib/spots.ts` 扩展：

```ts
export interface SpotImage { url: string; alt: string | null; }

export interface Spot {
  id: string;
  nameZh: string;
  nameEn: string;
  cityCode: CityCode;
  rating: number;
  coverUrl: string;      // 与 images[0].url 同值，列表卡片继续用
  images: SpotImage[];   // 详情页轮播，mock 期每条 3 张
  tags: SpotTag[];
  summaryZh: string;
  summaryEn: string;
  openHours: string;
  ticketPriceNote: string;
  addressEn: string;
}

export function getSpotById(spots: readonly Spot[], id: string): Spot | undefined;
export function stepGalleryIndex(current: number, total: number, delta: 1 | -1): number;
```

`stepGalleryIndex` 约束：`total <= 0` 返回 `-1`（无图 Sentinel）；否则
`((current + delta) % total + total) % total`，保证 0 处 `-1` → 末张、末张 `+1` → 0。

`frontend/src/lib/engagement.ts` 仅新增两个接口：

```ts
export interface FavoriteAdapter {
  setFavorite(favorited: boolean): Promise<boolean>;
}
export interface CommentAdapter {
  fetchComments(page: number, size?: number): Promise<PageData<CommentDto>>;
  fetchReplies(parentId: string, page?: number, size?: number): Promise<PageData<CommentDto>>;
  postComment(content: string, parentCommentId?: string | null): Promise<CommentDto>;
  deleteComment(id: string): Promise<void>;
}
```

`frontend/src/lib/mockSpotEngagement.ts`：
`export function mockSpotEngagementFor(spotId: string): { favorite: FavoriteAdapter; comments: CommentAdapter }`
——模块级 `Map<string, State>` 按 spot id 隔离，每个 state 含 `favorited`、`comments: CommentDto[]`、
递增序号 `seq`；种子评论 2 条顶层＋1 条回复（只给部分 spot，保证空态与线程态都能看到）。
新增评论 `authorId = "mock-spot-viewer"`、`createdAt/updatedAt` 用固定基准时间＋序号递增
（确定性、不依赖真实时钟），删除按 id 过滤（含其子回复），全部操作返回 `Promise` 以贴合组件现有 `await` 调用。

## 新增依赖（如有）

无。`lucide-react` 已在依赖表内（轮播箭头与收藏图标复用）。

## 边界与失败模式

- **未知 `id`**：`getSpotById` 返回 `undefined` → `notFound()`（Next 404），不渲染空壳。
- **图集为空或单图**：`total <= 1` 时不渲染箭头与缩略图条，仍渲染主图占位；`stepGalleryIndex` 对 `total <= 0` 返回 `-1`，组件据此不更新索引。
- **键盘操作**：轮播容器 `tabIndex={0}` 且 `onKeyDown` 处理 `ArrowLeft`/`ArrowRight`；按钮带 `aria-label`（本地化）。
- **筛选/首页回跳**：详情页「返回景点列表」用 `Link href="/spots"`，不恢复原筛选条件（URL 未同步，见 `spots` 非目标）。
- **内存态隔离与刷新**：不同 spot id 的收藏/评论互不串；刷新页面回到种子态，UI 用「示例数据」角标明示，不持久化、不假装成功写入后端。
- **共享组件回归**：三个组件中 `adapter === undefined` 的分支逐字不变；有 adapter 时跳过 `track()` 与 `apiFetch`，不发 BFF 请求。
- **RSC 序列化边界**：adapter 与 `onNeedAuth` 都是函数，只能在 Client Component 内构造与传递（design D7）；`/spots/[id]` 页面 RSC 只向 `SpotEngagement` 传字符串 `spotId`。

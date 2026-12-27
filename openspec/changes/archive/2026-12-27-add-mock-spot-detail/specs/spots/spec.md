# Spec Delta: spots

> R1 整块替换（扩展 `Spot` 数据形状，原 15 条与离线 SVG 口径全部保留）；R5–R7 新增（详情页）。
> `specs/community` 零改动——可选 adapter 为纯前端扩展，既有 R11 行为不变。

## MODIFIED Requirements

### Requirement: R1 `Spot` 接口与 15 条 mock 假数据 SHALL 自洽且离线可渲染
前端 SHALL 在 `frontend/src/lib/spots.ts` 定义 `Spot` 接口，字段含 `id`、`nameZh`、`nameEn`、
`cityCode`、`rating`、`coverUrl`、`images`、`tags`、`summaryZh`、`summaryEn`、`openHours`、
`ticketPriceNote`、`addressEn`；城市与标签 SHALL 用稳定 code/slug（`CityCode`、`SpotTag`）
而非内嵌 UI 文案（A1）。`images` 元素形状为 `{url, alt}`（与 `lib/gallery.ts` 同形），
且 `coverUrl` SHALL 等于 `images[0].url`。`frontend/src/lib/mockSpots.ts` SHALL 导出恰 **15** 条
`Spot` 记录，`id` 唯一、覆盖全部 8 个 `CityCode`、每条 `rating` 在 `[0,5]`、每条 `tags` 至少 1 个
合法 `SpotTag`、**每条 `images` 至少 3 张且 URL 互不相同**。所有封面与图集 URL SHALL 是可在离线环境
渲染的本地 SVG data URI，且 SHALL 保持普通字符串字段，使将来替换为真实 URL 时组件零改动。

#### Scenario: S1.1 假数据通过完整性校验
- **WHEN** 导入 `mockSpots` 并逐条校验
- **THEN** 数组长度为 15、15 个 `id` 互不重复、8 个 `CityCode` 全部至少出现一次、每条 `rating ∈ [0,5]`、每条 `tags` 非空且全部属于 `SPOT_TAGS`、每条 `images.length >= 3` 且 `coverUrl === images[0].url`、基础信息字段均为非空字符串

#### Scenario: S1.2 封面离线可渲染
- **WHEN** 在无网络环境以 `<img src={url}>` 渲染任一 `images` 项
- **THEN** URL 为合法 `data:image/svg+xml` 图像且 15×3 张封面内容互不相同；代码中 SHALL NOT 出现外部图片域名依赖

## ADDED Requirements

### Requirement: R5 详情页路由 SHALL 以两列布局呈现基础信息
系统 SHALL 提供 `/spots/[id]` 页面：按 `id` 从 `mockSpots` 查找，找不到 SHALL 返回 404（`notFound()`）。
页面主内容 SHALL 为两列布局（左轮播、右基础信息面板），基础信息面板内 SHALL 以两列 `<dl>`
呈现城市、评分、标签、开放时间、门票、地址与中英双语简介；窄屏 SHALL 收敛为单列。
城市与标签文案 SHALL 查既有 `city.CN-*` / `spot.tag.*` 词典，locale 首帧恒 `FALLBACK`，
挂载后再升级（不与 SSR 失配）。页面 SHALL 标注「示例数据」，不得暗示已持久化。

#### Scenario: S5.1 按 id 打开已有景点
- **WHEN** 访问 `/spots/{mockSpots[0].id}`
- **THEN** 200 且页面含其中英文名、本地化城市与标签、评分、开放时间、门票、地址与简介；主布局为两列、信息面板 `<dl>` 为两列

#### Scenario: S5.2 未知 id 返回 404
- **WHEN** 访问 `/spots/does-not-exist`
- **THEN** Next 404，不渲染空详情卡片

### Requirement: R6 图片轮播 SHALL 支持循环切换与键盘操作
`SpotGallery` SHALL 渲染 `images[0]` 为主图、全部图片为可点缩略图，提供上/下一张按钮与
`ArrowLeft`/`ArrowRight` 键盘操作；索引 SHALL 由纯函数 `stepGalleryIndex(current, total, delta)` 计算，
`total <= 0` 返回 `-1`，`total === 1` 时 SHALL NOT 渲染切换箭头；缩略图与主图 SHALL 反映同一当前索引。

#### Scenario: S6.1 首尾循环切换
- **WHEN** 在 3 张图上从索引 0 点上一张、从索引 2 点下一张
- **THEN** 分别落到索引 2 与 0；`stepGalleryIndex(0, 3, -1) === 2` 且 `stepGalleryIndex(2, 3, 1) === 0`

#### Scenario: S6.2 空图集与单图不炸
- **WHEN** `images` 为空或仅 1 张
- **THEN** `stepGalleryIndex(0, 0, 1) === -1`，单图时无切换箭头也无缩略图切换入口，主图仍正常占位

### Requirement: R7 评论与收藏组件 SHALL 通过可选 adapter 复用同一套 UI
`BookmarkButton`、`CommentSection`、`CommentForm` SHALL 增加可选 `adapter` prop：
未传时 SHALL 原样调用 `lib/engagement.ts` 的真实 BFF 函数并照常 `track()`（既有 `/posts/[id]`、
`/articles/[id]` 行为逐字不变）；传入时 SHALL 改调 adapter 完成收藏切换、评论读取/分页/回复/发布/删除，
且 SHALL NOT 发 `/api/bff/*` 请求、SHALL NOT 触发 `post_*` 域埋点。`mockSpotEngagement` SHALL
按 spot id 隔离内存态，并复用 `appendPage`/`hasMore`/`removeComment` 纯函数状态机。

#### Scenario: S7.1 mock 模式下收藏与评论可用且不打 BFF
- **WHEN** 在 `/spots/{id}` 点收藏、发一条顶层评论、展开线程发回复、删除自己的评论
- **THEN** UI 状态按本地内存态正确变化（`aria-pressed` 翻转、评论追加、回复挂进线程、删除后消失），网络面板 `/api/bff/*` 请求数为 0，`post_*` 埋点数为 0

#### Scenario: S7.2 既有帖子页零回归
- **WHEN** 不传 `adapter` 渲染 `BookmarkButton` / `CommentSection`
- **THEN** 仍调用真实 `setFavorite` / `fetchComments` / `postComment` / `deleteComment` 并照常 `track()`，与 `specs/community` R11 一致

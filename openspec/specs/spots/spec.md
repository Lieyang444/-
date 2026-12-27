# Capability: spots — 景点列表与详情页（真实后端，已生效行为）

> 合流自 archive/2026-12-27-add-mock-spot-list（R2–R4 初始骨架）、
> archive/2026-12-27-add-mock-spot-detail（R6 轮播）、
> archive/2026-12-27-connect-spots-to-backend（R1–R5/R7 整块替换 + ADDED R8/R9，design D1–D9）与
> archive/2026-12-27-add-spot-ranking-page-and-api（MODIFIED R1、ADDED R10 公开三榜端点与 R11 `/spots/ranking` 页面，design D1–D4）。
> 数据源为真实后端 `/api/v1/attractions`、`/api/v1/attractions/{slug}` 与 `/api/spots/ranking`（RSC `serverFetch`）；
> 参与面经真实 BFF 落到 V22 `attraction_comments`/`attraction_favorites`，`mockSpots` 与
> `mockSpotEngagement` 已移除；V23 给 `attractions` 加真实 `rating` 列、V24 main profile 种子回填，
> 首页 `hotAttractions` 四键投影与 `spot:ranking:{type}` 缓存语义不变。按 A4，景点评论在内容审核接线前不得公开生产部署。
> 测试锚点：`frontend/tests/spots.test.ts`（9 例）、`frontend/tests/spot-detail.test.ts`（2 例）、
> `frontend/tests/spot-api.test.ts`（5 例）、`frontend/tests/spot-ranking.test.ts`（6 例）、
> `frontend/tests/copy.test.ts`（3 例）、`backend` 的 `AttractionEngagementTest`/`AttractionFavoriteTest`/
> `AttractionCommentTest`/`SpotRankingTest`/`ResponseShapeWhitelistTest` 与 `SchemaMigrationTest`（V22/V23）；
> JSX 层由 `tsc --noEmit` 与 `npm run build` 守，浏览器走查留用户手工执行（harness/guardrails.md）。

## Requirements

### Requirement: R1 `Spot` 接口与真实后端数据源 SHALL 自洽
前端 SHALL 在 `frontend/src/lib/spots.ts` 定义 `Spot` 接口，字段含 `slug`、`nameEn`、`nameZh`（可空）、`cityCode`、`coverUrl`（可空）、`images: {url, alt}[]`、`tags: string[]`、`description`（可空）、`openHours: {day, open, close}[] | null`、`ticketPriceNote`（可空）、`addressEn`（可空）、`publishedAt`、`stale`。城市 SHALL 用稳定 `CityCode`（`CityCode` 联合类型），标签 SHALL 用真实 `/api/v1/tags` 的 10 个 slug（`landmarks/temples/palaces/museums/parks/oldtown/family/art/views/shopping`），文案由 `copy/{en,zh}.ts` 按 code/slug 映射（A1）。`/spots` 与 `/spots/[slug]` 的数据源 SHALL 为真实后端 `/api/v1/attractions` 与 `/api/v1/attractions/{slug}`（RSC 经 `serverFetch` 读取），SHALL NOT 使用离线 `mockSpots` 假数据，SHALL NOT 出现 `summaryZh` 等后端不存在的字段或从其他指标派生假评分；`rating` 自 V23 起为 `attractions` 表真实列，仅由 `/api/spots/ranking` 高分榜（`R10`）消费，`Spot` 接口与 `/spots` 列表/详情投影仍 SHALL NOT 包含 `rating`。`images` 元素形状为 `{url, alt}`（与 `lib/gallery.ts` 同形）；`coverUrl` 可为 null，非空时 SHALL 与 `images[0].url` 一致。

#### Scenario: S1.1 真实数据通过完整性校验
- **WHEN** 导入真实后端返回的列表/详情并逐条映射到 `Spot`
- **THEN** 每条 `slug` 非空且唯一、`cityCode ∈ CITY_CODES`、`tags` 全部属于 10 个真实标签 slug、`images` 恒数组、`publishedAt` 为 ISO 字符串、`stale` 为布尔；`Spot` 实例上不存在 `rating` 或 `summaryZh` 字段

#### Scenario: S1.2 标签与图集来自后端真实投影
- **WHEN** 读取 `/api/v1/attractions` 列表卡片与 `/api/v1/attractions/{slug}` 详情
- **THEN** 两者的 `tags` 均为按 `slug` 升序的真实标签数组；详情 `images` 为 `attraction_images` 按 `sortOrder` 升序的真实图集，公开面不回显 id/sortOrder

### Requirement: R2 城市筛选与排序 SHALL 由确定性纯函数驱动
系统 SHALL 提供 `filterByCity`、`sortSpots`、`pageSpots`、`citiesIn`、`getSpotBySlug` 纯函数（不修改入参、返回新数组），并支持城市 `ALL`＋8 城单选，以及 `publishedAt-desc`（发布新→旧，默认）与 `name-asc`（英文名 A→Z）两种排序。排序 SHALL 以 `slug` 为最终破平位，保证同值次序确定；筛选与排序 SHALL 从同一份派生链计算结果，SHALL NOT 另存第二份列表状态。

#### Scenario: S2.1 城市筛选收窄结果且不动原数组
- **WHEN** 以任一 `CityCode` 调用 `filterByCity(spots, city)`
- **THEN** 返回项全部等于该城市，长度 ≤ 输入长度，且原数组逐项不变

#### Scenario: S2.2 同值破平稳定
- **WHEN** 对含相同 `publishedAt` 的两条 `Spot` 以 `publishedAt-desc` 排序
- **THEN** 两条按 `slug` 升序排列；对同一输入重复调用恒返回相同 `slug` 序列

#### Scenario: S2.3 切换筛选或排序后重置分页
- **WHEN** 用户在已滚动加载若干批后切换城市或排序
- **THEN** 可见条目数立即回到首批 `SPOT_PAGE_SIZE`，新结果中 SHALL NOT 混入旧筛选条件的条目或旧排序的残留次序

### Requirement: R3 卡片网格 SHALL 完整呈现封面、城市位置、中英文名与真实标签
`/spots` 列表页 SHALL 以响应式卡片网格呈现景点，每张卡片同时包含：封面图（`coverUrl`，空时纸白占位）、城市位置（`cityCode` 经 `city.*` 词典映射）、中文名（`nameZh`，空时以英文名为主）、英文名（`nameEn`）与标签（`tags` 经 `spot.tag.*` 词典映射）。卡片 SHALL NOT 显示评分或评分角标。文案 SHALL 遵循 A1（en 默认、zh 辅助；按稳定 code/slug 查词典），且语言切换 SHALL NOT 造成 SSR 水合失配。

#### Scenario: S3.1 卡片字段齐全且无假评分
- **WHEN** 在 `/spots` 渲染任一张卡片
- **THEN** DOM 中存在 `<img>` 封面、本地化城市名、英文名、至少 1 个本地化真实标签文本；标签与城市名 SHALL NOT 出现未映射的 slug/code 原文；DOM 中 SHALL NOT 出现 `★` 评分角标

#### Scenario: S3.2 首帧水合一致
- **WHEN** 以中文浏览器首次加载 `/spots`
- **THEN** 服务端与客户端首帧文案同为 `FALLBACK`（en），挂载后再升级为 zh，不产生 hydration 失配告警

### Requirement: R4 无限滚动 SHALL 分批加载并在末页收敛
系统 SHALL 每批展示 `SPOT_PAGE_SIZE = 6` 条，`IntersectionObserver` 观察底部哨兵自动追加下一批，同时保留可见的「Load more」按钮作为无 IO 环境/键盘操作/观察失败的兜底入口，二者共用同一幂等加载函数。RSC 数据源按后端游标分页（每页 20）翻至 `nextCursor === null`；全部结果展示时 SHALL 显示终态提示并断开观察器，SHALL NOT 重复追加；筛选或排序变化 SHALL 使在途的哨兵回调失效（generation 守卫）。

#### Scenario: S4.1 34 条按 6 分批收敛
- **WHEN** 在 `ALL`＋`publishedAt-desc` 下连续触发加载下一批直至末页
- **THEN** 可见条目数依次为 6 → 12 → 18 → 24 → 30 → 34，末批后按钮与哨兵消失、显示「已加载全部」终态；再触发哨兵回调不改变条目数

#### Scenario: S4.2 筛选后仅加载新条件的条目
- **WHEN** 已加载 12 条后切换到结果不足一批的城市
- **THEN** 可见条目数等于该城市真实景点数、直接显示终态，旧条件的条目 SHALL NOT 残留

### Requirement: R5 详情页路由 SHALL 以两列布局呈现真实基础信息
系统 SHALL 提供 `/spots/[slug]` 页面：按 `slug` 从真实后端 `/api/v1/attractions/{slug}` 读取，404 或未知 `slug` SHALL 返回 404（`notFound()`）。页面主内容 SHALL 为两列布局（左轮播、右基础信息面板），面板内 SHALL 以两列 `<dl>` 呈现城市、标签、开放时间（结构化 `{day,open,close}` 表格或逐行文本）、门票、地址与英文简介（`description`）；窄屏 SHALL 收敛为单列。城市与标签文案 SHALL 查既有 `city.CN-*` / `spot.tag.*` 词典，locale 首帧恒 `FALLBACK`，挂载后再升级（不与 SSR 失配）。页面 SHALL NOT 标注「示例数据」，也 SHALL NOT 显示评分；`stale === true` 时 SHALL 显示过期提示。

#### Scenario: S5.1 按 slug 打开已有景点
- **WHEN** 访问 `/spots/the-forbidden-city`
- **THEN** 200 且页面含中英文名、本地化城市与真实标签、开放时间、门票、地址与 `description`；主布局为两列、信息面板 `<dl>` 为两列，无「示例数据」角标与评分

#### Scenario: S5.2 未知 slug 返回 404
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

### Requirement: R7 评论与收藏组件 SHALL 通过可选 adapter 复用同一套 UI 并支持真实数据源
`BookmarkButton`、`CommentSection`、`CommentForm` SHALL 保留可选 `adapter` prop 并新增可选 `tracking?: "post" | "spot" | "off"`（缺省 `adapter ? "off" : "post"`）：未传 adapter 时 SHALL 原样调用 `lib/engagement.ts` 的真实 BFF 函数并照常 `track("post_*")`（既有 `/posts/[id]`、`/articles/[id]` 行为逐字不变）；传 adapter 且 `tracking="off"` 时 SHALL NOT 发 `/api/bff/*` 请求、SHALL NOT 触发 `post_*` 域埋点；传 adapter 且 `tracking="spot"` 时 SHALL 经 adapter 调用景点真实 BFF 端点并发 `spot_favorite`/`spot_comment_post`/`spot_comment_reply`/`spot_comment_delete`。`SpotEngagement` SHALL 为客户端岛，以真实会话 `fetchMe()` 判定 `signedIn`/`meId`，游客写操作跳转 `/login?next=/spots/{slug}` 且零写请求；原有本地内存态 `mockSpotEngagement` SHALL 移除。

#### Scenario: S7.1 景点真实收藏与评论落库
- **WHEN** 已登录用户在 `/spots/{slug}` 点收藏、发顶层评论、展开线程发回复、删除自己的评论
- **THEN** 请求经 BFF 打到 V22 景点参与面端点并持久化；刷新页面后收藏态与评论仍在；`spot_*` 埋点按动作触发，`post_*` 埋点数为 0

#### Scenario: S7.2 既有帖子页零回归
- **WHEN** 不传 `adapter` 渲染 `BookmarkButton` / `CommentSection` / `CommentForm`
- **THEN** 仍调用真实 `setFavorite` / `fetchComments` / `postComment` / `deleteComment` 并照常 `track()`，与 `specs/community` R11 一致

### Requirement: R8 景点参与面后端 SHALL 提供持久化的收藏与评论端点
后端 SHALL 在 V22 迁移建 `attraction_comments`（`parentCommentId` 自引用 + `deletedAt` 软删 + `verified` 审核位 + 真 FK 指向 `attractions`/`users`）与 `attraction_favorites`（复合 PK `(userId, attractionId)`），SHALL NOT 使用多态 owner、SHALL NOT 建 `attraction_votes`。SHALL 提供五个端点：`GET /api/v1/attractions/{slug}/engagement`（`{favorited, commentCount, favoriteCount}`，匿名可读）、`POST/DELETE /api/v1/attractions/{slug}/favorite`（201 首次 / 200 幂等 / 204）、`GET/POST /api/v1/attractions/{slug}/comments`（顶层分页与创建）、`GET /api/v1/attractions/{slug}/comments/{commentId}/replies`（回复分页）、`DELETE /api/v1/attraction-comments/{commentId}`（作者软删 204）。判定序 SHALL 为 `429 → 413(64KB) → MALFORMED_REQUEST → UNKNOWN_FIELD → 404 景点存在性 → 字段校验 → 作者门 → 软删三态`；顶层错误码零新增，复用 `ATTRACTION_NOT_FOUND`/`COMMENT_NOT_FOUND`/`VALIDATION_FAILED`/`RATE_LIMITED`/`AUTH_REQUIRED`/`FORBIDDEN`/`PAYLOAD_TOO_LARGE`/`MALFORMED_REQUEST`/`UNKNOWN_FIELD`；读面复用 `contentReadLimiter`，评论写复用 `comment-per-min`，收藏写复用 `engagement-per-min`。`SecurityConfig.PERMIT_ALL_GET` SHALL 逐条放行三条多尾段读面路径。

#### Scenario: S8.1 收藏幂等且计数真实
- **WHEN** 登录用户对同一景点连发两次 `POST /favorite` 后 `GET /engagement`，再 `DELETE /favorite`
- **THEN** 首次 201、第二次 200 `{alreadyFavorited: true}`，`attraction_favorites` 恰一行、`favorited=true`、`favoriteCount=1`；DELETE 204 后 `favorited=false`、`favoriteCount=0`

#### Scenario: S8.2 评论分页、回复与软删
- **WHEN** 发顶层评论与回复，分页读顶层与回复，再由作者 `DELETE` 顶层评论
- **THEN** 顶层列表仅含未删顶层且按 `createdAt ASC, id ASC` 返回 `CommentDto`；回复按需返回；软删后顶层列表与 `commentCount` 排除该条（DB 行保留 `deletedAt`），其已存在的回复仍可通过回复面读取，与 `specs/articles` R4 同口径

#### Scenario: S8.3 归属与鉴权边界
- **WHEN** 匿名发评论/收藏、非作者删评论、或以 A 景点 slug 读 B 景点评论 id
- **THEN** 分别得到 401 `AUTH_REQUIRED`、403 `FORBIDDEN`、404 `COMMENT_NOT_FOUND`；未知/非 published 景点一律 404 `ATTRACTION_NOT_FOUND` 同形封套

### Requirement: R9 BFF 路由登记与契约门 SHALL 与后端同形
BFF SHALL 1:1 登记景点参与面五组路径（零业务）：`GET /api/bff/attractions/[slug]/engagement`（`auth:false`）、`POST/DELETE .../favorite`（`auth:true, write:true`）、`GET/POST .../comments`（GET `auth:false`、POST `auth:true, write:true`）、`GET .../comments/[commentId]/replies`（`auth:false`）、`DELETE /api/bff/attraction-comments/[commentId]`（`auth:true, write:true`）。契约门 SHALL 同步 `contract.snapshot.json` 与 `ResponseShapeWhitelistTest`，并核对既有路径、方法与状态码集零丢失；列表卡片与详情 `attraction` 各新增 `tags` 键须在白名单中钉住。

#### Scenario: S9.1 游客可读、写门与登录态
- **WHEN** 匿名经 BFF 读 `engagement`/`comments`/`replies`，或匿名/缺 `x-bff-client` 写收藏
- **THEN** 三条读返回后端 200；匿名写返回 401 `AUTH_REQUIRED` 且零上游请求，缺写门头返回 403 `BFF_CLIENT_REQUIRED`

#### Scenario: S9.2 契约门不抹既有成功码
- **WHEN** 运行 `OpenApiContractSnapshotTest` 与 `ResponseShapeWhitelistTest`
- **THEN** 新增端点均显式申报其成功码与 4xx 码，既有 `/api/v1/attractions*` 与 `/api/v1/attractions/{slug}` 的状态码集与键集仅按本 change 增补 `tags`，无其他删除
### Requirement: R10 公开排行榜端点 `GET /api/spots/ranking` SHALL 提供三榜真实数据
后端 SHALL 提供匿名可读的 `GET /api/spots/ranking?type={type}&top={top}`，并在 `SecurityConfig.PERMIT_ALL_GET` 逐条登记；限流复用 `contentReadLimiter`（超限 429 `RATE_LIMITED`），未知 query 参数 → 400 `UNKNOWN_FIELD`，`type` 不在 `heat|rating|bookmark` 或 `top` 非 1..20 整数 → 400 `VALIDATION_FAILED`（`fieldErrors` 定位字段），顶层错误码零新增。`top` 缺省 10。200 响应 SHALL 恰含 `{type, top, items}`，每项恰含八键 `{rank, slug, nameEn, nameZh, cityCode, coverUrl, metricType, metricValue}`，`rank` 从 1 连续递增；三榜均只取 `status='published'` 的景点，且按 `metricValue DESC, nameEn ASC, slug ASC` 稳定排序：
- `heat`：`metricType="views7d"`，`metricValue` 为 `page_view_stats(targetType='attraction')` 近 7 个 UTC 日历日的 `SUM(pv)`（整数）；
- `rating`：`metricType="rating"`，`metricValue` 为 `attractions.rating`（V23 新增 `DECIMAL(2,1) NULL`，V24 main profile 种子回填；只取非 NULL）；
- `bookmark`：`metricType="favoriteCount"`，`metricValue` 为 V22 `attraction_favorites` 按景点聚合的行数（整数；只取 >0）。

来源为空时 SHALL 诚实返回 `items: []`，不按创建时间或名称兜底凑数。本端点 SHALL NOT 修改 `hotAttractions` 的公开四键投影或 `spot:ranking:{type}` 缓存语义（home R3 S3.1/S3.2 不变），SHALL NOT 在响应中返回展示色、排名文案或用户身份数据（A1）。

#### Scenario: S10.1 三榜按各自真实指标排序并带封面
- **WHEN** 匿名依次请求 `type=heat`、`type=rating`、`type=bookmark`（`top=10`），且 dev 库已跑 V23/V24 种子或测试自种三榜数据
- **THEN** 三者均 200，`items` 各项恰八键且含真实 `coverUrl` 与本地化所需 `cityCode`；`metricType` 依次为 `views7d`/`rating`/`favoriteCount`，`metricValue` 与各自 SQL 聚合或列值一致，`rank` 从 1 连续递增；非 published 景点不出现

#### Scenario: S10.2 参数校验与诚实空态
- **WHEN** 请求 `type=cold`、`top=0`、`top=21`、`top=abc`、`?type=heat&foo=1`，或在 `attraction_favorites` 为 0 行的库上请求 `type=bookmark`
- **THEN** 前四种分别得到 400 `VALIDATION_FAILED`（`field=type` 或 `field=top`）、400 `UNKNOWN_FIELD`（`field=foo`）；收藏榜返回 200 且 `items: []`，不伪造名次

### Requirement: R11 `/spots/ranking` 页面 SHALL 提供三 Tab 榜单与前三名金银铜高亮
前端 SHALL 提供 `frontend/src/app/spots/ranking/page.tsx`：RSC 按 `searchParams.type` 经 `serverFetch` 请求 `GET /api/spots/ranking?type={type}&top={top}`（默认 `heat`、`top=10`），Tab 切换为更新 URL `?type=` 的 `<Link>`（Next 客户端导航触发 RSC 重新取数，不直连后端、不经 BFF）。页面 SHALL 提供 `heat`（热门）/ `rating`（高分）/ `bookmark`（收藏）三个 Tab 并以 `aria-current="page"` 标出当前项；每行展示排名序号 + 封面图（空时纸白占位）+ 中英文名（`nameZh` 空时以 `nameEn` 为主）+ 本地化城市 + 按 `metricType` 本地化的「对应数据」（近 7 日浏览量 / 评分 / 收藏数），整行 `<Link href="/spots/{slug}">` 跳转景点详情页（R5）。`rank ≤ 3` SHALL 分别以金/银/铜色高亮（纯函数 `rankTone` 得出色阶，API 不返回样式）。文案遵循 A1：`copy/{en,zh}.ts` 键集一致，locale 首帧恒 `FALLBACK`、挂载后再升级，不产生 SSR 水合失配；后端不可用或空榜时 SHALL 显示词典空态/不可用提示，不白屏、不造假数据。

#### Scenario: S11.1 三 Tab 切换与前三名高亮
- **WHEN** 访问 `/spots/ranking?type=heat` 并点击「高分」「收藏」Tab，再点击第 1 行
- **THEN** URL 依次变为 `?type=rating`、`?type=bookmark`，RSC 分别以对应 `type` 调 `GET /api/spots/ranking?type={type}&top=10`；每行含排名序号、封面图、中英文名、本地化城市与对应指标；排名 1/2/3 分别带金/银/铜高亮，其余无奖牌色；点击行跳转到 `/spots/{slug}` 详情页

#### Scenario: S11.2 首帧水合一致与空态诚实
- **WHEN** 以中文浏览器首次加载 `/spots/ranking`，或在收藏表 0 行的库上切到「收藏」Tab
- **THEN** 首帧服务端与客户端文案同为 `FALLBACK`（en）、挂载后升级 zh，无 hydration 失配；空榜显示词典空态文案而非伪造条目，后端异常显示不可用提示而非 500 白屏

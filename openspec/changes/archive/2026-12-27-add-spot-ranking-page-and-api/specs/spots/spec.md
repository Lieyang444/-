## MODIFIED Requirements

### Requirement: R1 `Spot` 接口与真实后端数据源 SHALL 自洽
前端 SHALL 在 `frontend/src/lib/spots.ts` 定义 `Spot` 接口，字段含 `slug`、`nameEn`、`nameZh`（可空）、`cityCode`、`coverUrl`（可空）、`images: {url, alt}[]`、`tags: string[]`、`description`（可空）、`openHours: {day, open, close}[] | null`、`ticketPriceNote`（可空）、`addressEn`（可空）、`publishedAt`、`stale`。城市 SHALL 用稳定 `CityCode`（`CityCode` 联合类型），标签 SHALL 用真实 `/api/v1/tags` 的 10 个 slug（`landmarks/temples/palaces/museums/parks/oldtown/family/art/views/shopping`），文案由 `copy/{en,zh}.ts` 按 code/slug 映射（A1）。`/spots` 与 `/spots/[slug]` 的数据源 SHALL 为真实后端 `/api/v1/attractions` 与 `/api/v1/attractions/{slug}`（RSC 经 `serverFetch` 读取），SHALL NOT 使用离线 `mockSpots` 假数据，SHALL NOT 出现 `summaryZh` 等后端不存在的字段或从其他指标派生假评分；`rating` 自 V23 起为 `attractions` 表真实列，仅由 `/api/spots/ranking` 高分榜（`R10`）消费，`Spot` 接口与 `/spots` 列表/详情投影仍 SHALL NOT 包含 `rating`。`images` 元素形状为 `{url, alt}`（与 `lib/gallery.ts` 同形）；`coverUrl` 可为 null，非空时 SHALL 与 `images[0].url` 一致。

#### Scenario: S1.1 真实数据通过完整性校验
- **WHEN** 导入真实后端返回的列表/详情并逐条映射到 `Spot`
- **THEN** 每条 `slug` 非空且唯一、`cityCode ∈ CITY_CODES`、`tags` 全部属于 10 个真实标签 slug、`images` 恒数组、`publishedAt` 为 ISO 字符串、`stale` 为布尔；`Spot` 实例上不存在 `rating` 或 `summaryZh` 字段

#### Scenario: S1.2 标签与图集来自后端真实投影
- **WHEN** 读取 `/api/v1/attractions` 列表卡片与 `/api/v1/attractions/{slug}` 详情
- **THEN** 两者的 `tags` 均为按 `slug` 升序的真实标签数组；详情 `images` 为 `attraction_images` 按 `sortOrder` 升序的真实图集，公开面不回显 id/sortOrder

## ADDED Requirements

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

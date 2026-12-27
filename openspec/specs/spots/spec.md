# Capability: spots — 景点列表页（mock 先行，已生效行为）

> 合流自 archive/2026-12-27-add-mock-spot-list（tasks §1–§2，design D1–D6）。
> 测试锚点：frontend/tests/spots.test.ts（8 例，覆盖 S1.1 / S1.2 / S2.1 / S2.2 / S4.1）；
> JSX 层由 `npm run --silent typecheck` 与 `npm run --silent build` 守（vitest 无 DOM 环境，design D2），
> 浏览器走查留用户手工执行（harness/guardrails.md）。
> 与 `specs/guides`（`/attractions`）并存、互不改动；本期数据源为 `frontend/src/lib/mockSpots.ts`（15 条），不接后端/BFF/DB。

## Requirements

### Requirement: R1 `Spot` 接口与 15 条 mock 假数据 SHALL 自洽且离线可渲染
前端 SHALL 在 `frontend/src/lib/spots.ts` 定义 `Spot` 接口，字段至少含 `id`、`nameZh`、`nameEn`、
`cityCode`、`rating`、`coverUrl`、`tags`；城市与标签 SHALL 用稳定 code/slug（`CityCode`、`SpotTag`）
而非内嵌 UI 文案（A1）。`frontend/src/lib/mockSpots.ts` SHALL 导出恰 **15** 条 `Spot` 记录，
`id` 唯一、覆盖全部 8 个 `CityCode`、每条 `rating` 在 `[0,5]`、每条 `tags` 至少 1 个合法 `SpotTag`。
`coverUrl` SHALL 是可在离线环境渲染的封面图地址（mock 期为本地确定性 SVG data URI），
且 SHALL 保持普通字符串字段，使将来替换为真实 URL 时组件零改动。

#### Scenario: S1.1 假数据通过完整性校验
- **WHEN** 导入 `mockSpots` 并逐条校验
- **THEN** 数组长度为 15、15 个 `id` 互不重复、8 个 `CityCode` 全部至少出现一次、每条 `rating ∈ [0,5]` 且 `tags` 非空且全部属于 `SPOT_TAGS`

#### Scenario: S1.2 封面离线可渲染
- **WHEN** 在无网络环境以 `<img src={spot.coverUrl}>` 渲染任一 mock 记录
- **THEN** 封面为合法 `data:image/svg+xml` 图像且 15 条记录的封面内容不全相同；代码中 SHALL NOT 出现外部图片域名依赖

### Requirement: R2 城市筛选与排序 SHALL 由确定性纯函数驱动
系统 SHALL 提供 `filterByCity`、`sortSpots`、`pageSpots` 纯函数（不修改入参、返回新数组），
并支持城市 `ALL`＋8 城单选，以及 `rating-desc`（评分高→低）、`rating-asc`（评分低→高）、
`name-asc`（英文名 A→Z）三种排序。排序 SHALL 以 `id` 为最终破平位，保证同分/同名时次序确定；
筛选与排序 SHALL 从同一份派生链计算结果，SHALL NOT 另存第二份列表状态。

#### Scenario: S2.1 城市筛选收窄结果且不动原数组
- **WHEN** 以任一 `CityCode` 调用 `filterByCity(mockSpots, city)`
- **THEN** 返回项全部等于该城市，长度 ≤ 15，且 `mockSpots` 原数组逐项不变

#### Scenario: S2.2 同分破平稳定
- **WHEN** 对含相同 `rating` 的两条 `Spot` 以 `rating-desc` 排序
- **THEN** 两条按 `id` 升序排列；对同一输入重复调用恒返回相同 `id` 序列

#### Scenario: S2.3 切换筛选或排序后重置分页
- **WHEN** 用户在已滚动加载若干批后切换城市或排序
- **THEN** 可见条目数立即回到首批 `SPOT_PAGE_SIZE`，新结果中 SHALL NOT 混入旧筛选条件的条目或旧排序的残留次序

### Requirement: R3 卡片网格 SHALL 完整呈现封面、评分、城市位置、中英文名与标签
`/spots` 列表页 SHALL 以响应式卡片网格呈现景点，每张卡片同时包含：封面图（`coverUrl`）、
数值评分（`rating`）、城市位置（`cityCode` 经 `city.*` 词典映射）、中文名（`nameZh`）、
英文名（`nameEn`）与标签（`tags` 经 `spot.tag.*` 词典映射）。文案 SHALL 遵循 A1
（en 默认、zh 辅助；按稳定 code/slug 查词典），且语言切换 SHALL NOT 造成 SSR 水合失配。

#### Scenario: S3.1 卡片五类字段齐全
- **WHEN** 在 `/spots` 渲染任一张卡片
- **THEN** DOM 中存在 `<img>` 封面、评分数值、本地化城市名、中文名、英文名与至少 1 个本地化标签文本；标签与城市名 SHALL NOT 出现未映射的 slug/code 原文

#### Scenario: S3.2 首帧水合一致
- **WHEN** 以中文浏览器首次加载 `/spots`
- **THEN** 服务端与客户端首帧文案同为 `FALLBACK`（en），挂载后再升级为 zh，不产生 hydration 失配告警

### Requirement: R4 无限滚动 SHALL 分批加载并在末页收敛
系统 SHALL 每批展示 `SPOT_PAGE_SIZE = 6` 条，`IntersectionObserver` 观察底部哨兵自动追加下一批，
同时保留可见的「Load more」按钮作为无 IO 环境/键盘操作/观察失败的兜底入口，二者共用同一幂等加载函数。
当全部结果已展示时 SHALL 显示终态提示并断开观察器，SHALL NOT 重复追加；
筛选或排序变化 SHALL 使在途的哨兵回调失效（generation 守卫）。

#### Scenario: S4.1 15 条分 6/6/3 三批收敛
- **WHEN** 在 `ALL`＋`rating-desc` 下连续触发两次加载下一批
- **THEN** 可见条目数依次为 6 → 12 → 15，第三批后按钮与哨兵消失、显示「已加载全部」终态；再触发哨兵回调不改变条目数

#### Scenario: S4.2 筛选后仅加载新条件的条目
- **WHEN** 已加载 12 条后切换到只有 2 条结果的条件（或仅有 2 条的筛选组合）
- **THEN** 可见条目数为 2、直接显示终态，旧条件的 10 条 SHALL NOT 残留

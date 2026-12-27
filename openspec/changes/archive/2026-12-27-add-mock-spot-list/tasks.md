# Tasks: add-mock-spot-list

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD）；标注 [no-test] 项见 design D2（vitest 无 DOM 环境，
> JSX 层由 `tsc --noEmit`＋代码审查＋用户手工浏览器验收守，不新增测试依赖）。

## 1. 纯函数与假数据（红→绿）

- [x] 1.1 写 `frontend/tests/spots.test.ts` 失败测试：导入尚不存在的 `../src/lib/spots` 与
      `../src/lib/mockSpots`，断言 S1.1（15 条 / id 唯一 / 8 城全覆盖 / rating∈[0,5] / tags 合法）、
      S1.2（封面为 `data:image/svg+xml` 且互不全同）、S2.1（筛选不改入参）、S2.2（同分按 id 破平且稳定）、
      S4.1（`pageSpots` 6/6/3 分批与 `visibleCount<=0` 返回空）— 验证：
      `cd frontend && npm test -- spots.test.ts` 报红，红态原文留档本文件
      红态原文（`2026-12-27`，`npm test -- --run spots.test.ts`）：
      `FAIL tests/spots.test.ts [ tests/spots.test.ts ] / Error: Cannot find module '../src/lib/spots' imported from F:/workspaces/test/my-first-project/frontend/tests/spots.test.ts / Test Files 1 failed (1)`。
- [x] 1.2 实现 `frontend/src/lib/spots.ts`：`CityCode` / `SpotTag` / `Spot` / `SpotSort` /
      `CITY_CODES` / `SPOT_TAGS` / `SPOT_PAGE_SIZE` 及 `filterByCity`、`sortSpots`、`pageSpots`、
      `citiesIn` 纯函数（`sortSpots` 恒以 `id` 作最终破平位）— 验证：`npm run typecheck` 干净，
      `spots.test.ts` 中函数类用例转绿、数据类仍红
      中间态实测：`typecheck` 仅报 `Cannot find module '../src/lib/mockSpots'` 及其派生的 3 处隐式 any，
      `spots.test.ts` 仍整套红（模块解析阶段失败）——说明纯函数文件已就位，只差假数据。
- [x] 1.3 实现 `frontend/src/lib/mockSpots.ts`：15 条真实感中英文名景点假数据，覆盖 8 城、
      rating 4.2–4.9、每条 2–3 个 `SpotTag`；私有 `svgCover(seed, cityCode)` 用
      `encodeURIComponent` 生成纸白/墨黑/朱红确定性 SVG data URI — 验证：
      `npm test -- spots.test.ts` 全绿（含 S1.1 / S1.2）
      实跑 `npm run --silent typecheck` exit 0；`npm test -- spots.test.ts` **8 passed (8)**。
      SVG 刻意省略 `xmlns`（HTML `<img>` 可直接解析），避免 data URI 里出现 `http://` 外部域名；
      15 条封面内容互不相同，rating 实测区间 4.3–4.9。

## 2. 词典、卡片与列表页

- [x] 2.1 [no-test] `frontend/src/lib/copy/en.ts` 与 `zh.ts` 成对补 `spots.*`
      （标题／副标题／城市／排序三选项／加载更多／已加载全部／空态／评分标签）与
      `spot.tag.<hero|heritage|nature|museum|architecture|food|scenic|nightlife|family>`；
      城市名复用既有 `city.CN-*` 键 — 验证：`npm run typecheck`（Record<CopyKey,string> 强制两词典同键）
      且 `npm test -- copy.test.ts` 绿
      实补 15 个 `spots.*` 键 + 8 个 `spot.tag.*` 键（按 `SPOT_TAGS` 实际 slug，未引入清单外的 `hero`），
      en/zh 严格同键；`npm test -- spots.test.ts copy.test.ts` **11 passed (11)**。
- [x] 2.2 [no-test] 新建 `frontend/src/components/SpotCard.tsx` 与
      `frontend/src/app/spots/spots.module.css`：封面 `<img>`＋评分＋城市位置＋中英文名＋标签，
      沿用首页杂志化品牌色/字体、响应式网格（移动 1 列 / 平板 2 列 / 桌面 3 列），
      作用域仅限本路由 — 验证：`npm run typecheck` 干净
      `SpotCard` 只接 `{spot, locale}`，城市与标签经 `t(\`city.${code}\`)` / `t(\`spot.tag.${slug}\`)` 映射；
      `<img>` 沿用仓内既有写法（非 `next/image`，data URI 无需图片优化配置），带 `loading="lazy"` 与 `alt=nameEn`。
      CSS 变量与首页 `home.module.css` 同名同源，`.page` 覆盖全局 `main { max-width: 40rem }`。
- [x] 2.3 [no-test] 新建 `frontend/src/components/SpotList.tsx`（`"use client"`）：
      城市 chips（All＋`citiesIn(mockSpots)`）、排序 `<select>`、卡片网格、
      `IntersectionObserver` 哨兵＋可见「Load more」兜底按钮共用幂等 `loadNext()`、
      末页终态、切换筛选/排序重置 `visibleCount=SPOT_PAGE_SIZE`＋generation 守卫、
      locale 初值 `FALLBACK`＋`useEffect` 升级（design D6）— 验证：`npm run typecheck` 干净
      筛选/排序切换递增 `generation` 并复位 `visibleCount` 与 `loadingRef`，哨兵 effect 随
      `[hasMore, loadNext, generation, visibleCount]` 重跑并 `disconnect()` 旧观察器；派生顺序
      恒由 `pageSpots(sortSpots(filterByCity(...)))` 单链算出，无第二份列表状态。
- [x] 2.4 [no-test] 新建 `frontend/src/app/spots/page.tsx`：RSC 直接把 `mockSpots` 传给 `SpotList`，
      页面容器套 `spots.module.css` — 验证：`npm run typecheck` 干净
      `npm run --silent build` exit 0，`/spots` 为 `○ (Static)` 预渲染；最小面 SSR 探针
      （`next start` + `curl /spots`，用完即停）实得 **HTTP 200 / 40249B / `<article>` 恰 6 张**
      （首批 `SPOT_PAGE_SIZE=6`），`The Great Wall` / `万里长城` / `Beijing` / `4.9` /
      `Heritage` / `Rating: high to low` / `Load more` / `Sample data for preview` 全命中，
      正文无裸露 `CN-BJ` code；完整交互与视觉走查按护栏留用户手工验收。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（第 3 节列出本 change 的 `proposal.md` + `tasks.md`；
      第 4 节 backend mvn test / frontend tsc / vitest 三项 `[ok]`）
      2026-12-27 实跑 **exit 0 / `RESULT: PASS`**（116.6s）：第 3 节 `[ok] change add-mock-spot-list: proposal.md`
      与 `[ok] change add-mock-spot-list: tasks.md`；第 4 节 backend `mvn test` / frontend `tsc --noEmit` /
      `vitest` 三项 `[ok]`。
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff：重点自查
      ① `/attractions`、后端、BFF、DB 零改动；② 词典 en/zh 键集逐条对齐；
      ③ `sortSpots` 破平稳定、`loadNext` 幂等与 generation 守卫、locale 首帧恒 `FALLBACK`；
      ④ 无外部图片域名依赖、无新 npm 依赖。浏览器验收（`npm run test:e2e` 或手工走查）
      按 `harness/guardrails.md` 留用户执行，不自动跑
      逐项通过，可复核口径：改动面仅 `copy/{en,zh}.ts` 各 +25 行与 7 个新文件，
      `git status` 中 `/attractions`、后端、BFF、`package.json` **零命中**；`en.ts` 的 `CopyKey`
      由 `en` 推导、`zh.ts` 声明为 `Record<CopyKey,string>`，两词典 23 个新增键同键编译期强制；
      `sortSpots` 三分支均 `|| a.id.localeCompare(b.id)`，`loadNext` 由 `loadingRef`＋`generation`
      双守，`SpotList` 的 locale 初值恒 `FALLBACK`；全量新增行与新增文件扫 `console.|TODO|FIXME|debugger`
      **0 命中**，封面 URL `data:image/svg+xml` 无 `http(s)://`。
      顺手清理 `npm run build` 改写的 `frontend/next-env.d.ts`（`.next/dev/types` → `.next/types`），
      恢复后 `npm run --silent typecheck` 仍 exit 0，不把构建副产品混进提交。
- [x] 9.3 归档：delta 合入**新建** `openspec/specs/spots/spec.md`（标题改「已生效行为」＋
      provenance/测试锚点），目录 `mv` 至 `openspec/changes/archive/2026-12-27-add-mock-spot-list/`，
      更新 `openspec/changes/README.md` 与 `openspec/specs/README.md`，复跑 `check.sh`
      （第 3 节应打印 `(无进行中 change)`）
      新建 `specs/spots/spec.md` 含 **4 Requirement / 9 Scenario**（从 delta 去掉 `## ADDED Requirements`
      标记、保留全部 R1–R4 条文原文，头部补 provenance 与测试锚点：8 例 vitest＋typecheck/build＋手工走查）；
      `changes/README.md` 在已归档区顶部增补长条目，`specs/README.md` 能力表于 `qa` 与 `todo` 之间新增 `spots` 行；
      目录 `mv` 后归档文件含 proposal/design/tasks + `specs/spots/spec.md`。
      归档后复跑 `sh scripts/check.sh` → **exit 0 / `RESULT: PASS`**（113.3s），
      第 3 节打印 **`(无进行中 change)`**，第 4 节三项 `[ok]`——文档合流零行为变更。
- [x] 9.4 分两笔提交：实现一笔、文档归档一笔（here-doc 写提交信息，不 amend、不 `--no-verify`）
      **第一笔（`feat:` 实现）**：9 个文件＝`copy/{en,zh}.ts` + `lib/spots.ts` + `lib/mockSpots.ts` +
      `SpotCard.tsx` + `SpotList.tsx` + `app/spots/{page.tsx,spots.module.css}` + `tests/spots.test.ts`。
      **第二笔（`docs(openspec):` 归档）**：`specs/spots/spec.md`（新建）+ `specs/README.md` +
      `changes/README.md` + 本 change 目录（首次入库）。
      两笔均以 here-doc 写信息，未 `--no-verify`、未 amend；提交后 `git status` 干净。

# Tasks: add-mock-spot-detail

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD）；标注 [no-test] 项因 vitest 无 DOM 环境
> （沿用 `specs/spots` design D2 判例），JSX 层由 `tsc --noEmit`＋代码审查＋用户手工走查守。

## 1. 数据、纯函数与 mock 参与面（红→绿）

- [x] 1.1 写 `frontend/tests/spot-detail.test.ts` 失败测试：导入尚不存在的
      `../src/lib/mockSpotEngagement` 及 `../src/lib/spots` 新增导出，断言
      S1.1/S1.2（15 条、每条 ≥3 张互异本地 SVG 图、`coverUrl === images[0].url`、基础信息非空）、
      S5.2（`getSpotById` 未知返回 undefined）、S6.1/S6.2（`stepGalleryIndex` 首尾循环与空/单图）、
      S7.1（mock adapter 收藏切换、评论分页/回复/删除且按 spot id 隔离）— 验证：
      `cd frontend && npm test -- spot-detail.test.ts` 报红，红态原文留档本文件
      红态原文（2026-12-27）：`FAIL tests/spot-detail.test.ts / Error: Cannot find module '../src/lib/mockSpotEngagement' imported from .../tests/spot-detail.test.ts`（`:6:1`），`Test Files 1 failed (1)`。
- [x] 1.2 扩展 `frontend/src/lib/spots.ts`：`SpotImage`、`Spot` 新增 `images/summaryZh/summaryEn/
      openHours/ticketPriceNote/addressEn`，新增 `getSpotById`、`stepGalleryIndex`（不改既有
      `filterByCity/sortSpots/pageSpots/citiesIn` 语义）— 验证：`npm test -- spots.test.ts` 仍全绿，
      `spot-detail.test.ts` 仅剩数据与 adapter 类红
      `Spot` 新字段为必填，故同步给 `spots.test.ts` 的 `fixture()` 补 5 个基础字段（既有 8 条断言一字不改）；
      `stepGalleryIndex` 用 `((current + delta) % total + total) % total` 兼顾负数与空图 sentinel `-1`。
- [x] 1.3 扩展 `frontend/src/lib/mockSpots.ts`：`svgCover(seed, cityCode, variant)` 生成每景点 3 张
      不同构图 SVG data URI，补 15 条真实感基础信息 — 验证：
      `npm test -- spots.test.ts spot-detail.test.ts` 数据类用例转绿
      15×3=45 张封面 URL 互异、全部 `data:image/svg+xml` 无 `http(s)://`，`coverUrl === images[0].url`；
      `addressEn` 全为英文（初稿一处中文已更正）。
- [x] 1.4 新增 `frontend/src/lib/mockSpotEngagement.ts`：按 spot id 隔离的内存态，
      导出 `mockSpotEngagementFor(spotId)` 返回 `{favorite, comments}` 两个适配器，
      复用 `appendPage`/`hasMore`/`removeComment` 与确定性种子评论 — 验证：
      `npm test -- spot-detail.test.ts` 全绿
      种子评论 2 顶层＋1 回复、时间戳由固定基准时间＋序号推导（确定性，不依赖真实时钟）；
      删顶层时一并移除其子回复（与后端软删读面同口径）。任务 2.1 的两个接口提前到 1.4 之前落地，
      供本文件直接 import，既有一切函数零改动。
      实跑：`npm run --silent typecheck` exit 0；`spots.test.ts` 8/8 + `spot-detail.test.ts` 6/6 +
      `engagement.test.ts` 37/37 + `engagement-bff.test.ts` 23/23 = **74 passed**。

## 2. 共享组件适配、轮播与详情页

- [x] 2.1 `frontend/src/lib/engagement.ts` 仅新增导出 `FavoriteAdapter` / `CommentAdapter`
      两个接口（既有函数一字不改）— 验证：`npm test -- engagement.test.ts engagement-bff.test.ts` 全绿
      为与 `mockSpotEngagementFor` 的调用形状一致，`fetchComments` 的 `page` 声明为可选（默认 1）；
      37 + 23 例既有参与面测试全绿、零改动。
- [x] 2.2 [no-test] 给 `BookmarkButton.tsx`、`CommentSection.tsx`、`CommentForm.tsx` 加可选
      `adapter?: FavoriteAdapter | CommentAdapter`：未传时逐字保留真实 BFF 与 `track()` 分支；
      传入时改调 adapter 并跳过 `track()` — 验证：`npm run --silent typecheck` 干净、
      `npm test -- engagement.test.ts engagement-bff.test.ts` 全绿（零回归）
      三处 `adapter === undefined` 分支逐字未动；`CommentSection` 的 `load` 回调补 `adapter` 依赖；
      `CommentForm` 的 `adapter` 透传给顶层与回复两处入口；有 adapter 时 `post_favorite` /
      `comment_post` / `comment_reply` / `comment_delete` 四个 post 域埋点均不发。
- [x] 2.3 [no-test] 新增 `frontend/src/components/SpotGallery.tsx`：主图＋前后按钮＋缩略图条＋
      键盘 `ArrowLeft/ArrowRight`，索引走 `stepGalleryIndex`，单图隐藏箭头，
      `aria-label` 本地化，locale 初值 `FALLBACK`＋`useEffect` 升级 — 验证：typecheck 干净
      前后按钮与缩略图切换共用同一 `index` 状态；`total <= 1` 不渲染箭头/缩略图条。
- [x] 2.4 [no-test] `frontend/src/lib/copy/{en,zh}.ts` 成对补 `spotDetail.*`
      （返回列表/示例数据/开放时间/门票/地址/简介/图集/上一张/下一张/当前第几张）— 验证：
      typecheck（Record<CopyKey,string> 强制同键）与 `copy.test.ts` 绿
      14 个 `spotDetail.*` 键成对补齐，en/zh 同键编译期强制；`copy.test.ts` 3/3。
- [x] 2.5 [no-test] 新增 `frontend/src/app/spots/[id]/page.tsx`、`detail.module.css` 与
      `frontend/src/components/SpotEngagement.tsx`（`"use client"`，design D7）：
      RSC `getSpotById` + `notFound()`；主内容两列（左轮播、右基础信息面板两列 `<dl>`），
      由 `SpotEngagement` 在客户端构造 `mockSpotEngagementFor(spot.id)` 并挂载复用的
      `BookmarkButton` / `CommentSection`（`signedIn=true`、`meId="mock-spot-viewer"`、
      `onNeedAuth={() => {}}`）；RSC → Client 只传可序列化 `spotId` — 验证：typecheck 干净 +
      SSR 探针 `/spots/great-wall` HTTP 200
      **实现期发现并先改 artifacts 再改码（design D7）**：首版在 RSC 直接传 adapter 与 `onNeedAuth`，
      SSR 探针实得 `/spots/great-wall` **500**，服务端日志
      `Error: Event handlers cannot be passed to Client Component props` 与
      `Functions cannot be passed directly to Client Components`（adapter 方法不可序列化）。
      改为客户端包装件 `SpotEngagement` 后重建复验：**HTTP 200 / 22858B**，
      中英文名、本地化城市/标签、开放时间、门票、地址、中英简介、轮播箭头与计数、
      「示例数据」角标全命中，7 处 `data:image/svg+xml`（主图＋3 缩略图＋RSC 载荷）；
      `/spots/does-not-exist` **HTTP 404**；`next start` stderr 无报错。
      `SpotEngagement` 为客户端组件，参与面 UI 在水合后出帧；轮播交互与评论/收藏点击留用户手工走查。
- [x] 2.6 [no-test] `frontend/src/components/SpotCard.tsx` 的卡片 `<Link>` 指向 `/spots/{spot.id}`
      （列表页到详情页的入口，仅改一个挂载点）— 验证：typecheck 干净 + SSR 探针见 `/spots/great-wall` 链接
      SSR 探针 `/spots` 实得 `href="/spots/great-wall"` 等 6 个首批详情链接（恰 6 张卡片）。
      全量：`npm run --silent typecheck` exit 0、`npm run --silent build` exit 0（`/spots/[id]` 为 ƒ），
      5 个相关测试文件共 **77 passed**；`npm run build` 改写的 `next-env.d.ts` 已恢复原样。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（第 3 节列出本 change 的 `proposal.md` + `tasks.md`；
      第 4 节 backend mvn test / frontend tsc / vitest 三项 `[ok]`）
      2026-12-27 实跑 **exit 0 / `RESULT: PASS`**（106.7s）。结构闸首跑曾因本机 mysqld 未运行而
      后端 `mvn test` 408 错（`Communications link failure`），以 `mysqld --defaults-file=
      "C:\ProgramData\MySQL\MySQL Server 8.4\my.ini"` 起库后复跑即全绿；非代码问题。
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff：重点自查
      ① 既有组件 `adapter === undefined` 分支零改动；② 后端/BFF/DB/`/attractions`/帖子页零改动；
      ③ mock 模式 `/api/bff/*` 请求与 `post_*` 埋点均 0；④ 词典 en/zh 同键、locale 首帧 `FALLBACK`；
      ⑤ 无外部图片域名、无新 npm 依赖。浏览器验收按护栏留用户手工执行，不自动跑 E2E
      逐项通过，可复核口径：改动面＝10 个已跟踪文件（`+154/−53`）＋ 5 个新文件，`/attractions`、
      后端、BFF、DB、`package.json`、帖子/文章详情页零命中；三个共享组件的 diff 全为
      `adapter?` 参数与 `adapter ? … : <原调用>` 分支，原调用与 `track()` 逐字仍在；
      有 adapter 时 4 处 `track` 与全部 `apiFetch` 短路；`en/zh` 新增 14 键由 `Record<CopyKey,string>`
      编译期强制同键；`SpotList`/`SpotGallery` locale 初值恒 `FALLBACK`；
      `console.|TODO|FIXME|debugger|https?://` 在 diff 新增行与全部新文件中 **0 命中**。
- [x] 9.3 归档：`specs/spots/spec.md` 按 MODIFIED R1 整块替换＋追加 R5–R7，
      目录 `mv` 至 `openspec/changes/archive/2026-12-27-add-mock-spot-detail/`，
      更新 `openspec/changes/README.md` 与 `openspec/specs/README.md`，复跑 `check.sh`
      （第 3 节应打印 `(无进行中 change)`）
      合流后 `specs/spots/spec.md` 共 **7 Requirement / 15 Scenario**（R1 整块替换、R2–R4 不动、R5–R7 追加），
      标题改「景点列表与详情页（mock 先行，已生效行为）」，头部 provenance／测试锚点同步；
      `changes/README.md` 已归档区顶部增补长条目，`specs/README.md` 更新 `spots` 行。
      归档后复跑 `sh scripts/check.sh` → **exit 0 / `RESULT: PASS`**（105.8s），
      第 3 节打印 **`(无进行中 change)`**，第 4 节三项 `[ok]`——文档合流零行为变更。
- [x] 9.4 分两笔提交：实现一笔、文档归档一笔（here-doc 写提交信息，不 amend、不 `--no-verify`）
      **第一笔（`feat:` 实现）**：16 个文件＝10 个已跟踪文件（`+154/−53`）＋ 6 个新文件
      （`app/spots/[id]/{page.tsx,detail.module.css}`、`SpotGallery.tsx`、`SpotEngagement.tsx`、
      `mockSpotEngagement.ts`、`tests/spot-detail.test.ts`）。
      **第二笔（`docs(openspec):` 归档）**：`specs/spots/spec.md` + `specs/README.md` +
      `changes/README.md` + 本 change 目录（首次入库）。
      两笔均以 here-doc 写信息，未 `--no-verify`、未 amend；提交后 `git status` 干净。

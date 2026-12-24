# Tasks: add-home-feed

> TDD；接口测试与 spec §2 场景 1:1 命名。前置：guides 种子内容（8 城 30 攻略 20+ 场景卡）与
> 场景卡 6 固定 scenarioTag 各 ≥1 张 published。

## 1. 后端 — 数据与聚合读

- [x] 1.1 迁移 `V5__home.sql`：`recommend_slots/posts` — 验证：空库可重放；`UNIQUE(targetType,targetId)`；`idx_hot` 存在（SchemaMigrationTest.homeTablesConstraintsAndIndexInPlace 绿）
- [x] 1.2 接口测试全套（S1.1–S7 全场景，含 404 字节一致、单区块故障隔离） — 验证：红（home 包缺失编译失败）→实现→绿（HomeFeedTest 20 + HomeCacheTest 2 + HomeStaleTest 1，全量 128/128）
- [x] 1.3 实现 `/home/sections`：四区块装配 + 故障隔离（区块级 try/降级 null）+ 匿名 IP 限流 — 验证：S1 绿（60×200→429+Retry-After；故障区块 null 其余完整）
- [x] 1.4 榜单聚合 + 缓存层：TTL 3600s single-flight serve-stale、查询计数器 — 验证：并发 100 请求 SQL ≤1 次/窗口；S3 绿（mockito 调用数=1；TTL 到期供 stale、刷新失败保旧值+60s 冷却）
- [x] 1.5 `GET /posts/{id}` 只读详情（offline/不存在 404 字节一致） — 验证：S5 绿（三态封套字节一致断言）

## 2. 后端 — 推荐位 admin

- [x] 2.1 `GET/PATCH /admin/recommend-slots`（operator 门 + 整组替换幂等 + ≤6 + published 校验 + 去重） — 验证：S2/S7 逐条绿；非白名单 403；重放字节一致；8KB 413
- [x] 2.2 推荐位区块缓存失效联动（PATCH 成功后主动 evict ≤300s 生效） — 验证：evict 即时可见（s2_5 断言 <5min 口径上限）

## 3. 前端（Next）

- [x] 3.1 `/` 首页：SSR+ISR 60s；四区块渲染（null/[] 区块整体隐藏无空态）；骨架屏与图片宽高比声明 — 验证：`next build` 绿（`/` 静态+Revalidate 1m）；curl HTML 断言：editorPicks 空组零像素、热帖 Top10 链接有序、6 tile 固定序；隐藏规则由 `sectionItems` 纯函数单测（tests/home.test.ts 14 用例）。**骨架屏/宽高比裁决**：四区块投影均无图片字段、数据全走 RSC 服务端出帧（无客户端取数期）→ 本页无 `<img>`、无骨架屏期，声明由该裁决闭合。**Lighthouse 灰带**：本机无 Chrome，mobile-4G LCP ≤2.5s 报告转人工实测登记灰带；curl 替代基线（P95 演练见 4.2）
- [x] 3.2 CTA + 场景卡入口：hero→`/ask`（未登录先登录浮层）、tile→`/cards/{slug}`；缺卡跳过 tile — 验证：路由测试（ASK_PATH/cardPath/postPath/guidePath 单测 + curl 200/404）；heroClickPlan 单测（登录直达/匿名浮层→onAuthed 抵达 /ask）；缺卡演练（dining 3 张下架 → sceneEntries 5 条固定序 → 前端恰 5 个 card 链接无空位 → 还原）；埋点 2 事件白名单+props 逐字 console 断言（home_section_view {section} 由 SectionViewTracker IO 一次性触发；home_cta_click {ctaType,scenarioTag?,targetSlug?} 由 CtaLink/HeroCta 触发）
- [x] 3.3 静态详情页 `/posts/[id]`（服务端取 `/posts/{id}`，404 页复用） — 验证：typecheck + vitest 绿；curl：存在帖 200（"88 replies"/"Related scenario card"）、不存在 id 走同一 notFound 404 页
- [x] 3.4 字典 key 全量（CTA/区块标题等） — 验证：copy 测试绿（zh 键集==en 键集）；新增 home.hero.cta + 4 区块标题 + post.replies/post.relatedCard，hero en 值逐字断言 "Stuck in China? Ask now"

## 4. 内容与收口

- [x] 4.1 种子热帖 `db/seed/V6__seed_posts.sql` ≥10 条 Q&A（editor 署名、replyCount 静态、关联 cardId 可选；dev 库专属，test profile 钉回仅 migration，接口测试自种） — 验证：V6 首落 dev 即揪出 V5 真 bug——`posts.cityCode VARCHAR(16)` 引 `cities.code CHAR(6)` 主键在 utf8mb4_0900_ai_ci（NO PAD）下 FK 比对含右补位 → 一切有效值 1452（V3 attractions 当时即 CHAR(6) 同型才幸免）；V5 改 CHAR(6) 并重置 dev/test 两库（V5 未归档、无存量数据，就地修）；Top10 演练：88/74/61/55/42/37/37/29/24/18 精确序，37 同分对由 publishedAt DESC 拉开（06 04:30 先于 07 03:00），id11/12 截断
- [x] 4.2 check.sh 全绿；spec↔TS↔DTO 三方对照；零 PV 冷启动演练（清 stats 表 → 榜单空块隐藏） — 验证：check.sh RESULT: PASS（后端 128/128 + tsc + vitest 49/49）；三方对照：lib/home.ts 类型 ↔ HomeService/HomePosts 投影逐键（editorPicks guide5/card4 判别联合、hotAttractions 4 键无 pv7、hotPosts 5 键、sceneEntries 3 键、post 详情 7 键、Cache-Control s-maxage=60）；零 PV 演练：备份→清 stats→重启→`hotAttractions.items:[]`→前端榜单 h2 零像素无 500→还原 7 行；A-入口同窗：dining 3 张 draft→5 tile 无空位→还原；P95：100 采样×1.05s 间隔全 200 无 429，p50 3.4ms/p95 4.2ms/max 4.6ms ≤300ms；Lighthouse 灰带见 3.1

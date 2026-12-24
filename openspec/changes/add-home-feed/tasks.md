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

- [ ] 3.1 `/` 首页：SSR+ISR 60s；四区块渲染（null/[] 区块整体隐藏无空态）；骨架屏与图片宽高比声明 — 验证：build + Lighthouse mobile-4G LCP ≤2.5s 留档
- [ ] 3.2 CTA + 场景卡入口：hero→`/ask`（未登录先登录浮层）、tile→`/cards/{slug}`；缺卡跳过 tile — 验证：路由测试；埋点 2 事件断言
- [ ] 3.3 静态详情页 `/posts/[id]`（服务端取 `/posts/{id}`，404 页复用） — 验证：typecheck + vitest
- [ ] 3.4 字典 key 全量（CTA/区块标题等） — 验证：copy 测试绿（zh 键集==en 键集）

## 4. 内容与收口

- [ ] 4.1 种子热帖 `db/seed/V6__seed_posts.sql` ≥10 条 Q&A（editor 署名、replyCount 静态、关联 cardId 可选；dev 库专属，test profile 钉回仅 migration，接口测试自种） — 验证：热帖流 Top10 排序正确
- [ ] 4.2 check.sh 全绿；spec↔TS↔DTO 三方对照；零 PV 冷启动演练（清 stats 表 → 榜单空块隐藏） — 验证：证据附 PR

# Tasks: add-community-placeholder

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。**须先获用户在 proposal.md「批准」处勾选，方可进入实现。**
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 复用面（`posts` 表 / 12 条 V6 种子 / `GET /api/v1/posts/{id}` / `posts/[id]` 只读页 / AI 转帖置灰按钮）由 `add-home-feed` 交付，**不在本清单重复实现**。

## 1. 数据层（V13 三表，纯结构）

- [ ] 1.1 先写 `SchemaMigrationTest` 对 `community_waitlist`/`comments`/`post_tags` 的逐列断言（红）——验证：`mvn -q -B -Dtest=SchemaMigrationTest test` 红（表不存在）
- [ ] 1.2 写 `V13__community.sql`（见 design.md DDL：waitlist + comments + post_tags；FK 复用 posts/tags/users，不动老表）——验证：1.1 转绿，且既有表列集不受影响（同测覆盖）
- [ ] 1.3 [no-test] 本地 dev 库跑一次迁移确认 V13 applied、`flyway_schema_history` 到 13——验证：`flyway_schema_history` success=1；三表在 `information_schema` 可见

## 2. 后端 waitlist 接口（唯一新端点）

- [ ] 2.1 先写 `WaitlistTest`（201 新入表 / 200 去重幂等不增行 / 400 缺 email / 400 非法格式 / 400 UNKNOWN_FIELD / 并发同邮箱不 5xx / data 不回显 email）——验证：`mvn -Dtest=WaitlistTest` 红
- [ ] 2.2 `WaitlistEntity`（`email VARCHAR(254)` 唯一，与 V13 逐列 `columnDefinition` 对齐）+ Service（trim→校验→查重→插入，捕 `DuplicateKeyException` 归一幂等）+ `WaitlistController` `POST /api/v1/community/waitlist`——验证：2.1 转绿
- [ ] 2.3 `SecurityConfig` 放行该公开 POST + 挂公开写桶限流——验证：无 JWT 可提交；超桶 429 `RATE_LIMITED`（测试覆盖一条）
- [ ] 2.4 更新 OpenAPI 快照 + `ResponseShapeWhitelist`（新端点与 `{code,message,data:{alreadyOnList}}` 形状）——验证：契约快照测试绿

## 3. 前端（落地页 + BFF + 接线）

- [ ] 3.1 `copy/en.ts`+`zh.ts` 加 `community.*`（title/soon/waitlistTitle/emailPlaceholder/submit/joining/success/alreadyOnList/error），`track.ts` 白名单加 `community_waitlist_join`——验证：`copy.test.ts` 键集相等 + `npm run typecheck`
- [ ] 3.2 先写 BFF 测试（`tests/community-bff.test.ts`，仿 `articles-bff`）再实现 `app/api/bff/community/waitlist/route.ts`（`forward` POST，`auth:false, write:true`）——验证：`vitest` 绿
- [ ] 3.3 `components/WaitlistForm.tsx`：客户端 email 校验 + 提交后 `track("community_waitlist_join")` + 按 `alreadyOnList` 幂等提示（成功/已在列表同屏）——验证：纯函数/组件 vitest
- [ ] 3.4 `app/community/page.tsx`：Coming soon 说明 + `<WaitlistForm/>`，en 默认/zh 辅助，移动优先——验证：`npm run typecheck` + dev 目视
- [ ] 3.5 `AskPanel` 置灰 CTA 指向 `/community`（href/提示口径；仍 `disabled`，不产生写请求）——验证：既有 AskPanel 测试不回归 + typecheck

## 4. 复用链路核验（不新增实现，仅取证）

- [ ] 4.1 [no-test] 核验 home `hotPosts` → `/posts/{id}` 只读详情 + V6 种子（12 条）在位，满足 F2——验证：跑 home 既有 PostsController 测试 + dev `curl /api/v1/home/sections | grep hotPosts` 与 `curl /api/v1/posts/{seedId}` 200

## 9. 收尾

- [ ] 9.1 `scripts/check.sh` 全绿
- [ ] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff
- [ ] 9.3 `docs/tracking-events.md` 登记 `community_waitlist_join`（文件缺则随本 change 建）[no-test]
- [ ] 9.4 归档：`specs/community/spec.md` delta 合入 `openspec/specs/community/spec.md`（全新 capability，全 ADDED），目录移 `changes/archive/YYYY-MM-DD-add-community-placeholder/`（见 openspec/AGENTS.md）

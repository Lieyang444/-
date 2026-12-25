# Tasks: add-community-placeholder

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。**须先获用户在 proposal.md「批准」处勾选，方可进入实现。**
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 复用面（`posts` 表 / 12 条 V6 种子 / `GET /api/v1/posts/{id}` / `posts/[id]` 只读页 / AI 转帖置灰按钮）由 `add-home-feed` 交付，**不在本清单重复实现**。

## 1. 数据层（V13 三表，纯结构）

- [x] 1.1 先写 `SchemaMigrationTest` 对 `community_waitlist`/`comments`/`post_tags` 的逐列断言（红）——验证：`mvn -q -B -Dtest=SchemaMigrationTest test` 红（表不存在）✔ 实跑红：12 跑 2 败（版本清单缺 `"13"`、`community_waitlist` 列集为空）
- [x] 1.2 写 `V13__community.sql`（见 design.md DDL：waitlist + comments + post_tags；FK 复用 posts/tags/users，不动老表）——验证：1.1 转绿，且既有表列集不受影响（同测覆盖）✔ 12/12 绿
- [x] 1.3 [no-test] 本地 dev 库跑一次迁移确认 V13 applied、`flyway_schema_history` 到 13——验证：`flyway_schema_history` success=1；三表在 `information_schema` 可见 ✔ 起 dev 双服务实测（:8090 health 200 触发 Flyway）：history 末行 `13 | community | success=1`（13 行全 success=1）；`wanderchina` 内 `community_waitlist`(3 列)/`comments`(7 列)/`post_tags`(2 列) 均在 `information_schema` 可见，`uq_waitlist_email`/`idx_comment_post`/`idx_pt_tag` 三索引在位；`ddl-auto=update` 未补出 spec 外列（列名逐列等于 V13）

## 2. 后端 waitlist 接口（唯一新端点）

- [x] 2.1 先写 `WaitlistTest`（201 新入表 / 200 去重幂等不增行 / 400 缺 email / 400 非法格式 / 400 UNKNOWN_FIELD / 并发同邮箱不 5xx / data 不回显 email）——验证：`mvn -Dtest=WaitlistTest` 红 ✔ 实跑红：8 跑 7 败（全 401 `AUTH_REQUIRED`，路径未放行且无 handler）
- [x] 2.2 `WaitlistEntity`（`email VARCHAR(254)` 唯一，与 V13 逐列 `columnDefinition` 对齐）+ Service（trim→校验→查重→插入，捕 `DuplicateKeyException` 归一幂等）+ `WaitlistController` `POST /api/v1/community/waitlist`——验证：2.1 转绿 ✔ 8/8 绿（`WaitlistTest` 7 + `WaitlistRateLimitTest` 1）
- [x] 2.3 `SecurityConfig` 放行该公开 POST + 挂公开写桶限流——验证：无 JWT 可提交；超桶 429 `RATE_LIMITED`（测试覆盖一条）✔ `waitlist-per-min=2` 覆盖下第 3 次 429 + `Retry-After∈[1,60]`，被拒请求不落库
- [x] 2.4 更新 OpenAPI 快照 + `ResponseShapeWhitelist`（新端点与 `{code,message,data:{alreadyOnList}}` 形状）——验证：契约快照测试绿 ✔ 快照 +92 行（新 operation 无 `security` 块 = 匿名，与 `PERMIT_ALL` 一致）；201/200 两态键集均为 `{code,message,data}` / `{alreadyOnList}`

## 3. 前端（落地页 + BFF + 接线）

- [x] 3.1 `copy/en.ts`+`zh.ts` 加 `community.*`（title/soon/waitlistTitle/emailPlaceholder/submit/joining/success/alreadyOnList/error），`track.ts` 白名单加 `community_waitlist_join`——验证：`copy.test.ts` 键集相等 + `npm run typecheck` ✔ 新增 `community.*` 12 键 + `ask.communityLink`，双语言键集对齐
- [x] 3.2 先写 BFF 测试（`tests/community-bff.test.ts`，仿 `articles-bff`）再实现 `app/api/bff/community/waitlist/route.ts`（`forward` POST，`auth:false, write:true`）——验证：`vitest` 绿 ✔ 4 例绿：缺写门头 403 不触达上游；游客照样转发且上游无 `authorization`；带 at 时挂 Bearer；429 `Retry-After` 穿透
- [x] 3.3 `components/WaitlistForm.tsx`：客户端 email 校验 + 提交后 `track("community_waitlist_join")` + 按 `alreadyOnList` 幂等提示（成功/已在列表同屏）——验证：纯函数/组件 vitest ✔ `tests/community.test.ts` 6 例绿（trim 不转小写 / 形状判据 / 打点路径与 body / 201·200 同路径拆封 / 缺 data 抛错）
- [x] 3.4 `app/community/page.tsx`：Coming soon 说明 + `<WaitlistForm/>`，en 默认/zh 辅助，移动优先——验证：`npm run typecheck` + dev 目视 ✔ typecheck 干净；整页 client 组件（首帧 `FALLBACK`=en 与 SSR 一致，`useEffect` 升级 zh），dev 目视待起服务
- [x] 3.5 `AskPanel` 置灰 CTA 指向 `/community`（href/提示口径；仍 `disabled`，不产生写请求）——验证：既有 AskPanel 测试不回归 + typecheck ✔ 按钮仍 `disabled`，仅括号说明内补 `<a href="/community">`

## 4. 复用链路核验（不新增实现，仅取证）

- [x] 4.1 [no-test] 核验 home `hotPosts` → `/posts/{id}` 只读详情 + V6 种子（12 条）在位，满足 F2——验证：跑 home 既有 PostsController 测试 + dev `curl /api/v1/home/sections | grep hotPosts` 与 `curl /api/v1/posts/{seedId}` 200 ✔ 测试侧：`HomeFeedTest`（hotPosts 排序/上限 10 + `/api/v1/posts/{id}` 200/404/400）在全量 268 绿内；dev 实测：`wanderchina.posts` 12 行、`home/sections` 200 出四区块且 `hotPosts.items` 10 条（键 `{postId,title,excerpt,replyCount,publishedAt}`，首条 `d0000000-…-000000000001`）、`GET /api/v1/posts/{该 id}` 200 带 `title/bodyMd/cardSlug`
- 附：新链路的活体取证一并落在此处（非清单项，起服务顺路取）——游客经 :3000 BFF `POST /api/bff/community/waitlist`（带 `x-bff-client`）首提 201 `{code,message,data:{alreadyOnList:false}}`，同邮箱再提 200 `alreadyOnList:true` 且表内仅 1 行、存值为后端归一后的 `e2e-traveler@example.com`（提交原文带空格与大写）；缺 `x-bff-client` 在 BFF 即 403 `BFF_CLIENT_REQUIRED`，不触达上游；`GET /community` SSR 200 出 Coming soon 文案 + email 输入框 + 提交控件 + 回首页链接；取证行已清理（`waitlist` 归零）

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿 ✔ RESULT: PASS（backend mvn test / frontend tsc / frontend vitest 三项 ok；改 WaitlistForm 后单独复跑 vitest 134/134 + typecheck 干净）
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff ✔ 自检修掉一处：`WaitlistForm` 成功分支漏 `setBusy(false)`，会让按钮永远停在 joining 且无法二次提交（改为 `finally` 复位）
- [x] 9.3 `docs/tracking-events.md` 登记 `community_waitlist_join`（文件缺则随本 change 建）[no-test] ✔ 文件新建并回填 `TRACK_EVENTS` 全量 18 事件（白名单为事实源，本表为可读镜像）
- [x] 9.4 归档：`specs/community/spec.md` delta 合入 `openspec/specs/community/spec.md`（全新 capability，全 ADDED），目录移 `changes/archive/YYYY-MM-DD-add-community-placeholder/`（见 openspec/AGENTS.md）✔ 新建 `specs/community/spec.md`（R1–R5，delta 全量为 ADDED 故合流即正文，补模块边界/测试锚点/两处草案裁决），目录移 `archive/2026-12-25-add-community-placeholder/`；`specs/README.md` 增行、`changes/README.md` 进行中→已归档

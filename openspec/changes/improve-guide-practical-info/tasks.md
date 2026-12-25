# Tasks: improve-guide-practical-info

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾；每项隐含 TDD（先写失败测试）。
> 前置：本 change 获用户批准后才动 `backend/src` 与 `frontend/src`；后端测试需本机 MySQL :3306（dev profile 带 seed）。
> 契约口径见 `proposal.md` 与本目录 `specs/guides/spec.md`；缺口出处见 `openspec/drafts/attraction-guides/spec.md` D17/D18/D19。

## 1. 数据层与契约（红）

- [ ] 1.1 新增 `backend/src/main/resources/db/migration/V9__transport.sql`：`ALTER TABLE attractions ADD COLUMN transport JSON NULL`（纯加列，不动既有列）；`SchemaMigrationTest` 增断言：列存在、类型 JSON、可空 — 验证：`mvn -Dtest=SchemaMigrationTest test` 绿；同库重复执行迁移不报错
- [ ] 1.2 `GuidesQueryTest` 增失败用例：详情 200 的 `attraction.transport` 为数组长（非 null）；DB 为 NULL 时归一 `[]`（S2.6 同规则）；admin 写侧 `mode` 非枚举 → 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="transport"` — 验证：三条用例按预期红

## 2. 后端实现（绿）

- [ ] 2.1 `GuidesService` 详情聚合读 `a.transport` 并 `parseJson` 归一为数组（NULL→`[]`），进 DTO；admin 视图不归一（保持 null＝未配置的编辑语义，与 S2.6 一致） — 验证：1.2 前两条转绿
- [ ] 2.2 `AdminContentService` 的 POST/PATCH 白名单增 `transport`，新增 `transportJson(body, errs)` 校验：数组 ≤6 项、`mode∈{metro,bus,ferry,train,taxi,walk,other}`、`line`/`station` ≤80 码点、`note` ≤200 码点、非对象元素/超长/超限 → 400 `fieldErrors` — 验证：`mvn -Dtest=GuidesQueryTest test` 全绿
- [ ] 2.3 `AdminGuidesTest` 补 admin 面：创建带 transport、PATCH 覆盖、PATCH 传 `null` 视为清空（落 NULL，公开读回 `[]`）、传字符串类型错配 400、体积仍受 64KB 闸约束 — 验证：`mvn -Dtest=AdminGuidesTest test` 全绿

## 3. 前端展示与控制台

- [ ] 3.1 `frontend/src/app/attractions/[slug]/page.tsx`：新增「Getting there」区块（交通 `<table>`：模式/线路/车站/备注）；开放时间由 `<ul>` 改 `<table>`（日/开/闭）；基础信息行加坐标（`lat,lng` 各 6 位小数）＋「Copy address」＋「Open in Amap」外链 `https://uri.amap.com/marker?position=<lng>,<lat>`（`rel="noopener"`；`transport` 为空或坐标缺失时整块不渲染，不做正文回退） — 验证：`npm run typecheck` ＋ 手工 SSR 输出走查（起 dev 或 `next build`）
- [ ] 3.2 `frontend/src/lib/copy/{en,zh}.ts` 增键：`guide.transport`、`guide.copyAddress`、`guide.openInAmap`、`guide.hoursTable.*`（列头）；`frontend/tests/copy.test.ts` 的 en/zh 同键集锁自动覆盖 — 验证：`npm test` 绿（A1：zh 取词典、服务端主语言仍 en）
- [ ] 3.3 `frontend/src/components/AdminConsole.tsx` 景点表单补 `openHours` 与 `transport` 两个 JSON 文本域（提交前本地预检形状并逐条提示，后端仍是唯一权威）；编辑已有景点时回填现值（admin 视图不归一，`null` 显示空） — 验证：控制台走查（草稿→填交通→保存→重进编辑值不丢）

## 4. 种子回填（人工整理，不写解析器）

- [ ] 4.1 京／沪两城攻略的「Getting in」人工转 `transport` 值（`db/seed/V4__seed_content.sql` 的 INSERT 增列值）；保留正文原样（结构化是补充，不删正文以免改变 RAG 语料） — 验证：本机 dev profile 起后端，`curl /api/v1/attractions/<slug>` 抽查 3 篇见结构化值
- [ ] 4.2 其余六城（XA/CD/CQ/HZ/GZ/SZ）同法回填；无轨道交通的景点如实留空或用 `bus`/`ferry`/`walk` — 验证：SQL 统计"有 transport 的 published 攻略数 ≥ 25"，并与正文抽查 5 篇逐条对账（线路/站名不串行）

## 9. 收尾

- [ ] 9.1 `scripts/check.sh` 全绿（mvn ＋ typecheck ＋ vitest）
- [ ] 9.2 浏览器走查一次：详情页三块（交通表/时间表/坐标外链）、移动端 375×667 表格不溢出、外链可达高德网页版；admin 编辑 transport 往返
- [ ] 9.3 三方对照：`transport` 形状在 R6 表 ↔ `GuidesService` 归一 ↔ 详情页渲染逐字段一致；新增文案键 en/zh 对齐
- [ ] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（R2 S2.1/S2.7、R6 新行），目录移入 `changes/archive/YYYY-MM-DD-improve-guide-practical-info/`，并把 `drafts/attraction-guides/spec.md` 的 D17/D18/D19 标为已闭合、§4 的 F4 行改为达成

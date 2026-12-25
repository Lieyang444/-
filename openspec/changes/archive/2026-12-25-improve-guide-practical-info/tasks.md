# Tasks: improve-guide-practical-info

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾；每项隐含 TDD（先写失败测试）。
> 前置：本 change 获用户批准后才动 `backend/src` 与 `frontend/src`；后端测试需本机 MySQL :3306（dev profile 带 seed）。
> 契约口径见 `proposal.md` 与本目录 `specs/guides/spec.md`；缺口出处见 `openspec/drafts/attraction-guides/spec.md` D17/D18/D19。

## 1. 数据层与契约（红）

- [x] 1.1 新增 `backend/src/main/resources/db/migration/V9__transport.sql`：`ALTER TABLE attractions ADD COLUMN transport JSON NULL`（纯加列，不动既有列）；`SchemaMigrationTest` 增断言：列存在、类型 JSON、可空 — 验证 2026-12-25：`mvn -Dtest=SchemaMigrationTest test` 9/9 绿。版本断言 `containsExactly("1","2","3","5","7","8","9")`（test profile 每 JVM clean→migrate，即空库重放证明）；`attractionTransportColumnIsNullableJson` 断言 `information_schema` 的 `DATA_TYPE=json`/`IS_NULLABLE=YES`，并插空行读回 null、`JSON_EXTRACT(transport,'$[0].station')`、`JSON_TYPE=ARRAY`
- [x] 1.2 `GuidesQueryTest` 增失败用例：详情 200 的 `attraction.transport` 为数组长（非 null）；DB 为 NULL 时归一 `[]`（S2.6 同规则）；admin 写侧 `mode` 非枚举 → 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="transport"` — 验证：先写后实现，`s2_1` 存在断言与 `s2_7_transportNormalizedToDto` 在实现前红、实现后绿；admin 侧非枚举用例见 2.3

## 2. 后端实现（绿）

- [x] 2.1 `GuidesService` 详情聚合读 `a.transport` 并 `parseJson` 归一为数组（NULL→`[]`），进 DTO；admin 视图不归一（保持 null＝未配置的编辑语义，与 S2.6 一致） — 验证：1.2 前两条转绿（未配置 `isArray() && hasSize(0)`；`UPDATE attractions SET transport=?` 后读回 2 项且 `bodyMd` 不含 `metro` 证两形态互不污染）；admin 视图 `attractionView` 走 `parseJson` 不归一，由 2.3 的 null 用例锁住
- [x] 2.2 `AdminContentService` 的 POST/PATCH 白名单增 `transport`，新增 `transportJson(body, errs)` 校验：数组 ≤6 项、`mode∈{metro,bus,ferry,train,taxi,walk,other}`、`line`/`station` ≤80 码点、`note` ≤200 码点、非对象元素/超长/超限 → 400 `fieldErrors` — 验证：`AdminContentController.ATTRACT_FIELDS` 同步加列（否则先撞 UNKNOWN_FIELD 400）；`mvn -Dtest=GuidesQueryTest test` 12/12 绿
- [x] 2.3 `AdminGuidesTest` 补 admin 面：创建带 transport、PATCH 覆盖、PATCH 传 `null` 视为清空（落 NULL，公开读回 `[]`）、传字符串类型错配 400、体积仍受 64KB 闸约束 — 验证 2026-12-25：`mvn -B -Dtest='SchemaMigrationTest,GuidesQueryTest,AdminGuidesTest' test` → Tests run 35, Failures 0, Errors 0（AdminGuides 14 / GuidesQuery 12 / Schema 9，BUILD SUCCESS）。`r6_transportFieldAndRoundTrip` 覆盖：mode 非枚举 / 元素非对象 / 7 项超限 / line 81 码点 / note 201 码点 → 400 `fieldErrors[].field=transport`；创建 201 → GET 读 station；PATCH 覆盖为 ferry；`{"transport":null}` → admin 读回 isNull 且 DB 落 NULL 且 `nameEn` 未被连带改写；仅 `{"mode":"walk"}` 合法。64KB 闸与判定序属 Gate 既有契约，由既有 `GateTest` 覆盖，未重复

## 3. 前端展示与控制台

- [x] 3.1 `frontend/src/app/attractions/[slug]/page.tsx`：新增「Getting there」区块（交通 `<table>`：模式/线路/车站/备注）；开放时间由 `<ul>` 改 `<table>`（日/开/闭）；基础信息行加坐标（`lat,lng` 各 6 位小数）＋「Copy address」＋「Open in Amap」外链 `https://uri.amap.com/marker?position=<lng>,<lat>`（`rel="noopener"`；`transport` 为空或坐标缺失时整块不渲染，不做正文回退） — 验证：`npm run typecheck` 0 错（新增 `TransportItem` 入 DTO 接口、`modeLabel`/`fmtCoord`/`amapUrl` 模块级 helper、`hasGeo` 守卫）；复制地址为 `"use client"` 新组件 `CopyAddress.tsx`（仿 `SourceLinks.tsx`，剪贴板不可用则静默）；SSR/浏览器实渲染走查归 9.2
- [x] 3.2 `frontend/src/lib/copy/{en,zh}.ts` 增键：`guide.transport`、`guide.copyAddress`、`guide.openInAmap`、`guide.hoursTable.*`（列头）；`frontend/tests/copy.test.ts` 的 en/zh 同键集锁自动覆盖 — 验证 2026-12-25：`npm test` 74/74 绿（8 文件，`copy.test.ts` 3/3）；实际增 23 键＝guide 段 19（含 `guide.coordinates`、`guide.transportTable.*`、`guide.mode.{metro,bus,ferry,train,taxi,walk,other}`）＋ admin 段 4（`admin.field.openHours`/`admin.field.transport`/`admin.editAttraction`/`admin.jsonShape`）；zh 取词典、服务端主语言仍 en（A1）
- [x] 3.3 `frontend/src/components/AdminConsole.tsx` 景点表单补 `openHours` 与 `transport` 两个 JSON 文本域（提交前本地预检形状并逐条提示，后端仍是唯一权威）；编辑已有景点时回填现值（admin 视图不归一，`null` 显示空） — 验证 2026-12-25：`npm run typecheck` 0 错。新建表单在 city 后插两个 `textarea` + `role="alert"` 形状提示 + `disabled={busy || aFormBad}`；编辑走新增的「实用信息」PATCH 面板（`pForm`/`practicalForm`/`savePractical` → PATCH `/admin/attractions/{id}` → 重取详情 → `refresh()`），与攻略编辑互不干扰。控制台真实点击走查归 9.2（需后端+浏览器）；PATCH 局部性已由 2.3 的 null 用例在后端侧锁住

## 4. 种子回填（人工整理，不写解析器）

- [x] 4.1 京／沪两城攻略的「Getting in」人工转 `transport` 值；保留正文原样（结构化是补充，不删正文以免改变 RAG 语料） — **落地位置更正（实现期发现，已回写 proposal §What Changes/影响面）**：原计划改 `db/seed/V4__seed_content.sql` 的 INSERT 列值不可行——Flyway 按版本号排序，V4 早于 V9（加列）执行，空库首启会因列不存在失败；改为新种子文件 `backend/src/main/resources/db/seed/V10__seed_transport.sql`（34 条 `UPDATE attractions SET transport=… WHERE slug=…`，与 V4/V6 同处 `db/seed` 的 dev-only 通道，位置隔离与号位顺延裁决一致）。验证 2026-12-25：本机 dev profile 起后端（Flyway `Current version 7 → 8 → 9 → 10 Successfully applied 3 migrations`），`curl :8090/api/v1/attractions/{the-forbidden-city,terracotta-army,lingyin-temple}` 分别见 1/2/2 条结构化值（mode/line/station/note 齐全，`transport` 无 line/station 的 taxi 项不出现空键）
- [x] 4.2 其余六城（XA/CD/CQ/HZ/GZ/SZ）同法回填；无轨道交通的景点如实留空或用 `bus`/`ferry`/`walk` — 验证 2026-12-25：dev 库统计 34/34 篇 published 攻略的景点带 `transport`（门槛 ≥25；分城 BJ 5、SH 5、XA/CD/CQ/HZ/GZ/SZ 各 4，另 1 条无 transport 者是早前浏览器 E2E 造的 `e2e-bund-night`，非种子）。mode 分布 metro 32／bus 5／taxi 4／ferry 3／train 2／other 1／walk 1；无地铁的灵隐寺＝bus+taxi、八达岭＝train(S2)、青城山＝train+bus、白云山＝metro+walk、西湖＝metro+ferry，均无臆造 metro。SQL 复核：`over6=0`、`JSON_VALID` 全通过、非枚举 mode 0 条、`station/line/note` 实测最长 50/21/139 码点（上限 80/80/200）；另在一次性 scratch 库按版本序重放 V1→V10 全链（含 V4 种子）零报错后删库，证明新文件在空库首启同样成立。正文抽查 5 篇（the-forbidden-city/terracotta-army/mount-qingcheng/lingyin-temple/yangtze-cableway）逐条对账：线路与站名与「Getting in」段一一对应、无串行

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿（mvn ＋ typecheck ＋ vitest） — 验证 2026-12-25：`sh scripts/check.sh` → `RESULT: PASS`（backend mvn test ／ frontend tsc --noEmit ／ vitest 三项 [ok]；结构合规段含本 change 的 proposal+tasks）
- [ ] 9.2 浏览器走查一次：详情页三块（交通表/时间表/坐标外链）、移动端 375×667 表格不溢出、外链可达高德网页版；admin 编辑 transport 往返 — **交用户执行**（项目纪律：E2E/浏览器验证不入自动门禁，见 `project.md` 测试框架行与 D16）。已备好的执行条件：dev 库已升到 v10 且 34 篇种子带 `transport`（`curl :8090/api/v1/the-forbidden-city` 等已实测有值）；对照口径＝S2.7（空数组整块不渲染、坐标缺失不出外链）
- [x] 9.3 三方对照：`transport` 形状在 R6 表 ↔ `GuidesService` 归一 ↔ 详情页渲染逐字段一致；新增文案键 en/zh 对齐 — 验证 2026-12-25：R6 `transport` 行（≤6 项／`mode` 枚举／`line`·`station` ≤80／`note` ≤200）↔ `AdminContentService.transportJson` 常量 `TRANSPORT_MODES` 与 `optText` 上限逐项对应 ↔ 详情页四列 `mode/line/station/note`（`tr.line ?? ""` 等三处可选链）↔ 读侧 `GuidesService.detail` 走 `parseJsonArrayOrEmpty`（NULL→`[]`）而 `attractionView` 不归一，与 S2.6 括注一致；文案键 23 个（guide 19＋admin 4）en/zh 同步，`copy.test.ts` 键集锁绿。种子实测最长 station/line/note＝50/21/139 码点，未触上限
- [x] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（R2 S2.1 加 `transport`、S2.6 归一清单加 `transport`、新增 S2.7、R6 加 `transport` 行 ＋ `lastVerifiedAt` 括注、数据结构段登记 V9/V10 号位裁决、验收段加 S2.7 条目），目录移入 `changes/archive/2026-12-25-improve-guide-practical-info/`；`drafts/attraction-guides/spec.md` 的 D17/D18/D19 改为已闭合、§4 的 F4 行改为已达成、A4/A4.2 改为已生效口径；`changes/README.md` 与 `specs/README.md` 索引同步

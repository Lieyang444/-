# Tasks: add-weekly-fact-auto-refresh

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 本 change 的"TDD"有一条额外硬门：**任何自动写库通路必须先写出"它误写了"的失败测试**（3.1–3.4），看到红才允许实现。
> 前置：0.x 不做完，禁止开始 3.x——证据链跨机不一致时，自动面必然整轮假红（design D0）。

## 0. 前置（不做完不开自动面）

- [x] 0.1 新增 `.gitattributes`，把 `docs/collect/snapshots/**`、`docs/collect/fixtures/**`、`docs/collect/robots/**`、`docs/collect/runs/**` 定为 `-text`（按字节入库），并加 `* text=auto` 之外的显式豁免 — 验证：`git add --renormalize docs/collect` 后 `git ls-files --eol docs/collect/snapshots | head` 全部 `binary`/`-text` 语义；对同一快照文件在 `core.autocrlf=true` 与 `false` 两种 checkout 下 `sha256sum` **完全相同**（这就是缺陷④的闭环证据）
  - 实测（2026-12-29）：`.gitattributes` **刻意不含 `* text=auto`**（会把全仓 renormalize，属越范围夹带），只对证据路径 + `backend/src/test/resources/openapi/contract.snapshot.json` 设 `-text`。
  - 修复前的漂移证据：同一快照 `git checkout` 出来 1188 B → 1212 B、sha256 `9ca81d1798cc816f…` → `80cd6ee12a8996ea…`（CRLF 化 ⇒ R13 S13.2 证据门整轮拒写）。
  - 修复后：`git ls-files --eol docs/collect/snapshots` 全部 `attr/-text`；`git check-attr text` 对快照与契约快照均 `unset`；`git -c core.autocrlf=true checkout-index` 到临时目录后三个文件 sha256 与 index blob **逐字节相同**（`9ca81d1798cc816f` / `1bc8521566da64d7` / `733be7a8f405337c`）。
  - renormalize 未破坏证据：`git add --renormalize docs/collect backend/src/test/resources/openapi` 前后 `git ls-files -s` 的 md5 同为 `e0ca36b7e2e5`（blob 零变化）；改前先把 2 个 `i/lf w/crlf` 文件的 worktree 归一到 index 字节。临时目录已清理。
- [x] 0.2 修正 `docs/collect/README.md:15` 的迁移号漂移（写作 V24，实际 `V23__attraction_rating.sql`；`db/migration` 无 V24） — 验证：`ls backend/src/main/resources/db/migration | sort -V` 输出与文档引用逐条对得上
  - **本项经实测否定：不存在漂移，文档不改。** 我一度只查 `db/migration` 就断言 V24 缺失、把 README 改成 V23，那是错的：`backend/src/main/resources/db/seed/V24__seed_attraction_ratings.sql` 确实存在，而 `application.yml:35` 的 dev locations 是 `classpath:db/migration,classpath:db/seed`（test 只挂 `db/migration`）⇒ `README.md:15` 引用正确。误改已回滚（`git diff --stat docs/collect/README.md` 为空）。教训：查迁移必须按环境的 locations 同时看两个目录。
- [x] 0.3 按 U1 的裁决（用户已确认：方案①）改写 `specs/guides` R2 S2.4 的 `stale` 判据 — 验证：新判据在"7 天节奏跑通"的前提下**仍可被触发**（写一条让它亮的测试或给出可复算的算例），不得留下永不成立的布尔
  - 用户已裁：**方案①「连续 N 轮没采到」**。判据与可复算算例见 `design.md` **D9**（`zero_run_streak ≥ N`，N 默认 2。算例：第 1 轮 applied ⇒ streak=0；第 2 轮该源 `robots-disallowed` ⇒ streak=1；第 3 轮 `no-fields` ⇒ streak=2 ⇒ `stale=true`，徽标仍可亮，不是永不成立的布尔）。实现期测试随 §3 落。
  - **落笔位置更正（不提前写事实源）**：`openspec/specs/` 只记已生效行为，判据文本 SHALL NOT 在实现前写进 `specs/guides/spec.md`——它随 §5.1 的 delta 在归档时合入。本项现在完成的只有"裁决 + 算例"。
  - 代价如实登记（见 D9）：① 需要"每轮 × 每景点的产出结局"这份状态，而 D5 的 `attraction_field_history` 按 D7 只在**真写入**时留行 ⇒ 零产出轮次无从计数 ⇒ V28 需再加一张轮次表，§2.1 的验证范围随之扩大（§2 未获批，此处只登记后果，不动代码）。

## 1. 名单与逐源可采性实测（design U3）

- [x] 1.1 列出 `attractions` 表现有 slug 全集（含 `status`），与"全国 TOP20"逐条对齐，产出候选清单进 `design.md` §U3 — 验证：清单里每个 slug 都能在本库查到；库内不存在的一律标 `out-of-scope-new-spot`（R14 S14.3 会拒新景点候选，建景点是人的事，本 change 不开口子）
  - 实测（2026-12-29）：库内 **34 处 / 8 城，`status` 全为 `published`**（`V4__seed_content.sql:23-59`），无 draft ⇒ 自动写入必走 S7.1 入队分支。清单 19 个 `attractionId` 逐条 `includes()` 校验**全部命中种子**（脚本输出 19 行 `OK`，零 `MISS`）⇒ 不产生任何新景点候选。对齐结果与落选名单见 `design.md` §U3 §1.1。
- [x] 1.2 逐源做**可采性实测**：重取该 host 的 `robots.txt` 落 `docs/collect/robots/` → 判定目标 URL 是否被禁 → 抓取 → 跑 `run.mjs` 的 `FIELD_MARKERS`/时间串判据 — 验证：产出可采性表（slug｜来源 URL｜robots 判定｜字段命中数｜结论 可采/空手），**空手的源如实记 0 产出**，不换 UA、不打 `/ajax*`、不加查询串
  - 两轮在线真实作业（未换 UA、未加查询串、未打 `/ajax*`、未造 Referer）：
    `20261229T130149Z`（17 源，13 产出，34 请求，180.6 s）→ 按实测换源 2 处＋补源 2 处 →
    `20261229T131042Z`（**19 源 / 16 产出 / 3 空手 / 38 请求 / 188.7 s / 退出码 0**）。
  - 可采性表：`design.md` §U3 §1.2；逐源详账（sha、快照字节、robots 归档字节、未归档 robots 的弱依据）：
    `docs/collect/runs/20261229T131042Z.md`、`docs/collect/runs/20261229T130149Z.md`。
  - **空手如实记 0 产出**：八达岭（`innerText` 0 码点）、迪士尼（首页 6691 码点 0 标记／攻略页 0 码点，两次都空手）、西湖（3818 码点但既无字段标记也无时间串）。
  - **本轮新增的两条设计约束**（写进 `design.md` §U3，§2 起生效）：① `UNIQUE(snapshotSha)` 幂等在 7 天节奏下不成立（故宫 388 行正文跨天只有第 167 行天气 `-5°→-7°` 变，sha 就换；SPA 源同轮内都不稳）；② 3/19 席为结构性空手 ⇒ 按 D9 从第 2 轮起常驻 `stale`，"全自动"的已量化代价 16%。
- [x] 1.3 `docs/collect/plan.json` 钉死最终清单（≤20 行），每行含 `attractionId`/`sourceKind:"official"`/`sourceUrl`/`slug`/`fixture` — 验证：行数 ≤20（`docs/collect/README.md:86` 一期上限）；`node docs/collect/run.mjs --offline --plan docs/collect/plan.json` 退出码 0
  - `plan.json` = **19 行**（`rows 19 / ids 19` 唯一）；`--offline` 复跑 → **`EXIT=0`**、`sources:19`、`requests:0`、`produced:1`、18 行 `skipped:'fixture-missing'`（新加的诚实账本守卫生效：缺夹具不再被 `ENOENT` 冒充成 `render-error`）。
  - **该绿只证明清单形状合法与 robots 归档齐备**，不证明字段可采性——为 18 个真实源造合成夹具等于造数（`README:27`＋collection 件 D10「不造数」）。范围声明写在 `docs/collect/runs/20261229T131435Z.md`。
  - 第 20 席刻意空置（西溪湿地／大雁塔／青城山的开放信息只在景区微信公众号，无官方网页面；其余落选者是无官方主体的开放式公共区域）——凑满 20 席只能引入 OTA 聚合页，与"官方来源当主源"的裁决冲突。理由记在 `design.md` §U3 §1.1。

## 2. 迁移与历史表

- [x] 2.1 写 `V28__attraction_auto_refresh.sql`（`attraction_field_history` + `attraction_refresh_run`，形状见 design §数据/接口形状） — **已完成 2026-12-29**：列名按仓库既有判例取 camelCase，故是 `valueHash` 而非 `value_hash`（design 形状块已同步）；两表都不建 FK（V27 判例 ① 同向，理由写进迁移头部 ③）；`idx_afh_target` 末位带 `id DESC` 同毫秒 tiebreaker（随 V27 `idx_fact_status`）。先红：`Tests run: 24, Failures: 2`（新形状断言 + 号位清单）→ 后绿：`Tests run: 24, Failures: 0, Errors: 0` + `BUILD SUCCESS`；全量 `sh scripts/check.sh` 末行 `RESULT: PASS`（含 JaCoCo 门）。验证：`SchemaMigrationTest` 逐列断言（列名/类型/可空/索引）通过；按 D10 断言 `value_hash` 列存在且**不带唯一约束**；`attraction_refresh_run` 轮次表逐列断言；空库 clean→migrate 可重放两次
- [x] 2.2 历史写入与 actor 口径（`auto:refresh` vs operator）— **已完成 2026-12-29**：`AttractionFieldHistory`（`guides/facts`）成为 `attraction_field_history` 的**唯一写入口**，人工面与自动面只差 `actor` 字符串、共用同一套 SQL（否则"谁改的"只有一半历史能答）；`valueHash = SnapshotStore.sha256(新值 canonical JSON)`，实测断言"同一份 JSON 跨景点跨 actor 同 hash"，坐实 D7 能用它判"值没变"。`byRun(runId)` 按 `appliedAt DESC` 返回，为 §3.6 倒序还原备好；两张新表已登记进 `AbstractIntegrationTest` 清表清单。先红：`找不到符号 / 程序包AttractionFieldHistory不存在`（BUILD FAILURE）→ 后绿：`Tests run: 3, Failures: 0, Errors: 0`；全量 `sh scripts/check.sh` → `RESULT: PASS`。**踩到并登记的坑**：裸 `queryForList` 读回的 `appliedAt` 是会话时区裸值（写 13:10:42.123 → 读 05:10:42.123，`connectionTimeZone=UTC` + JVM +08:00），断言时刻必须走 `byRun` 这条生产读路径，否则换 JVM 时区就假红——已写成测试内注释。验证：`AttractionFieldHistoryTest` 断言自动面写入的行 `actor='auto:refresh'` 且 `fact_id` 指向真实候选行

## 3. 自动采纳面（先红后绿）

- [x] 3.1 失败测试：`ids` 指向的候选含白名单外字段（`description`/`nameZh`/`rating`/`lat`）→ 整请求 400 `UNKNOWN_FIELD` + `fieldErrors.field=<字段>` 且 `attractions` 逐列不变 — **已完成 2026-12-29**：`AutoAcceptTest.candidateCarryingFreeTextFieldIsRefusedWholeRequestWithZeroWrites` 断言 400 `UNKNOWN_FIELD`、`fieldErrors[0].field == "description"`（点名那个字段，不是 `ids`）、`attractions` 逐列不变、`index_outbox` 零增长、历史零行。实现＝`AutoRefreshService`（`AUTO_FIELDS = {openHours,ticketPriceNote,addressEn,sourceLinks}`）在**计划阶段**短路，落库全部转交 `FactsService.accept`（同一道白名单门、同一条 outbox 实现，D3）。先红：`Tests run: 2, Failures: 2`（两端点未挂，404）→ 中间红：`500`（`first()` 用 `stream().findFirst()`，列值为 NULL 时元素为 null 直接 NPE——自动面最常见的输入就是"该字段还没填"）→ 后绿：`Tests run: 2, Failures: 0, Errors: 0` + `BUILD SUCCESS`。**三条踩坑登记**：① 自由文本必须放进候选的 `fields` 里（放到 fact 顶层先撞 `VALIDATION_FAILED facts[0].description`，那是导入面的门，会遮住本条要测的 404/400）；② 本仓 Jackson 3 没有 `getNodeFactory()`／`node.objectProperties()` 判例（改 `ObjectNode.put("v", s).get("v")` 与 `propertyNames()` + `TreeMap`）；③ MySQL JSON 列会规范化键序，所以 D7 比的是**键排序后的 canonical JSON**，逐字符比会周周判"变了"。验证：见上，全量 `sh scripts/check.sh` → `RESULT: PASS`。这是 A4 不被自动面旁路的那道门
- [x] 3.2 diff 口径（design D7）：与现值相同的字段不写、不入队、不记历史 — **已完成 2026-12-29**：按 D10 用**同一页面两份 `snapshotSha` 不同、字段值相同**的快照构造——新夹具 `docs/collect/snapshots/fixture/official__www.dpm.org.cn__visit-shajitter.txt` 只在正文尾部追加一行页面天气（事实一字未动），sha 从 `9ca81d17…` 变到 `f8f3743a…`（复刻 `docs/collect/runs/20261229T131042Z.md` §跨天对照那个第 167 行天气抖动）。run-1 `applied:2 / attractions:1` + 历史 2 行 + outbox 1 行；run-2 用 JITTER 快照 ⇒ `applied:0 / skipped:2`、`attractions` 逐列不变、`index_outbox` 仍 1 行、`attraction_field_history` 仍 2 行。验证：`AutoAcceptTest.unchangedValuesOnANewShaWriteNothingAndEnqueueNothing`；判据是**值**而非 sha（判 sha 等于每周白付一遍重嵌成本）
  - **本轮已裁（2026-12-29，用户）**：值未变的候选 SHALL NOT 留在 `pending`——`status` ENUM 扩展出 `auto_applied`/`auto_skipped`（见 design D10 ④ 的裁决段）。实现随 §3.4 落（含 **V29** 那条 `ALTER … MODIFY COLUMN status ENUM(...)`——不是回改 V28，理由见 §3.4 与 design D10 ④——与 `SchemaMigrationTest` enum 串断言），本轮不动形状。
- [x] 3.3 预算门（design D4，值取 §6.2 实测）：超限 → 409 `AUTO_REFRESH_BUDGET_EXCEEDED` + `{budget, attempted}` + **同轮零写入** — **已完成 2026-12-29**：`AutoRefreshBudgetTest` 三例。先红：`Tests run: 3, Failures: 2, Errors: 1`（两条 `expected: 409 but was: 200`＝门不存在；一条 `EmptyResultDataAccessException`＝轮次表没人写）→ 后绿：`Tests run: 5, Failures: 0, Errors: 0`（含 `AutoAcceptTest` 两例不回归）+ `BUILD SUCCESS`。落法：门在**计划阶段之后、任何写入之前**（`requireWithinBudget`），"整轮零写入"首先是"根本没写过"，`@Transactional` 回滚只是第二道保险；数值每请求现读 `Environment`（判例 `app.admin.user-ids`），§6.2 实测后收紧改配置即可。新键 `app.auto-refresh.budget.per-attraction-fields` / `global-fields`（`application.yml`），**默认值 4/80 是【结构上界】不是经验阈值**（白名单 4 字段 × 20 席上限），所以现在它只拦形状失控，U2 的真数值仍待 §6.2，不得据这两个数宣称预算已定。409 随 `@ApiResponse` 申报进契约（判例 `AuthController:79`）并重生成快照：`auto-accept` 现为 `200/400/401/403/409/429`（200 未被申报顶掉，已逐条核对）。
  - **与验证条目的偏差如实登记**：用的是"1 个越界景点 + 1 个本该放行的景点"，不是"19 正常 + 1 越界"。逐条实现被证伪只需要一个"没越界却被写"的反例，而 19 席要 19 份证据文件——真实证据只有 `official__www.dpm.org.cn__visit.txt` 与其抖动版，造 17 份假夹具等于造数（collection 件 D10）。两条断言都逐列比 `bizSnapshot`（含 `updatedAt`），越界例另断言 `index_outbox` 零增长、历史零行、候选 `status='pending'` 仍为 2。
  - **顺带落 D9 的状态源**：`AttractionRefreshRunLog` 成为 `attraction_refresh_run` 唯一写入口，成功轮挂外层事务（账与写入同生共死）、拒写走 `REQUIRES_NEW`（否则这行跟着 409 回滚，D8 的"连续拒写次数"恒为 0）；`ON DUPLICATE KEY UPDATE` 让同 `runId` 重跑不成 500（与 R13 S13.4"重跑不是错误"同向），`previousStreak` 刻意排除本 runId。**streak 口径细化**：`applied`/`unchanged` 都归零——D9 数的是"连续几轮没<b>采到</b>"，不是"连续几轮没写"，否则一个常年不变的官方源会把好景点判成 `stale`（已写成断言）；`refused` 原样结转；`skipped`（本轮该景点没产出候选）才 +1，但**服务端无从知道**——见 §3.4 的未决缺口。
  - 环境实录：本轮 `mysqld` 掉线（`Communications link failure` / `Connection refused :3306`，与代码无关），按 `harness/env.md:47-53` 手起进程并按 ② 重设 `max_connections=400` 后才跑测试。
- [x] 3.4 与 R14 同口径的拒绝分支：候选不存在 → 与 R14 S14.6 同形；`attractionId` 为 NULL（新景点候选）→ 与 S14.3 同形拒绝；`ids` 空数组 → 400 `VALIDATION_FAILED` — 验证：三条各有断言，且拒绝时零写入；按 D10 加一条：自动采纳/跳过的候选 SHALL 落终态 `auto_applied`/`auto_skipped`，人工待审队列（R14 口径）行数零增长 — **已完成 2026-12-29**：`AutoRefreshRejectionsTest` 四例。先红：`Tests run: 4, Failures: 1`（`expected: "auto_applied" but was: "accepted"`＝终态没人写）→ 后绿：`Tests run: 44, Failures: 0, Errors: 0` + `BUILD SUCCESS`（同批跑的 `AttractionFactsTest` 11、`AutoAcceptTest` 2、`AutoRefreshBudgetTest` 3、`SchemaMigrationTest` 24 均不回归）；全量 `sh scripts/check.sh` 末行 `RESULT: PASS`（117.8 s）。
  - **开工前必读的两条登记**：① 终态口径已由用户裁决为**扩展 `status` ENUM**（`pending|accepted|rejected|auto_applied|auto_skipped`，见 design D10 ④）⇒ 本项要连带改 V28（追加 `ALTER TABLE attraction_facts MODIFY COLUMN status …`）、`SchemaMigrationTest:1016` 的 enum 串断言，并在 §5.1 为 `status` 域补 MODIFIED delta；`AutoRefreshService` 里 `applied` 走 `facts.accept` 后再改 `auto_applied`，`unchanged` 直接写 `auto_skipped`。② **`skipped` 轮次行服务端写不出**——`auto-accept` 只收到"有候选的 ids"，不知道本轮名单里谁空手（八达岭/迪士尼/西湖这 3 席结构性空手正是用户裁定保留的）。D9 的 `stale` 与 D8 的空手账都卡在这里，需先定作业↔服务端契约：`auto-accept` 带轮次 roster，还是另开一个 refresh-report 端点（后者与 D8"只加一个窄只读端点"不冲突但多一条写面）。**这条不定，§0.3 承诺的"实现期测试随 §3 落"只能落一半**（`applied`/`unchanged` 的归零已落，累加路径落不了）。**§3.4 完工时仍未决**，见下条登记。
  - **①的落地更正**：形状新增走**新号 `V29__attraction_facts_auto_status.sql`，不回改 V28**——V28 已在 dev 库应用，编辑已应用迁移会让下一次 migrate 按 checksum 直接 `validate failed`（改历史迁移不是发布，是造一台能跑、另一台跑不起来的状态）。`ALTER … MODIFY COLUMN` 是**整列重定义**，`DEFAULT 'pending'` 必须与新成员一起重述，否则导入面"导入即 pending"的默认值被静默丢掉。`SchemaMigrationTest` 号位清单加 `"29"`、enum 串断言改五值，另加"`auto_applied`/`auto_skipped` 可落库 + `'auto'` 未知值仍被 `DataIntegrityViolation` 拒"两条断言；design D10 ④ 的"V28 追加"措辞已同步更正。
  - **三条拒绝分支首跑即绿，如实登记这不是"先红后绿"**：它们不是本项新写的行为——§3.1 落 `AutoRefreshService.planOf`/`requireIds` 时已按 R14 同形实现（未知 id 404 `NOT_FOUND`、`attractionId` NULL 400 `FACT_NOT_MATCHED`、空 `ids` 400）。本项对它们是**补契约断言**：混合轮（真候选在前 + 不存在的 id 在后）逐列比 `bizSnapshot`、`index_outbox`/`attraction_field_history`/`attraction_refresh_run` 四张表零行，且同轮那条真候选仍 `pending`。真红只出现在终态那条。
  - **终态写法**：`applied` 走 `facts.accept`（它照旧写 `accepted`）后由新方法 `FactsService.markAutoApplied` 换成 `auto_applied`，`updatedAt` 刻意不盖第二次（否则"这行什么时候定的"有两个答案）；`unchanged` 走 `markAutoSkipped`，其 `appliedFields`/`appliedAt`/`decidedBy` 断言为 `NULL`——给自动终态伪造一个 operator 签名等于把审计痕迹变成谎言（D5）。**未对齐候选留在 `pending`**：那是等人的活，自动面无权把它判成任何终态。人工通路语义零改动由同一用例里"operator 采纳 `b` 仍是 `accepted`"那条断言守着。零增长判据是 `COUNT(*) WHERE status='pending' = 0`（本件无 GET 候选面，队列就是这一条 SQL）。
  - **顺带修掉一处 §3.3 留下的隐藏 flake**：`AutoRefreshBudgetTest.budget()` 把 `MapPropertySource("autoRefreshBudget")` 挂进**共享 Spring 上下文**的 `Environment` 却从不摘除 ⇒ 红不红取决于类执行顺序。实录：本项首跑正常轮被判 `409 AUTO_REFRESH_BUDGET_EXCEEDED / budget:1`（那是为反例设的值）。补 `@AfterEach removeBudgetOverrides()` 后同批连跑绿。教训与 `AbstractIntegrationTest` 清限流桶/清缓存同条：**挂进上下文的覆盖就是跨用例状态，必须在用例结束时撤销**。
  - 自己踩的两条也登记，免得下一个代理照抄：① 造候选的 `candidate()` 把外层 `{` 连同 `attractionId` 一起放进条件分支 ⇒ 首跑四例全红在 `MALFORMED_REQUEST`，长得极像"门不存在"；② `index_outbox` 断言忘了"人工采纳 `b` 自己也入队一次" ⇒ 改成断言 `outboxAfterManual + 1` 的前后差，别把别人的队记账算到自动面头上。
  - **终态即终态的代价，算过再登记**：`auto_applied`/`auto_skipped` 从此也吃 S14.6 的"再裁决 409"——人工不能再点这两条。对 `auto_applied` 无损失（值已生效）；对 `auto_skipped` 同样无损失：**它被跳过的定义就是"值与现值逐字节相同"**，人工点采纳也是一次空写。真有新值，下周那条新 sha 的候选会自己走一遍 diff。§5.1 的 delta 要把这句写进去，否则 review 会当成"自动面抢走了人的否决权"。
  - **仍未决（不阻塞本项，但阻塞 D9 的累加路径）**：`skipped` 轮次行服务端写不出——`auto-accept` 只收到"有候选的 ids"，不知道本轮 19 席里谁空手。需用户先定作业↔服务端契约：`auto-accept` 带轮次 roster，还是另开一个只记账的 refresh-report 端点。§3.7 的 `refresh-status` 若要用 `zeroRunStreak`，绕不开这条。
- [x] 3.5 outbox 复用（design D3）：published 景点被自动改写字段后 SHALL 产生 `index_outbox` UPSERT 行、`version` 单调 +1；该景点为 draft 时 SHALL 零入队 — 验证：测试断言与 admin PATCH 走的是同一入队实现（同一条 `version++` SQL，不得复制第二套）；缺 `AI_EMBED_*` 时只入队不声称 `doc_embeddings` 变化
  - **D3 的前提被实测否掉一半，如实登记**：D3 写"PATCH 语义天然带 draft 态不入队"——那是 `AdminContentService.patchAttraction:155` 的判据，**采纳面从来不是那条通路**：`FactsService.accept` 一直**无条件** `outbox.enqueue(...)`。于是库里既存一处 S7.1 末句的漏洞：给 draft 景点采纳一条候选 ⇒ outbox 一行 ⇒ 消费者把这份尚未发布的正文嵌进 `doc_embeddings`、从此可被检索引用，正是 `specs/articles`"draft 零泄漏"口径的旁路（§1.1 实测种子 34 席全 published，所以它在真实数据上不会亮，只在测试/新草稿上亮——不等于不存在）。修在**唯一那个入队点**（人工面与自动面同源，不各写一份门），design D3 已同步更正。
  - **这条改动动了人工面既有行为，代价记到 §5.1**：`accepted` 的语义一字未动，但"draft 景点采纳候选 ⇒ 入队"从此不再发生 ⇒ §5.1 的 delta 须为 **S14.5** 补一句"按 R7 S7.1 **全文**（含 draft 零入队）"，不能只写自动面新增，否则 review 会以为这是自动面的私有规则。
  - **先红实录**：新类 `AutoRefreshOutboxTest` 首跑 `Tests run: 3, Failures: 3`，其中**两条是我自己写错的断言**——`containsExactly(base + 1)` 把 publish 自己入的那一行漏掉了（实际 `[1,2]`）。改成"版本号必须是**连号** 1..n"这条判据（`seq(n)`）后，剩下的才是真红：draft 那条 `expected: 0 but was: 1`。连号判据顺带更硬：漏 +1 会跳号、另起一套 SQL 会从 1 重来，两种事故都在这条上现形。
  - **三条契约测试**：① published 景点整轮只入队一次（一轮改 2 个字段 ⇒ 1 行，按景点不按字段），行的 `op=UPSERT`/`status=PENDING`/`attempts=0` 与 admin PATCH 写出的行同形状（消费者无须为自动面加分支）；② **draft 景点：业务列照写、历史 2 行、轮次表 `applied` 1 行，`index_outbox` 零行**——这条不许写成"零写入"，它测的是"写了但不进索引"；③ 自动面与 admin PATCH 交替写接在**同一个连号序列**上，外加源码扫描断言全仓 `src/main/java` 里 `INSERT INTO index_outbox` 只出现在 `common/IndexOutbox.java`（扫描判例同 `ResponseShapeWhitelistTest` 扫 `SecurityConfig`，含从仓库根跑 mvn 的 `..` 回退）。缺 `AI_EMBED_*` 只断到 `doc_embeddings` 零行为止，**不声称**向量已变（S7.4"不报错≠看不见"的反面是"没看见也不谎称看见"）。
  - **三个既有测试的夹具必须一起改，否则门是假的**：`AttractionFactsTest` 的 S14.5"入队恰好一次"、`AutoAcceptTest` 的值级 diff、`AutoRefreshRejectionsTest` 的终态例，原先都在 **draft** 夹具上断"入队 +1"——加门后前两者直接变红，后者会退化成 `0 + 1 == 0 + 1` 旁边的空断言。改为先 `publish`、基线按 `sourceId` 取（不写死全局数字）。教训：**断言"入队 +1"之前先把景点放到 published，否则它在测一个根本不执行的分支**。
  - 绿：该批 `Tests run: 47, Failures: 0, Errors: 0` + `BUILD SUCCESS`（`AttractionFactsTest` 11 / `AutoAcceptTest` 2 / `AutoRefreshBudgetTest` 3 / `AutoRefreshOutboxTest` 3 / `AutoRefreshRejectionsTest` 4 / `SchemaMigrationTest` 24）；全量 `sh scripts/check.sh` 末行 `RESULT: PASS`（代码终态 144.1 s、文档终态复跑 136.0 s）。
- [ ] 3.6 回滚面 `POST …/rollback {runId}`：按历史倒序还原，还原后 SHALL 再次按 D3 入队（文本与向量库同步回旧值） — 验证：自动改 → 回滚 → 逐列与改前**逐字节相同**，且 outbox 又产生新一轮次
- [ ] 3.7 只读端点 `GET …/refresh-status`（D8）— 验证：`ResponseShapeWhitelistTest` 钉死响应**恰为约定键集**（零增删）；无历史时给出可判定的空态而非 500
- [ ] 3.8 契约门：`cd backend && mvn -o -B test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true` 重生成快照 — 验证：按 `specs/api-contract` R3 人工审阅新增的 path/operation 与申报状态码，再跑 `mvn -q -B test` 全绿
  - **已随 §3.1 做过一次**（新端点不进快照，`scripts/check.sh` 后端段就 FAIL，无法提交）：新增面只有 1 条 `POST /api/v1/admin/attractions/facts/auto-accept`（`operationId=autoAccept`），申报码为全局默认 `200/400/401/403/429`，请求/响应体沿用"由业务层校验 + `ResponseShapeWhitelistTest` 逐端点锁键集"那条通用描述 ⇒ 无 R8 白名单外字段。**尚未申报 `404`/`409`**：`404`（候选不存在）与 `409 AUTO_REFRESH_BUDGET_EXCEEDED` 目前只有代码路径、还没有 §3.3/§3.4 的测试坐实其形状，按 R3"申报状态码要人工核对"的口径，等 §3.3/§3.4 落 `@ApiResponse`（判例：`AuthController:79`、`WaitlistController:48` 那两处 409/201 申报）后再重生成一次——**本项在 §3.7 全部端点齐备前不得勾**。
  - **顺带修掉一处重生成器不稳定**（同 §0.1 缺陷④族）：`OpenApiContractSnapshotTest` 用 Jackson `writerWithDefaultPrettyPrinter()` 写文件，而它的 `DefaultIndenter` 取 `System.lineSeparator()`；`.gitattributes` 已把本快照定为 `-text`（按字节入库）⇒ 在 Windows 重生成把 7,400 行整份翻成 CRLF（`git diff --stat` = `7483 insertions / 7398 deletions`），真实契约变化（`85 insertions`）被淹掉。已在写出端固定行尾为 `\n`，复跑后 `i/lf w/lf attr/-text`、`git diff --stat` = `1 file changed, 85 insertions(+)`

## 4. 作业侧编排与调度

- [ ] 4.1 `docs/collect/refresh.mjs`：串 `run → extract → import → auto-accept`，任一环失败 SHALL 停在原地并写账本（不重试打穿、不跳过环节） — 验证：`node docs/collect/refresh.mjs --offline --plan docs/collect/plan.json` 全链跑通；人为把 `--base` 指向不可达端口时退出码非 0 且账本写明停在哪一环
- [ ] 4.2 缺凭据如实登记（诚实口径＝collection 件 D10，非本件 D10）：无 `AI_CHAT_*` ⇒ 提取轨登记"待执行"、零候选、零写入，**不造数** — 验证：清空三个环境变量跑一次，`out/<runId>/candidates.json` 不产生、`auto-accept` 不被调用、`runs/<runId>.md` 有"待执行"字样
- [ ] 4.3 调度注册文档：`docs/collect/README.md` 写清"每 7 天 = 每周固定时刻"的两种注册法（Windows `schtasks /sc weekly`、cron 一行），并写"错过如何人工补跑" — 验证：按文档命令在本机注册一次并 `schtasks /query` 能看到该任务（截图或原文输出贴进本文件勾选说明），验证完删除
- [ ] 4.4 新命令登记：`harness/commands.md` 的 `refresh.mjs` 一行 + 脚本头部 usage — 验证：脚本无参运行打印 usage 并非零退出

## 5. spec delta 与文档同步

- [ ] 5.1 写 `specs/guides/spec.md` delta：**MODIFIED R13**（"零自动通路"改写为"除 R15 外零自动通路"，其余条文整块保留）＋ **MODIFIED R14**（采纳面两条通路，零发布/零状态变更条文不动）＋ **ADDED R15**（自动刷新面：白名单、diff、预算、历史与回滚、status 永不被自动改写）＋ §0.3 的 R2 S2.4 — 验证：每条 MODIFIED 是**整块替换**且与实现逐字对得上；delta 里出现"自动"二字处必须带条件，禁止写成"自动同步知识库"
- [ ] 5.2 改 `docs/collect/README.md:18-19` 的"采集结果**永不直接落** `attractions`"——该句被 R15 局部推翻，须改写为"唯一上库路径是 operator accept **或** R15 自动采纳，且两条都零自动发布" — 验证：文档不再存在与实现矛盾的绝对句
- [ ] 5.3 `openspec/specs/error-codes.md` 登记 `AUTO_REFRESH_BUDGET_EXCEEDED`（含产生方）；`openspec/project.md` 若有涉及采集口径的句子同步 — 验证：`grep -rn` 新码在 spec/实现/文档三处一致
- [ ] 5.4 `openspec/specs/README.md` 的 guides 行更新（注明 ADDED R15 / MODIFIED R13/R14/R2 S2.4） — 验证：`sh scripts/check.sh` 第 1、3 节绿

## 6. 真实演练（不进 CI，缺凭据如实登记）

- [ ] 6.1 真跑一轮 `refresh.mjs`（操作员在场，限速与 robots 判定不放宽） — 验证：贴 `runs/<runId>.md` 关键片段（每源一行，0 产出也占一行）与 `refresh-status` 的返回体
- [ ] 6.2 定 U2 预算数值：按实测的单景点/全局改动字段数 + 余量写回 `design.md` §U2 — 验证：数值来自实测表，能回答"换季时 20 个景点同时改开放时间会不会被自己拒掉"
- [ ] 6.3 真做一次回滚 — 验证：贴回滚前后的 `openHours`/`ticketPriceNote` 原文对比与 `applied_at` 序列
- [ ] 6.4 缺凭据/空手源如实登记为"待执行/0 产出"，不新增评测 harness、不造数 — 验证：`design.md` 有对应小节，勾选说明里给出空产出目录路径

## 9. 收尾

- [ ] 9.1 `sh scripts/check.sh` 全绿（贴末行 `RESULT: PASS` 与耗时）
- [ ] 9.2 按 `skills/requesting-code-review/` 自检 `git diff`：应只含 `guides/facts/`、`AdminContentService`（仅为复用入队实现所需的最小改动）、迁移 V28/V29、测试、`docs/collect/`、四处文档；出现越范围的 `src/` 改动即为夹带
- [ ] 9.3 归档：delta 整块合入 `openspec/specs/guides/spec.md`，本目录移入 `changes/archive/<日期>-add-weekly-fact-auto-refresh/`
- [ ] 9.4 一笔提交（message 带 change-id），归档后复跑 `scripts/check.sh` 确认"无进行中 change"仍绿

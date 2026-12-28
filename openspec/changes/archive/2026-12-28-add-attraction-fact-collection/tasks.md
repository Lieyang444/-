# Tasks: add-attraction-fact-collection

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。每项隐含"先写失败测试再实现"（TDD），
> 标注 [no-test] 者说明理由。
> **前置门：proposal 批准节七点未全部定调 → 本清单禁止开工。**

## 0. 定调入账（不动代码）

- [x] 0.1 把用户对七点的答复原文写进 `proposal.md` 批准节（含"是否准用第三方评分覆盖种子分"
      与"数据来源三选一 + 用途边界"）— 验证：批准框勾选 + 答复可引用
- [x] 0.2 若答复要求 Chroma 或在线抓取：本件作废，另立 `revise-stack-chroma` / 新件
      — 验证：`changes/README.md` 登记为作废 [no-test]

## 1. 数据层（V27 候选事实表，零业务表改动）

- [x] 1.1 `V27__attraction_facts.sql`：单表 `attraction_facts`
      （`id` PK；`attractionId` NULL→`attractions.id` FK `ON DELETE SET NULL`；
      `sourceKind` ENUM('official','ota','manual') NOT NULL；`sourceUrl` ≤500、`sourceTitle` ≤120、
      `listDate` DATE NULL（D8 榜单日期）；`capturedAt` DATETIME NOT NULL、`userAgentNote` ≤200；
      `snapshotPath` ≤255、`snapshotSha` CHAR(64)、`extractor` ≤80；
      `payloadJson` JSON（逐字段 `{value,evidence}`）、`status` ENUM('pending','accepted','rejected')
      默认 pending、`rejectReason` ≤200 NULL、`appliedFields` JSON NULL、`appliedAt` DATETIME NULL；
      `createdBy`/`createdAt`/`updatedAt`）+ `UNIQUE(snapshotSha)` + `INDEX(status,createdAt)`。
      验证：`SchemaMigrationTest` 断言表存在、`snapshotSha` 唯一索引在、**`attractions` 与
      `attraction_guides` 的 `SHOW COLUMNS` 逐字节不变**（本件零新列，D3）
- [x] 1.2 `support/AbstractIntegrationTest` 清表序列追加 `attraction_facts`（置于 `attractions` 之前，
      避免 FK 顺序失败）— 验证：既有全部接口测试仍绿，无新增外键报错 [no-test：基座改动，
      由 1.1 与 2.x 的测试转绿共同覆盖]
- [x] 1.3 `fact/ImportValidator`（纯函数，无 Spring 依赖）红→绿，覆盖 D2 全矩阵：
      字段键越界 / `evidence` >200 码点 / `evidence` 非快照子串（含中英文混排与代理对，按码点比较）/
      快照文件缺失 / `snapshotSha` 不符 / `value` 复用 R6 校验矩阵（`ticketPriceNote` >200、
      `openHours` >7 项与非 `HH:mm`、`description` >300、`sourceLinks` 非 `https://` 或 >5 条）/
      多违例一次报全 — 验证：新增单测全绿，且断言其调用的校验入口与 `AdminContentController`
      写面是**同一个方法**（防复制校验）
- [x] 1.4 快照阅读器 `fact/SnapshotStore`（只读 `docs/collect/snapshots/**`，路径穿越防护：
      解析后必须以仓库内快照根为前缀，否则 400）— 验证：`../` 与绝对路径两条用例 400

## 2. 三端点与契约门（`fact/AdminFactController`，S13/S14）

- [x] 2.1 `POST /api/v1/admin/attractions/facts/import` 接口测试先红：非 operator → 403 `FORBIDDEN`、
      缺会话 → 401；`facts:[]` 与 >50 条 → 400；单条 >64KB 或整批 >2MB → 400（R6 admin body 上限口径）；
      判定序 429 → MALFORMED → 未知顶层字段 → 逐条校验（S13.6）
- [x] 2.2 实现导入至绿：**单事务零部分写入**（任一条证据核验失败 → 整批 400，`SELECT COUNT(*)` 前后相等）；
      重复 `snapshotSha` → **200 且 `inserted:0`**（不是 409）；合规元数据缺失（`sourceUrl`/`capturedAt`/
      `snapshotPath`/`snapshotSha` 任一空）→ 400（S13.5）— 验证：以上逐条断言 + 落库后候选
      `status='pending'` 且 `attractions` 表 `COUNT(*)` 与 `MAX(updatedAt)` 不变
- [x] 2.3 `POST .../facts/{id}/accept` 红→绿：`apply` 逐字段生效（只写 `apply` 列出的列）；
      `apply:[]` → 400；`attractionId` 为 NULL → 400 `FACT_NOT_MATCHED`；
      已 `accepted`/`rejected` → 409 `FACT_STATE_CONFLICT`；未知 `apply` 名 → 400 零写入；
      **S14.2 零自动发布**：`apply` 含任意字段时断言 `attractions.status` 与 `publishedAt` 逐字节不变；
      `rating` 未获批准节点 ⑤ 准用前出现在 `apply` 内 → 400（白名单常量，S14.8）
- [x] 2.4 accept 的副作用红→绿：`apply ∋ sourceLinks` 才写 `attraction_guides.sourceLinks`；
      `lastVerifiedAt` 必写且仅接受 ≤ today 的日期；按 R7 S7.1 入 `index_outbox` **恰好一次**
      （断言 outbox 行数 +1 且 `docId` 正确，业务表写成功不因嵌入未配置而 5xx）；
      全程零 PV 增量、零 `ai_query_log` 行（S14.5）
- [x] 2.5 `POST .../facts/{id}/reject` 红→绿：`reason` 必填、≤200 码点；终态再操作 → 409 同码；
      reject 对 `attractions`/`attraction_guides`/`index_outbox` **零影响**（三处计数前后相等）
- [x] 2.6 候选零外泄（S13.7）：`GET /api/v1/attractions*`、`/api/v1/spots*`、`/api/v1/home/sections`
      响应键集不含 `facts`/`payloadJson` 任何片段 — 验证：`ResponseShapeWhitelistTest` 三读面键集不变，
      且新端点仅在 admin 前缀下（`SecurityConfig` 无需新增放行项，若有新增即为错误）
- [x] 2.7 契约门同步：重生成 `backend/src/test/resources/openapi/contract.snapshot.json` 并**人工审 diff**
      （只允许新增三路径 + `operationId` 三条）；三端点"恰好这些键"用例；
      `error-codes.md` 登记按 D9 执行 — 验证：登记后新增码只有 `FACT_STATE_CONFLICT` 与 `FACT_NOT_MATCHED`
      （若批准节点定为并入 `VALIDATION_FAILED`，则登记为**零新增**并在 diff 说明）
- [x] 2.8 全量 `mvn test` 绿并记录跑量（类数/tests/skipped）

## 3. 离线采集作业（运行时零依赖，不进 CI）

- [x] 3.1 `docs/collect/README.md`：写清"用途边界（按批准节点 ③）+ 作业步骤 + 判据 + 拒绝清单"，
      并**原文引用**该来源 `robots.txt` 的 `Disallow` 条目与作业日期 [no-test：文档]
- [x] 3.2 `docs/collect/robots/<host>-<YYYYMMDD>.txt`：每次作业重取的落盘位与命名约定；
      作业脚本 SHALL 先落盘再决定是否访问（D7.1）[no-test]
- [x] 3.3 作业脚本 `docs/collect/run.mjs`（**仅用已存在的 `@playwright/test` chromium + node 内置
      `fs`/`crypto`**；`frontend/package.json` 与 `backend/pom.xml` 零改）：robots 判定 → 限速 ≥5 s、
      单次 ≤60 请求 → 取渲染后 `innerText` → 落 `docs/collect/snapshots/<capturedAt>/<host>__<slug>.txt`
      （≤64 KB 截断并记 `truncated:true`）+ 对原始 HTML 记 `sha256`；
      `innerText` 关键字段 0 命中 ⇒ `skipped:no-fields` 且**该来源 0 产出**（D7.2 / 失败模式表）
      — 验证：对仓库内 fixture HTML 跑离线分支，断言快照文件与 `manifest.jsonl` 形状
- [x] 3.4 提取轨：把快照正文喂给 LLM 得候选 `fields`（逐字段 `{value,evidence}`），
      产出 `docs/collect/out/<runId>/candidates.json`，**只经 2.x 端点导入**，SHALL NOT 直连数据库
      — 验证：`grep` 断言脚本内无 `mysql`/`jdbc`/`INSERT INTO`；缺 `AI_CHAT_*` ⇒ 如实登记
      「待执行」并保留空产出目录，不造数（D10）
- [x] 3.5 首次真实作业记录 `docs/collect/runs/<runId>.md`：来源清单、每源 `skipped` 原因、
      候选条数、导入响应原文 — 验证：记录可复跑（同一 URL + 判据）[no-test]
- [x] 3.6 人工采纳演练：在 admin 会话内对 ≥1 条候选走 `accept`（逐字段 `apply`），
      核对 `attractions` 只变 `apply` 列出的列、`status` 不变、`index_outbox` +1、
      `GET /api/v1/admin/index/health` 可见积压变化 — 验证：演练前后 `SELECT` 快照贴进 run 记录
      （若 `AI_EMBED_*` 未配置，如实登记"向量未更新，业务写入已完成"）
      —— 2026-12-28 补做，全过程取证在 `docs/collect/runs/20261228T150303Z.md` §5–§6。

## 9. 收尾

- [x] 9.1 依赖最小化核对：`git diff --stat backend/pom.xml frontend/package.json` **必须为空**；
      若有任一改动即为违反 D6/D7，回退并在 proposal 说明 — 验证：diff 为空（最强断言）
- [x] 9.2 `sh scripts/check.sh` 全量绿（mvn test + tsc + vitest），记录跑量与耗时；
      第 3 节结构闸须列出本件 [no-test]
- [x] 9.3 code-review 自检（本件四条：证据核验是否可绕过、accept 是否有自动发布路径、
      快照路径是否防穿越、合规元数据是否可缺）[no-test]
- [x] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（R13/R14）**并手工同步两处** ——
      §模块边界 ⑬ 增加事实候选面、第 22 行「明确不做（本期）：… POI 爬虫」改写为
      「不做在线抓取；离线采集 + 人工采纳见 R13/R14」；`specs/README.md` 若涉及则同步；
      目录 `mv` 至 `changes/archive/2026-XX-XX-add-attraction-fact-collection/`；移动后复跑 `check.sh`
- [x] 9.5 两笔提交：实现笔（迁移+fact 包+测试+快照）/ 治理笔（登记+归档）[no-test]
      —— 实现笔 `feat(guides): evidence-gated attraction fact candidates …（28 files，
      +3234/−80：V27 + `guides/facts/` 四件 + `ContentFields` + 29 例 + 契约快照 + `docs/collect/`）`；
      治理笔 `docs(openspec): apply add-attraction-fact-collection …（9 files，+275/−62：
      specs 合流 + error-codes + 两侧 README + `harness/env.md` 第三项本机前置 + 目录 `mv`）`。
      本勾随治理笔同批入库（按 `add-semantic-search` 判例：归档件不留未勾项）。

## 执行记录（2026-12-28）

- **2.8 / 9.2 跑量**：`sh scripts/check.sh` → `RESULT: PASS`，耗时 2m14s（§4 三项全 ok：
  backend `mvn test` / frontend `tsc --noEmit` / frontend `vitest`）。后端 surefire 汇总
  **94 个测试类 / 576 tests / 0 failures / 0 errors / 6 skipped**（6 skipped 全是既有
  `-Dqa.eval=on` 门控的评测类，与本件无关）。
- **9.3 四条自检结论**：
  ① **证据核验不可绕过**——`attraction_facts` 的唯一写入点是 `FactsService.importFacts`，
     入口即 `ImportValidator.validate(...)`，快照读取只能经 `Ctx.snapshot → SnapshotStore`；
     子串判定按码点 `contains`，sha 以服务端**重算值**比对，`snapshotSha` 又同时是 UNIQUE 幂等键。
     没有任何"先落库后补证据"的通路（`payloadJson` NOT NULL）。
  ② **accept 无自动发布路径**——`writeAttractionColumns` 的 SET 子句只可能出自
     `TEXT_COLUMNS ∪ {openHours}`，`status`/`publishedAt` 恒不出现在 SET 里；guide 侧只写
     `lastVerifiedAt`/`sourceLinks`/`updatedAt`；索引只 `outbox.enqueue(...)` 一次。
     `AttractionFactsTest` 对 `status`/`publishedAt` 逐字节不变 + outbox 恰好 +1 + 零 PV 有断言。
  ③ **快照路径防穿越**——`SnapshotStore.read` 先拒 `\0`、`/`、`\`、含 `:`（Windows 盘符），
     再 `normalize()` 后断言 `startsWith(root)`，非普通文件/IO 异常一律 `Optional.empty()`
     （落 400，不 500）。`ImportValidatorTest#pathTraversalAndAbsolutePathAreUnreadableNotFatal`
     覆盖 `../`、绝对路径、盘符、null 四条。
  ④ **合规元数据不可缺**——`sourceUrl`（https + ≤500）、`capturedAt`（ISO 毫秒 UTC 且 ≤now）、
     `snapshotPath`、`snapshotSha`（64 位小写 hex）、`extractor` 任一缺失即 400；
     robots 复核记录与 UA 标识落在 `docs/collect/robots/`＋`runs/<runId>/manifest.jsonl`。
- **9.3 自查发现的一处口径缺口（如实登记，不改契约）**：表里有 `listDate` 与 `userAgentNote`
  两列，但 **S13.1 的导入 body 形状里没有这两个键**（`ImportValidator.FACT_FIELDS` 与 spec
  逐字对齐），故它们本件**没有写入方**——榜单日期与 UA 标识的实际落点是
  `docs/collect/runs/<runId>/manifest.jsonl`（每源一行，含 `listDate`/`userAgentNote`）与
  `docs/collect/README.md`。本件刻意**不**往 body 里加键（加即 MODIFIED S13.1，要另立 change），
  D7.4/D8 的"落库"要求按此收敛为"落作业账本 + 候选表存指针"。
- **3.6 曾待执行（后于同日补做，见下条）**：当时卡在第 ③ 项——`pending` 候选为 0，因为提取轨缺
  `AI_CHAT_*`（`env | grep -c '^AI_'` = 0），按 D10 不造数。核对项当时写在
  `docs/collect/runs/20261228T141250Z.md` 的续写位（该续写位把 `publishedAt` 误记在 `attractions`
  上、把 PV 表误记为 `attraction_page_view`，两处已在作业记录里更正）。
- **3.6 补做结论（2026-12-28 同日，用户授权「按照你的建议来」）**：`docs/collect/runs/20261228T150303Z.md`。
  关键前置判断：**不能用 `20261228T141250Z` 的快照做演练**——那件是 `--offline`，正文由
  `fixtures/*.html` 渲染而来、fixture 头注自证"数值是手写占位、不得当作真实票价/开放时间"；
  在线重取真实页后证实它与官方页在三处对不上（淡季止期 2月28日 vs **3月31日**、旺季停止入馆
  16:10 vs **16:00**、淡季闭馆 17:00 vs **16:30**）。于是先跑一次在线作业（2 请求，robots 404 ⇒
  仍无 `Disallow` 依据）取真快照 `8a09030b…0d58`，再由 operator 手抄候选（`extractor:
  manual:operator-drill-20261228`，另开 `out/manual-<runId>/` 与提取轨分目录）。
  实做结果：`import` → `{"inserted":1,"skipped":0}`，同 sha 复跑 → `{"inserted":0,"skipped":1}`
  且表内仍 1 行；三道拒单（`apply:["openHours","rating"]` → 400 `UNKNOWN_FIELD`、`apply:[]`
  → 400 `VALIDATION_FAILED`、缺 `lastVerifiedAt` → 400）之后候选仍 `pending`；正例
  `{"apply":["openHours","ticketPriceNote"],"lastVerifiedAt":"2026-12-28"}` → 200
  `{"status":"accepted","applied":[…]}`，重复 accept → 409 `FACT_STATE_CONFLICT`。
  逐列核对：`attractions` 只变 `openHours`/`ticketPriceNote`（＋设计内单点 `updatedAt`），
  `status` 与 `attraction_guides.publishedAt`/`sourceLinks`/`bodyMd` 逐字节不变，
  `index_outbox` **恰好 +1**（`attraction/UPSERT/PENDING`）、`page_view_stats` 与 `ai_query_log`
  零增量、`doc_embeddings` 仍 0 行；`index/health` `pending` 57 → **58**。
  `AI_EMBED_*` 未配置 ⇒ **向量未更新，业务写入已完成**。
  同时如实登记 5 条口径缺口（`openHours` 装不下淡旺季＋闭馆日、一字段只挂一句证据、
  `addressEn` 语言口径未裁决故刻意不 apply、`listDate`/`userAgentNote` 进不了候选、
  本例目标景点本来就是 `published` 故"零自动发布"只证到"`accept` 不碰 `status`"这一半）
  与 3 条作业面缺陷（`robotsPath` 绝对路径、离线 fixture 写进"真实快照"目录且机器不可判、
  同日 robots 归档件被覆盖）——后者只登记不顺手改，见 `openspec/changes/README.md`。
- **9.4 归档复跑（含一次环境拦路石）**：delta 合入 `specs/guides/spec.md`（R13 在 284 行、
  R14 在 323 行）、§模块边界 ⑬、第 22 行 POI 爬虫措辞改写、`specs/README.md` guides 行与 V27
  登记、`changes/README.md` 条目改判为「已批准并归档」＋落地结果＋`## 已归档` summary 行、
  目录 `mv` 至 `changes/archive/2026-12-28-add-attraction-fact-collection/` 全部完成。
  `mv` 后复跑 `sh scripts/check.sh` → **`RESULT: PASS`**（1m45s，§3 结构闸只列
  `add-ai-writing-and-attraction-tools` 即证明移动被正确识别；§4 三项全 ok；surefire 汇总
  **94 类 / 576 tests / 0 failures / 0 errors / 6 skipped**，与移动前逐项一致）。
  **中途本机提交内存耗尽一次**：`CommitLimit 46.62 GB / CommitFree 0.44 GB`（单进程 `fefw`
  占 PM 8.66 GB / WS 9.65 GB）⇒ `mvn -v` 都起不来（`os::commit_memory ... 页面文件太小
  (errno=1455)`）且 `vitest` 报 `Error: spawn UNKNOWN (errno -4094)`，两次 `check.sh` 因此红。
  未改任何代码、未改堆参数，用户释放内存（CommitFree 回到 2.27 GB）后原样复跑即绿；
  该前置已登记进 `harness/env.md`（连同本次起的 mysqld `:3306` 与 redis `:6379`）。

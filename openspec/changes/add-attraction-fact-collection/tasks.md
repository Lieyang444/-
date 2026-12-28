# Tasks: add-attraction-fact-collection

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。每项隐含"先写失败测试再实现"（TDD），
> 标注 [no-test] 者说明理由。
> **前置门：proposal 批准节七点未全部定调 → 本清单禁止开工。**

## 0. 定调入账（不动代码）

- [ ] 0.1 把用户对七点的答复原文写进 `proposal.md` 批准节（含"是否准用第三方评分覆盖种子分"
      与"数据来源三选一 + 用途边界"）— 验证：批准框勾选 + 答复可引用
- [ ] 0.2 若答复要求 Chroma 或在线抓取：本件作废，另立 `revise-stack-chroma` / 新件
      — 验证：`changes/README.md` 登记为作废 [no-test]

## 1. 数据层（V27 候选事实表，零业务表改动）

- [ ] 1.1 `V27__attraction_facts.sql`：单表 `attraction_facts`
      （`id` PK；`attractionId` NULL→`attractions.id` FK `ON DELETE SET NULL`；
      `sourceKind` ENUM('official','ota','manual') NOT NULL；`sourceUrl` ≤500、`sourceTitle` ≤120、
      `listDate` DATE NULL（D8 榜单日期）；`capturedAt` DATETIME NOT NULL、`userAgentNote` ≤200；
      `snapshotPath` ≤255、`snapshotSha` CHAR(64)、`extractor` ≤80；
      `payloadJson` JSON（逐字段 `{value,evidence}`）、`status` ENUM('pending','accepted','rejected')
      默认 pending、`rejectReason` ≤200 NULL、`appliedFields` JSON NULL、`appliedAt` DATETIME NULL；
      `createdBy`/`createdAt`/`updatedAt`）+ `UNIQUE(snapshotSha)` + `INDEX(status,createdAt)`。
      验证：`SchemaMigrationTest` 断言表存在、`snapshotSha` 唯一索引在、**`attractions` 与
      `attraction_guides` 的 `SHOW COLUMNS` 逐字节不变**（本件零新列，D3）
- [ ] 1.2 `support/AbstractIntegrationTest` 清表序列追加 `attraction_facts`（置于 `attractions` 之前，
      避免 FK 顺序失败）— 验证：既有全部接口测试仍绿，无新增外键报错 [no-test：基座改动，
      由 1.1 与 2.x 的测试转绿共同覆盖]
- [ ] 1.3 `fact/ImportValidator`（纯函数，无 Spring 依赖）红→绿，覆盖 D2 全矩阵：
      字段键越界 / `evidence` >200 码点 / `evidence` 非快照子串（含中英文混排与代理对，按码点比较）/
      快照文件缺失 / `snapshotSha` 不符 / `value` 复用 R6 校验矩阵（`ticketPriceNote` >200、
      `openHours` >7 项与非 `HH:mm`、`description` >300、`sourceLinks` 非 `https://` 或 >5 条）/
      多违例一次报全 — 验证：新增单测全绿，且断言其调用的校验入口与 `AdminContentController`
      写面是**同一个方法**（防复制校验）
- [ ] 1.4 快照阅读器 `fact/SnapshotStore`（只读 `docs/collect/snapshots/**`，路径穿越防护：
      解析后必须以仓库内快照根为前缀，否则 400）— 验证：`../` 与绝对路径两条用例 400

## 2. 三端点与契约门（`fact/AdminFactController`，S13/S14）

- [ ] 2.1 `POST /api/v1/admin/attractions/facts/import` 接口测试先红：非 operator → 403 `FORBIDDEN`、
      缺会话 → 401；`facts:[]` 与 >50 条 → 400；单条 >64KB 或整批 >2MB → 400（R6 admin body 上限口径）；
      判定序 429 → MALFORMED → 未知顶层字段 → 逐条校验（S13.6）
- [ ] 2.2 实现导入至绿：**单事务零部分写入**（任一条证据核验失败 → 整批 400，`SELECT COUNT(*)` 前后相等）；
      重复 `snapshotSha` → **200 且 `inserted:0`**（不是 409）；合规元数据缺失（`sourceUrl`/`capturedAt`/
      `snapshotPath`/`snapshotSha` 任一空）→ 400（S13.5）— 验证：以上逐条断言 + 落库后候选
      `status='pending'` 且 `attractions` 表 `COUNT(*)` 与 `MAX(updatedAt)` 不变
- [ ] 2.3 `POST .../facts/{id}/accept` 红→绿：`apply` 逐字段生效（只写 `apply` 列出的列）；
      `apply:[]` → 400；`attractionId` 为 NULL → 400 `FACT_NOT_MATCHED`；
      已 `accepted`/`rejected` → 409 `FACT_STATE_CONFLICT`；未知 `apply` 名 → 400 零写入；
      **S14.2 零自动发布**：`apply` 含任意字段时断言 `attractions.status` 与 `publishedAt` 逐字节不变；
      `rating` 未获批准节点 ⑤ 准用前出现在 `apply` 内 → 400（白名单常量，S14.8）
- [ ] 2.4 accept 的副作用红→绿：`apply ∋ sourceLinks` 才写 `attraction_guides.sourceLinks`；
      `lastVerifiedAt` 必写且仅接受 ≤ today 的日期；按 R7 S7.1 入 `index_outbox` **恰好一次**
      （断言 outbox 行数 +1 且 `docId` 正确，业务表写成功不因嵌入未配置而 5xx）；
      全程零 PV 增量、零 `ai_query_log` 行（S14.5）
- [ ] 2.5 `POST .../facts/{id}/reject` 红→绿：`reason` 必填、≤200 码点；终态再操作 → 409 同码；
      reject 对 `attractions`/`attraction_guides`/`index_outbox` **零影响**（三处计数前后相等）
- [ ] 2.6 候选零外泄（S13.7）：`GET /api/v1/attractions*`、`/api/v1/spots*`、`/api/v1/home/sections`
      响应键集不含 `facts`/`payloadJson` 任何片段 — 验证：`ResponseShapeWhitelistTest` 三读面键集不变，
      且新端点仅在 admin 前缀下（`SecurityConfig` 无需新增放行项，若有新增即为错误）
- [ ] 2.7 契约门同步：重生成 `backend/src/test/resources/openapi/contract.snapshot.json` 并**人工审 diff**
      （只允许新增三路径 + `operationId` 三条）；三端点"恰好这些键"用例；
      `error-codes.md` 登记按 D9 执行 — 验证：登记后新增码只有 `FACT_STATE_CONFLICT` 与 `FACT_NOT_MATCHED`
      （若批准节点定为并入 `VALIDATION_FAILED`，则登记为**零新增**并在 diff 说明）
- [ ] 2.8 全量 `mvn test` 绿并记录跑量（类数/tests/skipped）

## 3. 离线采集作业（运行时零依赖，不进 CI）

- [ ] 3.1 `docs/collect/README.md`：写清"用途边界（按批准节点 ③）+ 作业步骤 + 判据 + 拒绝清单"，
      并**原文引用**该来源 `robots.txt` 的 `Disallow` 条目与作业日期 [no-test：文档]
- [ ] 3.2 `docs/collect/robots/<host>-<YYYYMMDD>.txt`：每次作业重取的落盘位与命名约定；
      作业脚本 SHALL 先落盘再决定是否访问（D7.1）[no-test]
- [ ] 3.3 作业脚本 `docs/collect/run.mjs`（**仅用已存在的 `@playwright/test` chromium + node 内置
      `fs`/`crypto`**；`frontend/package.json` 与 `backend/pom.xml` 零改）：robots 判定 → 限速 ≥5 s、
      单次 ≤60 请求 → 取渲染后 `innerText` → 落 `docs/collect/snapshots/<capturedAt>/<host>__<slug>.txt`
      （≤64 KB 截断并记 `truncated:true`）+ 对原始 HTML 记 `sha256`；
      `innerText` 关键字段 0 命中 ⇒ `skipped:no-fields` 且**该来源 0 产出**（D7.2 / 失败模式表）
      — 验证：对仓库内 fixture HTML 跑离线分支，断言快照文件与 `manifest.jsonl` 形状
- [ ] 3.4 提取轨：把快照正文喂给 LLM 得候选 `fields`（逐字段 `{value,evidence}`），
      产出 `docs/collect/out/<runId>/candidates.json`，**只经 2.x 端点导入**，SHALL NOT 直连数据库
      — 验证：`grep` 断言脚本内无 `mysql`/`jdbc`/`INSERT INTO`；缺 `AI_CHAT_*` ⇒ 如实登记
      「待执行」并保留空产出目录，不造数（D10）
- [ ] 3.5 首次真实作业记录 `docs/collect/runs/<runId>.md`：来源清单、每源 `skipped` 原因、
      候选条数、导入响应原文 — 验证：记录可复跑（同一 URL + 判据）[no-test]
- [ ] 3.6 人工采纳演练：在 admin 会话内对 ≥1 条候选走 `accept`（逐字段 `apply`），
      核对 `attractions` 只变 `apply` 列出的列、`status` 不变、`index_outbox` +1、
      `GET /api/v1/admin/index/health` 可见积压变化 — 验证：演练前后 `SELECT` 快照贴进 run 记录
      （若 `AI_EMBED_*` 未配置，如实登记"向量未更新，业务写入已完成"）

## 9. 收尾

- [ ] 9.1 依赖最小化核对：`git diff --stat backend/pom.xml frontend/package.json` **必须为空**；
      若有任一改动即为违反 D6/D7，回退并在 proposal 说明 — 验证：diff 为空（最强断言）
- [ ] 9.2 `sh scripts/check.sh` 全量绿（mvn test + tsc + vitest），记录跑量与耗时；
      第 3 节结构闸须列出本件 [no-test]
- [ ] 9.3 code-review 自检（本件四条：证据核验是否可绕过、accept 是否有自动发布路径、
      快照路径是否防穿越、合规元数据是否可缺）[no-test]
- [ ] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（R13/R14）**并手工同步两处** ——
      §模块边界 ⑬ 增加事实候选面、第 22 行「明确不做（本期）：… POI 爬虫」改写为
      「不做在线抓取；离线采集 + 人工采纳见 R13/R14」；`specs/README.md` 若涉及则同步；
      目录 `mv` 至 `changes/archive/2026-XX-XX-add-attraction-fact-collection/`；移动后复跑 `check.sh`
- [ ] 9.5 两笔提交：实现笔（迁移+fact 包+测试+快照）/ 治理笔（登记+归档）[no-test]

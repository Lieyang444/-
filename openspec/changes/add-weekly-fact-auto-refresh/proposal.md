# Proposal: add-weekly-fact-auto-refresh

## Why（为什么现在做）

`attractions` 的开放时间、票价备注、地址是**一次性人工种子**，此后没有任何更新机制。仓库里唯一与"过期"有关的东西是 `specs/guides` R2 S2.4 那枚 `stale` 布尔（`today − lastVerifiedAt > 90 天`）——它只能报警，不能刷新，而且在单人维护下连"记得去刷新"这件事都撑不住。

RAG 侧的后果更直接：`specs/guides` R7 S7.1 规定 `attractions` 只在 published 态被 PATCH 时同事务入队 `index_outbox`。列不变 ⇒ outbox 不产生 ⇒ `doc_embeddings` 永远停在种子的票价与开放时间。用户问"故宫现在几点开门"，答的是几个月前手抄的那一版。

采集面本身**已经建好并且是可信的**（R13 逐字段证据子串门 + R14 出处落库 + `docs/collect/` 的 robots 账本），缺的只有两件事：**有人按节奏去跑**，以及**跑完的候选有人逐字段 accept**。本 change 把这两件事交给机械门，不交给人记。

已实测确认、因此本提案刻意绕开的事实：`you.ctrip.com` 详情页给不到业务字段（2026-12-28 实测渲染后 65,910 码点里 `开放时间`/`地址`/`门票` 各 0 次），字段只存在于 robots 明列禁项（`/ajax`、`/*?*`、JSON 接口）。**本 change 不以任何 OTA 为字段主源**，也 SHALL NOT 为拿字段绕过 robots。

## What Changes（改什么）

- 每 7 天一次**无人值守**刷新作业：按 `docs/collect/plan.json` 手工钉死的 20 个 slug，逐源重取 robots → 抓官方页 → 快照落盘记 sha → LLM 提取 → 逐字段证据核验 → **通过即覆盖既有列**，不等人。
- 后端新增一条**受控自动采纳面**（`specs/guides` 新 R15）：它是 R13"零自动通路"与 R14"人工逐字段采纳"的**唯一授权例外**，且只允许结构化事实字段。
- 覆盖后 SHALL 走与 admin PATCH **同一条** outbox 入队实现（不复制 SQL），使 published 景点当轮进向量库；draft 态 SHALL NOT 入队。
- **超预算整轮拒写**：单轮改动字段数超过预算（单景点上限 + 全局上限，值由实测定）⇒ 该轮零写入，只落"这一轮想改什么"的账本 + 告警，等人看。
- 每个被自动改写的字段留**上一份值**（新表，V28 迁移），可按轮次回滚。
- 作业侧新增编排脚本（把 `run.mjs → extract.mjs → import.mjs → auto-apply` 串成一条命令）+ 把"每 7 天"登记进 `harness/commands.md` 命令面与本目录 README，附 Windows 计划任务/cron 两种注册法。
- 新增错误码登记进 `openspec/specs/error-codes.md`；新 admin 端点进 OpenAPI 契约快照。
- 顺带修正 `docs/collect/README.md:153-156` 已知缺陷 ④（补 `.gitattributes`，否则换机 checkout 后快照 sha 变、证据门成片假红）与 `:15` 的 V24→V23 文档漂移。

## 非目标（明确不做什么）

- **不以任何 OTA 为字段来源**：携程及其余第三方站一律维持"允许试、预期空手"的第二来源地位；空手是预期结果，不修。拿到 OTA 书面授权/开放平台配额后另开 change。
- 不采自由文本：`description`、`nameZh`/`nameEn`、攻略正文一律**不在自动面白名单内**（A4 内容审核一票否决不因自动面让路）；不采 `rating`（V23 人工种子分被 `GET /api/spots/ranking?type=rating` 直接消费）、不采坐标与图片（A6 / D3）。
- 不做通用爬虫框架、不做站点适配插件、不做自动扩池（新景点候选仍被 R14 S14.3 拒，建景点是人的事）。
- **不在后端运行时引入爬虫/浏览器/新依赖**：抓取与提取留在 `docs/collect/` 作业面（`docs/collect/README.md:4` 与 `specs/guides:29` 的依赖现状不变），`backend/pom.xml` 零新增依赖。定时器因此落在作业侧（外部调度器注册），不做后端 `@Scheduled`——理由与"何时可反悔"见 design.md D1。
- 不改 robots 判定逻辑、不改限速/预算（≥5 s/请求、单次 ≤60 页）、不改 R13 的证据子串门。
- 不引 MQ/新中间件/新 SaaS，不做 patch coverage 式的差异 diff 审阅 UI（admin 只给"每轮账本"）。

## 影响面

- **受影响 specs**：`specs/guides` —— **ADDED R15**（自动刷新面）＋ **MODIFIED R13**（把"零自动通路"改写为"除 R15 外零自动通路"，其余条文整块保留）＋ **MODIFIED R14**（采纳面由"仅 operator 人工"扩为"人工 + 受控自动"两条，零发布/零状态变更条文不动）＋ R2 S2.4 `stale` 口径随 7 天节奏重新裁决（见 design.md 未决项 U1）。
- **受影响代码/系统**：`guides/facts/`（新增自动采纳服务与 admin 端点）、`guides/AdminContentService`（PATCH 的 outbox 入队实现要被复用）、`docs/collect/`（新增编排脚本、账本格式）、`openspec/specs/error-codes.md`、`backend/src/test/resources/openapi/contract.snapshot.json`（新端点）。
- **迁移**：`V28__attraction_auto_refresh.sql`（字段级历史表 + 轮次账本表）。dev/test 可 clean→migrate 重放。
- **风险与回滚**（按严重度）：

| # | 风险 | 缓解 | 若仍发生 |
|---|---|---|---|
| 1 | 源页改版导致一次污染多个公开景点 | 超预算整轮拒写 + 每字段留上一份值 | 按 `runId` 一键回滚；该源标 `skipped:"source-drift"` 停采 |
| 2 | LLM 提取出错值（票价/开放时间） | `evidence` 必须是快照正文子串（R13 S13.2 同一条实现，不可放宽）+ 值走 R6 校验矩阵同一条实现 | 历史表回滚；快照文件是判据，可人工复核 |
| 3 | 自动面成为 A4 的旁路（未审内容上线） | 白名单只放结构化事实字段，自由文本一律排除；`status` 永不被自动改写 | 视为 Critical，回滚 + 撤 R15 |
| 4 | 换机后快照 sha 漂移 ⇒ 证据门假红 | 前置任务先补 `.gitattributes`（缺陷④） | 该轮整轮拒写而非误写，账本可判 |
| 5 | 每周作业在生产进程外跑，无人值守失败静默 | 每轮必写 `runs/<runId>.md` 账本（含 0 产出与 skipped 原因）；admin 账本端点可查"最近成功轮次距今几天" | 作业失败等于"不刷新"，不产生破坏性写入 |
| 6 | 向量库重嵌成本（20 景点 × N 块 / 周） | 只在字段真变时 PATCH ⇒ 才入队；缺 `AI_EMBED_*` 时只入队不声称已更新（诚实口径＝collection 件 D10） | outbox 有退避与死信，不阻塞主链路 |

  回滚总口径：撤销 `V28` 之后的自动面 + 把 R13/R14 的 delta 撤回到归档前状态即完全退回人工口径；历史表只增不破坏既有列语义。

> 说明：本提案不改动成功响应的统一包装结构，`specs/api-contract` R6 S6.2 那道提案期硬门不适用（无相关 Scenario 引用，亦无整块修订需求）。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

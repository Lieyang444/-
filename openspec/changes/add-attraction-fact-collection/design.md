# Design: add-attraction-fact-collection

> 前置：`proposal.md` 批准节七点全部定调。本文件写"怎么做与为什么不那么做"，
> 引用实测处均给可复跑判据（SQL / curl / 浏览器表达式）。

## D1 候选态是硬边界：采集 ≠ 落库 ≠ 发布

`attraction_facts` 是**唯一**能写采集结果的地方，`attractions` 只能被既有 admin 写面改。
中间没有任何自动通路（无 trigger、无"导入即写景点"、无 publish）。三条独立状态：

```
候选：pending → accepted | rejected          （attraction_facts.status）
景点：draft ⇄ published → offline            （R5 S5.4 状态机，本件不动）
向量：outbox PENDING → DONE（原子换版）        （R7，本件只入队）
```

理由：三条状态各自的失败模式不同（来源可疑 / 内容不合格 / 嵌入不可用），合并成一条就再也
无法回答"这条票价是谁确认的"。回滚半径：`DELETE FROM attraction_facts` 即完全撤销，
既有 35 个 published 景点零影响。

## D2 反幻觉门＝证据子串核验（本件唯一真正的新逻辑）

导入体每个字段形状固定：

```json
{"fields": {
   "ticketPriceNote": {"value": "旺季 60 元（4/1–10/31），淡季 40 元", "evidence": "旺季 60 元"},
   "openHours":       {"value": [{"day":"Mon","open":"08:30","close":"17:00"}], "evidence": "08:30"}
}}
```

服务端规则（`fact/ImportValidator`，纯函数，可单测穷尽）：

1. `fields` 键必须 ⊆ `apply` 白名单 ∩ D3 目标列；多一个键 → 400。
2. 每个字段 `evidence` ≤200 码点，且 **`evidence` 必须是候选所引快照文件正文的子串**
   （服务端读仓库内快照文件，按码点做 `contains`；快照不存在/哈希不符 → 400 `SNAPSHOT_MISMATCH`）。
3. `value` 过 `specs/guides` R6 校验矩阵**同一条规则**（不复制一份校验，直接调既有实现），
   所以 300/200/120 码点上限、`openHours` ≤7 项与 `HH:mm` 形状、`https://` 前缀天然一致。
4. 单字段违规不中断整批校验，多违例一次报全（与 R6 现有多违例一次报全同口径）。

这条设计把"LLM 结构化提取"从"信不信由你"变成"可机械证伪"：**证不出处的字段进不来**。
它不保证来源为真，只保证我们没有编造——这两件事必须在 spec 里分开写。

## D3 目标字段映射（六个需求字段 → 现有列，零新列）

| 需求字段 | 落点 | 硬约束（R6） | 已知不等价，需定调 |
|---|---|---|---|
| 名称 | `nameEn` / `nameZh` | 1–120 码点，`nameEn` **NOT NULL** | 中文来源无英文名 ⇒ 人工补，禁 LLM 译名 |
| 门票价格 | `attractions.ticketPriceNote` | ≤200 码点，**文案** | 无 `price` 数值列；接受含票种/季节文案 |
| 开放时间 | `attractions.openHours` | JSON ≤7 项 `{day,open,close}`、`HH:mm` | **无淡旺季轨**（批准节点 ⑥-④） |
| 地址 | `attractions.addressEn` | ≤255 码点 | **无 `addressZh` 列**：中文地址只能落这里或 `description`/`bodyMd` |
| 简介 | `attractions.description` | ≤300 码点 | 长文须人工改写或落 `guides.bodyMd`（≤20,000） |
| 评分 | `attractions.rating` | `DECIMAL(2,1)` | 下游是排行榜指标（批准节点 ⑤） |
| （新增第 7 个可采纳字段）出处 | `attraction_guides.sourceLinks` | `[{title≤80,url}]` 0–5 条、`https://` | 这才是采集真正的产出物 |

**`lat`/`lng` 不在映射内**（A6 + 反幻觉：坐标错 0.01° 就是另一个地方，且没有"证据子串"能自证）。

## D4 快照粒度＝喂给提取器的证据文本，不是整页 HTML

单页 HTML 实测 2.0 MB；20 页进 git ≈ 40 MB，且 diff 完全不可读。裁决：

- 入仓：`docs/collect/snapshots/<capturedAt>/<host>__<path-slug>.txt` —— **正文文本**（≤64 KB/页），
  即"提取时被读到过的内容"，sha256 随候选登记。
- 入表：`snapshotPath` + `snapshotSha`（对**原始 HTML** 取 sha256，HTML 本身不入库不入 git）。
- 于是：证据子串核验对着 `.txt` 做；HTML 哈希用于日后复核"当时看到的就是这个页面"。
- 快照文件是**受审产物**：与代码同批提交，reviewer 能逐字段核对证据。

## D5 三个端点（operator 门先行，复用 R5 S5.1 判定序）

| 端点 | 体 | 幂等键 | 失败 |
|---|---|---|---|
| `POST /api/v1/admin/attractions/facts/import` | `{facts:[{attractionId?,sourceKind,sourceUrl,sourceTitle,capturedAt,snapshotPath,snapshotSha,extractor,fields}]}` ≤50 条 | `UNIQUE(snapshotSha)`：重复导入 → **200 且 `inserted:0`**（不 409，重跑不是错误） | 任一条证据核验失败 → 整批 400 零写入（单事务） |
| `POST /api/v1/admin/attractions/facts/{id}/accept` | `{apply:[字段名], lastVerifiedAt:"YYYY-MM-DD"}` | 已 accepted 再 accept → 409 `FACT_STATE_CONFLICT` | `apply:[]` → 400（空数组必为误用）；越界 → 400 零写入 |
| `POST /api/v1/admin/attractions/facts/{id}/reject` | `{reason ≤200 码点}` | 已终态 → 409 同码 | — |

- 全部走既有 operator 门（`sub ∈ ADMIN_USER_IDS`）、既有 `ATTRACT_READ/AUTH` 桶，**零新限流桶**
  （与 R12 S12.3 同判例：admin 低频面复用 admin 桶）。
- `attractionId` 缺省 ⇒ 该候选是"未对齐的新景点"，`accept` SHALL 直接 400
  `FACT_NOT_MATCHED`（实体对齐必须人工先做，禁止 fuzzy 自动合并、禁止 LLM 猜 `slug`）。
- accept 成功后：同事务写 `lastVerifiedAt`（若 `apply` 含 `sourceLinks` 一并写 `sourceLinks`）、
  **按 R7 S7.1 入 `index_outbox`**（同 S5.7 热修口径）；`status` 一字不动。

## D6 向量侧：一次都不许多写（对需求 ③ 的正面回答）

需求要"双写 DB + Chroma"。现状是 `doc_embeddings` **0 行**、`index_outbox` **57 全 PENDING**，
`IndexConsumer.java:70` 在未配置时 `return 0` 静默跳过。若再加一份 Chroma：

- 写入点从 1 个变 2 个 ⇒ 两库 `indexVersion` 各自演化，`specs/qa` R3 S3.1 的**维度守卫**与
  原子换版语义要在第二处重新实现一遍（那处必然更弱，因为它是新写的）；
- 读侧 `qa` R3 与 `search` R1–R8 共 8 条 Requirement 全部要改读源；
- 违反 R12 S12.2 原文「SHALL NOT 引入第二套批量嵌入路径」。

所以：**采纳 → outbox → 既有 IndexConsumer → `doc_embeddings`** 是唯一路径。
需求 ③ 想要的"清洗后同时进库和进向量检索"由这条既有链路兑现。
需要 Chroma 时另立 `revise-stack-chroma`，且它必须先回答"57 条积压与 0 行为何至今未解"——
那是 `expand-rag-knowledge-base` §7 仍未闭合的前置。

## D7 合规边界写成 SHALL（可判定，不是"注意安全"）

1. 采集器 SHALL 每次作业开始时重新取 `<host>/robots.txt` 并落盘到 `docs/collect/robots/`；
   目标 URL SHALL 逐条按该文件判定（实测携程 28 行含 `Disallow: /*?*`，即**任何带 query 的 URL**
   与 `/ajax`、`/ajaxnew`、`/do`、`/search/*`、`/destguides/`、`/attraction_*`、`/community/` 一律不得访问）。
2. SHALL NOT 绕过反爬/验证码/登录墙；SHALL NOT 为规避上述判定而改写 UA 或伪造 Referer。
   （实测：携程详情页对本机 UA 返回**无业务字段的壳页** —— `innerText` 65,910 码点里
   `开放时间`/`地址`/`门票` 各 **0** 次、时间串 **0** 次、`iframe` **0** 个。
   **绕过它不是"技术问题"，是不被授权的行为，本件不做。）**
3. 限速 ≥5 s/请求；单次作业 ≤60 请求；失败即跳过并记 `skippedReason`，不重试打穿。
4. 每条候选 SHALL 记 `sourceUrl` + `capturedAt` + UA 标识 + `snapshotSha`；
   数据用途范围按批准节第 ③ 点写进 `docs/collect/README.md`。

## D8 "Top 20" 的定义要落库，否则是伪命题

榜单随日期与口径变化，且"全国 Top 20"没有权威定义。故候选体必带
`sourceKind ∈ {official, ota, manual}` + `sourceTitle`（如「携程景点榜·2026-12」）+ 榜单日期，
落库后 `GET /api/v1/admin/attractions`（既有）可见"这条数据来自哪个榜单的哪一天"。
一期上限 20 个景点；**新增景点一律 `draft`**（D1），`attractionId` 对齐由人工在 accept 时给出。

## D9 错误码：目标零新增

复用 `FORBIDDEN`/`AUTH_REQUIRED`/`VALIDATION_FAILED`(+`fieldErrors`)/`NOT_FOUND`。
需要新面的只有两处，实施时按此收敛并逐条申报：`SNAPSHOT_MISMATCH`（证据核验失败，
可先并入 `VALIDATION_FAILED` + `fieldErrors.field=snapshotSha` 以求零新增）、
`FACT_STATE_CONFLICT`（重复终态裁决，可先并入既有 `GUIDE_STATE_CONFLICT` 同级语义但语义不同名，
**建议新增一枚**）。`RATE_LIMITED` 仅追加"复用既有 admin 桶"的事实，不新增桶。

## D10 测试与诚实边界

- 进 CI（确定性）：`ImportValidator` 纯函数全矩阵；三端点接口测试（导入幂等、证据核验、
  逐字段白名单、`apply:[]` 400、`attractionId` 缺失 400、零自动发布、`status` 不变、
  入队 outbox 一次、reject 终态）；契约门三端点键集 + 快照重生成。
  **fixture 用仓库内的证据文本快照**（几十 KB），因此测试不依赖网络、不依赖 LLM。
- 不进 CI：真实采集执行（网络 + LLM 非确定性）。按 `docs/eval/` 判例离线跑并在
  `docs/collect/` 留作业记录；缺 `AI_CHAT_*` 凭据或来源无字段 ⇒ **如实登记「待执行」，不造数**。
- 真实向量写入：受 `AI_EMBED_*` 前置门控（D6），本件不声称其已生效。

## 失败模式表

| 失败 | 现状判据 | 设计处置 |
|---|---|---|
| 来源页无业务字段（壳页） | 实测 `innerText` 关键字段 0 命中 | 该候选不产出；作业记录 `skipped:no-fields`，绝不"由模型补齐" |
| robots 禁止目标 URL | `Disallow: /*?*` 等 8 条 | 直接不访问，`skipped:robots-disallowed` |
| LLM 输出不合规形状 | R6 校验矩阵 | 400 一次报全，零写入 |
| LLM 编造字段 | D2 证据子串核验 | 400 `fieldErrors.field=<字段>`，零写入 |
| 快照被改/丢失 | sha256 不符 | 400 `SNAPSHOT_MISMATCH`（或并入 `VALIDATION_FAILED`，见 D9） |
| 重复导入同一快照 | `UNIQUE(snapshotSha)` | 200 `inserted:0`（幂等非错误） |
| 实体对齐失败 | `attractionId` 为 NULL | `accept` 400 `FACT_NOT_MATCHED`，人工先对齐 |
| 嵌入未配置（向量不更新） | `index_outbox` 57 PENDING、`doc_embeddings` 0 行 | 既有 R12 健康面可见；业务写不阻塞、不 5xx（R8 口径） |
| 采纳把票价刷坏 | `attractions` 有历史值 | `apply` 逐字段 + 人工触发；回滚＝按 `guide_revision_log` 人工回退 |
| 采集脚本被当成后端能力 | 后端零爬虫依赖 | `pom.xml`/`package.json` 零改即是最强断言（tasks 9.1 核对） |

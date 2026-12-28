# Proposal: add-attraction-fact-collection

> 需求原文（用户 2026-12-28）：①从携程采集全国 Top 20 景点数据（名称、门票价格、开放时间、
> 地址、简介、评分）②用 Playwright MCP（Browser Use）访问携程景点页 + LLM 结构化提取
> ③清洗后双写数据库 + Chroma 向量库 ④分析项目现状并生成 Spec。
> **本文件是第 ④ 项的产物**；①②③ 与仓库既成事实有四处硬冲突，逐条取证如下，
> **未获用户定调前不进入实现**。

## Why（为什么现在做）

真问题不是"缺景点数据"，是**"景点数据没有可核验的来源，而且会越来越旧"**。

实测（dev 库 `wanderchina`，2026-12-28）：

| 事实 | 数值 |
|---|---|
| `attractions` | 35 行，**全部 published**，覆盖 8 城 |
| 字段覆盖（published） | `ticketPriceNote` 35/35、`rating` 35/35、`coverUrl` 35/35、`lat` 35/35、`transport` 34/35、`addressEn` 34/35、`description` 34/35、**`openHours` 24/35（缺 11）**、`nameZh` 34/35 |
| `attraction_guides` | 35 条 published，`lastVerifiedAt` 35/35 有值，**最新一天 = 2026-12-24** |
| 现有 `sourceLinks` 样例 | `timeout.com/shanghai`、`dpm.org.cn`、`en.wikipedia.org`（**没有一个是票价/开放时间的权威出处**） |
| `doc_embeddings` | **0 行**、`MAX(indexVersion)` = NULL、维度 0 种 |
| `index_outbox` | **57 行全 PENDING**（0 DONE / 0 FAILED） |

三条推论：

1. **票价与开放时间是最会腐烂的字段，而我们的"复核日期"是手填的。** `specs/guides` R2 S2.4
   的 `stale = (today − lastVerifiedAt) > 90 天` 正在倒计时；`lastVerifiedAt` 由运营手填、
   `sourceLinks` 指向影评站与百科 ⇒ 90 天后全站 35 个景点同时变 `stale`，而系统无法回答
   "这条票价是谁、什么时候、从哪儿确认的"。**采集的真实价值＝给事实补出处 + 补复核时间戳**，
   这恰好是发布闸门 R5 S5.5 已经在强制要求的东西（`sourceLinks` ≥1 条 https + `lastVerifiedAt ≤ today`）。
2. **需求第 ③ 条要落的"向量库"今天一行都没有。** 向量侧链路 `index_outbox → IndexConsumer →
   doc_embeddings`（`specs/guides` R7/R12）因 `AI_EMBED_*` 三枚变量缺位而从未跑过一次
   （`guides/index/IndexConsumer.java:70` `if (!embedder.isConfigured()) return 0;`），
   这是上一件 `expand-rag-knowledge-base` 如实登记、**尚未闭合**的 §7 待执行项。
   在此之上再加一份 Chroma，得到的是**第二个人都不会读的 0 行库存**，
   并且违反两条已生效裁决：`specs/guides` R12 S12.2「SHALL NOT 引入第二套批量嵌入路径」、
   `openspec/project.md:29`「不引新中间件达成，规模化换 ANN 索引须另立 change」。
3. **携程这条路今天没有取证支持。** 三条实测：

   - `https://you.ctrip.com/sight/beijing1/1.html` → HTTP **200**、**1,997,311 B** HTML；
     全文 `开放时间` **0** 次、`地址` **0** 次、`评分` **0** 次、`¥` **0** 次、
     正则 `0[6-9]:[0-5]\d`（开放时间形状）**0** 次，`__NEXT_DATA__` 状态块长度 **0** 字节，
     `<title>` 是模板 `【携程攻略】介绍,网上订票/票价查询/电话/路线`（连景点名都是空的）。
   - **真实浏览器渲染后仍然没有**：IDE 内建浏览器渲染同一 URL 后 `document.body.innerText`
     长 65,910 码点，`开放时间` **0**、`地址` **0**、`门票` **0**、时间串 **0**、
     `iframe` **0** 个、可见 `<a>` 8,321 个 ⇒ 排除"字段在 iframe 里读不到"这一种解释。
     该页对当前 UA / 无 Cookie 会话返回的是**不含业务字段的壳页**。
   - `https://you.ctrip.com/robots.txt`（**28 行**，`User-agent: *`）明确 `Disallow`：
     `/ajax`、`/ajaxnew`、`/do`、`/search/*`、`/destguides/`、`/community/`、`/attraction_*`，
     以及 **`/*?*`——任何带查询串的 URL 一律禁止**。⇒ 想让机器拿到字段，现实路径是调
     `/ajax*` 类接口或用带 query 的榜单/分页 URL，**这两条都是 robots 明文禁止的**；
     `/sight/*.html` 详情页本身不在禁列，但它今天不返回字段（上两条实测）。

**所以本 change 要立的不只是"一个采集器"，而是"事实的来源、时效与可核验性"这条现在完全缺席的链路**；
并把"从哪个来源采"作为需要用户定调的第一位问题——因为取证结论是：
**携程详情页在合规前提下今天拿不到目标字段**。

## What Changes（改什么）

- 新增 **`attraction_facts` 候选事实表**（V27）：来源页 URL、抓取时刻、原始快照内容寻址
  （sha256 + 仓库内路径）、逐字段候选值 + **逐字段证据串**、`pending|accepted|rejected`。
  **采集结果永不直接落 `attractions`。**
- 新增三个 operator 端点：`POST /api/v1/admin/attractions/facts/import`（批量落候选，幂等）、
  `POST /api/v1/admin/attractions/facts/{id}/accept`（**逐字段白名单**采纳，写草稿态、单事务、
  复用 R6 校验矩阵）、`POST /api/v1/admin/attractions/facts/{id}/reject`（带理由驳回）。
  采纳 **SHALL NOT** 改 `status`、SHALL NOT 自动发布。
- **来源即出处**：采纳时把 `sourceUrl` 写进 `attraction_guides.sourceLinks`、把采集日期写成
  `lastVerifiedAt` ⇒ 直接喂给既有发布闸门与 `stale` 判定，`specs/guides` R5/R2 零改动即受益。
- **向量侧零新增**：采纳后同事务按 R7 S7.1 入 `index_outbox`，仍由 `IndexConsumer` 嵌入并原子换版
  ⇒ `doc_embeddings` 是**唯一**向量事实源，零第二套嵌入路径、零新库。
- **反幻觉硬门（可机械判定）**：每个候选字段 SHALL 附 `evidence`（≤200 码点）且必须是
  该候选所引快照文本的**子串**；服务端逐字段核验，核验不过 → 400 零写入。
  LLM 只允许"从已落盘的证据里选"，不允许"回忆"。
- **采集执行是离线人工作业，不是后端能力**：运行时零新增依赖（后端不引 Playwright、不引爬虫、
  不引定时任务、不引 Chroma/向量客户端），CI 零改动（`scripts/check.sh` 第 4 节不变）；
  真实采集按 `docs/eval/` 判例离线跑，产物（快照 + 候选 JSON）进仓库受审。

## 非目标（明确不做什么）

- **不引入 Chroma 或任何外部向量库/服务**。要换向量库属架构栈修订，须另立 `revise-stack-chroma`
  （`openspec/project.md:29` 的既有裁决），并连带改 `specs/qa` R3 与 `specs/search` R1–R8 的读源——
  不在本 change。
- **不做在线/定时抓取**：无 `@Scheduled` 采集作业、无代理池、无 UA 伪装、无重试打穿、
  不绕反爬、不破登录墙、不调 robots 禁止的 `/ajax*` 与被 `/*?*` 覆盖的 query URL。
- **不自动发布、不整行覆盖**：不自动 `publish`、不自动新建景点（实体对齐必须人工给
  `attractionId`/`slug`）、不自动覆盖任何 published 字段、`apply` 空数组视为误用直接 400。
- **不采经纬度**（A6 坐标只存不采，避免坐标幻觉）、不采图片（图集走 R9 人工整组替换）、
  不采评论正文（A4 未闭的 UGC 审核闸不在本件范围）。
- **不改 `search` / `qa` / 前端 / BFF / 埋点**；不改 `CANDIDATES=12`、不改阈值 0.5/0.3。
- 不做 20 个以外的规模化（一期上限 20 个景点、≤60 页/次）。

## 影响面

- 受影响 specs/capability：**`specs/guides`** — **ADDED R13（来源采集与候选事实表）** +
  **ADDED R14（候选采纳：逐字段白名单、出处落库、零自动发布）**；归档时同轮手工同步
  §模块边界（覆盖新增 ⑬，并把 `第 22 行「明确不做（本期）：… POI 爬虫」`改为
  「在线 POI 爬虫仍不做；离线合规采集 + 人工采纳由 R13/R14 管辖」）与 §依赖现状。
  **零 MODIFIED Requirement**（R5/R6/R7/R12 原文不改，只被复用）。
- 明确**不受影响但被点名**的：`specs/qa` R3（引用面读 `doc_embeddings`，向量侧仍只有它一个来源）、
  `specs/search` R1–R8（同理）、`specs/spots` R10 / `specs/home` R3 —— 后两者**消费
  `attractions.rating` 作为排行榜指标**（`GET /api/spots/ranking?type=rating`），
  故"是否允许第三方评分覆盖 V24 人工种子分"必须先裁决（见批准节第 ⑤ 点）。
- 受影响代码/系统：`backend/.../guides/facts/`（新包：Controller/Service/ImportValidator）、
  `V27__attraction_facts.sql`（新表 + 2 索引，**零 ALTER 既有表**）、
  `ResponseShapeWhitelistTest`（新增三端点键集）、`contract.snapshot.json`（重生成，新增 3 operations）、
  `error-codes.md`（预计**零新增码**：复用 `FORBIDDEN`/`AUTH_REQUIRED`/`VALIDATION_FAILED`/
  `NOT_FOUND`/`SLUG_TAKEN` 同级既有码；若需新码在 design D9 收敛并逐条申报）、
  `harness/env.md`（登记离线采集的触发方式与 robots 复核要求）、
  `docs/collect/`（新增：来源清单 + robots 快照 + 一次作业的操作记录）。
- 依赖：零新依赖（后端 `pom.xml` 零改；`frontend/package.json` 零改；无 Python/服务安装）。
- 风险与回滚：①**合规风险**（第三方站点条款/robots）→ 默认只用官方与自证来源，
  携程待用户授权，任何越 robots 的动作不在设计内；②**污染既有 published 内容** →
  候选表与 `attractions` 之间没有自动通路，回滚＝`DELETE FROM attraction_facts`（零既有行受影响）
  或按 `guide_revision_log` 人工回退；③**评分口径变更** → 见批准节第 ⑤ 点，未裁决前
  `rating` 不在 `apply` 白名单内；④**采集执行不了**（缺 `AI_CHAT_*` 凭据 / 站点无字段）→
  如实登记「待执行」，不造数、不新增评测 harness（与上一件 §7 同一诚实口径）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现

> **批准记录（2026-12-28）**：用户原话「批准并实现」。与前件 `add-semantic-search` 同一口径：
> 该答复按本节**建议默认口径对七点一并放行**，逐点落定如下（实现按此执行，偏离即回退）：
>
> 1. **向量库** — 不引 Chroma，`doc_embeddings` 为唯一向量源；需求 ③ 由
>    `采纳 → index_outbox → IndexConsumer → doc_embeddings` 既有链路兑现（D6）。
> 2. **采集执行形态** — 离线人工触发、产物进仓库受审；后端零爬虫/零浏览器/零定时任务，
>    `backend/pom.xml` 与 `frontend/package.json` 零改（tasks 9.1 核对）。
> 3. **来源与授权** — 走 ①**只用官方/自证来源**（景区官网、地方文旅公告、博物馆官网）为默认来源；
>    携程 `/sight/*.html` 详情页属 robots 未禁列，可作为"允许试、预期空手"的第二来源，
>    但 SHALL NOT 访问其禁列（含 `/*?*`）；用途边界按 **dev/演示**登记，公开展示需另过 A4 审核口径复核。
> 4. **"自动采集"** — 自动＝采到候选 + 逐字段人工采纳，**不含自动上线**。
> 5. **评分口径** — **未准用**：`rating` 不进 `apply` 白名单（S14.8），`docs/collect/README.md`
>    登记"未准用"；提交 `rating` → 400 `UNKNOWN_FIELD`。
> 6. **字段口径四问** — 按 proposal 建议：① `nameEn` 缺英文名 ⇒ 人工给，否则该景点不入库，
>    禁 LLM 译名；② `description` 超 300 码点 ⇒ 人工截写或落 `bodyMd`；③ 票价接受"原样文案
>    含票种/季节"落 `ticketPriceNote`；④ `openHours` **不扩形状**（保持按星期 ≤7 项），
>    淡旺季文字写进 `bodyMd` 文案——即零 MODIFIED Requirement。
> 7. **排队** — 本件优先；`add-ai-writing-and-attraction-tools` 继续待批准、不动代码。

**需用户定调七点**（任一未定即不进入实现）：


1. **向量库**：接受"本件不引 Chroma、`doc_embeddings` 为唯一向量源"？若坚持 Chroma，
   需另立 `revise-stack-chroma`（含 `qa`/`search` 读源迁移与一致性方案），本件按不含向量写入重画。
2. **采集执行形态**：接受"离线人工触发 + 产物进仓库受审"（运行时零新依赖）？
   若要"后端定时抓取"，需同时裁决：新增运行时依赖、robots 违规面、失败重试与反爬对抗——
   这三样都会改变本件性质。
3. **来源与授权**：取证结论是"携程详情页在合规前提下今天拿不到目标字段"。请三选一定调：
   ①**只用官方/自证来源**（景区官网、地方文旅公告；现有 `sourceLinks` 里已有 `dpm.org.cn` 这类域名）
   ——推荐；②额外授权访问携程**robots 未禁止**的详情页并接受"可能采不到字段"的空手结果；
   ③授权范围内另行提供数据（人工导出表/授权接口），本件只做清洗与落库。
   同时请明确用途边界：仅 dev/演示，还是可上线公开展示（后者要 A4 审核口径复核）。
4. **"自动采集"的含义**：接受"自动＝采到候选、人工逐字段采纳"，**不含自动上线**？
5. **评分口径**：`attractions.rating` 是否允许被第三方评分覆盖？（`/api/spots/ranking?type=rating`
   直接消费它；当前 35/35 是 V24 **人工种子分**；`DECIMAL(2,1)` 只能表达 0.0–9.9，
   无法表达"无评分/点评数"）未裁决前 `rating` 不进 `apply` 白名单。
6. **字段口径四问**（携程/官网形状与现有列不等价，逐条要答复）：
   ① `nameEn` 是 `NOT NULL` 而中文来源常无英文名——**禁止 LLM 译名冒充**（A1 默认英文 + 反幻觉门），
   故英文名要么人工给，要么该景点不入库；② `description` 上限 **300 码点**，长简介要么人工改写、
   要么落 `bodyMd`（≤20,000）；③ 门票在本仓是 `ticketPriceNote` **文案列**（≤200 码点，
   无 `price` 数值列）——是否接受"原样文案含票种/季节"；④ `openHours` 形状是
   `[{day,open,close}]` ≤7 项**按星期**，**无法表达淡旺季/节假日两轨**——
   是把季节写进 `bodyMd` 文案，还是扩 JSON 形状（那要改 R6 校验矩阵，属 MODIFIED，需另议）。
7. **排队**：`openspec/changes/` 已有 `add-ai-writing-and-attraction-tools` 待批准，
   而 `harness/guardrails.md:48` 是"一次会话只推进一个 change"。请指定两件顺序。

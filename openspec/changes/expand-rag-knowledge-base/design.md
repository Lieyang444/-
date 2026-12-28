# Design: expand-rag-knowledge-base

## 0. 前置取证结论（成文于提案期，代码与真库为准）

| 取证项 | 实测/源码事实 | 对设计的影响 |
|---|---|---|
| 语料实况 | dev 库 `wanderchina`：`index_outbox` 57 行**全 PENDING**（DONE 0 / FAILED 0）；`doc_embeddings` **0 行**、`MAX(indexVersion)` NULL；`attraction_guides` published 35 + `scene_cards` published 22 = 57 | 消费者从未执行过一次；积压行数与 published 文档数逐一对齐 ⇒ 入队侧没问题，卡在"未配置" |
| 配置面 | `application.yml:128-131` 读 `AI_EMBED_MODEL` / `AI_EMBED_BASE_URL` / `AI_EMBED_API_KEY`（chat/vision/moderation 同法，`:135-152`）；`.env.example:21-28` 给的是 `AI_BASE_URL` / `AI_API_KEY` / `MODERATION_BASE_URL` / `MODERATION_API_KEY` 等 | 六枚 base-url/api-key 变量名失配 ⇒ 照文档配必然 `isConfigured()=false`。修法见 D5 |
| `isConfigured()` | `OpenAiEmbeddingClient.java:40-43` 只看 `app.embed.model` + `app.embed.base-url`；类注释 `:24-25` 自认「三者任一缺省=未配置」 | 代码与 guides S7.4 判据（`application.yml:126` 注释「判据=model+base-url 齐备」）一致，**代码是对的**，注释里"三者"才是漂移；本轮不改判定，只把注释改准 |
| 消费侧空转 | `IndexConsumer.drainBatch()` 未配置直接 `return 0`（不置状态、不计数），`@Scheduled(initialDelay 10s, fixedDelay 5s)`、`LIMIT 50` | S7.4 的"不报错"落地为"零痕迹"，是缺口 2 的直接成因 |
| 装配分派 | `IndexConsumer.bodyOf():152-156`：`case "guide"→attraction_guides.bodyMd`、`case "card"→scene_cards.bodyMd`、`default → throw IllegalArgumentException` | 新 sourceType 必须先改 ENUM 再加分支，顺序反了会走 S7.3 退避进死信 |
| 空/缺源防御 | `:105-110` `bodyOf` 返回 null → `markFailed` + `dead-letter` 日志（注释：「内容永不硬删（admin 无 DELETE）」） | 该注释对 `article` **不再成立**（`post/PostService.delete:163` 是硬删）⇒ 空装配须走 DELETE 语义而非死信，见 D6 |
| 引用解析 | `AskService.resolveCitations:453` 硬编码 `for (String type : List.of("guide","card"))`；`:472-477` meta 查不到即 `continue`（该条引用静默消失） | 新 sourceType 若漏改这里，向量能命中、citations 却少一条，**且无任何报错**——最阴的坑，必须进测试 |
| 前端引用卡 | `CitationCard.tsx:9-12` `KIND` 只有 `guide`（probe `attractions` → `/attractions/{slug}`）与 `card`（probe `scene-cards` → `/cards/{slug}`）；`:16` `kind` 为 undefined 时不探测、渲染纯文本；`probe/[...path]/route.ts:11` `PUBLIC_KINDS={attractions, scene-cards}` 且强制两段式路径 | `attraction` 复用现成的 `attractions` 探测面（零改）；`article` 需白名单加 `articles`（后端 `GET /api/v1/articles/{id}` 恰是两段式） |
| 相似度守卫 | `RagSearchService.cosine` 用 `Math.min(a.length, b.length)`；`search()` 未配置/embed 抛错/库空 → `Result(null, List.of())`；快照按 `MAX(indexVersion)` 整版装载（`:44` `snapshotVersion` 变化才重载） | 不等长静默出错分数（缺口 4①）；降级出口已经存在且只有一处 ⇒ 维度守卫挂在 `search()` 入口最省 |
| 兜底阈值 | `CitationComposer.java:15-18`：`ANSWER_MIN 0.5 / ANSWER_MAX 5 / CARD_MIN 0.3 / CARD_MAX 3`；`fallbackCards` 谓词含 `"card".equals(sourceType)` | 本轮一数字不改、回落池仍只 card（D8） |
| 规模 | 实测 guide `bodyMd` 合计 18,669 码点、均值 533；card 均值 373；切块 800/重叠 100 ⇒ 每篇 ≈1 chunk；基准 `VectorSearchBenchmarkTest` 钉 400×1536（P50 0.30ms / P95 0.90ms、快照装载 331ms） | 扩容后 ≈92 chunk，**远低于既有基准已覆盖的量** ⇒ 不换索引方案（D1 的边界） |
| 迁移版本 | 现存最高 `V25__user_module.sql` | 新迁移取 **`V26`** |
| 景点字段覆盖 | published 35 个：`ticketPriceNote` 35/35、`transport` 34/35、`description` 34/35、`openHours` 24/35；`openHours` 形状 `[{day,open,close}]`（guides R6 `:84`）、`transport` 形状 `[{mode,line,station,note}]`（V9 注释） | 支撑 D2 的事实卡口径；覆盖不足 100% ⇒ 渲染必须"空字段整行跳过" |

## 1. 方案概述

四步按依赖顺序串：**(A) 把配置文档改对**（`.env.example` / `harness/env.md` 对齐 `application.yml`
实读变量名，这一刀下去 57 篇存量会在 5s 轮询内自动排空，`doc_embeddings` 从 0 行变成 ~57 行）；
**(B) 给索引装仪表盘**（`AdminIndexController` 两个 operator 端点：health 读实况、reindex 复用
outbox 重灌）；**(C) 扩语料**（`V26` 加宽两表 ENUM + 加 `dimension` 列，`bodyOf` 加 `attraction`
事实卡与 `article` 两个装配分支，景点与文章侧补入队点，空装配等价 DELETE）；
**(D) 加守卫与质量门**（检索入口按维度不一致降级为空结果，`qa-recall` 评测轨出命中率数据，
阈值本轮不动）。SSE 协议、citations 帧字段、阈值、审核与配额全程零改动。

## 2. 关键决策

| # | 决策点 | 取定 | 理由与代价 |
|---|---|---|---|
| D1 | 要不要顺手换向量方案 | **不换**（维持 JSON 列 + 应用层余弦） | 实测理论语料量 ≈92 chunk（57 文档 + 35 事实卡 + 0 文章），而既有基准已在 400 chunk 上钉过 P95 0.90ms。D3/D5 裁决的证据基础本轮只被加强未被削弱。代价：`CANDIDATES=12` 的线性扫描在语料上千 chunk 后需重估——已在 `specs/qa:195-199` 留有"换 VECTOR 列只改一表一实现"的出口。 |
| D2 | `attraction` 怎么进索引 | **事实卡文本**（结构化字段派生，一行 `bodyMd` 都不拼） | D6 的原话是"景点本体不入索引，会产出噪声 chunk"，其机理是异构字段直拼（`nameEn` + `openHours` JSON + `transport` JSON 混在一坨）。把它渲染成**行式 `字段名: 值`** 后，每个 chunk 自含语义，检索命中的就是那一行事实。代价：多一个装配分支 + 三处入队点（今天 `createAttraction:63` / `patchAttraction:102` / `publishAttraction:158` 对索引零入队，`offlineAttraction:171` 只替其 published 攻略入队 `("guide",gid,"DELETE")`（`:182`），景点本体自己从不出现在 outbox 里）。明确不采的备选：①复用同景点的 guide 正文——那不叫"景点入索引"，开放时间压根不在 guide 里；②把 attractions 整行 JSON dump 进 chunk——正是 D6 预言的噪声。 |
| D3 | `article` 做不做 | **做**（待用户定调，见 proposal 批准节） | dev 库存量 0 行，做了是零存量收益、纯为将来铺路；但它是平台唯一"用户可写的长文"，缺它就得再开一次 change 走同样的 ENUM 迁移。代价可控：一个 `case` + `PostService` 三处入队 + 引用卡第 4 类。 |
| D4 | 维度守卫放哪 | **`RagSearchService.search()` 入口 + 快照装载时算维度**，不一致即降级空结果 | 降级出口本来只有一处（`Result(null, List.of())` → 走 S4.1 兜底轨），挂在这里零新增分支、且天然覆盖"换模型后新旧混版"。另一条路是"按维度过滤候选"——看似更精细，实则把"该重灌了"这件事藏成"某些文档永远搜不到"，比降级更难查。代价：换模型后答案会短期变差（全走兜底），但 health 面直接报 `dimension`，可诊断。 |
| D5 | 配置面怎么修 | **文档向代码对齐**（改 `.env.example` + `harness/env.md`），不改代码也不改判定 | 代码侧的 `AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}` 是按端点分组的更优命名（四个端点可指向四家供应商），反向对齐等于把四组压成一组、丢失分供应商能力。`isConfigured()` 不看 api-key 也是对的（本地 Ollama/bge 类端点无鉴权），只把类注释 `:24-25` 的"三者任一"改成与代码一致的"model+base-url"。 |
| D6 | 装配结果为空（如景点全字段空、article 正文为空） | **等价 DELETE**：删该文档全部向量行、不写新行、置 DONE | 若沿用 UPSERT，`Chunker.chunks("")` 产出 0 chunk → 只 `markDone` 不写行，而**旧版本的行还留在库里**（旧行只在"新 version 写入后"才被 `indexVersion <> ?` 清掉），结果是"内容已下架却仍能被引用"——比答不出更糟。走 DELETE 分支还能顺手替掉 `:106-110` 那句已对 `article` 失效的注释（admin 无 DELETE）。 |
| D7 | reindex 是自建批量还是复用 outbox | **复用 outbox**：逐文档 `enqueue(UPSERT)`，消费者按既有节奏消化 | 自建批量要重写退避、死信、原子换版三件事，且会绕开 S7.3 的限速（一次 POST 全量 chunks 对 57 篇就是 57 次 embedding 调用打出去）。复用 outbox 天然拿到 `LIMIT 50`/轮 + 5s 轮询 + 退避 + 换版。幂等：入队前查该文档是否已有 `PENDING`/`FAILED` 行，有则跳过 ⇒ 连点不重复计费。代价：全量重灌耗时 = 文档数/50 × 轮询间隔 + 嵌入耗时，非即时（health 面 `outbox.pending` 可看进度）。 |
| D8 | 阈值与回落池 | **零改动** | 4 枚常量出自归档提案的拍定值、从未被真实命中分布校验过；本轮先把 `qa-recall` 跑出来。回落池（`fallbackCards` 的 `"card"` 谓词）同样不动——把景点事实卡放进"相关内容"池会改变"卡片是相关内容而非答案依据"的既有口径，属评测轨出数后的议题。 |
| D9 | citations 帧要不要加字段 | **零增删**，把 `slug` 语义澄清为"对外定位符"（article 用 id） | 判例：`upgrade-ai-chat-window` 只加一个 `contextTruncated` 布尔，代价是改 §3.2 定版 schema + 双侧换帧测试。这里加字段换来的是"语义纯洁"，而 `sourceType` 已经足够让前端分派。`specs/articles` §1 明文一期不做 slug，用 id 就是它的对外定位符（详情页 `/articles/{id}`）。 |
| D10 | 新端点要不要独立限流桶 / 新错误码 | **都不要** | 落在 `/api/v1/admin/**` 已被 `AdminGateInterceptor`（operator）与 guides R8 admin 桶（30/min/operator）覆盖。`reindex` 在 `configured=false` 时按 S7.4 照常入队并在响应体报 `configured:false`——它不是错误（"排空会在补配后自动发生"是既有正确行为），造一枚 4xx 反而诱导运维去猜。 |
| D11 | 索引健康要不要做前端页 | **不做** | 第一用户是运维/排障，`curl -H authorization:<operator JWT>` 足够；进 `AdminConsole` 要牵词典、布局与轮询策略，与本 change 的"让 RAG 真跑起来"无因果。 |

## 3. 数据/接口形状

**`V26__rag_knowledge_base.sql`（扩张性变更，零回填）**

```sql
ALTER TABLE index_outbox
    MODIFY COLUMN sourceType ENUM('guide','card','attraction','article') NOT NULL;
ALTER TABLE doc_embeddings
    MODIFY COLUMN sourceType ENUM('guide','card','attraction','article') NOT NULL,
    ADD COLUMN dimension SMALLINT UNSIGNED NOT NULL AFTER embedding;
```

（`doc_embeddings` 今天 0 行 ⇒ `ADD COLUMN ... NOT NULL` 无回填风险；生产若有量，MySQL 8 对该
`ADD COLUMN` 为 INSTANT/INPLACE，但 `NOT NULL` 无默认值需表内无行或给 `DEFAULT 0`——实现期按实测选，
本仓 dev 走无行路径。）

**景点事实卡文本（`bodyOf("attraction", id)` 的装配口径，字段序固定、空字段整行跳过）**

```
# Shenzhen Bay Park（深圳湾公园）
City: CN-SH
Open: Mon 06:00–23:00 · Tue 06:00–23:00 · Sun 06:00–23:00
Getting in: metro Line 9 → Shenzhen Bay Park Stn, exit D2, walk 5 min
Getting in: bus — Coach 37, Bay Park Stop
Ticket: Free
About: A 13 km seaside promenade …
```

单景点实测体量 ≈150–400 码点 ⇒ 恒 1 chunk（低于 800 切块阈值）。`openHours` 取
`[{day,open,close}]`、`transport` 取 `[{mode,line,station,note}]`（元素数 ≤7/≤6，guides R6），
`nameZh`/`description`/`ticketPriceNote`/`addressEn` 为 NULL 时对应行不出现；全空 ⇒ 走 D6 空装配。

**`GET /api/v1/admin/index/health` → 200（operator 门）**

```json
{
  "configured": true,
  "indexVersion": 7,
  "dimension": 1536,
  "documents": 57,
  "chunks": 57,
  "outbox": { "pending": 0, "done": 57, "failed": 0, "oldestPendingSeconds": null, "maxAttempts": 0 },
  "lastError": null
}
```

未配置或空库：`indexVersion`/`dimension`/`oldestPendingSeconds`/`lastError` 为 `null`，计数为 0，
**仍 200**（观测面不得因"没料"而 5xx，同 guides R8「PV/embedding 异常永不升级为 5xx」）。
`dimension` 为快照内单一维度值；库内维度不统一时报 `null` 并在 `lastError` 位置给出
`mixed-dimension` 标记串（运维据此触发 reindex）。

**`POST /api/v1/admin/index/reindex` → 200 `{ "enqueued": 92, "configured": true }`**

`enqueued` = 本次实际新入队行数（已存在 `PENDING`/`FAILED` 行的文档被跳过，故连点第二次为 0）。
`configured:false` 时仍返回 200 并入队（D7/D10）。

**citations 帧（零字段增删，仅取值域扩）**

```
data: {"event":"citations","items":[
  {"sourceType":"attraction","sourceId":"01…","title":"Shenzhen Bay Park","slug":"shenzhen-bay-park","score":0.7132},
  {"sourceType":"article","sourceId":"01…","title":"First 48 Hours in Shenzhen","slug":"01…（=articles.id）","score":0.6488}
]}
```

标题/定位符解析口径（`resolveCitations` 需新增两条）：`attraction` → `attractions.nameEn` /
`attractions.slug`；`article` → `articles.title` / `articles.id`。

## 4. 新增依赖

**无。** 不引向量库、不引 Spring AI `SimpleVectorStore`、不引 HTTP 客户端（复用 JDK `HttpClient`）、
不引前端依赖、不引新令牌/新词典外件。

| 候选 | 为什么不用 |
|---|---|
| MySQL 8 `VECTOR` 列 + 距离函数 | 2026-12-24 归档裁决实测：`VECTOR(3)` 列在本仓 MySQL 上不存在（errno 1064/1305）；应用层 400×1536 实测 P95 0.90ms 已够用 |
| 独立批量嵌入任务（一次性脚本） | 绕开 S7.3 退避与 S7.1 原子换版，等于第二套索引写入路径（D7） |
| Redis / 外部队列做索引任务 | D10 单实例前提：`AskLocks`/`ragCaches` 已是进程内结构，索引面 `IndexConsumer` 靠 `@Scheduled` + outbox 状态即可 |

## 5. 边界与失败模式

- **顺序陷阱**：`V26` 未跑就上 `bodyOf` 新分支 → 往 ENUM 塞 `'attraction'` 会被 MySQL 截成
  `''`（严格模式下 1265 `Data truncated`）。tasks 把迁移钉在阶段 1，装配钉在阶段 2。
- **`article` 硬删**：`post/PostService.delete:163` 真删行。删除 SHALL 同事务入队 `op=DELETE`，
  消费者删该文档全部向量行；否则库里留下"指向已消失文章"的 chunk，`resolveCitations` 查不到 meta
  会静默丢该条（不报错，但答案里少了依据）。
- **`draft` 零泄漏**：`articles.status='draft'` 与 `attractions.status='draft'` SHALL NOT 产生任何
  outbox 行；`published→draft`（文章 PATCH）SHALL 入队 `DELETE`。draft 存在性零泄漏是
  `specs/articles` 门的既有口径，索引侧不得成为旁路。
- **embed 端点半配置**（model+base-url 齐、api-key 漏）：`isConfigured()` 判 true → 每次 POST 401 →
  `IllegalStateException` → 走 S7.3 退避 5 次进 `FAILED`。这正是**本轮必须做 health 面**的机理证据：
  以前这种状态只在日志里，现在 `outbox.failed` 与 `lastError` 一眼可见。
- **换 embedding 模型**：新向量维度 ≠ 库内旧维度 → `search()` 降级空结果（答案走兜底轨、
  `citations: []`），health 报 `dimension:null` + `mixed-dimension`。运维动作 = `POST /reindex`
  重灌全量。这从"静默错乱"变成"显式降级"，验收需注明以免误判为回归。
- **`attraction` 与 `guide` 双引用同页**：同一景点的事实卡与攻略可能同时进 citations（去重键是
  `sourceType+sourceId`，天然区分两条）。引用卡需靠词典 label 区分（`ask.source.attraction` /
  `ask.source.guide`），否则用户看到两条同名链接会误认为重复。
- **`article` 无 slug**：探测面 `PUBLIC_KINDS` 加 `articles` 后走 `GET /api/v1/articles/{id}`
  （恰两段式）；文章转 draft 后该端点返 404 `ARTICLE_NOT_FOUND`，引用卡渲染为 S3.3 灰卡——
  与"已下架"同形，符合 S3.3 不报错不阻塞正文的口径。
- **reindex 与 admin 桶**：一次 reindex 消费 1 个 admin 桶令牌；30 次/min/operator 下误连点不会
  击穿（幂等保证 `enqueued:0`），但会吃掉令牌——响应体回 `enqueued` 让调用方看得见是否生效。
- **`Chunker` 不为此轮改参数**：事实卡短文本走同一切块器（1 chunk），不引入第二套切块配置。

## 6. 影响半径自证

- 后端新增：`AdminIndexController`（2 handler）+ `IndexHealthService`；改动：`IndexConsumer`
  （`bodyOf` 分派 + 空装配 + `dimension` 落库）、`AdminContentService`（attraction 三处入队）、
  `PostService`（三处入队）、`RagSearchService`（维度守卫）、`AskService.resolveCitations`（两条来源）。
- **零新增顶层错误码、零新增限流桶、零 SSE 帧变更、零阈值变更**；契约快照 **+2 operation**
  （`/api/v1/admin/index/health` GET、`/api/v1/admin/index/reindex` POST，申报 `{200}` + 401/403），
  `ResponseShapeWhitelistTest` **+2 键集**（两个新响应体的"恰好这些键"）。
- 前端：`CitationCard.tsx` 的 `KIND` +2 条、probe 白名单 +1 项、词典 +2 键（`en`/`zh` 成对，
  由 `tests/copy.test.ts` 键集恒等门把住）。无新路由、无新依赖。
- 迁移：`V26` 两语句，均扩张性；`doc_embeddings` 0 行 ⇒ 零回填。

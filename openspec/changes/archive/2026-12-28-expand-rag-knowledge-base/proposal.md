# Proposal: expand-rag-knowledge-base

## Why（为什么现在做）

先纠正前提：**RAG 管道不是待建能力，它已经写完了——但一次也没生效过。** 2026-12-24 那两个 change
（`archive/2026-12-24-add-attraction-guides` 的 R7 索引管道 + `archive/2026-12-24-add-ai-assistant`
的 R3 检索引用）把 outbox→切块→嵌入→原子换版→余弦检索→引用卡整条链都落了实现，且都有 CI 覆盖
（`IndexPipelineTest` / `IndexRealtimeTest` / `ChunkerTest` / `AskRagTest`）。它们全绿。而 dev 库
（`wanderchina`，2026-12-28 实跑普查）的实际状态是：

```
index_outbox   : 57 行，PENDING 57 / DONE 0 / FAILED 0
doc_embeddings : 0 行，MAX(indexVersion) = NULL
内容面         : attraction_guides published 35 + scene_cards published 22 = 57  ← 与积压行数逐一对齐
```

57 篇 published 文档、57 行 PENDING、语料表 0 行：**消费者一次也没跑过**。因此每一次提问都命中
`specs/qa` R4 S4.1 兜底轨（`done{finishReason:"fallback"}`），`citations` 恒为空数组——上一轮
`upgrade-ai-chat-window` 的活体探针实测到的正是这一帧：
`{"contextTruncated":false,"finishReason":"fallback","event":"done"}`。
所谓"AI 助手基于平台真实数据回答"，今天的事实是**它手上没有任何数据**。

四个缺口，逐条取证：

1. **配置面：照仓库自己给的样例配，永远配不上 embedding。**
   `application.yml:128-131` 读的是 `AI_EMBED_MODEL` / **`AI_EMBED_BASE_URL`** / **`AI_EMBED_API_KEY`**
   （chat/vision/moderation 同理，各带 `_BASE_URL`/`_API_KEY`，`:135-150`），而 `.env.example:20-28`
   登记的是 `AI_BASE_URL` / `AI_API_KEY` / `AI_CHAT_MODEL` / `AI_VISION_MODEL` / `AI_EMBED_MODEL` /
   `MODERATION_BASE_URL` / `MODERATION_API_KEY`——七个变量里只有三个 `*_MODEL` 对得上，**六枚
   base-url / api-key 全是错名字**；`harness/env.md:26` 又把责任推回"`AI_*`/`MODERATION_*`
   随 add-ai-assistant 启用，详见 `.env.example` 注释"。按文档配完，`isConfigured()` 恒 false，
   `IndexConsumer.drainBatch()` 直接 `return 0`（S7.4「不报错、不计数」），积压于是**完全无声**。
2. **可观测面：S7.4 的"不报错"被执行成了"看不见"。** `AdminContentController` 现有 23 个
   admin 端点（`/attractions*` `/guides*` `/scene-cards*` `/cities` `/tags`），**没有任何一个能回答
   "索引现在什么样"**。57 篇积压了多少天、有没有在失败、当前维度是多少、换模型要不要重灌——
   四个运维必答问题，零工具。S7.4 的原意是"索引新鲜度让路于内容可用性"，不是"放弃可观测"。
3. **语料面：最可答的那批事实根本不在索引里。** `IndexConsumer.bodyOf():152-156` 的 switch 只认
   `guide`→`attraction_guides.bodyMd` 与 `card`→`scene_cards.bodyMd`，`default` 直接 throw；
   两表的 `sourceType` 都是 `ENUM('guide','card')`（`V3__content.sql:133` / `:148`），加值要迁移。
   而用户真正会问平台的问题——"XX 景点几点开门""门票多少""怎么过去"——答案**只存在于 `attractions`
   本体**，实测 published 35 个景点的字段覆盖：`ticketPriceNote` 35/35、`transport` 34/35、
   `description` 34/35、`openHours` 24/35。这三类问题今天 100% 只能得到"我不确定"。
   挡住它的是 `drafts/attraction-guides/spec.md:212` 的 **D6 裁决：「景点本体不入索引，会产出噪声
   chunk」**。该裁决的动机成立（异构字段直拼确实是噪声），但它的前提——"景点行只有名称+空壳字段"——
   已被上面那组 24–35/35 的覆盖率推翻。所以本轮**不是推翻 D6，而是把装配口径改对**（见下 What）。
4. **守卫与质量门双缺。** ① `RagSearchService.cosine` 用 `Math.min(a.length, b.length)` 容忍不等长，
   `doc_embeddings` 又不落维度——**换一枚 embedding 模型（1536→1024/3072）后，旧行与新查询向量会拿
   前 N 维算余弦：不报错、不降级，只给出错乱的分数，并自信地引用错文档。** 这是"基于真实数据回答"
   最坏的失败模式（不是答不出，是答错）。② `docs/eval/` 现有 format / multiturn / ocr / offtopic /
   real-smoke 五轨，**没有一轨问"库里的东西答得出来吗"**；`VectorSearchBenchmarkTest` 钉的是性能
   （400×1536 P50 0.30ms / P95 0.90ms、快照装载 331ms），不是命中。也就是说：即使今天有人把
   embedding 配好了，也没有任何手段回答"RAG 到底变好了没有"。

顺带一条**规模结论**（防止有人借本轮换索引方案）：实测 guide `bodyMd` 合计 18,669 码点、均值 533
码点，`scene_cards` 均值 373 码点，切块目标 800 码点 ⇒ **每篇文档基本就是 1 个 chunk，当前理论语料量
= 57 chunk**；扩容后（+35 张景点事实卡，`articles` 实测 0 行）≈ 92 chunk，仍只有既有基准钉的
400 chunk 的四成。**D3 / D5「不引向量库、不换 ANN」裁决维持不变**，规模化须另立 change。

## What Changes（改什么）

按"先让它真跑起来 → 看得见 → 再扩料 → 再钉质量"的顺序做四组：

- **A 配置面纠偏（文档，一行代码不改）**：`.env.example` 与 `harness/env.md` 的环境变量清单改成
  代码实读的那 12 枚（`AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}`，moderation 另有
  `AI_MODERATION_TIMEOUT_MS`），并写清"`*_MODEL` + `*_BASE_URL` 齐备才算已配置、`*_API_KEY` 可空
  （兼容本地无鉴权端点）`。这是全案唯一"配完就生效"的一步：配完 57 篇存量会在 5s 轮询内自动排空。
- **B 索引可观测 + 可重建**（`specs/guides` 新增 R12，2 个 admin 端点）：
  `GET /api/v1/admin/index/health` → 200 `{configured, indexVersion, dimension, documents, chunks,
  outbox:{pending,done,failed,oldestPendingSeconds,maxAttempts}, lastError}`（空库/未配置返 200 带
  `null`，不返 5xx）；`POST /api/v1/admin/index/reindex` → 200 `{enqueued, configured}`，对全部可索引
  文档按既有 outbox 入队 UPSERT（**复用退避/死信/原子换版，不另起批量嵌入路径**；已有 PENDING/FAILED
  行的文档不重复入队，连点不重复计费）。
- **C 语料面扩容到 4 类**（`V26` 迁移 + 装配分派）：`index_outbox.sourceType` 与 `doc_embeddings.sourceType`
  的 ENUM 加宽至 `('guide','card','attraction','article')`；
  - `attraction` 走**事实卡文本**：固定字段序的 `字段名: 值` 逐行渲染（`openHours` / `ticketPriceNote` /
    `transport`（JSON 数组按模式逐行）/ `description` / `city` / `tags`），空字段整行跳过，
    **一行 `bodyMd` 都不拼**——这就是对 D6 的正确回应：切块后每个 chunk 自含语义，不再是异构字段大杂烩；
    触发点补齐 `attractions` 本体的 publish /（published 态）PATCH / offline（今天 `createAttraction:63` /
    `patchAttraction:102` / `publishAttraction:158` 对索引**零入队**，而 `offlineAttraction:171` 只替该
    景点的 published 攻略入队 `("guide", gid, "DELETE")`（`:182`），景点本体自己从不出现在 outbox 里）。
  - `article` 走 `articles.title` + `content`（`post/PostService.create:94` / `update:117` / `delete:163`
    补入队点）；仅 `status='published'` 可索引，`draft`→published 入 UPSERT、published→draft 入 DELETE，
    draft 期零 outbox 行（与 `specs/articles` 的 draft 存在性零泄漏同口径）。
  - **装配结果为空文本 SHALL 等价 DELETE**（删旧向量行、不写新行、置 DONE），避免留下再也装不出内容的旧事实。
- **D 维度守卫**：`doc_embeddings` 加 `dimension SMALLINT UNSIGNED NOT NULL`（写入时取向量长度；该表
  今天 0 行，ALTER 无需回填）；检索侧装载快照时若快照维度与本次查询向量维度不一致（或快照内维度不统一）
  ⇒ **判为"未发生检索"、降级为空结果走兜底轨**，SHALL NOT 用不等长向量算相似度。健康面报当前维度，
  换模型后由 `reindex` 重灌。
- **E 引用面接住新来源**：`citations` 帧**五字段零增删**（`{sourceType,sourceId,title,slug,score}`），
  只把取值域从 `{guide,card}` 扩到 `{guide,card,attraction,article}`，并把 `slug` 语义澄清为**对外定位符**
  （guide/card/attraction 取 `slug`，article 取 `articles.id`——`specs/articles` §1 明文一期不做 slug）。
  后端 `AskService.resolveCitations:453` 硬编码的 `for (String type : List.of("guide","card"))` 是
  **静默丢引用的坑**（meta 查不到就整条跳过），必须同步扩；前端 `CitationCard.tsx:9-12` 的 `KIND` 与
  `probe/[...path]/route.ts` 的 `PUBLIC_KINDS` 各补两条（`attractions` 已在探测白名单、补 `articles`），
  词典成对新增 `ask.source.attraction` / `ask.source.article`。
- **F 检索质量门**：新增 `qa-recall` 评测轨（门控 `-Dqa.eval=on`，CI 默认跳过，报告写回
  `docs/eval/qa-recall.md`）——一组"库内确实有答案"的题，报命中率/命中来源类型/阈值分布；
  缺 `AI_EMBED_*` 时按仓库既有诚实模式**如实登记"待执行"，不造数**。CI 侧给三类新 sourceType 加
  确定性桩向量覆盖（装配→入队→换版→检索→引用五字段全链路）。

## 非目标（明确不做什么）

- **不做向量库 / ANN / 混合检索 / BM25 / rerank**：实测 92 chunk，D3（`drafts/ai-assistant:147`）与
  D5（`drafts/attraction-guides:211`）裁决维持；真要规模化另立 change，`specs/qa:195-199` 已写明
  "换 MySQL VECTOR 列时只改此表 + 检索实现"。
- **不做阈值调参**：`ANSWER_MIN=0.5` / `ANSWER_MAX=5` / `CARD_MIN=0.3` / `CARD_MAX=3`
  （`CitationComposer.java:15-18`）本轮**一个数字都不改**。它们出自 `archive/2026-12-24-add-ai-assistant/proposal.md:13-14`
  的拍定值，从未被真实数据校验过——正确顺序是先让 `qa-recall` 出数，再另案调。
- **S4.1 次级回落池仍只认 `card`**（`CitationComposer.fallbackCards` 的 `"card".equals(sourceType)`）：
  景点事实卡短而稳、理论上也适合进回落池，但那会改变"相关内容 vs 答案依据"的既有口径，属评测轨出数
  后的议题，本 change 不夹带。
- **UGC 不入索引**：`posts` / `comments` / `article_comments` 一律排除。社区内容撞 A4 上线闸门
  （`specs/community/spec.md:278-279`、`specs/articles/spec.md:32`：`verified` 列无写入方、审核未接线
  不得公开部署），而"进索引"等于给审核面开一条旁路——引用文会原样进 prompt 并被复述进答案。
- **不改 SSE 协议**：帧序、`citations` 五字段、`done` 字段零改动（`specs/qa` §3.2 定版），因此
  `tests/ask-sse.test.ts` 与 `AskContractTest` 的帧形状断言零改动；不改审核策略与配额（R7 fail-closed、
  S1.6 的 10/min·100/day 一字不动）；不做摘要压缩（D10）。
- **不做索引健康的前端页面**：健康面的第一用户是运维与排障（`curl` + `Authorization` 即可读），
  塞进 `AdminConsole` 要牵词典与布局，另案。本 change 只在 admin 面给端点。
- **零顶层错误码、零新限流桶**：两端点复用 `/api/v1/admin/**` 的 operator 门（`ADMIN_USER_IDS`）与
  guides R8 既有 admin 桶（30 次/min/operator）；`reindex` 在"未配置 embedding"时照常入队并按 S7.4
  排空，响应里如实报 `configured:false`，**不新增 4xx**。
- 不刷 `docs/spec-coverage-audit.md`（它是 2026-12-27 的带日期快照，不是活账本）。

## 影响面

- **受影响 specs/capability**：`specs/guides`（MODIFIED **R7** 整块 S7.1–S7.5 ＋ 新增 S7.6 景点事实卡
  装配 / S7.7 文章装配 / S7.8 维度一致性；ADDED **R12** 索引运维面 S12.1–S12.4）、`specs/qa`
  （MODIFIED **R3** 整块 S3.1–S3.4 ＋ 新增 S3.5 检索质量评测轨）。同轮手工同步（非 Requirement 节，
  归档时随 delta 一并改）：`specs/qa` §1 In Scope 第③项与 §3.1 表说明、`specs/guides` 模块边界
  「覆盖」第⑦项与「依赖现状」、`specs/error-codes.md`（预期**零新增**，仅核对）、`.env.example`、
  `harness/env.md:26`。
- **受影响代码（实现期，非本提案）**：迁移 `V26__rag_knowledge_base.sql`（两表 ENUM 加宽 +
  `doc_embeddings.dimension`）；后端 `guides/index/IndexConsumer.java`（`bodyOf` 分派 + 空装配走删 +
  `dimension` 落库）、`guides/AdminContentService.java`（`publishAttraction:158` /
  `patchAttraction:102` / `offlineAttraction:171` 三处补 attraction 本体入队）、`post/PostService.java`
  （create/update/delete 入队）、`qa/RagSearchService.java`（维度守卫 + 快照装载带维度）、
  `qa/AskService.java:449-487`（`resolveCitations` 扩两类来源的标题/定位符解析）、新建
  `guides/AdminIndexController.java` + `guides/index/IndexHealthService.java`；契约门
  `contract.snapshot.json`（+2 operation）、`contract/ResponseShapeWhitelistTest.java`（+2 键集）；
  测试 `BT/guides/IndexPipelineTest`、`BT/guides/IndexRealtimeTest`、`BT/qa/AskRagTest`、
  `BT/guides/SchemaMigrationTest`、新建 `BT/guides/IndexAdminHealthTest`、`BT/qa/QaRecallEvalTest`（门控）。
  前端 `components/CitationCard.tsx`、`app/api/bff/probe/[...path]/route.ts`、`lib/copy/{en,zh}.ts`、
  `tests/citation.test.ts`（新建）/`tests/copy.test.ts`。
- **数据与迁移**：`V26` 只做**扩张性**变更（ENUM 加成员、加一列 NOT NULL 而目标表 0 行），向后兼容：
  旧代码不读 `dimension`、不写新 sourceType，ENUM 旧值仍在新集合内。Flyway 只向前，不回滚。
- **风险与回滚**：
  ① **首次真跑嵌入的批量成本**——A 步配完的瞬时后果是 57 篇存量 + reindex 的 35 张事实卡一次性排队，
  按 `LIMIT 50`/轮、5s 轮询与 S7.3 退避自然限速，不会打爆；但**必须先在 health 面确认 `configured`
  与维度**，否则会看到 57 行一起进 FAILED 死信。
  ② **ENUM 加宽在 MySQL 是 instant DDL 但会重建表定义**——两表分别 ≤57 行与 0 行，锁表窗口可忽略；
  生产若 `doc_embeddings` 已有量，`ALTER` 仍属秒级（ENUM 尾部追加成员为 in-place）。
  ③ **`attraction` 与 `guide` 会同时命中同一景点**（`/attractions/{slug}` 同一页面出两条引用卡）——
  这是刻意的（一条给"怎么逛"、一条给"几点开门"），去重键 `sourceType+sourceId` 天然区分，
  但引用卡文案要能区分两者（词典两个新 label），否则用户看到两条同名链接会以为重复。
  ④ **换 embedding 模型即触发维度守卫降级**——从"静默错乱"变成"显式降级 + health 可见"，
  行为上会更常看到 `fallback`，这是把暗病改成明病，需在验收里写明以免被当成回归。
  回滚＝revert 后端与前端改动 ＋ 契约快照重生成；`V26` 不回滚（新列与新枚举成员对旧代码无害）。

## 批准

- [x] 用户于 2026-12-28 批准（原话「批准并实现」），同意进入实现。

**定调三点的落定结果**：

1. **语料面**：`attraction` **与** `article` **都做**（用户选项原文「attraction + article 都做」）
   ⇒ `V26` 一次把两表 `sourceType` ENUM 加宽到四值，不做两次迁移。`article` 按本文取定方案执行
   （dev 库存量 0 行属已知事实，本轮为将来铺路面）。
2. **`slug` 语义**：随整体方案一并批准 ⇒ `citations` 帧五字段零增删，`slug` 为对外定位符
   （article 取 `articles.id`），§3.2 定版帧 schema 不动。
3. **阈值**：随整体方案一并批准 ⇒ 本轮 `ANSWER_MIN`/`ANSWER_MAX`/`CARD_MIN`/`CARD_MAX`
   四枚常量零改动，`S4.1` 次级回落池仍只认 `card`；调参等 `qa-recall` 出数后另立 change。

实现自 tasks 1.1 起。


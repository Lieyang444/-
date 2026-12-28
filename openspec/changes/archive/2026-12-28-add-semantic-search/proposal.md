# Proposal: add-semantic-search

## Why（为什么现在做）

一句话：**向量库（`doc_embeddings`）已经装满四类语料并被 RAG 检索消费，但站内唯一面向用户的"搜索"只有一个昵称 `LIKE`；用户想用一句话找景点/攻略/文章时，今天只能翻 city/tag 列表或直接问 AI——这块数据面已经建好，缺的是一个按文档聚合、两条腿（向量 + 关键词）都能走的检索端点。**

先纠正三个会让本提案跑偏的前提，逐条取证：

1. **「复用向量数据库」不是新造库，是复用既有 `doc_embeddings` 快照。**
   `RagSearchService`（`backend/src/main/java/com/myfirstproject/backend/qa/RagSearchService.java`，155 行）
   已做完：按 `MAX(indexVersion)` 原子版本快照（`:100-114`）、维度 `DISTINCT` 归口（`snapshotDim == 0` 混用 ⇒ 空；`snapshotDim != q.length` ⇒ 空，`:78-85`）、
   应用层余弦 `cosine(float[],float[])`（`:140`）、`CANDIDATES = 12`（`:43` 注释：answered 5 + 卡片池 3 的余量）。
   `embed/OpenAiEmbeddingClient.java` 是唯一 `/v1/embeddings` 实现：`isConfigured()` 只看
   `app.embed.model` 与 `app.embed.base-url` 非 blank（api-key 可空），`embed(List<String>)` 一次请求、失败抛异常交给调用方退避。
   语料装配与入队已在 `expand-rag-knowledge-base` 闭环：`guides/index/Chunker.java`（800/700/100 滑窗）；
   `guides/index/AttractionFactCard.java` 渲染景点事实卡（字段行式、NULL 跳行）；`IndexConsumer` 对
   guide/card/attraction/article 四类装配，article 仅 `published` 入索引。
   ⇒ 本 change **不改表、不加迁移、不改嵌入客户端**，只在检索侧增加一条面向用户的文档级混合腿。

2. **「现有搜索代码」比需求听起来窄得多，且没有一个通用搜索端点。**
   - 唯一关键词端点：`GET /api/v1/users/search?q=`（`usermodule/UserProfileController.java:47`），已认证 + `authReadLimiter`，
     `UserProfileService.search`（`:117-140`）只搜 `users.nickname LIKE %q% ESCAPE '\\'`（排除自己、1–40 码点、`LIMIT 20`），
     响应 `items:[{id,nickname,avatarUrl}]`（`specs/users` R1/S1.3、`ResponseShapeWhitelistTest` `USER_SEARCH_ITEM_KEYS`）。
   - 景点列表 `GET /api/v1/attractions?city=&tag=&cursor=&sort=&page=&size`（`guides/GuidesController.java:66`）**无 `q`**，
     只按城市码（`CITY_UNKNOWN`）与标签 slug（`TAG_UNKNOWN`）筛选，两排序轨（`publishedAt` 游标 / `nameEn` offset）。
   - 文章列表 `GET /api/v1/articles`（`post/PostController.java:50`）只有 `page/size`，**无 `q`/`tag` 筛选**；
     文章的 `tags` 是自由字符串数组（≤20 项、≤50 码点），无字典/`tags` 表关联。
   - 全仓迁移目录无 `FULLTEXT|MATCH(` 命中 ⇒ 今天没有任何文本索引可用；`doc_embeddings.chunkText` 是 `MEDIUMTEXT`、向量是 `JSON NOT NULL`（`V3__content.sql` + `V26` 加 `dimension`）。
   ⇒ 关键词腿只能在既有数据上做：一期选用**复用 `RagSearchService` 同一版本快照的 `chunkText` 做应用层二元组覆盖匹配**（零迁移、中文无需分词依赖、与向量腿同一版本口径）；MySQL `FULLTEXT ... WITH PARSER ngram` 作为批准节定调项给出（需新增迁移）。

3. **向量腿的阈值口径不在检索服务里，本提案不改那个数字。**
   `RagSearchService.search(String)` 返回 `Result(topScore, ranked)`（`record Hit(sourceType, sourceId, chunkText, score)`，`: 18-24`），
   最多 12 条候选；`ANSWER_MIN = 0.5 / ANSWER_MAX = 5`、`CARD_MIN = 0.3 / CARD_MAX = 3` 是在调用方
   `qa/CitationComposer.java` 裁决（`dedup` 按 `sourceType+"\u0001"+sourceId` 留首见最高分）。
   `expand-rag` 收尾判例明确"本轮一个数字不改，等 qa-recall 出数后另案"。
   ⇒ 向量腿原样调用 `rag.search(q)`，其 `ranked`（≤12）与分数原样进入融合；**0.5/0.3 只留给 `CitationComposer`**，
   新搜索的接受门槛单列（见 design D3）并在批准节交用户定调。

**四个必须写进的坑（已核实）：**

- **PV 灌水。** `GuidesService.detail` 末尾无条件 `pv.recordAsync("attraction", …)`（`:385`），`card` 同样（`:411`）。
  搜索结果若复用这两个服务方法拿标题/slug，每次搜索就会给运营 PV 计数灌水（波及 `specs/spots` 榜单缓存）。
  ⇒ 投影必须只走 `metaSql`（`AskService.resolveCitations` 四类查询 :452-474：`attraction_guides JOIN attractions`、`scene_cards`、
  `attractions`、`articles`），不调用 `detail`/`card`。
- **引用解析口径可以直接复用，但字段不能照抄。** 四类对外定位符为 guide slug / card slug / attraction slug / article id
  （`metaSql` 注释：`articles` 无 slug 列，第三列 = 对外定位符），meta 缺则剔除（幻影剔除）。
  搜索项需文档级聚合：同文档多 chunk 只留得分最高一条（可复用 `CitationComposer.dedup` 的键口径，但上限/阈值独立）。
- **向量腿不可用时不能让整个搜索变空。** `rag.search` 在 `embed.isConfigured() == false`、维度守卫失败、嵌入异常时
  都返回 `topScore=null, ranked=[]`（`: 78-85`、`: 96-98`）。若搜索直接返回 `rag` 的 `Result`，未配嵌入的部署会
  连关键词搜索都不可用——与"关键词腿独立"的混合检索语义不符。⇒ 两条腿独立，向量腿降级为 0 分，关键词腿照常出结果（spec R4）。
- **评测不得造数。** `qa/AiStubServer.java:113-125` 的 `/embeddings` 恒回 `[1,0]`（"分数完全由测试播种的 chunk 向量决定"），
  且本机无真实凭据（`env | grep -c '^AI_'` = 0 判例）。⇒ 排序相关性/召回率类验收只能登记"待执行"、不进 CI（与
  `expand-rag` §7 判例同律）；可进 CI 的是确定性桩向量下的排序/去重/降级断言。

## What Changes（改什么）

按"先把两条腿合成一个可验收的检索服务 → 再开公开端点并过契约门"两组做，**全程零迁移、零新表、零新依赖（若批准选 ngram FULLTEXT 则为唯一例外）**：

- **A 新增 `search/SearchService`（文档级混合检索，纯读）**：对同一版本快照的 chunk 集合做两条腿：
  - 向量腿：调用既有 `rag.search(q)` 取其 `ranked`（≤12、cosine 分数原样）；
  - 关键词腿：同一快照 `chunkText` 上做大小写无关的**查询二元组覆盖匹配**（`keywordScore = 命中二元组数 / 查询二元组总数`，单码点查询命中得 1），取 `>= KEYWORD_MIN` 的候选并按分数降序截取上限；
  - 融合：`fused = max(vectorScore, keywordScore)`，按 `(sourceType, sourceId)` 去重留最高分，降序 + 确定性并列键，文档上限 `MAX_RESULTS = 10`；`matchedBy ∈ {vector, keyword, both}`。
  - 投影：按四类 `metaSql` 批量取 `title` + 对外定位符 `slug`，meta 缺则剔除；`excerpt` 取该文档最高分 chunk 的 `chunkText` 截断为 200 码点 + `"…"`（不返回整块原文——800 码点不属搜索摘要面）。
- **B 新增公开读端点与新 capability `specs/search`（R1–R8）**：`GET /api/v1/search?q=`。
  `q` 必填，`trim` 后码点 1–200，否则 400 `VALIDATION_FAILED` + `fieldErrors[{field:"q", code:"VALIDATION_FAILED", message:"Search query must be 1-200 characters."}]`；
  响应为 `items:[{sourceType, sourceId, title, slug, excerpt, score, matchedBy}]`（恰七键，无外层封套字段——沿用 `items` 形态与 `users/search` 一致）；
  空索引/无候选返回 `items:[]`（200）。
  放行：`SecurityConfig.PERMIT_ALL_GET` 追加 `/api/v1/search`（仅 GET，匿名可读，与景点/文章列表同律）；新限流桶
  `searchLimiter`（`app.rate-limit.search-per-min:10`，键 `u:<sub>` 已认证 / `ip:<ip>` 匿名，超限 429 `RATE_LIMITED`）。
  错误码零新增（复用 `VALIDATION_FAILED`、`RATE_LIMITED`）；`error-codes.md` 仅产生方列登记 `/api/v1/search`。
- **契约门同步**：`ResponseShapeWhitelistTest` 增加 `SEARCH_ITEM_KEYS` 精确键集（恰七键）；重生成
  `src/test/resources/openapi/contract.snapshot.json` 并用 `-Dopenapi.snapshot.update=true` 人工审 diff（新增只应是这一路径）。

## 非目标（明确不做什么）

- **不改 `RagSearchService` 的算法与常量**（快照、版本、维度守卫、cosine、`CANDIDATES=12` 均不动）；不引入 Spring AI。
- **不做向量索引侧改造**：不建 MySQL 原生 VECTOR 列、不改 `doc_embeddings`/`index_outbox` 表结构；不改 `IndexConsumer`/`Chunker`/`AttractionFactCard`。
- **不做跨页/游标分页、来源过滤参数、`sort` 参数、搜索建议/自动补全**（本期固定上限 10、全四类来源）。
- **不做前端搜索页、BFF 路由、埋点事件**：本期只交付后端端点与契约门（批准节定调是否把前端另立 change）。
- **不做 UGC 入索引与审核接线**（`specs/articles:32`、`specs/community:278-281` 的 A4 闸门仍在；检索只覆盖已入索引的四类语料）。
- **不改 `users/search` 语义**（昵称搜索与本次文档搜索正交）。
- **不造相关性/召回率数字**：不写评测打分，真实效果类验收登记待执行。

## 影响面

- 受影响 specs/capability：**全新 capability: `search`（新建自 R1 起，R1–R8）**；不修改既有 `guides`/`articles`/`users`/`qa` 的 Requirement（`qa` R10、`articles` R9 已被待批准的 `add-ai-writing-and-attraction-tools` 占用，本提案不与其中任一 capability 混号）。
  归档时 `openspec/specs/README.md` 表格新增 `search` 行、`specs/search/spec.md` 合入。
- 受影响代码/系统：新增 `backend/src/main/java/com/myfirstproject/backend/search/SearchService.java` 与 `backend/src/main/java/com/myfirstproject/backend/search/SearchController.java`（包归属 `search/`，与 capability 归属解耦）；`config/SecurityConfig.java` `PERMIT_ALL_GET`；`config/RateLimitConfig.java` 新桶；`contract/ResponseShapeWhitelistTest.java`；`src/test/resources/openapi/contract.snapshot.json`；`openspec/specs/error-codes.md` 产生方列。
  数据库：**零迁移**（读既有 `doc_embeddings` 快照 + 四类源表 `metaSql`）。
- 风险与回滚：
  1. **关键词腿是应用层二元组覆盖**——不是中文分词，整句自然语言里跨词短语可能覆盖率低；上线前若相关性验收（待执行）不合格，按批准节定调切到 MySQL `FULLTEXT WITH PARSER ngram`（另立迁移 change，本提案不留半成品）。
  2. **快照内存全量扫描关键词**：`doc_embeddings` 当前规模小（`expand-rag` 实测 400-chunk 量级）；规模增长后关键词腿的线性扫描会成为瓶颈，登记为后续性能项（类似 `add-todo-list` 1 万条 P95 压测判例）。
  3. **匿名公开读面 + 新限流桶**：若批准节选"仅登录"，退路是移除 `PERMIT_ALL_GET` 追加并改用 `u:<sub>` 键，其余不变。
  4. **回滚**：删除端点/桶/白名单两处与快照重生成即可回到本提案前状态；零迁移意味着无数据回滚成本。
  5. **并发/版本一致性**：快照沿用 `RagSearchService` 的原子 `MAX(indexVersion)` + 维度守卫；若检索瞬间换版，按既有口径返回当前快照（不跨版拼接）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现

需用户定调的六点（批准时逐条裁决；未裁决不进入实现）：

1. **能力归属**：新建 `search` capability（本文按此写，推荐——四类来源跨 `guides`/`articles`，挂任一既有 capability 都不自然）还是挂 `guides` 顺延 R13（或 `qa` R11）。
2. **公开 vs 登录**：匿名可读（本文按此写：`PERMIT_ALL_GET` + `ip:` 键，推荐与景点/文章列表一致），还是仅登录（`u:` 键）。
3. **限流桶阈值**：新增 `searchLimiter` 默认 10/min（本文按此写）还是复用 `contentReadLimiter` 120/min；桶名/键口径确认。
4. **关键词腿实现**：复用快照 `chunkText` 的应用层二元组覆盖（本文按此写，零迁移，推荐一期）还是 MySQL `FULLTEXT ... WITH PARSER ngram`（需新增迁移）。
5. **融合公式与门槛**：`fused = max(vector, keyword)` + `KEYWORD_MIN = 0.5`（本文按此写，与既有 0.5 数字一致）；是否改为加权和（如 0.6/0.4）、向量门槛是否沿用 0.5。
6. **前端/BFF/埋点是否本期做**：本文按"仅后端 + 契约门"写；若要求含前端页面，须另立/BFF 路由/词典键/埋点 `search_submit`（与 `docs/tracking-events.md` + `lib/track.ts` 两处同改），列入后续项。

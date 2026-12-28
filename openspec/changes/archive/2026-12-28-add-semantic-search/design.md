# Design: add-semantic-search

## 0. 现状取证（本提案立论的事实基础）

- 向量基础设施已闭环：`EmbeddingClient`（`boolean isConfigured(); List<float[]> embed(List<String>)`）、
  `OpenAiEmbeddingClient`（`app.embed.model` + `app.embed.base-url` 非 blank 即 configured；POST `/embeddings`；失败抛异常由调用方退避）、
  `doc_embeddings`（`id, sourceType ENUM('guide','card','attraction','article'), sourceId CHAR(36), chunkIndex, chunkText MEDIUMTEXT,
  embedding JSON NOT NULL, dimension SMALLINT NOT NULL, indexVersion INT, UNIQUE uq_chunk(sourceType,sourceId,chunkIndex,indexVersion)`）。
- 检索服务现状：`RagSearchService.search(q)` 返回 `Result(Double topScore, List<Hit> ranked)`；`CANDIDATES=12` 在服务内截取；
  `topScore=null` 语义 = 未发生检索/无候选；维度守卫两分支均返回空（`snapshotDim==0` 混版 / `snapshotDim != q.length`）；
  `snapshot()` 原子 `MAX(indexVersion)` + `SELECT DISTINCT dimension` 归口 -1/单值/0。
- 调用方现状：`AskService:266-270` 消费 `rag.search` → `CitationComposer.answerCitations(0.5,5)` / `fallbackCards(0.3,card,3)`；
  `ai_query_log` 写入 `topScore`；`AskService.resolveCitations:452-474` 四类 `metaSql` 取 `title` + 对外定位符。
- 现有搜索面：`users/search`（昵称 LIKE、1–40 码点、limit 20、已认证+`authReadLimiter`）；景点列表仅 `city/tag`；文章列表仅 `page/size`；
  全仓无 FULLTEXT/MATCH；无 `/api/v1/search` 路径、无 `searchLimiter`、无 `search` capability。
- 契约门：`contract/OpenApiContractSnapshotTest`（快照 `src/test/resources/openapi/contract.snapshot.json`，规范化丢 `servers` 与 `info.version`、差集最多报 60 行，重生成开关 `-Dopenapi.snapshot.update=true`）；`contract/ResponseShapeWhitelistTest`（逐端点精确键集）。
- 评测桩：`qa/AiStubServer.java:113-125` `/embeddings` 恒 `[1,0]`；`:133` `/moderations` 多模式。无真实凭据判例。

## D1 架构：不新建向量库，复用 `RagSearchService` 快照 + 新 `SearchService`

`SearchService` 持有 `RagSearchService` 与同一快照读法（复用其 `snapshot` 语义）：
- 向量腿 = `rag.search(q)`（不改算法、不改 `CANDIDATES=12`、不改阈值来源）；
- 关键词腿 = 对同一 `indexVersion` 快照的 `chunkText` 做二元组覆盖计算，不另开数据库路径（零迁移）；
- 两条腿输出统一成 `Candidate(sourceType, sourceId, chunkText, vectorScore?, keywordScore?)`，再由融合/去重/投影收敛。

包归属：本文写 `backend/src/main/java/com/myfirstproject/backend/search/SearchService.java` + `search/SearchController.java`
（不放进 `qa/` 以免把 RAG 对话包当搜索包）；批准节若选挂 `qa` capability 则包可留 `search/`（capability 与包路径解耦）。

## D2 关键词腿：查询二元组覆盖匹配（一期零迁移）

- 口径：查询 `trim` 后按码点切二元组（相邻 2 码点滑窗），单码点查询取该码点本身；
  `keywordScore(chunkText) = 命中二元组数 / 二元组总数`；大小写无关（`toLowerCase(Locale.ROOT)`），`chunkText` 与查询双方同口径。
- 候选门槛 `KEYWORD_MIN = 0.5`；关键词候选按 `keywordScore` 降序截取上限（`KEYWORD_CAP = 20`），再进入融合与文档去重。
- 备选（批准节定调 4）：迁移 `V27` 加 `ALTER TABLE doc_embeddings ADD FULLTEXT INDEX ft_chunk (chunkText) WITH PARSER ngram`，
  关键词腿改 `MATCH(chunkText) AGAINST (? IN NATURAL LANGUAGE MODE)`，需另立迁移 change。
- 风险口径：二元组覆盖是"局部字符覆盖"而非分词语义，跨词短语覆盖率偏低是已知局限，靠"待执行"的相关性评测裁决，不在 CI 造数。

## D3 融合、去重、排序、上限

- `fused = max(vectorScore, keywordScore)`（缺失腿 = 0；单腿可用时融合等于该腿分数）。
- `matchedBy`：两腿均 >= 各自门槛 ⇒ `both`；仅向量 ⇒ `vector`；仅关键词 ⇒ `keyword`（判定用原始两腿分数，不用 fused）。
- 文档去重键 `sourceType + "\u0001" + sourceId`（复用 `CitationComposer.dedup` 键口径），每文档保留 fused 最高的一 chunk（同分取 chunkIndex 最小，需快照候选携带 chunkIndex 或按快照顺序首见）。
- 全局排序：`fused DESC, sourceType ASC, sourceId ASC`（确定性并列键）；上限 `MAX_RESULTS = 10`（无分页）。
- 门槛口径（写死，避免歧义）：`VECTOR_MIN = 0.5` 与 `KEYWORD_MIN = 0.5` 只用于 `matchedBy` 命名判定——
  vector 有效 = `vectorScore >= 0.5`（沿用既有数字）；keyword 有效 = `keywordScore >= 0.5`；
  两腿都有效且都命中 ⇒ `both`，否则按有效腿命名（`vector`/`keyword`）。
- 弱命中命名口径（实施期补，spec R2 已同步）：两腿都未达门槛但 `fused > 0`（例如向量 cosine 0.3、
  关键词覆盖 1/3）的候选按下面那条"只丢弃 `fused == 0`"保留，`matchedBy` 不能留空，实现取
  `vectorScore > keywordScore ? vector : keyword`；向量腿降级时其分数恒为 0，故此类项必落 `keyword`，
  与 R4「不得标 vector」同律。该规则只影响标签，不影响是否入池与排序。
- 候选丢弃口径：只丢弃 `fused == 0`（两腿均无命中）；其余候选按 fused 降序取 10，不另设接受门槛。
  `rag.search` 返回的 `ranked`（≤12，本身无门槛；0.5/0.3 是 `CitationComposer` 的事）与关键词腿候选（门槛 0.5、cap 20）
  进入候选池 → 融合 → 文档去重 → 排序截取 10。定调 5 可改为加权融合与另设向量门槛。

## D4 投影：文档级字段，不走 PV 写面

- 批量投影复用四类 `metaSql`：`guide` → `attraction_guides JOIN attractions`（title=nameEn，slug=attraction slug）、
  `card` → `scene_cards`（title, slug）、`attraction` → `attractions`（title=nameEn，slug）、
  `article` → `articles`（title, 对外定位符=id）。
- 缺 meta 的候选剔除（幻影剔除，与 `resolveCitations` 同律）。
- `excerpt = chunkText` 截断到 200 码点并加 `"…"`（仅当超长）；不返回 `chunkText` 全文。
- 绝不调用 `GuidesService.detail`/`card`（二者末尾无条件 `pv.recordAsync`），本端点零 PV、零落库、零 `ai_query_log` 写入。

## D5 端点、校验、放行、限流

- `GET /api/v1/search?q=`：`q` 缺/空/trim 后码点 > 200 ⇒ 400 `VALIDATION_FAILED`，`fieldErrors[{field:"q", code:"VALIDATION_FAILED", message:"Search query must be 1-200 characters."}]`；400 体沿用既有错误体（`code/message/fieldErrors`）。
- 成功响应：`{"items":[{sourceType, sourceId, title, slug, excerpt, score, matchedBy}]}`，恰七键（`score` 为 fused，`matchedBy` ∈ `vector|keyword|both`）；空结果 `items:[]`（200）。
- 放行：`SecurityConfig.PERMIT_ALL_GET` 追加 `/api/v1/search`（Ant 语义逐条列全路径）；仅 GET 匿名，其他方法仍走 `authenticated()` + `JwtAuthFilter` 写门。
- 限流：新桶 `searchLimiter`（`app.rate-limit.search-per-min:10`，沿用 `RateLimitConfig` 既有 `*-per-min` 命名）；控制器取 `sub = AuthContext.optional()`，键 `u:<sub>` 若已认证否则 `ip:<clientIp>`（`clientIp` 复用现有 XFF 口径）；超限抛 `RateLimitedException` ⇒ 429 `RATE_LIMITED`。
- 错误码：零新增；`error-codes.md` 产生方列补 `/api/v1/search`（`VALIDATION_FAILED`、`RATE_LIMITED`）。

## D6 契约门同步

- `ResponseShapeWhitelistTest` 新增 `SEARCH_ITEM_KEYS = {"sourceType","sourceId","title","slug","excerpt","score","matchedBy"}` 并对 `/api/v1/search` 断言键集恰等（多一/少一均红）。
- `OpenApiContractSnapshotTest`：先红（快照缺新路径），再 `-Dopenapi.snapshot.update=true` 重生成并人工审 diff（新增项只应含该路径及其响应 schema）。

## D7 失败模式表

| 场景 | 行为 | 证据/测试 |
| --- | --- | --- |
| `q` 缺/空/超 200 码点 | 400 `VALIDATION_FAILED` `field=q` | 控制器单测/集成 |
| 嵌入未配置 (`isConfigured=false`) | 向量腿降级为 0；关键词腿照常返回 | 集成测试（桩不配置/空 embed 配置） |
| 嵌入调用失败 / 非 2xx / 数量不匹配 | `rag.search` 吞异常回空 ⇒ 关键词腿照常；不冒泡 5xx | 集成（桩 FAIL 模式） |
| 快照无行 / `snapshotDim==0` 混版 / 维度不等 | 向量腿空；`matchedBy` 不得标 vector；关键词腿照常 | 单元（seed 不同维度 chunk） |
| 快照换版瞬间 | 原子 `MAX(indexVersion)` 快照一致，不跨版拼接 | 既有 `RagSearchService` 口径 |
| 候选 meta 缺失（源行被删/未 published） | 剔除幻影，不出项 | 集成（删源行后断言） |
| 同文档多 chunk 命中 | 留 fused 最高一条 | 单元（同 source 多 chunk 播种） |
| 关键词二元组覆盖 < 0.5 | 不进入 `matchedBy` 关键词/`both`；仍可凭向量命中 | 单元 |
| 超限流 | 429 `RATE_LIMITED`，`retryAfter` 沿用桶口径 | 集成（循环调用） |
| 并发/内存快照规模增长 | 线性扫描关键词腿成瓶颈；登记待测（非本期造数） | 后续性能项 |
| 真实相关性/召回率 | **待执行**（无真实凭据；桩向量恒 `[1,0]`），不进 CI | `expand-rag` §7 判例 |

## D8 评测诚实登记

- CI 内只能断言确定性行为：排序由播种向量（如 `[1,0]`、`[0.8,0.6]`）+ 播种 `chunkText` 决定，不是真实语义效果。
- 真实相关性、召回率、融合公式优劣类验收登记为"待执行（需真实嵌入凭据与评测集）"，不写数值、不造数。

## D9 批准后变更摘要（供实施对照）

- 零迁移；新增 `search/SearchService.java`、`search/SearchController.java`；改 `config/SecurityConfig.java`、
  `config/RateLimitConfig.java`、`contract/ResponseShapeWhitelistTest.java`、`src/test/resources/openapi/contract.snapshot.json`、
  `openspec/specs/error-codes.md`（产生方列）；归档时合入 `specs/search/spec.md` 并在 `specs/README.md` 新增 `search` 行。

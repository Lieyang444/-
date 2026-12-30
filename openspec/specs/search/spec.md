# Capability: search — 公开文档级混合检索（已生效行为）

> 新建自 `archive/2026-12-28-add-semantic-search`（R1–R8 全为 ADDED；零迁移、零新依赖、零新增错误码）。
> 事实基座：复用 `doc_embeddings` 的单一 `indexVersion` 原子快照与四类源表投影 `metaSql`，向量腿就是
> `qa/RagSearchService` 本体（其 `CANDIDATES = 12`、维度守卫与 cosine 一字不改）；本能力侧只新增
> `search/SearchService` + `search/SearchController` 两个类、一条 `SecurityConfig.PERMIT_ALL_GET` 放行、
> 一把 `searchLimiter` 桶（`app.rate-limit.search-per-min:10`）。
> 测试锚点：backend `search/SearchServiceKeywordTest`(7)、`SearchServiceHybridTest`(3)、
> `SearchServiceFusionTest`(3)、`SearchServiceProjectionTest`(1)、`SearchServiceDegradeTest`(4)、
> `SearchEndpointTest`(4)、`SearchRateLimitTest`(3)，加 `contract/ResponseShapeWhitelistTest`
> （`SEARCH_ITEM_KEYS` 恰七键按序）与 `contract/OpenApiContractSnapshotTest`
> （`/api/v1/search` 路径、`q` 参数、`200/400/429`，快照 `operationId: searchDocuments`）。
> 契约背景：全局约定 A1–A6；`error-codes.md` 本能力零新增行，`/api/v1/search` 只登记进
> `VALIDATION_FAILED`（400 字段级 `q`）与 `RATE_LIMITED`（429，桶键 `u:<sub>`／`ip:<clientIp>`）两行的产生方列；
> 索引侧装配与换版归 `specs/guides` R7，引用卡侧（`citations` 五字段）归 `specs/qa` R3，本端点与之互不调用。
> 未闭合项（按 R8 如实登记）：真实相关性/召回率与关键词腿线性扫描的规模性能均为「待执行」，
> 本机缺 `AI_EMBED_*` 凭据且桩 `/embeddings` 恒 `[1,0]`，不造数、不进 CI。

## Requirements

### Requirement: R1 语义搜索端点
系统 SHALL 提供公开读端点 `GET /api/v1/search?q=`，对已入向量索引的四类语料（`guide` / `card` / `attraction` / `article`）执行文档级混合检索，返回恰七键的结果项数组 `items`（`sourceType`、`sourceId`、`title`、`slug`、`excerpt`、`score`、`matchedBy`）；`q` 必填且 `trim` 后码点为 1–200，非法请求 SHALL 返回 400 `VALIDATION_FAILED` 并在 `fieldErrors` 给出 `field:"q"` 的字段级错误；空索引或无候选 SHALL 返回 200 与 `items:[]`。

#### Scenario: S1.1 合法查询返回文档级项恰七键
- **WHEN** 客户端发起 `GET /api/v1/search?q=故宫门票` 且索引中已播种对应 chunk 与源行
- **THEN** 响应 200，顶层对象键为 `items`，每项键集恰为 `{sourceType,sourceId,title,slug,excerpt,score,matchedBy}`（多一或
  少一键为失败）；`sourceType ∈ {guide,card,attraction,article}`；`slug` 为该类对外定位符（guide/card/attraction 为 slug，article 为 id）。

#### Scenario: S1.2 查询为空/缺失/超长返回字段级 400
- **WHEN** `q` 缺失、为空串、trim 后为空，或 trim 后码点数 > 200
- **THEN** 响应 400，`code` 为 `VALIDATION_FAILED`，`fieldErrors` 含 `field:"q"`、`code:"VALIDATION_FAILED"`、
  `message:"Search query must be 1-200 characters."`；不执行检索。

#### Scenario: S1.3 空索引或无候选
- **WHEN** `doc_embeddings` 无任何行（或查询两腿均无命中）
- **THEN** 响应 200，`items` 为空数组；不报 404/500。

### Requirement: R2 混合检索两条腿
系统 SHALL 在单一 `indexVersion` 快照上并行计算两条腿的分数：向量腿 SHALL 复用既有 `RagSearchService.search(q)` 的 `ranked`（最多 12 条、cosine 分数原样），不改其快照/维度守卫/候选上限算法；关键词腿 SHALL 在同一快照的 `chunkText` 上做大小写无关的**查询二元组覆盖**匹配，`keywordScore = 命中二元组数 / 查询二元组总数`（单码点查询命中得 1），按分数降序截取上限 20 条进入候选池；两腿均可用且分数均 ≥ 0.5 时项 SHALL 标 `matchedBy:"both"`，仅向量 ≥ 0.5 标 `vector`，仅关键词 ≥ 0.5 标 `keyword`；两腿均未达门槛而按 R3 仍以 `fused > 0` 保留的弱命中项，SHALL 按较大贡献腿命名（`vectorScore > keywordScore` 记 `vector`，否则记 `keyword`），向量腿降级为 0 分时 SHALL NOT 记 `vector`（与 R4 同律）。

#### Scenario: S2.1 两腿同时命中标 both
- **WHEN** 播种 chunk 的向量为 `[1,0]`、`chunkText` 含查询二元组覆盖 ≥ 0.5，`q` 嵌入为桩向量 `[1,0]`
- **THEN** 该项 `score = max(vectorScore, keywordScore)`，`matchedBy` 为 `both`；向量腿候选条数 ≤ 12、关键词候选截取 20。

#### Scenario: S2.2 关键词腿分数 = 二元组覆盖率
- **WHEN** 查询为 4 码点（3 个二元组），chunk 仅命中其中 1 个二元组
- **THEN** 该项 `keywordScore = 1/3 < 0.5`，不计为关键词有效命中；若向量有效则 `matchedBy` 为 `vector`，否则该项不因关键词命中而保留。

#### Scenario: S2.3 单码点查询关键词覆盖
- **WHEN** 查询为 1 个码点（如 `塔`）且 `chunkText` 含该码点
- **THEN** 该 chunk `keywordScore = 1`（视为关键词有效命中）。

### Requirement: R3 融合排序、去重与上限
系统 SHALL 按 `fused = max(vectorScore, keywordScore)`（缺失腿为 0）排序，丢弃两腿均无命中（`fused == 0`）的候选；SHALL 以 `sourceType + "\u0001" + sourceId` 为文档去重键保留该文档最高 fused 的一条 chunk（同分取 chunkIndex 最小）；SHALL 以 `fused DESC, sourceType ASC, sourceId ASC` 排序并截取前 `MAX_RESULTS = 10`；结果 SHALL 按四类 `metaSql` 批量投影 `title` 与对外定位符 `slug`，meta 缺失的候选 SHALL 被剔除（幻影剔除）。

#### Scenario: S3.1 同文档多 chunk 只出一项
- **WHEN** 同一 `(sourceType, sourceId)` 有多个 chunk 命中且分数不同
- **THEN** `items` 中该文档仅出现一次，`score` 取最高 fused，`excerpt` 取该 chunk 的截断文本。

#### Scenario: S3.2 排序确定性（并列键）
- **WHEN** 两项 `fused` 分数相同
- **THEN** 按 `sourceType ASC` 再 `sourceId ASC` 排定，同一查询重复执行得到相同顺序。

#### Scenario: S3.3 上限 10 与幻影剔除
- **WHEN** 候选文档数 > 10，或某候选对应源行已删除/未 published 导致 `metaSql` 无行
- **THEN** 响应最多 10 项；meta 缺失者不出项（无 `title`/`slug` 空壳项）。

#### Scenario: S3.4 摘要截断口径
- **WHEN** 命中的最高分 chunk `chunkText` 长度超过 200 码点
- **THEN** 该项 `excerpt` 为前 200 码点加 `"…"`；不足 200 码点则不截断不加省略号；不返回整块原文。

### Requirement: R4 向量腿降级不阻断关键词腿
系统 SHALL 在嵌入未配置（`embed.isConfigured() == false`）、嵌入调用异常、快照无行、快照维度混用（`snapshotDim == 0`）或查询维度不等（`snapshotDim != q.length`）时，将向量腿降级为 0 分并只靠关键词腿产出结果；该类项 SHALL NOT 标 `matchedBy:"vector"`；本端点 SHALL NOT 因嵌入服务故障向上冒泡 5xx。

#### Scenario: S4.1 嵌入未配置仍可关键词搜索
- **WHEN** `app.embed.model`/`app.embed.base-url` 至少一项 blank，且 `doc_embeddings` 已有 chunk 文本可匹配 `q`
- **THEN** 响应 200，结果项 `matchedBy` 为 `keyword`（或非 vector），不返回空数组且不报 5xx。

#### Scenario: S4.2 嵌入异常/维度守卫失败降级
- **WHEN** 桩 `/embeddings` 返回 500，或播种 chunk 维度混用（`snapshotDim == 0`），或查询维度与语料不等
- **THEN** 向量腿为 0 分，关键词腿照常；响应 200，`items` 中无 `matchedBy:"vector"` 项。

### Requirement: R5 搜索零 PV、零落库
系统 SHALL 只读既有 `doc_embeddings` 快照与四类源表投影 `metaSql`，SHALL NOT 调用 `GuidesService.detail`/`card`（二者末尾无条件 `pv.recordAsync`），SHALL NOT 写入页面浏览计数、`ai_query_log` 或任何其他表。

#### Scenario: S5.1 搜索不灌水 PV
- **WHEN** 执行一次 `GET /api/v1/search?q=…` 命中 `attraction`/`card` 文档
- **THEN** 搜索结果正常返回，同时该端点不产生 `pv` 记录（既有 PV 计数在搜索前后不变）。

### Requirement: R6 放行与限流
`SecurityConfig` 的 `PERMIT_ALL_GET` SHALL 追加 `/api/v1/search`（Ant 语义逐条列全路径；仅 GET 匿名可读），其余方法与 `/api/v1/search/*` 仍走认证与全局写门；系统 SHALL 新增专属限流桶 `searchLimiter`（配置键 `app.rate-limit.search-per-min:10`，默认 10/min），已认证请求以 `u:<sub>` 为键、匿名为 `ip:<ip>`，超限 SHALL 返回 429 `RATE_LIMITED` 并沿用桶的 `retryAfter` 口径。

#### Scenario: S6.1 匿名 GET 可读、匿名 POST 401
- **WHEN** 匿名客户端 `GET /api/v1/search?q=…`；匿名客户端 `POST /api/v1/search`
- **THEN** GET 进入检索返回 200；POST 返回 401 `AUTH_REQUIRED`（未放行）。

#### Scenario: S6.2 超限 429
- **WHEN** 同一主体在同一分钟窗口内调用超过 `search-per-min` 次数
- **THEN** 第阈值+1 次起返回 429 `RATE_LIMITED`，带桶口径 `retryAfter`；不执行检索。

#### Scenario: S6.3 键区分登录与匿名
- **WHEN** 已认证用户调用与匿名客户端调用
- **THEN** 已认证桶键为 `u:<sub>`，匿名桶键为 `ip:<ip>`，两者计数互不串用。

### Requirement: R7 契约门与错误码复用
系统 SHALL 在 `contract/ResponseShapeWhitelistTest` 以精确键集（恰七键 `SEARCH_ITEM_KEYS`）钉住 `/api/v1/search` 响应项，SHALL 重生成 `src/test/resources/openapi/contract.snapshot.json` 并经人工核对新增路径/响应 schema（不得把白名单外字段钉进快照）；错误码 SHALL 复用既有 `VALIDATION_FAILED` 与 `RATE_LIMITED`，零新增错误码，`openspec/specs/error-codes.md` 产生方列 SHALL 登记 `/api/v1/search`。

#### Scenario: S7.1 键集精确门（多一/少一均红）
- **WHEN** 响应项新增或删去任一字段
- **THEN** `ResponseShapeWhitelistTest` 失败，提示键集恰等断言差异。

#### Scenario: S7.2 快照红→重生成→人工审
- **WHEN** 新端点合入但快照未更新
- **THEN** `OpenApiContractSnapshotTest` 报缺 `/api/v1/search` 差集；执行 `-Dopenapi.snapshot.update=true` 后快照仅新增该路径及对应 schema，人工核对后提交。

#### Scenario: S7.3 错误码复用登记
- **WHEN** 审查 `openspec/specs/error-codes.md` 与端点产生方
- **THEN** 码表零新增行；产生方列含 `/api/v1/search`，引用 `VALIDATION_FAILED`（400 字段级 `q`）与 `RATE_LIMITED`（429）。

### Requirement: R8 评测诚实边界
真实相关性/召回率与融合公式优劣 SHALL NOT 在 CI 造数或写数值断言；CI 只能断言确定性播种（向量与 `chunkText` 播种决定排序）下的排序、去重、降级与键集行为；真实效果类验收 SHALL 登记为"待执行"（需真实嵌入凭据与评测集），不进 CI。

#### Scenario: S8.1 桩向量确定性覆盖
- **WHEN** 测试播种 chunk 向量 `[1,0]` 与 `[0.8,0.6]`、`doc_embeddings` 快照为当前版本
- **THEN** 排序断言由播种分数决定且可重复；不使用桩恒 `[1,0]` 推导任何"相关性/召回率"数值。

#### Scenario: S8.2 真实效果登记待执行
- **WHEN** 检查提案/设计/测试交付
- **THEN** 存在明确的"待执行"登记条目，无伪造的召回率/相关性/阈值最优数字。

### Requirement: R9 搜索结果 SHALL 排除非公开内容

融合去重后、组装投影前，系统 SHALL 以一条有界批量查询（`IN` 规模 ≤ 融合结果上限）复核候选文章的当前状态，
仅保留公开可读项——下架/删除内容 SHALL NOT 依赖 outbox 对索引的异步 DELETE 最终一致窗口来决定公网可见性。

#### Scenario: S9.1 下架即时不可搜
- **WHEN** 文章转为非公开状态后立刻以命中其标题的关键词执行 search
- **THEN** 结果不含该文章（无"先搜到再 404"的窗口），其余命中项正常返回

#### Scenario: S9.2 正常命中不受影响
- **WHEN** 全部候选均为公开可读
- **THEN** 结果集、排序与投影键集与既有一致（复核查询不改变形状，规模 ≤ 融合上限）

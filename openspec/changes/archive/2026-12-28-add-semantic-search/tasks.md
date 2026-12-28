# Tasks: add-semantic-search

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。

## 1. 检索服务（两条腿 + 融合 + 投影）

- [x] 1.1 新增 `backend/src/main/java/com/myfirstproject/backend/search/SearchService.java` 的关键词打分纯函数（查询二元组覆盖，大小写无关、单码点查询）与 `matchType` 判定 — 验证：先写 `SearchServiceKeywordTest`（红），实现后 `mvn test -Dtest=SearchServiceKeywordTest` 绿；覆盖 0 命中 / 0.5 边界 / 全命中 / 单码点。
- [x] 1.2 `SearchService` 向量腿复用 `qa/RagSearchService.search(q)`（不改其常量/快照算法），把两腿候选合并为统一 `Candidate(sourceType, sourceId, chunkIndex, chunkText, vectorScore, keywordScore)` — 验证：`SearchServiceHybridTest` 播种 `doc_embeddings` `[1,0]`/`[0.8,0.6]` 向量与 `chunkText`，断言向量候选 ≤12、关键词候选 cap 20、`matchedBy`。
- [x] 1.3 融合与去重排序：`fused = max(vectorScore, keywordScore)`（缺失腿 0），按 `sourceType+"\u0001"+sourceId` 留最高分，`fused DESC, sourceType ASC, sourceId ASC`，`MAX_RESULTS = 10` — 验证：红→绿单测（同文档多 chunk、并列键、超 10 截断）。
- [x] 1.4 投影：复用四类 `metaSql`（guide/card/attraction/article）批量取 `title` + 对外定位符 `slug`，meta 缺剔除；`excerpt` 200 码点截断 + `"…"`；不得调用 `GuidesService.detail`/`card`（PV 不灌水） — 验证：集成测试断言项恰七键、meta 缺失剔除、搜索后 `pv`/计数未增（与既有 PV 断言同法）。
- [x] 1.5 维度守卫降级路径：向量腿在 `embed.isConfigured()==false` / 嵌入异常 / `snapshotDim==0` / 维度不等时降级为 0，关键词腿照常返回；`matchedBy` 不得标 vector — 验证：`SearchServiceDegradeTest` 红→绿（含混版 chunk 播种）。

## 2. 端点、校验、放行、限流

- [x] 2.1 `config/RateLimitConfig.java` 新增 `searchLimiter`（`app.rate-limit.search-per-min:10`），并写桶配置测试 — 验证：红→绿；`RateLimitConfigTest` 断言桶存在且阈值可配。
- [x] 2.2 `config/SecurityConfig.java` `PERMIT_ALL_GET` 追加 `/api/v1/search`（仅 GET；其余方法走认证 + 写门） — 验证：集成测试匿名 GET 200、匿名 POST 401 `AUTH_REQUIRED`。
- [x] 2.3 新增 `backend/src/main/java/com/myfirstproject/backend/search/SearchController.java` 挂 `GET /api/v1/search?q=`：`q` trim 后码点 1–200，非法 400 `VALIDATION_FAILED` `fieldErrors[{field:"q",code:"VALIDATION_FAILED",message:"Search query must be 1-200 characters."}]`；响应 `items` 数组恰七键 `sourceType,sourceId,title,slug,excerpt,score,matchedBy`；空索引 200 `items:[]`；限流键 `u:<sub>`（已认证）/`ip:<ip>`（匿名），超限 429 `RATE_LIMITED` — 验证：`SearchEndpointTest` 红→绿（校验矩阵、匿名/登录键、限流循环、空结果）。
- [x] 2.4 契约门同步：`contract/ResponseShapeWhitelistTest.java` 增加 `SEARCH_ITEM_KEYS` 并断言 `/api/v1/search` 键集恰等；`contract/OpenApiContractSnapshotTest.java` 先红（快照缺新路径） — 验证：`mvn test -Dtest=ResponseShapeWhitelistTest,OpenApiContractSnapshotTest` 红态取证。
- [x] 2.5 重生成契约快照并人工审 diff：`cd backend && mvn test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true` — 验证：人工核对新增项只含 `/api/v1/search` 路径与响应 schema（无 R8 白名单外字段泄漏）。
- [x] 2.6 `openspec/specs/error-codes.md` 产生方列补 `/api/v1/search`（复用 `VALIDATION_FAILED`、`RATE_LIMITED`，零新增码） — 验证：diff 只应新增一行产生方说明、错误码表零新增行。

## 4. 评测诚实登记（[no-test] 仅登记）

> **本轮状态：待执行（缺真实凭据，未造数）。** 4.1 的前置条件是「真实 embedding 端点可达 + 有一份
> 人工标注的评测集」，实施环境不具备，取证（可复跑）：`ls -a | grep '^\.env'` 只有 `.env.example`
> （无 `.env`）；`env | grep -c '^AI_'` = 0；`backend/src/test/resources/application-test.yml:34`
> 明示 embed 缺省不配（继承主配置空串 = 未配置态）。
> **桩向量不可当观测**：`qa/AiStubServer:113-125` 的 `/embeddings` 恒回 `[1,0]`，本 change 的 CI
> 用例改用 `@MockitoBean EmbeddingClient` 播种 `[1,0]`/`[0.8,0.6]` 等确定向量——它们只证明排序/去重/
> 降级机械正确，任何在其之上的"相关性""召回率"数字都是常量而非测量，写出来会污染下一案的调参输入。
> 4.2 的性能观察点同理：当前 `doc_embeddings` 只有 `expand-rag` 实测的 400-chunk 量级，在此规模上跑
> 关键词腿线性扫描得到的 P95 没有裁决力，故不立压测项、不记数字（对照 `add-todo-list` 1 万条 P95 判例：
> 该项要求真实规模，不要求"先写个测着看"）。

- [x] 4.1 真实相关性/召回率验收登记为"待执行"（无真实凭据；桩向量恒 `[1,0]`，不可造数），不进 CI — 验证：proposal/design §D8 已登记；测试里只保留确定性播种断言。
      — 实测：登记面三处齐备——`design.md` D7 末行「真实相关性/召回率 → **待执行**」+ D8 两条口径 +
      `specs/search/spec.md` R8/S8.2（"存在明确的'待执行'登记条目，无伪造的召回率/相关性/阈值最优数字"）、
      `proposal.md:82` 非目标一条；本 change 未新增任何评测类测试（`SearchServiceHybridTest`/
      `SearchServiceProjectionTest`/`SearchServiceDegradeTest` 全部只断言播种确定性排序、七键键集与降级），
      CI 内无一处写相关性数值。新增评测轨需真实凭据，按上方状态块执行，不在本 change 留半截 harness。
- [x] 4.2 记性能观察点：关键词腿对快照 `chunkText` 为线性扫描，规模增长后另立压测项（不在此造数） — 验证：design D2/D7 已登记；`expand-rag` 400-chunk 量级判例对照。
      — 实测：观察点已落在 `design.md` D2 风险口径（"二元组覆盖是局部字符覆盖…靠待执行的评测裁决"）与
      D7「并发/内存快照规模增长 → 线性扫描关键词腿成瓶颈；登记待测（非本期造数）」两行，
      `proposal.md:92` 风险 2 亦写明规模口径；代码侧的结构性事实记此备查：关键词腿候选 cap
      `KEYWORD_CAP = 20`、向量腿候选 cap 沿用 `RagSearchService.CANDIDATES = 12`，两腿各扫一遍快照，
      故单请求扫描量 ≈ 2 × 快照 chunk 数 —— 规模翻百倍时先劣化的是这一项，届时另立压测 change。

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿（§1–§4；本机 MySQL 已运行则含 §4 backend/frontend 校验） — 验证：`sh scripts/check.sh` 输出 `RESULT: PASS`。
      — 实测：`RESULT: PASS`（1m52s；§4 三项 ok：`mvn test` / `tsc --noEmit` / `vitest`）。
      surefire 汇总 **92 个测试类 / 544 tests / 0 failures / 0 errors / 6 skipped**（本 change 新增
      8 个类共 25 例：Keyword 7、Hybrid 3、Fusion 3、Projection 1、Degrade 4、Endpoint 4、RateLimit 3，
      加白名单 1 例）。**两次非代码拦路石如实记此**（都会伪装成"个别类整批红"）：
      ① 本机 Redis 未运行 ⇒ 上下文加载期 `RedisConnectionException: localhost:6379`；
      ② MySQL `max_connections` 为默认 151，本 change 新增两个属性集不同的上下文 ⇒ 缓存上下文
      ×Hikari 池把连接耗光，症状是 `TodoGuardTest` 四例 `Failed to load ApplicationContext`
      （`flywayInitializer … "Too many connections"`）而非任何检索失败。两项处置与复跑命令已回写
      `harness/env.md` 约定节；起 Redis + `SET GLOBAL max_connections = 400` 后全绿。
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff — 验证：逐文件自检记录无遗留 TODO/未接线桶/未改白名单。
      — 实测：逐文件过一遍（新增 2 主类 + 7 测试类，改动 6 文件），查出并当场修掉四处：
      ① `RagSearchService` 两个 `search` 入口把"未配置/嵌入异常 ⇒ 降级无命中"抄了两遍
      （自检项"没有复制粘贴第二次"）⇒ 抽 `embedOrNull(query)` 单源，两入口各剩一行，
      改后 `Search*Test` + `AskRagTest`(9) + `VectorSearchBenchmarkTest`(1) 共 35 例复跑绿；
      ② `SecurityConfig` 注释里混进 HTML 标签 `<b>不</b>`（全仓注释无此写法）⇒ 改回平文本；
      ③ 实现期自行补的"两腿均未达门槛的弱命中项如何命名"规则原本只活在代码里
      （`matchType` 末支）⇒ 回写 `specs/search` R2 一句 + `design.md` D3 一条，消除 spec 灰带；
      ④ 本机跑测两项前置（Redis / `max_connections`）未登记 ⇒ 回写 `harness/env.md`。
      刻意保留的两处"重复"：`SearchService.metaSql` 与 `qa/AskService.metaSql` 同形状（跨能力复制
      SQL 换取影响面隔离，两处已互相 `@link` 指认，抽公共会把 qa 拖进本 change 影响面）；
      `SearchController.clientIp` 与 8 处既有同名私有方法同口径（全仓逐控制器现状即此，不在本 change
      夹带 9 处重构）。全仓 `grep -rn "TODO\|FIXME\|System.out\|printStackTrace"` 在 `search/`
      主测两侧 0 命中；`searchLimiter` 有 bean、有注入点、有 `SearchRateLimitTest` 三例覆盖，
      不存在未接线桶；`SEARCH_ITEM_KEYS` 白名单断言按序 `containsExactly`，不存在未改白名单。
- [x] 9.3 归档：`specs/search/spec.md` 合入 `openspec/specs/search/spec.md`，`openspec/specs/README.md` 新增 `search` 行与最近更新，目录移入 `openspec/changes/archive/` 并登记 `changes/README.md` 归档日期 — 验证：移动后 `sh scripts/check.sh` 仍 `RESULT: PASS`。
      实测：合流件 `openspec/specs/search/spec.md`（129 行，`### Requirement: R1…R8` +
      S1.1–S8.2 原样保留，头部注记登记复用接缝、七类测试锚点、`error-codes.md` 零新增行与 R8
      未闭合项）；`openspec/specs/README.md` 能力表在 `qa` 与 `spots` 之间插入 `search` 行
      （「最近更新」列 = 2026-12-28 新建自 add-semantic-search）；目录已 `mv` 为
      `openspec/changes/archive/2026-12-28-add-semantic-search/`；`changes/README.md` 双侧登记
      —— 进行中段落改标「已批准并已于同日归档」并补落地结果，「已归档」节新增该条（含
      544 tests / 0 failures / 0 errors / 6 skipped、`RESULT: PASS`、快照 `+48/−0`、
      `operationId: searchDocuments`、错误码零新增、§4 待执行与两次环境拦路石）。
      移动后复跑 `sh scripts/check.sh` → **`RESULT: PASS`**（1m53s；第 3 节此刻只列
      `add-ai-writing-and-attraction-tools`，即归档已生效且未误伤仍待批准的那件）。
      归档口径按 `expand-rag-knowledge-base` 判例执行（进行中段落保留立论事实 + 落地结果，
      另在「已归档」节补一条完整记录）；      尚未批准的 `add-ai-writing-and-attraction-tools/` 本次不入库（一次一个 change），故
      本笔提交只取 `changes/README.md` 中与本 change 相关的两处，该件那条登记行留在工作区
      待其自身获批时与其目录同批入库。

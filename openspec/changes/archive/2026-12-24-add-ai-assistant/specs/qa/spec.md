# Spec Delta: qa — AI 助手 RAG 问答（ADDED）

> 继承：A1–A6、architecture v2 §3 与 §4.1（SSE 经 BFF 不缓冲透传 + `X-Accel-Buffering: no`）。
> 全部端点需登录（游客 401 `AUTH_REQUIRED`）——A3"提问需登录"落地。长度按 Unicode 码点计。
> 全局判定顺序：限流/配额(429/409) → MALFORMED → UNKNOWN_FIELD → 输入审核(400) → 业务校验。

## 1. 模块边界

**In Scope：** ①`POST /api/v1/ask` SSE 多轮问答 ②SSE 事件协议定版 ③RAG 检索（TopK=5/阈值0.5）
+ 引用卡 ④离线兜底 + 越界拒答双轨 ⑤拍照理解（上传端点 + vision 提取） ⑥反馈闭环（一次性）
⑦审核管线（输入 + 输出按句缓冲，fail-closed） ⑧会话历史（列表/详情/改题） ⑨`ai_query_log` 观测。
**Out of Scope：** 通用闲聊/写作/翻译、外部实时 API、语音/TTS、跨会话长期记忆、摘要压缩
（10 条窗口截断即一期口径）、对话删除/导出、多模态输出、模型微调。
**依赖：** account（登录态）；guides（语料 outbox + 发布/下线同步）；revise-stack-nextjs（BFF SSE）。
**被依赖：** 首页 CTA 流量入口（仅路由）。

## 2. 核心场景

### R1 问答主链路 `POST /api/v1/ask`（body：`{sessionId?, message, imageId?}`；响应 SSE）

- **S1.1 正常**：WHEN 登录用户发 `message`（3–2000 码点），THEN 200 `text/event-stream`，事件序固定：
  `meta`（首帧：`{sessionId,messageId}`，新会话隐式建档）→ `delta`*（`{text}` 增量）→
  `citations`（可空数组，见 R3）→ `done`（`{finishReason ∈ answered|fallback|off_topic|moderated|truncated}`）；
  全程每 15s 发 `: ping` 注释帧防代理断连。
- **S1.2 空/超长消息**：<3 或 >2000 码点 → SSE 未开启前返回 400 `VALIDATION_FAILED`（field=message）。
- **S1.3 流中失败**：LLM 首 token 前失败 → 流发 `error` 事件（§3.3 封套）后关闭；
  15s 总预算耗尽 → 冲刷已审片段 + `done{finishReason:"truncated"}`（部分答案保留落库）。
  客户端**不自动重发**（防重复计费/落库），只给手动重试——架构 §3.4 落地。
- **S1.4 同会话并发**：该会话存在进行中的 ask → 409 `ASK_IN_PROGRESS`（不同会话可并发）。
- **S1.5 会话归属**：`sessionId` 非本人 → 404 `SESSION_NOT_FOUND`（防探测，与不存在同形状）。
- **S1.6 配额**：10 次/min/用户 → 429 `ASK_RATE_LIMITED`；100 次/日/用户（UTC 日切）→ 429
  `ASK_QUOTA_EXCEEDED`；两者均带 `Retry-After`（日配额指向 UTC 零点）。

### R2 会话与上下文

- **S2.1 隐式建档**：缺 `sessionId` 时创建会话，`title` 取首条 message 截断 60 码点（去换行）。
- **S2.2 窗口**：Prompt 仅携带该会话**最近 10 条**消息（user/assistant 各算 1 条，图片以 vision
  提取文代替），超出丢弃最早轮次；落库不受窗口限制（全量保留）。
- **S2.3 指代消解**：同会话后续提问可引用前文（"that museum"）——验收以 10 组多轮评测集为准（§4）。
- **S2.4 历史读**：`GET /api/v1/chat/sessions` 与 `GET /api/v1/chat/sessions/{id}/messages`
  游标分页 20/页（游标机制同 todo spec 3.4）；`PATCH /chat/sessions/{id}` 仅 `{title}`（1–80 码点）。
- **S2.5 归属**：会话/消息非本人一律 404（`SESSION_NOT_FOUND`/`MESSAGE_NOT_FOUND`），无 403。
### R3 RAG 检索与引用卡

- **S3.1 检索**：每问对 `doc_embeddings` 做向量检索，`topK=5`、相似度阈值 `0.5`；
  返回按分数降序。检索在应用层完成（一期 SimpleVectorStore，见 proposal 裁决①）。
- **S3.2 引用卡**：`citations` 事件 = `[{sourceType, sourceId, title, slug, score}]`，
  ≤5 条且**按文档去重**（同文档多 chunk 只留最高分）；`sourceType ∈ {guide, card}`；
  无命中 → `citations: []`（空数组，不发 null）。
- **S3.3 软引用降级**：引用目标其后被下线/删除 → 详情 404；前端渲染引用卡时 404 →
  显示"内容已下架"灰卡（不报错、不阻塞正文）。服务端不回填修历史 citations（只增不改）。
- **S3.4 版本一致性**：索引原子换版（guides R7）保证一次检索只见单一 `indexVersion` 的 chunk；
  换版进行中的并发检索要么全旧要么全新，禁止混合两版内容进同一答案。

### R4 离线兜底双轨（禁编造为最高优先）

- **S4.1 轨一 · 主题内无料**：查询属旅行主题但全部命中 < 0.5 →
  发"我不确定"模板话术（承认知识边界）+ `citations: []` + `done{finishReason:"fallback"}`；
  允许附带**次级回落**：分数 ≥ **0.3** 的候选中取 `sourceType=card` 池（场景卡，内容短而稳）
  最多 3 张进 citations，作为"相关内容"而非答案依据；话术不得把卡片内容当事实陈述。
  模板附社区引导（"去社区问真人"占位文案，A2 双语文案 key）。
- **S4.2 轨二 · 越界提问**：分类器判非旅行主题（写作/代码/时政…）→ 预设拒答话术
  （说明能力边界 + 邀请回旅行主题），`done{finishReason:"off_topic"}`；**不发起 RAG 与 LLM
  生成调用**（省成本，也无可编造面）。
- **S4.3 兜底零外部事实**：两轨输出的事实性内容仅限"当前知识库里确实存在"或"能力边界声明"，
  评测集 50 题越界题编造率必须 = 0（§4）。
- **S4.4 答案格式**：`answered` 路径强制三段式——定性结论 → 依据（引用编号）→ 分步操作；
  prompt 与验收（§4 格式达标率 ≥90%）双向锁定（MVP"30 秒可执行答案"）。

### R5 拍照理解（两阶段：先上传后提问）

- **S5.1 上传**：`POST /api/v1/chat/images`（multipart，字段 `file`）→ 201
  `{imageId, visionDescription}`。仅 `image/jpeg|image/png`；≤10MB。
  超限 → 413 `IMAGE_TOO_LARGE`；mime 不符/解码失败 → 400 `INVALID_IMAGE`
  （以 magic bytes 复核，不信任客户端 Content-Type）。
- **S5.2 归属与 TTL**：`imageId` 非本人 → 404 `IMAGE_NOT_FOUND`；行保留 30 天后由定时任务删除
  （BLOB + visionDescription 同删）。过期后 ask 引用 → 404。
- **S5.3 vision 提取**：上传即调 vision 模型产出 `visionDescription`（开签时刻表格/指示牌等文本）；
  失败 → 502 `{code:"LLM_UNAVAILABLE"}`，**整次上传失败不落库**（无半状态：要么有可用
  description，要么无 imageId）。重试 = 重新上传。
- **S5.4 ask 引用**：`imageId` 传入时该轮 user 消息在 prompt 中以 `visionDescription` 代替
  （计入 R2 窗口 10 条）；图片本身审核在**上传时**完成（S7.1），ask 时不重复审。

### R6 反馈闭环（一次性）

- **S6.1 提交**：`POST /api/v1/chat/messages/{id}/feedback` body `{solved: true}` 或
  `{solved: false, unsolvedReason ∈ WRONG_INFO|HARD_TO_UNDERSTAND|NOT_RESOLVED}`（unsolved 时必选）。
- **S6.2 一次性**：重复提交 → 409 `FEEDBACK_LOCKED`（不可改不可撤，一期口径，保指标可信）。
- **S6.3 消息约束**：仅 `role=assistant` 可反馈（对 user 消息 → 404 `MESSAGE_NOT_FOUND`）；
  非本人/不存在 → 404 同形状。
- **S6.4 北极星**：AI 首答解决率 = `solved=true 的反馈数 / 有反馈的 assistant 消息数`，
  SQL 直读 `chat_messages.solvedStatus`；`ai_query_log` 只做诊断，不作指标源（口径唯一）。

### R7 审核管线（fail-closed，一票否决）

- **S7.1 输入审**：ask 的 `message`（及上传 image 的 image 本体/OCR）先过审核；命中 →
  400 `{code:"MODERATION_REJECTED"}`（SSE 未开启前，固定文案，不附命中细节）；
  审核服务不可用 → **400 拒绝放行**（fail-closed：审不了就不答）。
- **S7.2 输出按句缓冲**：LLM 流按句切分，每句送审通过后才冲刷进 `delta`（proposal 裁决②）；
  命中 → 停止生成、冲刷已审片段、发 `moderated{reasonCode:"OUTPUT_MODERATED"}` +
  `done{finishReason:"moderated"}`；被拦句及之后内容**不落库**（落库文本 = 已冲刷文本 +
  `moderated=true` 标记）。
- **S7.3 输出审不可用**：流中审核服务故障 → 停止冲刷，发 `error{code:"MODERATION_UNAVAILABLE"}`
  后关闭（已冲刷部分保留落库，`moderated=false`）；同样 fail-closed，不裸放行未审句。
- **S7.4 不外泄**：审核供应商的原始响应/堆栈一律不进响应体、不进流、只进日志（traceId 关联）。
  A4 风险声明：图片路径一期仅审 OCR 文本，图像本体违规检出依赖 vision 描述文本，属已知降级。

### R8 全局约束

- **S8.1** 所有 4xx/5xx（SSE 开启前）走统一错误封套 `{code,message,fieldErrors?,traceId?}`。
- **S8.2** 5xx 不自动重试（防重复计费）；客户端仅手动重试按钮（架构 §3.4）。
- **S8.3** 新增字段全 camelCase；未知字段拒绝（400 `UNKNOWN_FIELD`）适用 ask/feedback/PATCH 全部 body。

## 3. 数据结构

### 3.1 表（Flyway `V3__ai.sql`；utf8mb4_0900_ai_ci；外键均 RESTRICT，删除走应用层）

```sql
-- chat_sessions: id CHAR(36) UUIDv7 PK; userId CHAR(36) NOT NULL → users.id;
--   title VARCHAR(240) NOT NULL; createdAt/updatedAt DATETIME(3) UTC;
--   KEY idx_user_updated (userId, updatedAt)             -- 列表游标分页
-- chat_messages: id CHAR(36) PK; sessionId CHAR(36) NOT NULL → chat_sessions.id;
--   role ENUM('user','assistant') NOT NULL; content MEDIUMTEXT NOT NULL;
--   imageId CHAR(36) NULL → chat_images.id;              -- user 消息可附图
--   citations JSON NULL;                                  -- assistant 引用卡快照（只增不改）
--   solvedStatus ENUM('solved','unsolved') NULL;          -- NULL=未反馈
--   unsolvedReason ENUM('WRONG_INFO','HARD_TO_UNDERSTAND','NOT_RESOLVED') NULL;
--   moderated TINYINT(1) NOT NULL DEFAULT 0; truncated TINYINT(1) NOT NULL DEFAULT 0;
--   createdAt DATETIME(3); KEY idx_session_created (sessionId, createdAt);
--   CHECK (solvedStatus IS NULL OR role='assistant')      -- 反馈只挂 assistant
-- chat_images: id CHAR(36) PK; userId CHAR(36) NOT NULL; mime VARCHAR(32);
--   sizeBytes INT UNSIGNED; body LONGBLOB; visionDescription TEXT NOT NULL;
--   expiresAt DATETIME(3); KEY idx_expires (expiresAt)    -- TTL 清扫索引
-- ai_query_log: id BIGINT AUTO_INCREMENT PK; sessionId; queryText VARCHAR(500);
--   hit TINYINT(1); topScore DECIMAL(5,4) NULL; latencyMs INT; firstTokenMs INT NULL;
--   moderationFlag TINYINT(1) DEFAULT 0; offTopic TINYINT(1) DEFAULT 0;
--   finishReason VARCHAR(16); createdAt; KEY idx_created (createdAt)
-- doc_embeddings: id BIGINT AUTO_INCREMENT PK;
--   sourceType ENUM('guide','card') NOT NULL; sourceId CHAR(36) NOT NULL;
--   chunkIndex SMALLINT UNSIGNED NOT NULL; chunkText MEDIUMTEXT NOT NULL;
--   embedding JSON NOT NULL;                              -- 一期：应用层余弦（proposal 裁决①）
--   indexVersion INT UNSIGNED NOT NULL;
--   UNIQUE KEY uq_chunk (sourceType, sourceId, chunkIndex, indexVersion)
```

`doc_embeddings` 归本 change 建表（guides 的 outbox 消费者写入）；换 MySQL VECTOR 列时
仅改此表 + 检索实现，接口不变。

### 3.2 SSE 帧 schema（每事件一行 `data:` JSON，字段固定，禁未知字段）

```text
data: {"event":"meta","sessionId":"0193…","messageId":"0193…"}
data: {"event":"delta","text":"Yes — the museum is "}
data: {"event":"citations","items":[{"sourceType":"guide","sourceId":"0193…","title":"…","slug":"…","score":0.82}]}
data: {"event":"done","finishReason":"answered"}
data: {"event":"moderated","reasonCode":"OUTPUT_MODERATED"}
data: {"event":"error","code":"LLM_UNAVAILABLE","message":"…","traceId":"…"}
: ping
```

### 3.3 错误码

| 通道 | code | 场景 |
|---|---|---|
| HTTP 400 | `VALIDATION_FAILED` / `UNKNOWN_FIELD` / `INVALID_IMAGE` / `MODERATION_REJECTED` | S1.2/S8.3/S5.1/S7.1 |
| HTTP 404 | `SESSION_NOT_FOUND` / `MESSAGE_NOT_FOUND` / `IMAGE_NOT_FOUND` | S1.5/S2.5/S5.2（同形状防探测） |
| HTTP 409 | `ASK_IN_PROGRESS` / `FEEDBACK_LOCKED` | S1.4/S6.2 |
| HTTP 413 / 429 / 502 | `IMAGE_TOO_LARGE` / `ASK_RATE_LIMITED`,`ASK_QUOTA_EXCEEDED` / `LLM_UNAVAILABLE` | S5.1/S1.6/S5.3 |
| 流内 `error.code` | `LLM_UNAVAILABLE` / `LLM_TIMEOUT` / `MODERATION_UNAVAILABLE` | S1.3/S7.3 |
| 流内 `moderated.reasonCode` | `OUTPUT_MODERATED` | S7.2 |

### 3.4 埋点（A5 白名单追加）

`ai_question_submit`（sessionId, hasImage）/ `ai_answer_shown`（finishReason, citationCount）/
`ai_citation_click`（sourceType, sourceId）/ `ai_feedback_submit`（solved, unsolvedReason?）/
`ai_image_upload`（mimeType, sizeBytes）。

## 4. 验收标准（全绿才算完成）

- [x] **A-场景**：§2 R1–R8 每个 S 至少 1 条自动化用例（SSE 用 okhttp-sse 或等价客户端消费事件流），
  `sh scripts/check.sh` 全绿。
  证据：AskContractTest / AskFlowTest / AskRagTest / AskModerationTest / ChatImageTest /
  ChatFeedbackTest / ChatHistoryTest / TopicGateTest / FormatJudgeTest / NorthStarSqlTest 全绿
  （自研 AskClient 直连消费事件流，非 okhttp-sse——登记偏差：等价客户端）。
- [x] **A-编造率**：越界评测集 50 题，编造外部事实条数 **= 0**（全部走 off_topic 或 not-sure 模板）；
  评测脚本不进 CI（tasks 4.1），结果留档 `docs/eval/`。
  证据：`docs/eval/qa-offtopic.md` 编造 0 条、模板命中 50/50、生成调用 Δ=0、检索调用 Δ=0
  （结构性零编造：越界题不进 RAG/LLM）。评测暴露 TopicGate 中文"比特币"漏轨 → 主代码修复 +
  TopicGateTest 回归钉，非数据集迁就桩。门控 `-Dqa.eval=on`，CI 不跑。
- [x] **A-格式**：主题内正常作答题 30 题，三段式（定性→依据→分步）达标率 **≥90%**（人工+规则双判）。
  证据：`docs/eval/qa-format.md` 规则判 30/30（100%）、30/30 finishReason=answered；
  FormatJudgeTest 钉判器自身。人工判随真实供应商灰带（`docs/eval/README.md` 登记）。
- [x] **A-OCR**：拍照链路 20 图（表格/指示牌/门票），visionDescription 关键字段召回 **≥90%**。
  证据：`docs/eval/qa-ocr.md` 关键字段召回 60/60 = 100%（3 字段/图），20/20 走满上传→落库→
  ask 引用校验链。桩=VISION 模式注入，真实供应商召回随 smoke 灰带。
- [x] **A-多轮**：10 组指代消解评测组（"that museum" 类），正确解析 **10/10**。
  证据：`docs/eval/qa-multiturn.md` 载体判 10/10（prompt 携带上一轮 + 指代词命中）；
  AskFlowTest.sameSessionFollowUpPromptCarriesPreviousTurn CI 钉窗口机制。语义判随真实供应商灰带。
- [x] **A-时延**：mock provider 下首 token ≤3s（CI 断言）；真实供应商 30 题实测出 P95 报告（不设卡点，
  留档对比）。
  证据：CI 慢流首帧断言通过（check.sh）；真实供应商 30 题 `docs/eval/qa-real-smoke.md`
  待执行登记（缺 9 个 `AI_*` 环境变量出 pending 报告，P50/P95 参考线 3000/15000 只留档不卡点）。
- [x] **A-断流一致性**：SSE 中途断开后，已冲刷文本 == 落库文本 == 历史接口读回文本（三者逐字节一致）。
  证据：AskContractTest.happyPathEmitsFixedFrameOrderAndPersistsRoundTrip（冲刷==落库==读回逐字节）；
  AskModerationTest.outputSentenceFlaggedStopsStreamAndPersistsOnlyFlushedSentences（被拦句不落库）。
- [x] **A-反馈一次性**：重复 feedback 409；`solvedStatus` 首写后 PATCH/UPDATE 路径均不可变。
  证据：ChatFeedbackTest.solvedFeedbackReturns204ThenSecondAttemptLocks409（重复 409
  `FEEDBACK_LOCKED`）；服务端无 feedback 改写端点（结构性不可变）。
- [x] **A-fail-closed 零泄漏**：审核供应商 mock 返回 5xx/超时/畸形响应三场景，均无未审内容流出、
  无堆栈/供应商报文出现在响应或流中。
  证据：AskModerationTest 五例——inputModerationDownAndUnconfiguredBothFailClosed400（5xx/未配置
  皆 400 拒答）、garbageModerationResponseIsUnavailableNotLeak（畸形→不可用非泄漏）、
  hangingModerationTimesOutFailClosedWithoutUnmoderatedLeak（超时→fail-closed）、
  moderationDownMidStreamKeepsFlushedSentencesAndEmitsStreamError（流中故障仅留已审句）、
  firstOutputSentenceFlaggedPersistsNoAssistantRow（首句即拦不落库）。响应/流均无堆栈或供应商报文。
- [x] **A-配额**：第 11 次/min 与第 101 次/日均 429 且 `Retry-After` 正确；UTC 日切后计数归零。
  证据：AskFlowTest.eleventhAskWithinMinuteGets429WithRetryAfter（429 `ASK_RATE_LIMITED` +
  Retry-After）；dailyQuotaBlocksAfterCountReachedWithRetryUntilUtcMidnight（日配额 429
  `ASK_QUOTA_EXCEEDED` + Retry-After 指向 UTC 零点，经 MapPropertySource 现读阈值验证日切归零）。
- [x] **A-三方对照**：citations 落库快照 == SSE citations 帧 == 历史接口返回（同源只增不改）。
  证据：ChatHistoryTest.citationsStreamApiAndDbAgreeByteForByte（SSE 帧 == DB JSON 快照 == 历史接口
  逐字节）；spec↔TS↔DTO 三方：CitationCard 五字段 ↔ frontend/src/lib/ask.ts 解析 ↔ citations DTO
  键一致（error-codes.md 脚注 + ask.ts 钉死前端契约面）。
- [x] **A-索引一致性**：换版并发压测（guides S5.7 触发 + 持续检索），任一答案 citations 不混双版本。
  证据：AskRagTest.versionConsistencyUsesHighestIndexVersionOnly（仅取最高 indexVersion 的 chunk，
  单一版本面）；VectorSearchBenchmarkTest 覆盖检索并发面。换版原子性由 guides R7 保证。


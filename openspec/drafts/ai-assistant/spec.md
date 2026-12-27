# Spec 草案: 模块四 AI 助手（多轮英文对话 / 拍照理解 / RAG 引用 / 离线兜底 / 反馈闭环）

> **状态：2026-12-27 草案对齐稿**——按用户提供的「模块四：AI 助手（P0）」产品草稿（§4.1–4.5）逐条转写为 OpenSpec 可验收
> `Requirement` / `Scenario` 格式，并与**已生效实现**核对。
> **不新开事实源**：模块四已生效行为的唯一事实源仍是 `openspec/specs/qa/spec.md`（R1–R8，合流自
> `archive/2026-12-24-add-ai-assistant`）；本稿把草稿口径落到现行契约上，并把草稿与落地的差异固化为 §3 的
> **草案口径裁决 D1–D10**（含理由），供后续扩展评审直接引用。推翻任一裁决须按 `openspec/AGENTS.md`
> 另立 change（proposal → spec delta → tasks → review → apply → archive），禁止直接改 `specs/qa/spec.md`。
> **依据**：`openspec/specs/qa/spec.md` R1–R8、`specs/guides/spec.md` R7（索引 outbox/原子换版）、
> 迁移 `backend/src/main/resources/db/migration/V7__ai.sql` 与 `V3__content.sql`（`doc_embeddings`）、
> 前端 `/ask` 页与 `src/app/api/bff/ask/route.ts`、`src/app/api/bff/chat/[...path]/route.ts`、
> `docs/eval/` 评测报告、`docs/architecture.md` §3 与 §4.1（SSE BFF 不缓冲透传）。
> **原则**：已实现并可运行的能力不重新设计、不重复实现；本稿零代码改动。

## 1. 设计讨论摘要

### 1.1 模块边界与数据流

**In Scope（对应草稿 5 项）**：①多轮英文对话（SSE 流式，会话窗口最近 10 条）②拍照理解（上传 1 张图片 +
vision 转文字描述后走同一问答链路）③RAG 检索问答（Top-K=5、阈值 0.5、三段式答案 + 引用卡）④离线兜底
（"I'm not sure" / 拒答双轨、禁编造）⑤反馈闭环（Solved / Not solved + 原因单选 + 落库）。

**Out of Scope**：通用闲聊/写作/翻译、外部实时 API（天气/车次/余票/汇率/路径）、语音输入/TTS、
跨会话长期记忆与用户画像、多模态输出、对话删除/导出、摘要压缩（10 条窗口截断即一期口径）、模型微调。

**依赖**：账户模块（登录态，游客 401 `AUTH_REQUIRED`）；景点攻略 + 场景卡语料（经 `index_outbox` →
`doc_embeddings`，发布/更新/下线同事务登记、异步切块→嵌入→原子换版）；BFF SSE 不缓冲透传。
**被依赖**：首页 CTA 流量入口（仅路由）。
**数据流**：guide/card 发布 → `index_outbox` → 切块/嵌入/原子换版 → `doc_embeddings` →
提问时应用层 cosine 检索 → 拼装 Prompt（系统角色 + 会话窗口 + Top-5 chunks + 三段式输出约束）→
输入审核 → LLM → 输出按句缓冲审核 → SSE 返回 → 一次性反馈落库。

### 1.2 接口清单（模块四范围）

| 方法 | 后端路径（BFF 对应） | 请求 | 成功响应 | 关键错误 |
|---|---|---|---|---|
| `POST` | `/api/v1/ask`（`/api/bff/ask`；SSE 不缓冲） | `{sessionId?, message, imageId?}` | 200 `text/event-stream`：`meta` → `delta`* → `citations` → `done`；每 15s `: ping` | 400 `VALIDATION_FAILED`/`UNKNOWN_FIELD`/`MODERATION_REJECTED`、401、404 `SESSION_NOT_FOUND`、409 `ASK_IN_PROGRESS`、429 `ASK_RATE_LIMITED`/`ASK_QUOTA_EXCEEDED`；流内 `error`/`moderated` |
| `POST` | `/api/v1/chat/images`（`/api/bff/chat/[...path]`） | multipart `file`，`image/jpeg\|image/png`，≤10MB | 201 `{imageId, visionDescription}` | 400 `INVALID_IMAGE`、401、404 `IMAGE_NOT_FOUND`、413 `IMAGE_TOO_LARGE`、502 `LLM_UNAVAILABLE` |
| `GET` | `/api/v1/chat/sessions` | 游标分页 20/页 | 200 `{items, nextCursor}` | 401、400 `INVALID_CURSOR` |
| `GET` | `/api/v1/chat/sessions/{id}/messages` | 游标分页 20/页 | 200 `{items, nextCursor}` | 404 `SESSION_NOT_FOUND`（同形状防探测） |
| `PATCH` | `/api/v1/chat/sessions/{id}` | `{title}`（1–80 码点） | 200 最新视图 | 400 `VALIDATION_FAILED`/`UNKNOWN_FIELD`、404 |
| `POST` | `/api/v1/chat/messages/{id}/feedback` | `{solved:true}` 或 `{solved:false, unsolvedReason}` | 204 | 404 `MESSAGE_NOT_FOUND`（仅 assistant 消息可反馈）、409 `FEEDBACK_LOCKED` |

**全局判定顺序**：限流/配额(429/409) → `MALFORMED` → `UNKNOWN_FIELD` → 输入审核(400) → 业务校验。
所有 4xx/5xx（SSE 开启前）走统一错误封套 `{code,message,fieldErrors?,traceId?}`；调用方只依赖 HTTP status
与 `code`，不解析 `message`（A1）。

### 1.3 数据模型（草稿 4.4 ↔ 落地）

| 草稿表 | 落地表（Flyway） | 对齐说明 |
|---|---|---|
| `chat_sessions(id,user_id,title,status,created_at)` | `V7__ai.sql`：`id CHAR(36)` UUIDv7、`userId` FK、`title VARCHAR(240)`、`createdAt/updatedAt`、`idx_user_updated` | 全站驼峰列；**无 `status(active\|archived)`**（见 D3） |
| `chat_messages(...,citations json,solved_status,unsolved_reason)` | 同表：`role ENUM`、`content MEDIUMTEXT`、`imageId` FK→`chat_images`、`citations JSON`、`solvedStatus ENUM`、`unsolvedReason ENUM`、`moderated`、`truncated`、`CHECK (solvedStatus IS NULL OR role='assistant')` | 引用卡以 JSON 快照软引用 guide/card（不建 FK，允许语料下线后历史保留；详情 404 时前端灰卡降级） |
| `ai_query_log(id,session_id,query_text,hit,top_score,latency_ms,created_at)` | 同表 + `firstTokenMs`/`moderationFlag`/`offTopic`/`finishReason` | 诊断观测源；**不作北极星指标源**（见 D8） |
| `doc_embeddings`（`Spring AI VectorStore` 管理，MySQL 8.4 `VECTOR`） | **建在 guides `V3__content.sql`**：`sourceType/sourceId/chunkIndex/chunkText/embedding JSON/indexVersion`，`UNIQUE uq_chunk` | 应用层 `RagSearchService.cosine` 线性检索；无原生 `VECTOR` 列、无 Spring AI VectorStore（见 D3） |
| —（草稿未列） | `chat_images(id,userId,mime,sizeBytes,body LONGBLOB,visionDescription,expiresAt)` | 上传两阶段落点 + 30 天 TTL 清扫；BLOB 与描述清空、保留 FK 壳行（qa S5.2） |

## 2. Requirements（草案，可验收行为）

> 逐条对应草稿 F1–F5 ＋ 横切安全；Scenario 的 WHEN/THEN 与已生效契约一致，可直接映射到 §4 测试锚点。

### Requirement: A1 多轮英文对话与流式输出（草案 F1）
系统 SHALL 对已登录用户的提问以 SSE 流式返回与旅行主题相关的答案，同会话内 SHALL 携带最近 10 条消息作为上下文窗口（超出丢弃最早轮次，落库全量保留），SHALL 保证首 token ≤3s、完整答案 ≤15s；超时 SHALL 冲刷已审片段并以 `finishReason:"truncated"` 收尾，客户端 SHALL NOT 自动重发。

#### Scenario: A1.1 正常多轮流式问答
- **WHEN** 登录用户发 `message`（3–2000 码点），随后在同会话追问含指代的问题（如 "that museum"）
- **THEN** 每次 200 `text/event-stream`，事件序 `meta{sessionId,messageId}` → `delta`* → `citations` → `done{finishReason:"answered"}`；每 15s 发 `: ping`；后续提问正确引用前文，10 组多轮评测载体判 10/10

#### Scenario: A1.2 空消息、超长与配额
- **WHEN** 消息 <3 或 >2000 码点；或同会话已有进行中 ask；或 10 次/min、100 次/日（UTC）超限
- **THEN** 依次得到 400 `VALIDATION_FAILED`（`field=message`，SSE 未开启前）、409 `ASK_IN_PROGRESS`、429 `ASK_RATE_LIMITED`/`ASK_QUOTA_EXCEEDED` 且带 `Retry-After`；不同会话可并发

#### Scenario: A1.3 流中失败与归属
- **WHEN** LLM 首 token 前失败；或 15s 总预算耗尽；或 `sessionId` 非本人/不存在
- **THEN** 前者发 `error` 事件后关闭、客户端仅手动重试；中者冲刷已审片段 + `done{finishReason:"truncated"}`（部分答案保留落库）；后者 404 `SESSION_NOT_FOUND` 且与不存在同形状

### Requirement: A2 拍照理解（草案 F2）
系统 SHALL 支持上传 1 张 `image/jpeg|image/png` 且 ≤10MB 的图片，由 vision 模型提取文字描述后作为该轮 user 消息进入同一问答链路；上传与提问 SHALL 为两阶段（先取 `imageId`，再带入 `ask`），vision 失败 SHALL NOT 留半状态。

#### Scenario: A2.1 上传与问答链路
- **WHEN** 登录用户上传合规菜单/报错页/预约页截图并附一句文字提问
- **THEN** `POST /api/v1/chat/images` 201 `{imageId, visionDescription}`（magic bytes 复核、OCR 实测集 ≥90%）；`POST /api/v1/ask` 带该 `imageId` 时 prompt 以 `visionDescription` 代替图片，走 A1/A3/A4 同一链路（计入 10 条上下文窗口）

#### Scenario: A2.2 格式、体积与失败边界
- **WHEN** 上传 >10MB 或非图片/解码失败；或 vision 模型失败；或使用他人/过期 `imageId`
- **THEN** 依次得到 413 `IMAGE_TOO_LARGE`、400 `INVALID_IMAGE`、502 `LLM_UNAVAILABLE`（整次上传失败不落库）、404 `IMAGE_NOT_FOUND`（与不存在/他人同形状；过期 30 天行清空 BLOB 与描述）

### Requirement: A3 RAG 检索与三段式引用（草案 F3）
系统 SHALL 对 `doc_embeddings` 执行 `topK=5`、相似度阈值 `0.5` 的检索；命中路径的答案 SHALL 强制三段式（定性 → 依据含出处 → 分步操作）并附 ≥1 个可点击跳原文的引用卡；引用 SHALL 按文档去重、以 JSON 软引用保存。

#### Scenario: A3.1 命中语料
- **WHEN** 提问命中语料（如 "Forbidden City ticket passport"）
- **THEN** 答案含 `[1][2]` 式依据引用与三段式结构；`citations` 事件给出 `[{sourceType,sourceId,title,slug,score}]`（≤5 条、按文档去重、分数降序），点击可达对应攻略/场景卡原文；格式评测达标率 ≥90%

#### Scenario: A3.2 引用目标下线
- **WHEN** 历史答案引用的 guide/card 其后被下线/删除
- **THEN** 目标详情 404；前端渲染引用卡时显示"内容已下架"灰卡，不报错、不阻塞正文；服务端不回填改历史 `citations`

#### Scenario: A3.3 索引版本一致性
- **WHEN** 检索与索引原子换版并发发生
- **THEN** 一次检索只见单一 `indexVersion` 的 chunk，禁止混合两版内容进同一答案

### Requirement: A4 离线兜底与禁编造（草案 F4）
系统 SHALL 在主题内无命中或低置信时明确声明不确定，SHALL NOT 输出编造的具体事实，并给出最近似场景卡与社区提问引导；越界请求 SHALL 走预设拒答话术且不发起 RAG 与 LLM 生成调用。

#### Scenario: A4.1 主题内无命中
- **WHEN** 提问属旅行主题但全部命中 <0.5（如知识库未覆盖的具体问题）
- **THEN** 发 "I'm not sure" 模板话术（承认知识边界）+ `citations: []` + `done{finishReason:"fallback"}`；可从分数 ≥0.3 的 `card` 池取 ≤3 张作"相关内容"（不作答案依据），并附社区引导文案

#### Scenario: A4.2 越界与零编造
- **WHEN** 提问越界（如"今天北京天气"、写作/代码/时政等）；抽检 50 条越界问题
- **THEN** 预设拒答话术 + `done{finishReason:"off_topic"}`，**零 RAG、零 LLM 生成调用**；编造率 = 0，`docs/eval/qa-offtopic.md` 钉数

### Requirement: A5 反馈闭环与北极星（草案 F5）
系统 SHALL 对每条 assistant 答案提供 `[Solved]` / `[Not solved]`；`Not solved` SHALL 要求原因单选（`WRONG_INFO|HARD_TO_UNDERSTAND|NOT_RESOLVED`），提交 SHALL 一次性落库并禁止重复提交，事件 SHALL 进入北极星统计。

#### Scenario: A5.1 首次提交与一次性
- **WHEN** 用户对本人 assistant 消息提交 `{solved:true}` 或对 `{solved:false, unsolvedReason:"WRONG_INFO"}` 提交，随后再次提交
- **THEN** 首次 204 并写 `chat_messages.solvedStatus`/`unsolvedReason`；重复提交 409 `FEEDBACK_LOCKED`（不可改不可撤）；对 user 消息、他人消息或不存在消息 404 `MESSAGE_NOT_FOUND` 同形状

#### Scenario: A5.2 北极星口径
- **WHEN** 运行 `docs/eval/north-star.sql` 统计首答解决率
- **THEN** 口径为 `solved=true 的反馈数 / 有反馈的 assistant 消息数`，SQL 直读 `chat_messages.solvedStatus`；`ai_query_log` 只做诊断，不作指标源

### Requirement: A6 内容安全与越界拒答（草案横切·安全）
系统 SHALL 对用户输入与模型输出执行 fail-closed 审核：命中时输出替换为固定安全提示并记录日志，审核服务不可用时 SHALL NOT 放行；政治、医疗处方等越界请求 SHALL 走预设拒答话术。

#### Scenario: A6.1 输入审核 fail-closed
- **WHEN** ask 的 `message` 或上传图片的 OCR 文本命中审核；或审核服务不可用
- **THEN** SSE 未开启前返回 400 `MODERATION_REJECTED`（固定文案、不附命中细节）；不可用同样 400 拒绝放行，不裸放行

#### Scenario: A6.2 输出按句缓冲
- **WHEN** LLM 流某句输出命中审核；或流中审核服务故障
- **THEN** 前者停止生成、冲刷已审片段、发 `moderated{reasonCode:"OUTPUT_MODERATED"}` + `done{finishReason:"moderated"}`，被拦句及之后内容不落库；后者停止冲刷并发 `error{code:"MODERATION_UNAVAILABLE"}` 后关闭；供应商原始响应/堆栈仅进日志、不外泄

## 3. 与已生效实现核对及草案口径裁决

**已生效、无需重做**：模块四 F1–F5 与横切安全全部落地（`specs/qa/spec.md` R1–R8），`sh scripts/check.sh` 全绿，
评测报告在 `docs/eval/`（format 30/30、ocr 60/60、multiturn 10/10、offtopic 编造 0 条、慢流首帧 ≤3000ms CI 断言）。

**草案口径裁决（2026-12-27，D1–D10 逐条固化；全部为「维持现行实现」）**：

| # | 草案口径 | 落地口径 | 裁决与理由 |
|---|---|---|---|
| D1 | F2：">10MB 或非图片格式返回 400" | **413 `IMAGE_TOO_LARGE`**（>10MB）＋ 400 `INVALID_IMAGE`（mime 不符/解码失败，magic bytes 复核） | 体积超限用 413 与全站 `PAYLOAD_TOO_LARGE` 族一致；格式错误才用 400，两类错误可分流 |
| D2 | 4.1/F2："上传 1 张图片 + 一句文字"一步完成 | **两阶段**：`POST /api/v1/chat/images` 产出 `{imageId, visionDescription}` → `POST /api/v1/ask` 带 `imageId`；vision 失败整次上传失败不落库 | 图片需先审核（S7.1）与持久化 TTL 壳行，分离后 ask 可重试且不重复计费；无半状态 |
| D3 | 4.4：snake_case 列、`chat_sessions.status`、`doc_embeddings.embedding(vector)` + `Spring AI VectorStore` / MySQL 8.4 `VECTOR` | 全站**驼峰列**；`chat_sessions` 无 `status` 列；`doc_embeddings` 建在 guides `V3__content.sql`，`embedding` 为 **JSON 列**，应用层 `RagSearchService.cosine` 线性检索 | 命名是全站公约；归档/删除由归属与 404 表达，无状态机需求；"不引新中间件"硬约束达成，`VectorSearchBenchmarkTest` 以 400 chunk 钉 P95 < 50ms，规模增长再另立 change 换索引（同 `drafts/attraction-guides` D5） |
| D4 | 4.4："`ai_query_log` 无命中记录即补卡需求池" | 含 `firstTokenMs`/`moderationFlag`/`offTopic`/`finishReason` 的诊断表；**无自动补卡管道**，需求池靠无命中日志人工汇总 | 补卡涉及内容生产与发布闸门（guides R5），不属本模块；日志字段支撑筛选但不自动建卡 |
| D5 | F1："首 token ≤3s、完整答案 ≤15s" | 服务端观测列 `ai_query_log.firstTokenMs`（客户端首帧恒 `meta`，不代表首 token）；15s 预算耗尽冲刷已审片段 + `done{finishReason:"truncated"}`；5xx 不自动重发 | 首帧 `meta` 立即下发以建会话，不能冒充首 token；超时保留部分已审答案优于整轮丢失；手动重试防重复计费 |
| D6 | F3："答案含 `[1][2]` 式引用且点击可达原文" | `citations` 事件给结构化五键 `{sourceType,sourceId,title,slug,score}`（≤5、按文档去重）；`[1][2]` 编号由 Prompt 约束与 `docs/eval/qa-format.md` 双向锁定 | 编号是渲染/文本层，机器消费靠结构化 citations；软引用允许语料下线后历史答案保留并灰卡降级 |
| D7 | F4："附最近似场景卡 + 引导去社区提问（跳占位页）" | **双轨**：S4.1 主题内无命中（≥0.3 的 `card` 池 ≤3 张 + 社区引导文案）、S4.2 越界（零 RAG/零生成拒答） | 越界题不得检索或生成，否则凭空扩大编造面；两轨均以 `finishReason` 区分，便于埋点与评测 |
| D8 | F5："首答解决率 = 首条答案即 Solved 的会话 / 有反馈会话" | **`solved=true 的反馈数 / 有反馈的 assistant 消息数`**，SQL 直读 `chat_messages.solvedStatus`（`docs/eval/north-star.sql`，`NorthStarSqlTest` 钉数）；重复反馈 409 `FEEDBACK_LOCKED` | 草稿按"会话"作分母会让多轮反馈失真且需额外会话级标记；按 assistant 消息计可直接从消息列取数、一次性锁保证指标可信 |
| D9 | 横切："命中内容安全接口则替换提示 + 记录日志；政治/医疗处方等走 Prompt 预设拒答" | **fail-closed**：输入审 + 输出按句缓冲审（不可用即 400 / 停止冲刷）；越界分类器为本地启发式 `TopicGate`（零 RAG/零生成）；A4 已知降级：图片仅审 OCR 文本 | 审不了就不答，避免审核供应商故障变成裸放行；本地启发式满足零远程调用成本口径，误判偏轨一（TopicGate 注释） |
| D10 | 4.5：强依赖 guide/card 语料；10 条窗口截断 | `index_outbox` 同事务登记 + 原子换版保障单一 `indexVersion`；embedding 未配置时 outbox 积压不阻塞内容发布，问答走 fallback；10 条窗口 + 409 `ASK_IN_PROGRESS` + 10/min·100/day UTC 配额 + 单实例进程内 `AskLocks`/`ragCaches` | 语料新鲜度让位于内容可用性与问答确定性；单实例为部署前提，多实例需另立 change 换分布式锁/缓存 |

**依赖对齐**：草稿 4.5「强依赖景点攻略 + 场景卡语料，未入库前 AI 只能裸模型回答、F3 不成立」与实装一致——
索引写入侧归 `specs/guides` R7、检索/引用侧归 `specs/qa` R3，两侧不共享进程内缓存，跨模块唯一契约面是
`index_outbox` / `doc_embeddings` 两张表。

## 4. 验收映射（草案验收 → 测试锚点）

| 草案验收 | 现行实现条款 | 测试锚点 |
|---|---|---|
| F1 多轮对话 + SSE 流式 | qa R1（S1.1–S1.6）、R2（S2.1–S2.5） | `AskContractTest`、`AskFlowTest`（含 10/min·100/day 限流与配额）、`ChatHistoryTest`；`docs/eval/qa-multiturn.md`（10/10）、CI 首帧 ≤3000ms 断言 |
| F2 拍照理解 | qa R5（S5.1–S5.4）、R7 S7.1 | `ChatImageTest`、`AskModerationTest`；`docs/eval/qa-ocr.md`（60/60） |
| F3 RAG 引用与三段式 | qa R3（S3.1–S3.4）、R4 S4.4 | `AskRagTest`、`FormatJudgeTest`、`VectorSearchBenchmarkTest`；`docs/eval/qa-format.md`（30/30） |
| F4 离线兜底与禁编造 | qa R4（S4.1–S4.4） | `TopicGateTest`、`AskFlowTest`；`docs/eval/qa-offtopic.md`（50 题编造率 0） |
| F5 反馈闭环与北极星 | qa R6（S6.1–S6.4） | `ChatFeedbackTest`、`NorthStarSqlTest`；`docs/eval/north-star.sql` |
| 横切 · 安全 | qa R7（S7.1–S7.4）、R8 | `AskModerationTest`、`TopicGateTest`；fail-closed 与零泄漏断言 |
| 前端与 BFF | qa R1/R2/R5/R6 的前端面 | `tests/chat.test.ts`、`tests/bff.test.ts`、`tests/ask-sse.test.ts`；`/api/bff/ask` 不缓冲透传 |

> 本稿是**对齐与裁决记录**，不改变任何已生效行为；若需推翻 D1–D10 中任一条（尤其是 D3 向量存储、
> D8 北极星口径、D9 审核策略），按 `openspec/AGENTS.md` 立 change 后实施，禁止直接改 `specs/qa/spec.md`。

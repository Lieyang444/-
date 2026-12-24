# Proposal: add-ai-assistant（AI 助手 · Spring AI RAG 问答，MVP §4）

## Why

北极星指标"AI 首答解决率"的唯一载体；MVP 明确"AI 问答主链路与场景卡质量不可砍"。
攻略/场景卡（已 spec）只是语料管道，问答侧不立约，则引用可达、禁编造、审核一票否决
全部无从验收。

## What Changes

- **问答主链路**：`POST /api/v1/ask` → SSE 流（事件协议 `meta/delta/citations/done/error` 在本 spec 定版），
  登录用户多轮会话（隐式建档、最近 10 条上下文、窗口截断），经 Next BFF 不缓冲透传（架构 v2 §4.1）。
- **RAG**：Spring AI 检索语料（TopK=5、相似度阈值 0.5）→ Prompt 三段式输出（定性→依据→分步操作）→
  引用卡 ≤5 且按文档去重。
- **离线兜底 + 越界拒答**双轨：语料未命中→"I'm not sure" + 最近似场景卡（0.3 阈值仅卡片池）+ 社区引导；
  越界话题→预设话术拒答；**两轨都禁止编造具体事实**（评测集编造率=0 验收）。
- **拍照理解**：独立上传端点（jpg/png ≤10MB、审核、TTL 30d）→ `ask{imageId}` 引用，两段式（流式端点保持纯 JSON）。
- **反馈闭环**：Solved / Not-solved(必选原因) 一次性提交；北极星口径落 SQL。
- **审核管线（A4 一票否决）**：输入送审 + **输出按句缓冲分段审查**（流式场景裁决）；审核接口宕机 **fail-closed**。
- **观测**：`ai_query_log` 全量落（含失败与兜底），无命中记录即"补卡需求池"。

## 关键工程裁决（风险显式化）

1. **向量存储落地**：MVP 写"MySQL 8.4 VECTOR"。语料规模一期 ≈400 chunk（30 攻略×10 + 30 卡×3），
   故一期采 **Spring AI `SimpleVectorStore` + MySQL 表持久化 + 应用层余弦暴力算**（<10ms，零扩展依赖，
   完全够 MVP）；MySQL 原生 VECTOR/索引列为规模升级预案（实施首日验证 8.4.9 的 VECTOR 可用性后登记）。
   对索引管道（guides R7）接口不变：只依赖"按文档原子换版"语义。
   **1.2 首日实测（2026-12-24，本机 8.4.9）**：400 chunk × 1536 维真库基准——查询 P50 **0.30ms** /
   P95 **0.90ms**（目标 <10ms 达标 11 倍余量），全量快照装载 331ms（仅版本变更时重建）；
   VECTOR 可用性结论：`VECTOR(3)` 列与 `VECTOR_DIM()` 均实测不存在（1064/1305），原生向量列
   升级预案随 MySQL 9.x 驱动层再议，本期 JSON+应用层余弦为唯一且足够选项。证据
   `qa/VectorSearchBenchmarkTest`（宽界回归护栏进 CI，真实数字以打印报告为准）。
2. **流式 × 审核矛盾**：全文送审=首 token 超预算；不审=一票否决失守。裁决：**按句缓冲**——
   累积至句边界送审该句，过审即发；命中则终止生成、发 `moderated` 事件替换剩余文案。
   首 token 预算只承担第一句的审核延迟。
3. **模型供应商**：Spring AI + OpenAI 兼容端点（`AI_*` env，chat/vision/embed 三模型位）；
   CI 全链路用 mock provider（固定延迟/固定响应），真实供应商指标只做评测集离线跑，不进 CI 断言。
  **实施口径登记**：不引入 Spring AI 库依赖（Boot 4.2.1 兼容性无实证，且裁决①已把 Spring AI
  使用面收缩为"OpenAI 兼容协议调用"本身）；chat/vision/审核三客户端按 `OpenAiEmbeddingClient`
  同判例手写（java.net.http + 每调用现读 `app.ai.*` env，运行中补配免重启），mock provider =
  测试内嵌 HttpServer 桩（`IndexPipelineTest` 同判例）。协议与 env 三位口径不变。

## 影响面

- 依赖：account（登录态）、guides（语料与 outbox 消费）、revise-stack（SSE 经 BFF）。
- 表归属：`doc_embeddings` 本 change 定义（guides 索引消费者写入）；`chat_*`、`ai_query_log` 本 change 新建。
- 错误码新增：`ASK_RATE_LIMITED / ASK_QUOTA_EXCEEDED / ASK_IN_PROGRESS / SESSION_NOT_FOUND /
  MESSAGE_NOT_FOUND / IMAGE_NOT_FOUND / IMAGE_TOO_LARGE / INVALID_IMAGE / MODERATION_REJECTED /
  FEEDBACK_LOCKED`；流内事件码：`OUTPUT_MODERATED / MODERATION_UNAVAILABLE / LLM_UNAVAILABLE / LLM_TIMEOUT`。
- A4 审核范围声明：本模块是 A4 主战场（用户输入 + AI 输出双审）；图片审核依赖供应商图片审核能力，
  若供应商不可用一期降级"仅审 OCR 后文本"（在 design 风险项登记）。
- A5 埋点新增：`ai_question_submit / ai_citation_click / ai_answer_solved / ai_answer_unsolved / ai_offline_fallback`。

## 非目标

通用闲聊/写作/翻译、外部实时 API（天气/车票/汇率）、语音与 TTS、跨会话长期记忆与画像、
多模态输出、摘要压缩（10 条窗口截断即一期口径）、对话导出、按设备限流、模型微调。

## 批准

- [x] 用户已批准进入实施（2026-12-24）

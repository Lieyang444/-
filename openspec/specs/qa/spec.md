# Capability: qa — AI 出行助手 RAG 问答（已生效行为）

> 合流自 archive/2026-12-24-add-ai-assistant。
> 测试锚点：backend AskContractTest / AskFlowTest / AskRagTest / AskModerationTest / ChatImageTest /
> ChatFeedbackTest / ChatHistoryTest / TopicGateTest / VectorSearchBenchmarkTest / FormatJudgeTest /
> NorthStarSqlTest（CI）+ QaEvalTest / QaRealProviderSmokeTest（门控 `-Dqa.eval=on`，报告 `docs/eval/`）
> + frontend tests/chat.test.ts、tests/bff.test.ts、tests/ask-sse.test.ts。
> 契约背景：继承 A1–A6、architecture v2 §3 与 §4.1（SSE 经 BFF 不缓冲透传 + `X-Accel-Buffering: no`）。
> 全部端点需登录（游客 401 `AUTH_REQUIRED`）——A3"提问需登录"落地。长度按 Unicode 码点计。
> 全局判定顺序：限流/配额(429/409) → MALFORMED → UNKNOWN_FIELD → 输入审核(400) → 业务校验。
> 落地裁决（归档时登记）：①越界分类器=本地启发式（S4.2 零 RAG/零生成约束违背远程调用成本口径，
> 误判方向偏轨一，TopicGate 类注释）；②服务端首 token 观测列=`ai_query_log.firstTokenMs`
> （客户端首帧恒为 meta，不代表首 token）；③ask 分钟桶阈值 Bean 创建期冻结（运维改属性需重启，
> 日配额现读可热调）；④部署单实例前提：AskLocks/ragCaches 为进程内结构。

## 1. 模块边界

**In Scope：** ①`POST /api/v1/ask` SSE 多轮问答 ②SSE 事件协议定版 ③RAG 检索（TopK=5/阈值0.5，
含维度守卫）+ 引用卡（四类来源 {guide,card,attraction,article}，五字段定版）
④离线兜底 + 越界拒答双轨 ⑤拍照理解（上传端点 + vision 提取） ⑥反馈闭环（一次性）
⑦审核管线（输入 + 输出按句缓冲，fail-closed） ⑧会话历史（列表/详情/改题/删除） ⑨`ai_query_log`
观测 ⑩检索质量评测轨 `qa-recall`（门控 `-Dqa.eval=on`，不进 CI，缺凭据如实登记待执行）。
**Out of Scope：** 通用闲聊/写作/翻译、外部实时 API、语音/TTS、跨会话长期记忆、摘要压缩
（10 条窗口截断即一期口径）、对话导出、多模态输出、模型微调。
**依赖：** account（登录态）；guides（语料 outbox + 发布/下线同步）；revise-stack-nextjs（BFF SSE）。
**被依赖：** 首页 CTA 流量入口（仅路由）。

## 2. 核心场景

### R1 问答主链路 `POST /api/v1/ask`（body：`{sessionId?, message, imageId?}`；响应 SSE）

- **S1.1 正常**：WHEN 登录用户发 `message`（3–2000 码点），THEN 200 `text/event-stream`，事件序固定：
  `meta`（首帧：`{sessionId,messageId}`，新会话隐式建档）→ `delta`*（`{text}` 增量）→
  `citations`（可空数组，见 R3）→ `done`（`{finishReason ∈ answered|fallback|off_topic|moderated|truncated,
  contextTruncated}`；`contextTruncated` 为布尔，语义见 R2 S2.6，本轮无消息被窗口丢弃时为 `false`）；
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
- **S2.3 指代消解**：同会话后续提问可引用前文（"that museum"）——验收以 10 组多轮评测集为准
  （归档轮载体判 10/10，语义判随真实供应商，`docs/eval/qa-multiturn.md`）。
- **S2.4 历史读**：`GET /api/v1/chat/sessions` 与 `GET /api/v1/chat/sessions/{id}/messages`
  游标分页 20/页（游标机制同 todo spec 3.4）；`PATCH /chat/sessions/{id}` 仅 `{title}`（1–80 码点）。
- **S2.5 归属**：会话/消息非本人一律 404（`SESSION_NOT_FOUND`/`MESSAGE_NOT_FOUND`），无 403。
- **S2.6 窗口裁剪可见化**：本轮装配 Prompt 时若确有消息因 S2.2 窗口被丢弃，`done` 帧 SHALL 带
  `contextTruncated: true`，否则 `false`。该事实 SHALL NOT 落库（`chat_messages.truncated` 语义不变，
  仍专指 S1.3 的 15s 预算截断）、SHALL NOT 改变装配结果与答案内容。前端 SHALL 在其为真时于该答案下
  显示常驻词典提示（说明只有最近若干条参与思考），SHALL NOT 为此另发请求或弹窗打断阅读。
- **S2.7 会话删除**：`DELETE /api/v1/chat/sessions/{id}` → 204 空体。归属者只取自登录态主体
  （与同控制器其余端点同源，SHALL NOT 接受请求体/查询参数里的 userId）；非本人与不存在同形
  404 `SESSION_NOT_FOUND`（沿用 S1.5/S2.5 防探测）。
  删除 SHALL 走应用层单事务、**先删 `chat_messages` 再删 `chat_sessions`**（§3.1 外键恒 RESTRICT、
  删除走应用层；零迁移、零软删位）；重复删除同一 id 仍 404 而非 500。`chat_images` 与 `ai_query_log`
  SHALL NOT 级联删除（前者由 R5 S5.2 既有 TTL 清扫在下一轮把失去引用的行整行删除，后者为观测事实，
  与业务生命周期解耦）。删除成功后该会话的 messages 读面与 `PATCH` 改名 SHALL 一律 404。

### R3 RAG 检索与引用卡

- **S3.1 检索**：每问对 `doc_embeddings` 做向量检索，`topK=5`、相似度阈值 `0.5`；
  返回按分数降序。检索在应用层完成（`doc_embeddings.embedding` 为 JSON 列，`RagSearchService.cosine`
  逐条算相似度；未引 Spring AI `SimpleVectorStore`，也未用 MySQL 原生 VECTOR——2026-12-25 按
  `drafts/attraction-guides` D5 校准措辞，行为不变）。
  **维度守卫**：若装载快照的向量维度与本次查询向量维度不一致，或快照内维度本身不一致（换 embedding
  模型后的典型态），系统 SHALL 判为**未发生检索**（`topScore=null`、候选为空 → 走 R4 S4.1 兜底轨），
  SHALL NOT 用不等长向量算相似度——按较短长度截断得到的分数是**错乱而非降级**，会自信地引用错文档，
  比答不出更伤（与 S4.3 禁编造同源）。未配置嵌入端点 / 嵌入调用失败 / 索引库为空三种情形仍按既有口径
  降级为无命中。
- **S3.2 引用卡**：`citations` 事件 = `[{sourceType, sourceId, title, slug, score}]`，
  ≤5 条且**按文档去重**（同文档多 chunk 只留最高分；去重键为 `sourceType + sourceId`）；
  `sourceType ∈ {guide, card, attraction, article}`（装配口径归 `specs/guides` R7）；
  无命中 → `citations: []`（空数组，不发 null）。
  **本事件五字段 SHALL NOT 增删**（§3.2 定版帧 schema、禁未知字段是发送侧纪律，改一字段即双侧换契约）。
  `slug` 的语义为**对外定位符**（不是数据库列名的承诺）：guide / card / attraction 取各自 `slug`，
  `article` 取 `articles.id`（`specs/articles` §1 明文一期不做 slug，其对外详情路径即 `/articles/{id}`）。
  标题与定位符的解析 SHALL 覆盖全部四种 `sourceType`；SHALL NOT 出现"向量能命中、引用却静默少一条"
  的实现（该解析若按来源类型分派，漏一类的典型症状是查不到 meta 便跳过该条且零报错——SHALL 由
  四类来源同答的契约用例钉死）。
- **S3.3 软引用降级**：引用目标其后被下线/删除 → 详情 404；前端渲染引用卡时 404 →
  显示"内容已下架"灰卡（不报错、不阻塞正文）。服务端不回填修历史 citations（只增不改）。
  来源值域扩充后，前端同源探测面 SHALL 同步覆盖新来源（`attraction` 复用既有的 `attractions` 探测面；
  `article` 走 `/api/v1/articles/{id}`，恰为两段式路径，符合探测面白名单不收窄即不透传的既有约束），
  探测面白名单 SHALL NOT 扩成任意透传口。文章转 `draft` 后该探测返 404 `ARTICLE_NOT_FOUND`，
  SHALL 与"已下架"渲染为同一灰卡形态。
- **S3.4 版本一致性**：索引原子换版（guides R7）保证一次检索只见单一 `indexVersion` 的 chunk；
  换版进行中的并发检索要么全旧要么全新，禁止混合两版内容进同一答案。
  同一版本批次内的向量维度一致性由 `specs/guides` R7 S7.8 保证，本能力侧的兜底是 S3.1 的维度守卫。
- **S3.5 检索质量评测轨**：系统 SHALL 有一条"库内确实有答案"的检索质量评测轨（`qa-recall`，
  门控 `-Dqa.eval=on`，CI 默认跳过，报告写回 `docs/eval/qa-recall.md`），报命中率、命中来源类型分布
  与分数分布，覆盖 S3.2 四类来源各至少一类问题。该轨 SHALL NOT 进入 CI（与 `QaEvalTest` /
  `QaRealProviderSmokeTest` 同门控理由：依赖外部模型端点）；缺嵌入/对话端点配置时 SHALL 如实登记
  "待执行"，SHALL NOT 造数。**阈值调参不属于本条**：`ANSWER_MIN=0.5` / `CARD_MIN=0.3` 等常量
  出自归档提案的拍定值、从未被真实命中分布校验，本 change 只建立观测轨，改数另立 change。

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
  评测集 50 题越界题编造率必须 = 0（`docs/eval/qa-offtopic.md`）。
- **S4.4 答案格式**：`answered` 路径强制三段式——定性结论 → 依据（引用编号）→ 分步操作；
  prompt 与评测双向锁定（`docs/eval/qa-format.md` 达标率 ≥90%，MVP"30 秒可执行答案"）。

### R5 拍照理解（两阶段：先上传后提问）

- **S5.1 上传**：`POST /api/v1/chat/images`（multipart，字段 `file`）→ 201
  `{imageId, visionDescription}`。仅 `image/jpeg|image/png`；≤10MB；**声明维度**任一边 ≤10,000 像素且
  总像素 ≤40,000,000（头部判定先于全量解码，防解压炸弹，判据见 security-hardening R7）。
  超限（字节或维度）→ 413 `IMAGE_TOO_LARGE`；mime 不符/解码失败 → 400 `INVALID_IMAGE`
  （以 magic bytes 复核，不信任客户端 Content-Type）。
- **S5.2 归属与 TTL**：`imageId` 非本人 → 404 `IMAGE_NOT_FOUND`；行保留 30 天（`expiresAt` 计算 SHALL 按
  UTC 口径，SHALL NOT 依赖 JVM 默认时区）后由定时任务清理
  **BLOB 与 `visionDescription`**：无 `chat_messages` 引用的过期行整行删除；仍被历史消息引用的过期行
  因 `fk_cm_image` RESTRICT 保留壳行（`id`/`userId`/`mime`/`sizeBytes`/`expiresAt`），但 `body` 置空 LONGBLOB、
  `visionDescription` 置空串（载荷同删，消息域零泄漏）。过期后 ask 引用 → 404 `IMAGE_NOT_FOUND`（与不存在/他人同码）。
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
  取数脚本 `docs/eval/north-star.sql`（NorthStarSqlTest 钉数）。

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

### R9 聊天窗 SHALL 可跟随、可打断、可寻址

前端 `/ask` SHALL 呈现为可长期使用的聊天窗：滚动跟随可被用户接管、生成可被打断、会话可寻址、
样式与可达性达标。下列条款 SHALL NOT 改变 R1 帧序、R2 窗口口径、R4 兜底双轨与 R7 审核策略。

- **S9.1 滚动跟随**：新消息与流式增量 SHALL 使消息区跟随到底部；跟随判据为"用户当前是否贴底"
  （距底 ≤80px 视为贴底），判据 SHALL 收进 `lib/chat.ts` 纯函数以便单测。用户上翻脱离贴底后
  SHALL 停止自动跟随并显示「回到最新消息」入口，点击回到底部后 SHALL 恢复跟随。
  SHALL NOT 引入虚拟列表或新依赖（历史读面每页 20 条已封顶渲染量）。
- **S9.2 停止生成**：流式期间 SHALL 提供「停止」，点击 SHALL `abort()` 该次请求，并把**已收文本**
  落为一条 assistant 消息、标注"已停止"。该条 SHALL NOT 显示重试按钮（重试为 S1.3 断流态专属）、
  SHALL NOT 发 `ai_answer_shown`（无 `finishReason` 可报）；SHALL 发 `ai_answer_stop`
  （`sessionId`、`charsShown`）。服务端 SHALL NOT 为此新增取消端点或跨请求状态：客户端停止后服务端
  仍按既有路径冲刷落库，前端 SHALL NOT 自动重发（S1.3 口径不变）。
- **S9.3 会话寻址**：`/ask` SHALL 支持 `?session=<id>`：带参进入即载入该会话；选中与新建 SHALL 以
  `router.replace` 同步该参数（SHALL NOT 新增浏览器历史项）；参数指向非本人/不存在会话（后端 404
  `SESSION_NOT_FOUND`）SHALL 原地显示词典提示并清空参数回到新会话，SHALL NOT 跳 `/login`；
  删除当前会话后 SHALL 清空参数回到新会话。
- **S9.4 呈现与可达性**：消息区 SHALL 为 `role="log"` + `aria-live="polite"`，播报 SHALL 只在稳定点
  （`done`／停止／流内错误）触发整条内容并节流 ≥1200ms，SHALL NOT 逐 `delta` 播报；每条消息 SHALL 以
  `<time dateTime>` 显示 `createdAt` 并按当前 locale 格式化；assistant 答案 SHALL 提供复制入口；
  输入 `textarea` SHALL 带 `maxLength`（2000，与 S1.2 同码点口径）。`AskPanel` 与 `SessionHistory` 的
  locale SHALL 首帧恒 `FALLBACK`、挂载后再 `detectLocale()` 升级（全局约定 A1，消除 SSR/CSR 文本失配）。
  样式 SHALL 同源一个 CSS Module 并复用 `globals.css` 的 `:root` 令牌，SHALL NOT 使用内联 `style` 或
  硬编码色值；窄屏（≤840px）SHALL 把会话侧栏折叠为顶部横向条且不出现横向滚动；正文宽度 SHALL 由
  页面级 class 决定而非全站 `main` 宽度。

### R10 对话工具调用查景点（只读、零副作用、不进引用、不进帧协议）

- **S10.1 工具注册面**：系统 SHALL 以**一个 Spring Bean 形式的工具注册表**持有本能力暴露给模型的工具
  清单（schema 与按名分派实现同源），当前为两把只读工具：
  `search_attractions(cityCode?, tag?, keyword?, limit≤5)` 与 `get_attraction(slug)`。
  注册表 SHALL 满足"schema 名字集与实现名字集相等"（漏一边即静默不可用，属实现缺陷而非运行时错误）；
  新增工具 SHALL 只改注册表与其实现，SHALL NOT 改对话主链路的其它模块。
  本仓未引 Spring AI（`openspec/project.md:27`、`docs/architecture.md:16` 明文判例），
  故本条的"注册"指自研 schema + 分派表，SHALL NOT 因本条引入 `@Tool`/`FunctionCallback` 一类新栈。
- **S10.2 只读与零副作用（含 PV 零灌水）**：两把工具 SHALL 只读，SHALL NOT 写任何表、
  SHALL NOT 记录页浏览、SHALL NOT 增加任何计数或榜单输入。
  具体约束：景点详情的公开读在服务方法末尾无条件 `pv.recordAsync("attraction", …)`
  （`guides/GuidesService.detail`），`card` 同理；控制器层的 `readGate` 只是限流桶，
  因此"绕开控制器直调服务"只躲得开限流、**躲不开 PV**。工具 SHALL 走显式不记 PV 的读法
  （列表侧复用无 PV 的 `list`，详情侧用新增的紧凑事实投影），
  并由用例钉死"调用工具前后页浏览行数相等"（对照项：经 HTTP 详情读面会 +1，以证明断言有牙）。
  工具可见域 SHALL 与公开读同条件（`attractions.status='published'` 且对应攻略 `published'`），
  draft/offline 景点对工具不可见，其"查不到"与公开读的"不存在"同形。
- **S10.3 工具循环位置与轮次**：工具调用 SHALL 发生在**流式生成之前**——先做至多
  `app.ai.assist.tool-rounds`（默认 2）轮非流式带工具解析，把工具结果作为工具消息回灌模型，
  再以既有流式路径产出答案。
  **模型不回工具调用是正常出口**，SHALL 直接进入流式生成，SHALL NOT 因此降级、报错或改变 `finishReason`。
  解析段 SHALL NOT 产生任何新的 SSE 帧名；对外帧序 SHALL 仍恰为 `meta → delta* → citations → done`
  （与未启用工具时逐帧同形）。
- **S10.4 工具结果不进引用**：`citations` 事件 SHALL 只来自 RAG 检索（R3），其五字段
  `{sourceType,sourceId,title,slug,score}` SHALL NOT 因工具命中而增删条目或改变键集。
  理由：工具命中**没有相似度分数**，进引用即伪造 `score`，与 S4.3 禁编造同源。
  工具命中的事实 SHALL 注入既有的语料槽（与 RAG 片段同一个注入位），只体现为答案内容，
  不体现为可点开的引用卡。工具返回 0 条时 SHALL 回灌空数组，由模型自行声明"查不到"，
  SHALL NOT 由服务端编造内容。
- **S10.5 预算共享**：工具解析段与流式生成 SHALL 共用同一枚总预算 `app.ai.budget-ms`，
  超预算 SHALL 走既有 `truncated` 出口（`done{finishReason:"truncated"}`，已冲刷片段保留、未审余段丢弃），
  `done` 帧字段仍恰为 `{finishReason,contextTruncated}`。
  SHALL NOT 为工具段另开独立预算池，也 SHALL NOT 新增 `finishReason` 取值。
- **S10.6 降级与不放大故障**：工具客户端未配置（缺 `AI_CHAT_MODEL` / `AI_CHAT_BASE_URL`）
  SHALL 直接跳过解析段，问答行为 SHALL 与启用本能力之前逐帧一致；解析段供应商 5xx 或超时
  SHALL 按"本轮无工具素材"处理并继续既有链路，SHALL NOT 使整次问答变成 502 或新增错误帧码。
  工具名未知、参数非法、slug 形状非法 SHALL 以"给模型看的错误结果"回灌，
  SHALL NOT 抛异常至 HTTP 层、SHALL NOT 产生 5xx。
- **S10.7 限流与配额归属**：工具调用发生在问答请求内部，因此其成本护栏 SHALL 由问答侧既有护栏承担
  （`ask-per-min` 与每日配额），SHALL NOT 为工具单独发明桶；
  工具侧 SHALL NOT 复用公开读的 `contentReadLimiter`（那会让内部调用与外部游客抢同一份预算，
  并掩盖真实的公开读压力）。

## 3. 数据结构

### 3.1 表（Flyway `V7__ai.sql`；utf8mb4_0900_ai_ci；外键均 RESTRICT，删除走应用层）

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
```

**号位与归属修正（归档时登记）**：①迁移号位实际为 `V7__ai.sql`（delta 原文写 `V3__ai.sql`，
因 home/guides 变更已占号顺延）；②`doc_embeddings`（`sourceType/sourceId/chunkIndex/chunkText/
embedding JSON/indexVersion`，`UNIQUE uq_chunk`）建表在 **guides 的 `V3__content.sql`**——
首写方建表判例（V3__content.sql 尾注），本能力不再重复建表。
**形状扩张登记（expand-rag-knowledge-base，2026-12-28）**：该表由 guides 的 `V26__rag_knowledge_base.sql`
加宽两处——`sourceType` 值域由 `{guide,card}` 扩为 `{guide,card,attraction,article}`（严格超集，
既有行零影响）、新增 `dimension SMALLINT UNSIGNED NOT NULL`（=该行向量长度，S3.1 维度守卫与
guides R7 S7.8 的数据面）。本能力侧仍零迁移、零建表。换 MySQL VECTOR 列时仅改此表 + 检索实现，接口不变。

### 3.2 SSE 帧 schema（每事件一行 `data:` JSON，字段固定，禁未知字段）

```text
data: {"event":"meta","sessionId":"0193…","messageId":"0193…"}
data: {"event":"delta","text":"Yes — the museum is "}
data: {"event":"citations","items":[{"sourceType":"guide","sourceId":"0193…","title":"…","slug":"…","score":0.82}]}
data: {"event":"done","finishReason":"answered","contextTruncated":false}
data: {"event":"moderated","reasonCode":"OUTPUT_MODERATED"}
data: {"event":"error","code":"LLM_UNAVAILABLE","message":"…","traceId":"…"}
: ping
```

### 3.3 错误码

| 通道 | code | 场景 |
|---|---|---|
| HTTP 400 | `VALIDATION_FAILED` / `UNKNOWN_FIELD` / `INVALID_IMAGE` / `MODERATION_REJECTED` | S1.2/S8.3/S5.1/S7.1 |
| HTTP 404 | `SESSION_NOT_FOUND` / `MESSAGE_NOT_FOUND` / `IMAGE_NOT_FOUND` | S1.5/S2.5/S2.7/S5.2（同形状防探测） |
| HTTP 409 | `ASK_IN_PROGRESS` / `FEEDBACK_LOCKED` | S1.4/S6.2 |
| HTTP 413 / 429 / 502 | `IMAGE_TOO_LARGE` / `ASK_RATE_LIMITED`,`ASK_QUOTA_EXCEEDED` / `LLM_UNAVAILABLE` | S5.1/S1.6/S5.3 |
| 流内 `error.code` | `LLM_UNAVAILABLE` / `LLM_TIMEOUT` / `MODERATION_UNAVAILABLE` | S1.3/S7.3 |
| 流内 `moderated.reasonCode` | `OUTPUT_MODERATED` | S7.2 |

全表已并录 `openspec/specs/error-codes.md`（含流内侧码脚注）。

### 3.4 埋点（A5 白名单追加）

`ai_question_submit`（sessionId, hasImage）/ `ai_answer_shown`（finishReason, citationCount）/
`ai_citation_click`（sourceType, sourceId）/ `ai_feedback_submit`（solved, unsolvedReason?）/
`ai_image_upload`（mimeType, sizeBytes）/ `ai_answer_stop`（sessionId, charsShown）。

## 验收（归档时全绿）

- [x] A-场景：R1–R8 全部 S 均有自动化用例，`sh scripts/check.sh` PASS（2026-12-24 归档轮）。
- [x] A-编造率 / A-格式 / A-OCR / A-多轮 / A-时延（mock 桩基线）：`docs/eval/` 报告
  （offtopic 编造 0 条、format 30/30、ocr 60/60、multiturn 10/10、慢流首帧 ≤3000ms CI 断言）；
  真实供应商 P95 = `QaRealProviderSmokeTest` 待配置登记（缺 env 出待执行报告，不作卡点）。
- [x] A-断流一致性 / A-三方对照 / A-索引一致性 / A-配额 / A-fail-closed / A-反馈一次性：
  CI 用例逐条钉死，证据见 archive/2026-12-24-add-ai-assistant §4 各 A-box。
- [x] A-聊天窗（upgrade-ai-chat-window，2026-12-28 归档轮）：S2.6/S2.7 与 S9.1–S9.4 均有自动化用例
  （前端 `lib/chat.ts` 纯函数 + `ask-sse` 帧投影 + `chat-bff` 写门；后端 `ChatHistoryTest` 删除面 +
  `AskContractTest` 帧面），`sh scripts/check.sh` PASS；证据与活体探针记录见
  archive/2026-12-28-upgrade-ai-chat-window。
- [x] A-检索质量（expand-rag-knowledge-base S3.5）：`qa-recall` 评测轨**已建立** ——
  `BT/qa/QaRecallEvalTest`（门控 `-Dqa.eval=on`，CI 默认跳过）以真实写面造五类语料
  （景点开放时间/票价/交通 + 攻略正文 + 文章正文），报 `topScore`、命中来源类型与阈值之上命中率，
  写回 `docs/eval/qa-recall.md`；本轮缺 `AI_EMBED_/AI_CHAT_/AI_MODERATION_` 三组凭据 ⇒ 报告如实
  登记「待执行」，未造数。**阈值调参（`ANSWER_MIN=0.5` / `CARD_MIN=0.3`）待该轨出数后另案**。
- [x] A-工具循环（add-ai-writing-and-attraction-tools R10，2026-12-29 归档轮）：S10.1–S10.7 全部有自动化
  用例——`AttractionToolsTest`（注册面名字集相等、只读零副作用、PV 零灌水含对照项、published-only）、
  `ToolChatClientTest`（非流式 tools 客户端）、`AskToolLoopTest`（帧序逐帧同形、引用零增长、预算共享、
  未配置与 5xx 两态降级、不抢公开读桶）；`sh scripts/check.sh` PASS（后端 621 例、前端 361 例）。
  **真实供应商侧的工具触发率与产出质量属待执行**（本机 `AI_CHAT_*` 环境变量 0 枚）⇒ 证据与口径见
  archive/2026-12-29-add-ai-writing-and-attraction-tools §8 登记块，本轮未造数、未改阈值。

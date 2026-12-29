# Proposal: add-ai-writing-and-attraction-tools

## Why（为什么现在做）

一句话：**发帖表单今天只有四个裸输入框，而 AI 助手今天只能引用"攻略正文"、问不到景点本体之外的事实——两端都缺同一块东西：把已有能力接到人正在做事的那个界面上。**

先纠正三个会让本提案跑偏的前提，逐条取证：

1. **「发帖」在现状只有 articles 一个写面。** `post/PostController.java:35` 挂 `/api/v1/articles`，
   写面三条齐备（`@PostMapping:69` / `@PutMapping("/{id}"):78` / `@DeleteMapping("/{id}"):85`），
   前端有完整表单页（`frontend/src/app/(posts)/articles/create/page.tsx:5-8` +
   `components/ArticleForm.tsx`）。社区 `posts` 只有两条读（`SecurityConfig.PERMIT_ALL_GET` 只列
   `/api/v1/posts` 与 `/api/v1/posts/*`，`SecurityConfig.java:66-93`），帖子行仅由
   `backend/src/main/resources/db/seed/V6__seed_posts.sql` 写入，`specs/community` R3 明写只读。
   ⇒ 「给发帖加 AI 辅助」唯一可落地点是 `/articles/create`（含 `/articles/[id]/edit`），
   社区发帖是另一件还没被立起来的事，不能靠这句需求顺带造出来。

2. **「注册 Function Calling Bean」在本仓没有对应的东西可注册。** 全仓零 Spring AI，这是三处明文判例
   （`openspec/project.md:27`、`docs/architecture.md:16,50-51,197`、`openspec/changes/README.md:181`：
   「未引 Spring AI（proposal 写的 Spring AI 落地时为自研 OpenAI 兼容客户端）」。因此不存在
   `ChatClient` / `FunctionCallback` / `@Tool` 任何可挂注解的抽象。
   而现有对话抽象也**装不下工具调用**：`qa/LlmChatClient.java:18` 只有
   `void stream(List<Map<String,String>> messages, Consumer<String> onText)`；
   `qa/OpenAiLlmChatClient.java:41-45` 的请求体逐字只有三键（`model` / `messages` / `stream`），
   既不发 `tools`，也不解析 `finish_reason`，流里只取 `delta.content`。
   `List<Map<String,String>>` 这个类型本身就是墙——`tool_calls` 是嵌套数组对象，字符串值装不了。
   ⇒ 本条只有两条路：**(a) 自研 tool loop（零新依赖，与三处判例一致）** 或 (b) 引入 Spring AI
   （属架构栈修订，须另立 `revise-stack-*` change 并重写 `docs/architecture.md`，不在本提案内）。
   本文按 (a) 写，并在批准节把这一条交给用户定调。
   好消息是**非流式侧已有同类判例**：`qa/VisionClient.java:42-64` 是一个独立类打同一个
   `/chat/completions` 端点的非流式调用，自带 `isConfigured()` 判据与 `timeout-ms`。
   新增一枚"非流式 + tools"客户端有先例可循，**不需要动 `LlmChatClient.stream`**——
   那意味着 SSE 帧协议（`specs/qa` §3.2 定版）与前端 `AskClient` 收帧逻辑零换契约。

3. **AI 助手的读侧今天只有 RAG 一条腿，而工具化是它的正交补。** 刚归档的
   `archive/2026-12-28-expand-rag-knowledge-base` 把语料扩到 `guide/card/attraction/article` 四类、
   并给 `citations` 定下"五字段零增删"。但 RAG 是**先检索后作答**的单向腿：用户问"北京有哪些
   不要预约的博物馆"这种需要**聚合与筛选**的问题时，向量相似度是错的工具（它只能给"最像的 5 个
   chunk"，给不了"过滤后的集合"）。给模型两把只读工具（按城市/标签/关键词搜景点、按 slug 取事实）
   才是补这条腿。而且**数据面已经全都在**：`GET /api/v1/attractions` 支持
   `city/tag/cursor/sort/page/size`（`guides/GuidesController.java:30-41`）、
   `GET /api/v1/attractions/{slug}`（`:43-48`）、`GET /api/v1/tags`（`:51-54`）。工具层是薄壳，不是新数据面。

**四个必须写进规格的坑（都已核实，不是假想敌）：**

- **PV 灌水。** `guides/GuidesService.detail` 末尾无条件 `pv.recordAsync("attraction", attrId, userId, ip)`
  （`GuidesService.java:385`）、`card` 同样（`:411`）。工具若直接复用这两个服务方法，**模型每查一次景点，
  运营统计里就多一次"人看了这个景点"**——榜单（`specs/spots` 排行榜、`home` 榜单缓存）会被机器流量抬起来。
  控制器层的 `readGate`（`GuidesController.java:39/46/59`）只是限流桶（`contentReadLimiter` 120/min，
  `GuidesService.java:66-71`），不承担 PV；所以绕开控制器直调服务**只躲得开限流，躲不开 PV**。
  ⇒ 工具必须走一条显式不记 PV 的读法。
- **工具结果不能进引用卡。** `citations` 帧五字段 `{sourceType,sourceId,title,slug,score}` 且
  「SHALL NOT 增删」（`specs/qa` S3.2，2026-12-28 刚定版）。工具命中**没有相似度分数**——把工具结果
  塞进引用就是**伪造 score**，比不引用更伤（与 S4.3 禁编造同源）。
- **AI 建议必须落在提交校验的上限内。** `post/PostService` 的口径是：`title` 必填非 blank 且 ≤200 码点
  （`:99`、`:220-236`）、`content` 必填非 blank 无上限（`:100`）、`tags` ≤20 项、每项非空 ≤50 码点
  （`:37-38`、`:259-278`）。今天 `ArticleForm` 的提交按钮只在 `!title.trim() || !content.trim()` 时禁用
  （`components/ArticleForm.tsx:109-111`）。AI 若生成一个 240 码点的标题，用户点"应用"之后会被
  自己的表单拒掉——这是"AI 帮了倒忙"的确切形状。
- **AI 产物要进的是一个"今天不过任何审核"的库。** `articles` 与 `posts` 的创建路径当前**零审核**，
  全仓唯一审核落点是 `article_comments.verified`，且该列**没有写入方**；A4 上线闸门明文"审核未接线
  不得公开生产部署"（`specs/articles/spec.md:32`、`specs/community/spec.md:278-281`）。
  本 change 不去补 A4（那是另一件更大的事，见非目标），但它带来一个**必须写死的自保条款**：
  AI 生成的文本在离开本服务端之前 SHALL 先过 `ModerationService`（三态、永不抛、未配置即
  UNAVAILABLE 的 fail-closed 语义已在 `specs/qa` R7 实证可复用）。理由不是"合规"，而是
  **不给未过审的库再开一条"机器批量灌内容"的入口**——一次点击 3 个标题、连点 20 次就是 60 条机器文本。

**最后一个诚实的边界**：本仓当前没有真实凭据（上一轮实测 `env | grep -c '^AI_'` = 0，
`AI_CHAT_*` / `AI_MODERATION_*` 均未配置）。⇒ 实现期一切效果类断言只能靠
`backend/src/test/java/com/myfirstproject/backend/qa/AiStubServer.java` 的假端点，而它今天的
`/chat/completions` 只有流式 chunk 与 VISION 非流式两态（`:60-72`）、**不会回 `tool_calls`**。
所以"标题起得好不好""润色有没有改坏原意"这类判断**不属于本 change 的验收面**，须如实登记"待执行"、
不造数（`archive/2026-12-28-expand-rag-knowledge-base` §7 判例）。

## What Changes（改什么）

按"先能问 AI 帮我写 → 再让 AI 查得到景点"的顺序做五组，**全程零迁移、零新表、零新依赖**：

- **A 发帖页三个 AI 按钮（新 capability 面：`specs/articles` R9）**：
  `POST /api/v1/ai/assist`，请求体 `{kind, title?, content?}`，`kind ∈ {title, tags, polish}`。
  纯无状态：不落库、不建草稿、不进 `ai_query_log`、不写任何表 ⇒ 零迁移。
  响应体按 kind 分形：`title` → `{kind, titles:[≤3 条，每条 ≤200 码点]}`；
  `tags` → `{kind, tags:[≤5 条，取值 ∈ `GET /api/v1/tags` 字典的 `name`]}`；
  `polish` → `{kind, content}`（同语言、不改事实、不改 Markdown 结构）。
  前端 `ArticleForm` 加三个按钮，**产物一律"建议→用户点采纳"，SHALL NOT 自动覆盖用户已输入的正文、
  SHALL NOT 自动提交、SHALL NOT 自动置 `status=published`**。
- **B 非流式 tools 客户端（新类，不动既有流式客户端）**：`qa/ToolChatClient`——同一个
  `/chat/completions` 端点，请求体加 `tools` / `tool_choice`，解析
  `choices[0].{message.content, message.tool_calls, finish_reason}`；判据沿用
  `AI_CHAT_{MODEL,BASE_URL}`（与 `isConfigured()` 同源、每调用现读 `Environment`）、
  独立 `app.ai.assist.timeout-ms`。`LlmChatClient.stream` **一个字不改** ⇒ SSE 契约与
  `tests/ask-sse.test.ts` / `AskContractTest` 帧形断言零改动。
- **C 工具注册表 = Spring Bean（把"注册 Function Calling Bean"落到本仓正确的形状上）**：
  `qa/AiToolRegistry`（`@Component`）持有两张 OpenAI function schema 与按名分派表：
  `search_attractions(cityCode?, tag?, keyword?, limit≤5)`、`get_attraction(slug)`。
  两把工具**只读**、复用 `GuidesService.list`（该方法无 PV）与新增的 `GuidesService.toolFact(slug)`
  （显式不记 PV 的紧凑事实投影，字段限于 `nameEn/nameZh/cityCode/openHours/ticketPriceNote/
  transport/description/slug`）。`GET /api/v1/attractions/{slug}` 那条**带 PV 的路径 SHALL NOT 被工具复用**。
- **D 对话侧接工具（`specs/qa` R10）**：工具循环放在**流式生成之前**——先跑一次非流式
  resolve pass（≤2 轮：模型要工具→执行→把结果作为 `role:"tool"` 消息回灌→再问一次），
  拿到最终素材后走**既有流式生成**。工具命中的内容注入 `PromptBuilder.build(window, context)`
  已有的 context 槽（`qa/PromptBuilder.java:35-43`，RAG 语料就注在这里），
  ⇒ **`citations` 帧零增删、工具结果不进引用**；帧序仍为 `meta → delta* → citations → done`。
- **E 成本护栏与文档**：新限流桶 `ai-assist-per-min`（20/分/用户，键 `u:<sub>`，与 `askLimiter` 同构
  的**专属**桶）；输入侧 `content` 上限 8000 码点（`app.ai.assist.max-content-codepoints`）；
  `.env.example` 与 `harness/env.md` 只补新增的 `app.ai.assist.*` 相关项（**不新增 `*_MODEL`/`*_BASE_URL`
  判据**，复用 chat 那组）；`docs/tracking-events.md` 与 `lib/track.ts` 同步补两个事件。

**错误码净增 1 枚**（其余全复用）：`MODERATION_UNAVAILABLE` 今天只是 SSE 流内码
（`specs/error-codes.md:56-57` 的注），本 change 把它提升为 HTTP **503**——因为 assist 是请求/响应面，
需要一个诚实的码。其余走现成的 `VALIDATION_FAILED:17` / `UNKNOWN_FIELD:19` / `RATE_LIMITED:20` /
`MODERATION_REJECTED:32` / `LLM_UNAVAILABLE:42`。**SHALL NOT 为 assist 新增业务码。**

## 非目标（明确不做什么）

- **不引 Spring AI、不引任何新依赖**。要引就另立 `revise-stack-*` change 重开架构裁决
  （`openspec/project.md:27` 与 `docs/architecture.md:16` 是同一条判例的两次记账）。
- **不改 SSE 帧协议**：帧名、帧序、`citations` 五字段、`done` 两字段零改动（`specs/qa` §3.2 定版）。
  工具过程 SHALL NOT 变成新帧（那要同时换 `AskStream`、`AskClient`、`AiStubServer`、
  `AskContractTest` 四处契约，收益不抵风险）。
- **不做社区 `posts` 的 AI 辅助**：无写面（Why 第 1 条）。也不为它顺手发明一个发帖端点。
- **不自动发布、不自动落库、不做草稿自动保存**。人必须在环是 R9 的硬门，不是建议。
- **不写 `ai_query_log`**：该表是 ask 的观测面（`AskService.java:439-440` 的十字段），
  assist 复用它等于污染问答配额与观测口径。assist 只打 slf4j 结构化日志。
- **不补 A4 审核闸门**（posts/articles 创建接 `ModerationService` 并给 `verified` 找写入方）。
  本 change 只保证"AI 产物出服务端前已过审"这一条自保面，不声称关闭 A4。
- **不改 `tags` 的存储形状**：`articles.tags` 仍是自由文本 JSON 数组（`V12__articles.sql:12`、
  `post/PostEntity.java:38-39`），不加外键、不迁移、不给 `GET /api/v1/articles` 加 `tag` 筛选参数
  （该端点今天只有 `page`/`size`，`PostController.java:55-61`）。
  **登记由此产生的已知事实**：字典外的标签今天在 articles 面上不可发现（既不过滤也不检索），
  所以 R9 把推荐取值域**限定在字典内**，而不是让模型自由发挥。
- **不改 `ArticleForm` 的提交校验与按钮语义**（`components/ArticleForm.tsx:109-111` 的禁用条件不动）。
  长度守卫做在**服务端产出侧**（AI 不得产出超限建议），不靠用户撞表单报错。
- **不做流式润色/打字机**；不做标题与标签的个性化、历史、A/B；不做多语言互译。
- **不实测调参**：`max-content-codepoints`、`titles≤3`、`tags≤5`、轮次上限 2、`timeout-ms`
  这些数字本轮**按现状推定**，缺真实凭据 ⇒ 真实体感与阈值校准登记"待执行"（见 tasks §8）。
- 不刷 `docs/spec-coverage-audit.md`（带日期快照，不是活账本）。

## 影响面

- **受影响 specs/capability**：
  - `specs/articles` — **ADDED R9**「发帖 AI 写作辅助」，Scenario **S9.1–S9.9**（三 kind 的
    成功形、字段白名单、长度守卫、审核 fail-closed、限流、零落库、标签取值域、采纳由用户决定）。
    同轮手工同步（非 Requirement 节）：§1 模块边界 In Scope 补"AI 辅助建议"一条。
  - `specs/qa` — **ADDED R10**「对话工具调用查景点」，条目 **S10.1–S10.7**（工具注册面、只读与
    零副作用、循环位置与轮次、不进 `citations`、预算共享、降级、限流归属）。沿用该能力既有的
    `- **Sx.y**：…` 散文形状（判例：`archive/2026-12-28-expand-rag-knowledge-base/specs/qa/spec.md:3-4`）。
    既有 R1–R9 零改动；§3.2 帧 schema 零改动。
  - `specs/error-codes.md` — `MODERATION_UNAVAILABLE` 增加 HTTP 503 面与新产生方；
    `RATE_LIMITED` 产生方列补 `ai-assist-per-min`。无其他新码。
- **受影响代码（实现期，非本提案）**：
  - 后端新增 `qa/ToolChatClient.java`、`qa/AiToolRegistry.java`、`qa/AttractionTools.java`、
    `qa/AssistService.java`、`qa/AssistController.java`（同包落位理由：`ModerationService`、
    `PromptBuilder` 等是 `qa` 内 package-private/同包协作，建新包 `ai/` 要开一批可见性，纯亏）。
  - 后端改动：`config/RateLimitConfig.java`（+1 桶）、`config/application.yml`
    （`app.rate-limit.ai-assist-per-min` + `app.ai.assist.*`）、
    `guides/GuidesService.java`（+`toolFact(slug)` 不记 PV；`detail():385` 的 PV 语义不动）、
    `qa/AskService.java`（流式生成前插 resolve pass，`:285` 附近的生成段与 `:266-273` 的检索段相邻）、
    `qa/PromptBuilder.java`（context 槽复用，预计零改或仅加一个重载）。
  - 契约门：`contract.snapshot.json`（+1 operation）、`contract/ResponseShapeWhitelistTest.java`
    （+1 键集，三 kind 的响应键集分别钉）。
  - 后端测试：新建 `qa/AssistContractTest`、`qa/ToolChatClientTest`、`qa/AttractionToolsTest`
    （含 **PV 零增量断言**：调工具前后 `page_view` 行数不变）、`qa/AskToolLoopTest`
    （含帧序 `containsExactly("meta","delta","delta","citations","done")` 回归与
    `citations` 键集零变化）；`qa/AiStubServer.java` **扩展** tool_calls 响应桩
    （现桩 `:60-72` 只会回流式 chunk 与 VISION 非流式）。
  - 前端：新建 `frontend/src/lib/ai-assist.ts`（纯函数：请求体装配、三种响应解析、越界标签丢弃）
    + `frontend/tests/ai-assist.test.ts`；`server/bff.ts` 新增一条 `forward` 登记
    （`app/api/bff/ai/assist/route.ts`）+ `tests/*-bff.test.ts` 登记用例；
    `components/ArticleForm.tsx` 接线三按钮与建议条；`lib/copy/{en,zh}.ts` 成对新增 `aiAssist.*` 键
    （`tests/copy.test.ts:7-9` 钉 zh 与 en 键集全等）；`lib/track.ts:2-44` 与
    `docs/tracking-events.md` 同改两处补 `article_ai_title_request` / `article_ai_suggest_apply`。
- **数据与迁移**：**零迁移、零新表、零新列**。这是本提案最重要的一条约束——它保证回滚面只有代码。
- **风险与回滚**：
  1. **桶预算耦合（已知、非本提案引入）**：`auth/JwtAuthFilter.java:53-55` 对所有已认证非安全方法
     统一计 `authWriteLimiter`（30/分/用户，`application.yml:74`）。assist 是 POST ⇒ **每次点 AI 按钮都
     吃掉全局写预算 1 格**，即"多点几次润色会挤掉自己发帖/评论的额度"。`ask` 今天已经这样（同为 POST），
     本提案**不偷偷修它**，只加专属桶 20/分并把这个后果写进 S9.6；是否给 assist 开路径级豁免，
     列为需用户定调的第 ③ 点。
  2. **工具循环把 15s 预算切成两段**：resolve pass 与流式生成共享 `app.ai.budget-ms`（15s）。
     守卫是轮次 ≤2 + resolve 单独 `timeout-ms`；最坏情形是 `done{finishReason:"truncated"}`
     （既有语义，不是新失败态）。
  3. **模型不回 `tool_calls` 是常态而非异常**：多数问题不需要工具。resolve pass SHALL 把
     "没有工具调用"当作正常出口直接进流式生成，SHALL NOT 因此降级或报错。
  4. **桩测掩盖真实供应商差异**：`AiStubServer` 是我们自己写的，它按我们的假设回 `tool_calls`。
     真实供应商不遵守 OpenAI 形状（例如把工具调用写进 `content`）属于**上线后才会暴露的风险**，
     本轮只能登记（tasks §8），不假装已验证。
  回滚 = revert 前后端改动 + 契约快照重生成；**无数据回滚面**。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-29 用户指令「批准并实现」）

**四点定调结果（2026-12-29 落定，全部按推荐项）**：

1. 发帖 = **articles**，AI 辅助只落 `/articles/create` 与 `/articles/[id]/edit`；不发明社区发帖端点。
2. Function Calling 走**自研 tool loop**（`AiToolRegistry` @Component + 手写 schema + 非流式
   `ToolChatClient`），**不引 Spring AI**、零新依赖。
3. 限流预算耦合：**不开路径级豁免** —— assist 与所有写面共用全局 `authWriteLimiter`（30/分），
   另加专属 `ai-assist-per-min`（20/分）桶；耦合后果写进 S9.6。`SecurityConfig` / `JwtAuthFilter` 零改动。
4. 验收边界：效果类断言本轮**不验收**，仅以确定性桩钉行为；真实凭据演练登记「待执行」，不造数。

**需用户定调四点**（未定调即不进入实现）：

1. **「发帖」= articles**（社区 `posts` 无写面，本提案不发明发帖端点）。是否认可辅助只落
   `/articles/create` 与 `/articles/[id]/edit`？
2. **Function Calling 走自研 tool loop**（`AiToolRegistry` @Component + 手写 schema + 非流式
   `ToolChatClient`），**不引 Spring AI**。若用户其实想要的是"引入 Spring AI 的 `@Tool`/`FunctionCallback`"
   那条路，本提案整体作废，改立 `revise-stack-*`。
3. **限流预算耦合**：接受"assist 与所有写面共用全局 `authWriteLimiter` 30/分"（推荐，与 `ask` 同构、
   不动 auth 面），还是要我在 `JwtAuthFilter` 给 `/api/v1/ai/assist` 开路径级豁免（解耦，但要动
   `specs/auth` R7 的桶条款，牵 88 处 auth 测试的风险）？
4. **验收边界**：认可"效果类断言（标题质量、润色不改变原意、工具触发准确率）本轮不验收，
   仅以确定性桩钉**行为**、真实凭据演练登记『待执行』且不造数"？

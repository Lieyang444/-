# Design: add-ai-writing-and-attraction-tools

## 方案概述

两块互相独立、共用同一块新基座的能力：**（一）发帖 AI 辅助**是一条全新的请求/响应链路
`POST /api/v1/ai/assist`，非流式、纯无状态、零落库；**（二）AI 助手查景点**是在既有 SSE 主链路的
**流式生成之前**插一个非流式的工具解析段（tool resolve pass），把工具命中的事实喂进 RAG 已经占用的
那个 `context` 槽，然后原样走既有流式生成与 `citations`/`done`。
新基座是一枚**非流式、可带 `tools`** 的 OpenAI 兼容客户端（`ToolChatClient`）——它照
`VisionClient.java:42-64` 的既有非流式判例另起一个类，因此 `LlmChatClient.stream` 与整套 SSE 帧协议
一个字都不改。

## 关键决策

| # | 决策 | 备选 | 选择理由与代价 |
|---|---|---|---|
| D1 | 另起非流式 `ToolChatClient`，不动 `LlmChatClient` | 给 `LlmChatClient` 加 `complete()`/`tools` 重载 | 现状 `LlmChatClient.java:18` 只有 `stream(List<Map<String,String>>, Consumer<String>)`；`Map<String,String>` 装不下 `tool_calls` 与 `role:"tool"`（嵌套对象）。改签名 = 同时换 `OpenAiLlmChatClient:41-45`（三键请求体）、`AskService:285` 生成段、`AskContractTest:99` 帧序断言、`AskClient` 收帧、`tests/ask-sse.test.ts` 五处契约。判例支持另起：`VisionClient.java:42-64` 就是同一个 `/chat/completions` 端点的第二个独立非流式客户端。代价：两个客户端有约 20 行同形的 HTTP/超时/错误翻译代码（可抽私有工具方法，但不为省这 20 行去动流式侧） |
| D2 | "Function Calling Bean" = `AiToolRegistry`（`@Component`）持有 schema + 按名分派 | 引入 Spring AI 的 `@Tool` / `FunctionCallback` | 三处明文判例（`project.md:27`、`docs/architecture.md:16`、`changes/README.md:181`）钉死"零 Spring AI、自研 OpenAI 兼容客户端"。自研注册表同样是 Spring Bean、同样"注册一次、按名分派"，语义不丢。代价：schema 是手写 JSON 而非注解推导，新增工具要同时改两处（用一条契约用例钉"注册表内每个名字都有实现、每个实现都在注册表里"） |
| D3 | 工具循环放在**流式生成之前**（非流式 resolve pass，≤2 轮） | 在流式生成中间做 `tool_calls` 状态机（边流边调工具） | 前者只加一段前置调用，流式段与帧序完全不变（`meta → delta* → citations → done`，`AskContractTest:99` 零改）；后者要在 `AskStream` 发明新帧承载"正在查询"，直接撞 §3.2 定版与"禁未知字段"纪律，且 `AiStubServer` 要支持"一次请求里既有 chunk 又有 tool_calls"的复杂桩。代价：resolve pass 多一次供应商往返与一份 token 成本，必须计入预算（见 D6） |
| D4 | 工具结果注入 `PromptBuilder` 的 `context` 槽，**不进 `citations`** | 给 `citations` 加第 6 个字段标"来源=工具" | `specs/qa` S3.2 刚定版"五字段 SHALL NOT 增删"，且 `score` 是引用卡的必填语义——工具命中没有相似度分数，进引用即**伪造分数**（与 S4.3 禁编造同源）。`PromptBuilder.build(window, context)`（`:35-43`）已有"第二条 system 消息装语料"的注入位，复用即为零新形状。代价：工具事实对用户不可见为"引用"，只体现为答案内容；这是刻意的——它不是可点开的文档 |
| D5 | 工具走新增的 `GuidesService.toolFact(slug)`，**不复用 `detail()`** | 直接调 `detail(slug, …)` | `GuidesService.java:385` 在 `detail()` 末尾无条件 `pv.recordAsync("attraction", …)`（`card()` 同理 `:411`）。工具复用 = 模型每次查询给运营统计灌一次"人看了"，会污染 `home` 榜单与 `spots` 排行榜的输入。注意：`readGate`（`GuidesController.java:39/46/59` → `GuidesService.java:66-71`）只是 `contentReadLimiter`，**PV 在服务方法体内**，所以绕开控制器只躲得开限流、躲不开 PV。`list()` 无 PV，可直接复用。代价：`toolFact` 与 `detail` 有字段交集，需一条用例钉"两者对同一 slug 返回的同名字段值一致"，防止两套口径漂移 |
| D6 | resolve pass 与流式生成**共享** `app.ai.budget-ms`（15s），轮次上限 2 | 给工具段独立预算池 | 用户感知的总时延只有一个数；分段预算会出现"工具段没超时、生成段被截断，但总时长 25s"的怪态。复用既有 `BudgetExceeded → finishReason:"truncated"` 出口（`AskService.java:298-299`），不发明新失败态。代价：轮次 2 时首字延迟变高，靠 `timeout-ms` 单独收紧 resolve 段缓解 |
| D7 | assist 用**独立的非流式审核**：输入审 + 输出审都过 `ModerationService`，UNAVAILABLE ⇒ **503 `MODERATION_UNAVAILABLE`**（提升为 HTTP 码） | 只审输入 / 复用 `LLM_UNAVAILABLE:42` 顶包 / 只审输入侧靠 A4 兜底 | `ModerationService.moderate` 三态且永不抛（fail-closed 语义已在 `specs/qa` R7 与 `AskService.flushSentence` 实证）。assist 的输入是**用户自己的正文**（可能已含违规），输出是**机器新生成的文本**——只审输入等于把生成物免审放行。顶包 `LLM_UNAVAILABLE` 会把运维指向错误的方向（chat 端点是好的，坏的是 moderation 端点），故如实新增 1 枚 HTTP 503。代价：错误码账 +1 行（`specs/error-codes.md:56-57` 已把该码登记为流内码，此次是同一码多一个面） |
| D8 | assist **不写 `ai_query_log`**，只打 slf4j | 复用该表加一列区分场景 | 该表十字段是 ask 的观测面（`AskService.java:439-440`），且日配额计数就长在这套数据上；混入 assist 即污染问答观测。代价：assist 无调用审计与用量报表（如实承认，规模化另案） |
| D9 | 推荐标签取值域 = `tags` 字典的 `name`，越界项**服务端丢弃** | 让模型自由生成 / 用 `slug` | `articles.tags` 是自由文本 JSON（`V12__articles.sql:12`、`PostEntity.java:38-39`），既不 FK 也不校验，而 `GET /api/v1/articles` 只有 `page`/`size`（`PostController.java:55-61`）⇒ **字典外的标签今天写进去就是死值**（不可筛不可搜）。字典 10 条（`V4__seed_content.sql:9-19`：landmarks/temples/palaces/museums/parks/oldtown/family/art/views/shopping）。取 `name` 而非 `slug` 是因为 articles 面直接 `article.tags.join(", ")` 展示（`app/(posts)/articles/[id]/page.tsx:35`），slug 会显示成 `oldtown` 这种脏串。丢弃越界项而非 400：模型的越界不是用户的错，且已有 `TAG_UNKNOWN` 语义是给"用户手填"用的 |
| D10 | 新桶 `ai-assist-per-min`（20/分/用户）与全局 `authWriteLimiter`（30/分）**并存**，不动 filter | 在 `JwtAuthFilter` 给 assist 开路径豁免 | `JwtAuthFilter.java:53-55` 对所有已认证非安全方法统一计 `authWriteLimiter`，`ask` 今天同样吃它——这是既有结构，本 change 不夹带 auth 面裁决（`specs/auth` R7 牵 88 处测试）。代价如实写进 spec：assist 与发帖/评论共享全局写预算；是否解耦列为定调点 ③ |

## 数据/接口形状

**零迁移、零新表、零新列。** 只有三个新形状：

```
POST /api/v1/ai/assist          （已认证；未登录 → 401 AUTH_REQUIRED，走 anyRequest().authenticated()）
body 键白名单：{kind, title, content}      其余 → 400 UNKNOWN_FIELD

kind=title   : content 必填非 blank，≤8000 码点；title 忽略
               200 {kind:"title", titles:[≤3 条，每条非 blank ≤200 码点]}
kind=tags    : content 必填非 blank ≤8000；title 可选（≤200）一并进 prompt
               200 {kind:"tags", tags:[≤5 条，每条 ∈ tags 字典的 name]}
kind=polish  : content 必填非 blank ≤8000；title 忽略
               200 {kind:"polish", content:"润色后正文（同语言、事实不改、Markdown 结构不改）"}
```

响应键集按 kind 分三套钉进 `ResponseShapeWhitelistTest`（三 kind 各自的键集恰好这些）。
长度守卫全部在**产出侧**：`200` = `PostService` 的 title 上限（`:220-236`）、`50` 是 tags 单项上限
（`:259-278`）；polish 输出 SHALL NOT 长于 `输入上限 + 200`，超限即判"生成物不可用"走 502，
不允许把超限文本回给表单再让表单报错。

```java
// 新：非流式 + tools 客户端（同 VisionClient 的定位，不动 LlmChatClient）
public interface ToolChatClient {
    boolean isConfigured();                       // 判据 = AI_CHAT_MODEL + AI_CHAT_BASE_URL 齐备
    Completion complete(List<Map<String, Object>> messages,
                        List<Map<String, Object>> tools) throws LlmChatClient.LlmStreamException;
    record Completion(String text, List<ToolCall> toolCalls, String finishReason) {}
    record ToolCall(String id, String name, String argumentsJson) {}   // arguments 保持原始 JSON 串
}

// 新：工具注册表（"Function Calling Bean" 在本仓的正确形状）
@Component class AiToolRegistry {
    List<Map<String,Object>> schemas();           // OpenAI function schema 数组
    String invoke(String name, String argumentsJson);   // 未知名字/参数非法 → 返回错误 JSON，不抛
}
// 工具一：search_attractions(cityCode?, tag?, keyword?, limit≤5) → 复用 GuidesService.list（无 PV）
// 工具二：get_attraction(slug)                                 → 新增 GuidesService.toolFact(slug)（不 PV）
```

`toolFact` 的紧凑投影（只给模型，不给前端，不经 `ResponseShapeWhitelistTest`）：
`{slug, nameEn, nameZh, cityCode, openHours, ticketPriceNote, transport, description}`。

## 新增依赖

无。零新依赖、零新 Maven 坐标、零新 npm 包（D2 的全部理由）。

## 边界与失败模式

| 情形 | 行为 | 码 |
|---|---|---|
| `kind` 缺失/非三值 | 400，`fieldErrors` 指明 `kind` | `VALIDATION_FAILED` |
| `content` 缺失/blank/超 8000 码点 | 400，`fieldErrors` 指明 `content` | `VALIDATION_FAILED` |
| body 含未登记键 | 400（全局字段白名单，判定先于业务校验） | `UNKNOWN_FIELD` |
| 输入送审 REJECTED | 400，**零生成调用**（桩 `chatCalls` 计数断言为 0） | `MODERATION_REJECTED` |
| 输入/输出送审 UNAVAILABLE（未配置或 5xx/超时） | **不回内容**，503 | `MODERATION_UNAVAILABLE`（新提升为 HTTP 码） |
| 输出送审 REJECTED（生成物被裁违规） | 400，**不回显任何生成内容**（回显即泄漏被裁文本） | `MODERATION_REJECTED`（与输入侧同码不同判词，与 ask 的 fail-closed 口径一致） |
| chat 未配置 / 供应商 5xx / 超时 | 502，**不降级不兜底**（assist 没有"不用 AI 也能给"的第二轨，兜底轨属 ask 专有不适用） | `LLM_UNAVAILABLE` |
| 模型回了非 JSON / 空数组（tags） | 200 `{tags:[]}`（诚实空），SHALL NOT 5xx、SHALL NOT 造标签 | — |
| 模型给的标签不在字典 | 该项丢弃，剩余照发；全丢则 `{tags:[]}` | — |
| 第 21 次/分钟 | 429 + `Retry-After`（专属桶） | `RATE_LIMITED` |
| 全局写预算先满（第 31 次任意写） | 429（filter 层，早于端点） | `RATE_LIMITED` |
| 对话侧：模型不回 `tool_calls` | **正常出口**，直接进流式生成，不降级不报错 | — |
| 对话侧：工具名未知 / 参数非法 | 工具返回错误 JSON 回灌模型，不 5xx、不进 `citations` | — |
| 对话侧：工具查到 0 条 | 回灌空数组 `[]`，由模型自己说"查不到"（SHALL NOT 服务端编造） | — |
| 对话侧：resolve 超预算 | 走既有 `BudgetExceeded → done{finishReason:"truncated"}` | — |
| 对话侧：工具查到 draft/offline 景点 | 不可见——工具走**与公开读同一条 published-only 条件**，越权查不存在的表现与公开读同形 | — |

# Spec Delta: qa（add-ai-writing-and-attraction-tools）

> 本能力的既有条款为 `- **Sx.y**：…` 散文式条目（判例：
> `archive/2026-12-28-expand-rag-knowledge-base/specs/qa/spec.md:3-4`），本 delta 沿用同一形状，
> 不引入 `#### Scenario:` 块。
> ADDED **R10**（对话工具调用查景点）。既有 R1–R9 零改动：R1 帧序与帧名、§3.2 定版帧 schema
> （含 `citations` 五字段、`done` 两字段）、R2 窗口口径、R3 检索与引用、R4 兜底双轨、R6 配额、
> R7 审核策略 **一律零改动**。零迁移、零新表、零新列、零新 SSE 帧名。

## ADDED Requirements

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

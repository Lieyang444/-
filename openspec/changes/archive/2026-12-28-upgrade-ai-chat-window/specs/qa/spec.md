# Spec Delta: qa（upgrade-ai-chat-window）

> 本能力的既有条款为 `- **Sx.y**：…` 散文式条目（`docs/spec-coverage-audit.md` §6 说明已登记该口径），
> 本 delta 沿用同一形状，不引入 `#### Scenario:` 块。

## ADDED Requirements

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

## MODIFIED Requirements

> 写与 `specs/qa/spec.md` 中**同名** Requirement 的修改后全文（整块替换）。相对原文的全部差异：
> R1 S1.1 的 `done` 帧增 `contextTruncated` 一字段；R2 追加 S2.6（窗口裁剪可见化）与 S2.7（会话删除）。
> 同轮需手工同步的非 Requirement 节：§3.2 帧 schema 的 `done` 行、§1 Out of Scope 中「对话删除」一项。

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

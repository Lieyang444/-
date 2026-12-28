# Proposal: upgrade-ai-chat-window

## Why（为什么现在做）

先纠正前提：**「AI 智能助手」不是待建功能，模块四早已落地生效**——`archive/2026-12-24-add-ai-assistant/`
→ `specs/qa` R1–R8，`docs/spec-coverage-audit.md` §9 实测 **34 条 S 条目 ✅34 / ❌0**，评测报告在
`docs/eval/`（format 30/30、ocr 60/60、multiturn 10/10、越界编造 0 条）。本轮诉求三条里后两条是既成事实：

- **SSE 流式输出**：`POST /api/v1/ask` 已按定版帧序 `meta → delta* → citations → done` 输出
  （`specs/qa` R1 S1.1 ＋ §3.2 帧 schema「字段固定，禁未知字段」），`AskController.java` +
  `AskStream.java` 实装，15s `: ping` 防断连，BFF `/api/bff/ask` 不缓冲透传，CI 断言首帧 ≤3000ms。
- **多轮上下文**：`specs/qa` R2 已定「隐式建档 ＋ Prompt 只带最近 10 条 ＋ 全量落库 ＋ 游标分页历史
  ＋ 改名 ＋ 归属 404」，多轮指代消解评测 10/10（`docs/eval/qa-multiturn.md`）。
- **聊天窗口**：`/ask` 已有会话侧栏（新建/改名/加载更多，`SessionHistory.tsx`）＋气泡列表＋流式气泡＋
  Markdown 渲染（`lib/markdown.ts` 先转义再解析，无 XSS 面）＋引用卡＋反馈＋拍照上传压缩。

所以本 change 只能是**把已有聊天窗补齐到可用**——下列 9 条逐条实测取证：

1. **A1 红线在 `/ask` 仍然破着**：`frontend/src/components/AskPanel.tsx:45` 写 `const [locale] = useState(detectLocale)`
   且**无 setter**——SSR 出 `en`、中文浏览器首帧 `zh` → React 重建子树连带丢事件，正是 `lib/copy.ts:6-11`
   记着的"表单点不动"机理；`SessionHistory` 同写法。同一口径 2026-12-28 刚在 `/profile` 治过
   （`archive/2026-12-28-polish-profile-page-ux/`，`changes/README.md` 已登记同写法还散在其余组件）。
2. **流式不跟随、读屏收不到**：全站 `grep -r "scrollIntoView\|aria-live" frontend/src` → **0 命中**。
   15s 预算内长答案在视口外增长，用户得手动滚；`role="status"` 只覆盖"思考中"那一行（`AskPanel.tsx:304`），
   正文增量对流屏完全是静默的。
3. **不能打断**：`abortRef` 只在卸载时 `abort()`（`AskPanel.tsx:66`），UI 无「停止」按钮——发错题后
   只能干等 15s 预算耗尽或把不要的答案看完。
4. **会话不可寻址**：`/ask/page.tsx` 是 8 行 RSC 壳，无 `searchParams`、无 `metadata`；选中会话只改
   React state（`selectSession`）→ 刷新 / 分享 / 浏览器回退一律回到空白新会话。
5. **上下文裁剪是静默的**：`chat_messages.truncated` 表达的是 **15s 时间预算截断**（对应
   `ask.banner.truncated`），而 R2 S2.2 的「10 条窗口丢弃更早轮次」在**协议与 UI 上零表达**——用户问
   "我们前面说的那个博物馆"而它已滑出窗口时，只能得到一次无解释的失败。
6. **会话只能改名不能删**：`ChatController.java` 只有 `POST /chat/images`、`GET /chat/sessions`、
   `GET /chat/sessions/{id}/messages`、`PATCH /chat/sessions/{id}`、`POST /chat/messages/{id}/feedback`，
   **无 DELETE**；`specs/qa` §1 明文把「对话删除」列在 Out of Scope。侧栏因此只增不减，越用越难用。
7. **一页三套样式**：`AskPanel` / `SessionHistory` 全内联 `style` ＋ 硬编码色（`#3c3c43`、`#f2f2f7`、
   `#b3261e`、`#8a5a00`、`#e5e5ea`），侧栏 `flex: "0 0 220px"` 固定、正文 `maxWidth: 680` 与全站
   `globals.css` 的 `main{max-width:40rem}` 互相打架，且**无任何窄屏断点**——手机上 220px 侧栏挤掉正文。
   与 `/profile` 刚治过的"一页两套设计系统"同一类病。
8. **时间戳被丢弃**：`ChatMessageRow.createdAt` 已回传（`lib/chat.ts:132-144`），但 `UiMsg`
   （`AskPanel.tsx:29-42`）没有该字段、气泡不渲染时间——多轮会话里定位不了"哪一条是什么时候问的"，
   反馈与线上排障都缺锚点。
9. **答案无复制、无输入侧约束**：长答案只能鼠标选中复制；`textarea` 无 `maxLength`，超 2000 码点要靠
   后端 400 `VALIDATION_FAILED`（S1.2）才知道，`validateQuestion` 只在提交前开关按钮。

## What Changes（改什么）

- **跟随与打断**：新消息与流式增量自动贴底；用户上翻即停跟随并出现「回到最新消息」。流式期间给
  「停止」按钮 → 客户端 `abort()`，已收文本落为一条 assistant 消息并标「已停止」，
  **不显示重试、不发 `ai_answer_shown`**（停止≠断流，S1.3 的"不自动重发"口径不变）。
- **会话可寻址、可清理**：`/ask?session=<id>` 深链（进入即载入、选中用 `router.replace` 同步、404 原地
  降级为提示）；新增 `DELETE /api/v1/chat/sessions/{id}`（204 幂等、非本人与不存在同形 404
  `SESSION_NOT_FOUND`）＋ BFF `DELETE` 1:1 登记 ＋ 侧栏二次确认删除。
- **上下文窗口可见化**：`done` 帧新增 `contextTruncated` 布尔（§3.2 帧 schema 同轮修订、双侧同改），
  前端在答案下挂一条常驻说明。**只暴露事实，不改 10 条窗口口径**。
- **样式收敛**：新建 `AskChat.module.css`（复用 `globals.css` `:root` token，零新依赖零新 token），
  `AskPanel` / `SessionHistory` 弃全部内联 `style` 与硬编码色；`.page` 以 class 特异性压过
  `main{max-width:40rem}`；≤840px 侧栏折叠为顶部横向会话条。
- **消息级细节**：每条气泡显示 `createdAt`（`<time dateTime>` ＋ 按 locale 格式化），答案给复制入口；
  `textarea` 加 `maxLength` 与字数口径；流式容器 `role="log"` + `aria-live="polite"`，播报只在稳定点
  （done/停止/错误）触发、节流 ≥1200ms。
- **A1 修复**：`AskPanel` / `SessionHistory` 首帧恒 `FALLBACK`、挂载后 `detectLocale()` 升级；
  `copy/{en,zh}.ts` 成对新增 9 键。
- **埋点**：追加 `ai_answer_stop`（`sessionId`、`charsShown`）到 `lib/track.ts` 白名单与
  `docs/tracking-events.md`。

## 非目标（明确不做什么）

- **不做摘要压缩、不动 10 条窗口口径**：`drafts/ai-assistant/spec.md` D10 一期裁决保留，要压缩须另立
  change 明确推翻 D10；本 change 只把"被裁剪"这件事变得可见。
- 不做跨会话长期记忆、对话导出、消息编辑/重新生成、语音/多模态输出（`specs/qa` §1 Out of Scope 原样）。
- 不做多实例分布式锁（`AskLocks`/`ragCaches` 为进程内，单实例是既有部署前提，D10）、不换向量索引
  （D3 裁决）、不改审核策略与配额（R7 fail-closed、R1 S1.6 的 10/min·100/day 一字不动）。
- 不加 `metadata` 页面标题——与 `/profile` 同案（标题口径与账户挂件入口文字需先定，已登记
  `changes/README.md` 后续项），避免夹带。
- 不新增顶层错误码、不改 `POST /api/v1/ask` 请求体、不改 RAG/兜底/TopicGate/Prompt（R3/R4/R8 零改动）、
  不改既有埋点事件语义。

## 影响面

- **受影响 specs/capability**：`specs/qa`（MODIFIED R1 S1.1 的 `done` 帧形状、MODIFIED R2 ＋新增
  S2.6/S2.7、ADDED R9 聊天窗；§3.2 帧 schema 与 §1 In/Out Scope 的「对话删除」行同轮手工同步——
  两处非 Requirement 节，归档时随 delta 一并改）。R3–R8 与其他能力零改动。
- **受影响代码**：后端 `qa/ChatController.java`、`qa/ChatHistoryService.java`、`qa/AskService.java`、
  `qa/AskStream.java`（`done` 帧装配 ＋ 窗口裁剪计数）；`contract/OpenApiContractTest.java`／
  `contract.snapshot.json`（＋1 operation）、`BT/qa/ChatHistoryTest.java`、`BT/qa/AskContractTest.java`。
  前端 `app/ask/page.tsx`、`components/AskPanel.tsx`、`components/SessionHistory.tsx`、
  `components/AskChat.module.css`（新建）、`lib/chat.ts`、`lib/ask.ts`（`done` 解析）、
  `lib/track.ts`、`lib/copy/{en,zh}.ts`、`app/api/bff/chat/[...path]/route.ts`（补 `DELETE`）；
  测试 `tests/chat.test.ts`、`tests/ask-sse.test.ts`、`tests/copy.test.ts`、`tests/chat-bff.test.ts`（新建）。
- **零迁移**：会话删除走应用层两条 DELETE（`chat_messages` → `chat_sessions`，§3.1 已声明
  「外键均 RESTRICT，删除走应用层」），不加软删位、不动 V7 表形。
- **风险与回滚**：风险集中在 ① SSE 帧 schema 是定版契约（禁未知字段）→ 必须双侧同轮改，否则老前端
  遇到新字段的行为不可依赖，靠 `AskContractTest` + `tests/ask-sse.test.ts` 双向咬；② 停止生成的
  客户端 abort 与服务端冲刷落库并存（服务端仍按自身预算落库，前端不重发）→ 以 R9 措辞钉死"停止是
  本地事实"；③ 深链改动会碰 `selectSession` 的并发/卸载路径。回滚＝revert 本 change 前端与两个后端
  文件 ＋ 契约快照重生成；词典新增键为纯增量（零删键）。

## 批准

- [x] 用户于 2026-12-28 批准（原话「批准并实现」），含两处需定调项：新增
      `DELETE /api/v1/chat/sessions/{id}`（推翻 §1 Out of Scope 的「对话删除」半项）与
      `done` 帧加 `contextTruncated`（定版契约双侧同轮改）。实现自 tasks 1.1 起。

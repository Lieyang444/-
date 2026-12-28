# Design: upgrade-ai-chat-window

## 0. 前置取证结论（成文于提案期，代码为准）

- **客户端 abort 不阻断服务端落库**：`AskStream.java:16` 明文「客户端断开（IOException）后静默吞掉」，
  `send` 的 `IOException` 在 `:81` 被吞；落库发生在生成循环之后的 `AskService.persistAndLog/persistCut/persistFailure`
  （`:301/:308/:317/:325`），与写出是否成功无关。→ R9 S9.2「停止只改前端呈现、服务端按既有路径落库、
  前端不重发」成立，无需服务端取消端点。
- **加 `done` 字段向后兼容**：接收侧两处都是**投影式**而非严格式——`lib/ask.ts:61-87` 的 `narrowFrame`
  只校验期望键的存在与类型、把额外键直接丢掉（`case "done"` 只回 `{event, finishReason}`），
  `lib/chat.ts:92-117` 的 `dispatch` 是 `switch (f.event)` 按事件分派。§3.2 的「字段固定，禁未知字段」
  是**发送侧**纪律而非接收侧拒绝逻辑。
  → 新前端读旧流（无该字段）得 `false`、旧前端读新流（多一字段）不报错也不掉帧，可安全双侧同轮换契约。

## 1. 决策表

| # | 决策点 | 取定 | 理由与代价 |
|---|---|---|---|
| D1 | 「停止生成」是否要服务端配合 | **纯客户端**：`abort()` ＋ 本地 stopped 态 | SSE 单向；服务端已在冲刷/落库路径上且吞 IOException（§0）。做真取消要引入跨请求状态，而 `AskLocks` 是进程内（D10 单实例前提），成本与收益不匹配。代价：服务端仍会跑完并落库（可能多耗一次生成）——与既有 15s 预算路径同形，不新增失败模式。停止**不等于**断流：不显 `ask.streamInterrupted`、不给重试、不发 `ai_answer_shown`。 |
| D2 | 上下文裁剪如何可见 | **`done` 帧加 `contextTruncated` 布尔**（服务端装配窗口时算丢弃条数） | 备选①前端按"已加载历史条数"推算 → 新会话首问前端一条历史都没拉，必漏报；且前端不知道服务端真实装配口径（图片以 vision 文代替也占一条）。备选②落库新列 → 要 V26 加列且历史重放无新信息（老答案不需要重新提示）。代价：§3.2 定版 schema 同轮改 + `AskContractTest`/`ask-sse.test.ts` 双侧换契约（§0 已证兼容）。 |
| D3 | 会话删除的实现层 | **应用层单事务两条 DELETE**（先 `chat_messages` 后 `chat_sessions`），零迁移 | §3.1 已声明「外键均 RESTRICT，删除走应用层」；`ChatHistoryService` 已在事务内做归属判定。`chat_images` 不级联——R5 S5.2 的 TTL 清扫已定「失去引用的过期行整行删除」，消息删除只是让那些行提前变成孤儿；`ai_query_log` 保留为观测事实（业务生命周期与观测解耦）。 |
| D4 | 硬删还是软删 | **硬删** | 两表均无 `deletedAt`；加软删位要 V26 ＋给 messages/sessions 全部读面加谓词，还要处理"软删会话的 messages 读 404"。本面唯一诉求是清掉侧栏噪音与隐私删除，需要真删净。回收站类需求另立。 |
| D5 | 会话寻址用 query 还是路径段 | **`/ask?session=<id>`** | `/ask/page.tsx` 现有 RSC 壳与 `force-dynamic` 零改动；只需在 `selectSession`/新建路径上补一次 `router.replace`；404 与非本人可原地降级为提示＋清参数，不需新增路由文件或重定向。`/ask/[id]` 会把未登录、坏 id、SSR 取会话三件事塞进 RSC，与既有"会话裁决落客户端"的判例（`specs/auth` R10：Cookie `Path` 只覆盖 `/api/bff*`）冲突。 |
| D6 | 跟随滚动的实现 | **贴底判据（≤80px）纯函数 + 「回到最新消息」**，不做虚拟列表 | 判据收进 `lib/chat.ts` 才能进 vitest（本仓无组件渲染测试设施，判例 `polish-profile-page-ux` design）。历史每页 20 条游标加载已封顶渲染量，虚拟列表属过度设计。 |
| D7 | 流式播报策略 | **`role="log"`+`aria-live="polite"`，只在稳定点播整条、节流 ≥1200ms** | 逐 `delta` 播报会让读屏被每帧打断，实际等于听不到答案；只在 done/停止/错误播一次，配合 `aria-busy` 表达"正在生成"。 |
| D8 | 样式落点 | **新建 `AskChat.module.css`，`.page` 用 class 特异性压过 `main{max-width:40rem}`** | 判例：`UserModule.module.css` 的 `.page`（2026-12-28 `polish-profile-page-ux`）。用元素选择器改 `globals.css` 会全站改宽度，影响面失控；class 只作用本页。令牌口径按判例走：`globals.css` 的 `:root` 实为只有 `color-scheme`，色板在模块自己的容器类上就地声明（`.page`），零新依赖、零全站改动。 |
| D9 | 页面 `metadata` 标题 | **不做** | 与 `/profile` 同案：标题口径与账户挂件入口文字需先定，已登记 `changes/README.md` 后续项。混进本 change 会让"聊天窗升级"的 diff 混入文案口径裁决。 |

## 2. 形状（新增/变更的接口面）

```ts
// lib/chat.ts —— 可测层新增纯函数
export function shouldFollowScroll(
  s: { scrollTop: number; scrollHeight: number; clientHeight: number }, threshold?: number,
): boolean;                      // 贴底（默认 80px）→ true，应跟随
export function formatChatTime(iso: string, locale: string): string;

// lib/chat.ts —— AskOutcome.done 加一字段（AskFrame.done 同步）
export type AskOutcome =
  | { kind: "done"; finishReason: string; contextTruncated: boolean }
  | /* 其余分支不变 */ …;

// lib/chat.ts —— 会话删除（写面，走 apiFetch → /api/bff/chat/**）
export function deleteSession(id: string): Promise<void>;   // 204 空体；404 → ApiError(SESSION_NOT_FOUND)
```

```java
// qa/ChatController.java —— 唯一新增端点
@DeleteMapping("/api/v1/chat/sessions/{id}")
@ResponseStatus(HttpStatus.NO_CONTENT)   // 204 无体：白名单测试零改动
```

SSE `done` 帧（§3.2 同轮换）：`data: {"event":"done","finishReason":"answered","contextTruncated":false}`

## 3. 影响半径的自证

- 后端改动面：`ChatController`（＋1 handler）、`ChatHistoryService`（＋delete）、`AskService`
  （装配窗口处计数并透传给 `done`）、`AskStream`（`done` 帧多一字段）。**顶层错误码零新增**
  （复用 `SESSION_NOT_FOUND`）、**限流桶零新增**、**迁移零**。
- 契约门：快照 ＋1 operation（`DELETE /api/v1/chat/sessions/{id}`，申报 `{204,404}`）；
  `ResponseShapeWhitelistTest` 预期零改动（204 无体）。快照按结构化差集核对，不肉眼扫 diff。
- 前端：不新增路由文件、不新增依赖、`/ask` 仍是 `ƒ` 动态页；埋点只追加 `ai_answer_stop`，
  既有 4 个 `ai_*` 事件语义不变。

# Tasks: upgrade-ai-chat-window

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 验证一律走轻量手段（`harness/guardrails.md`：不自动跑浏览器 E2E，视觉与交互留用户手工走查）。

## 0. 前置取证（不改代码）

- [x] 0.1 取证「客户端 abort 后服务端做什么」：`AskStream.java:16/:81` 吞 IOException，落库在生成循环
      之后的 `AskService.persistAndLog/persistCut/persistFailure`（`:301/:308/:317/:325`）——与写出成败
      无关，S9.2「停止只改前端呈现」成立，无需服务端取消端点。结论已固化进 `design.md` §0
- [x] 0.2 取证 `lib/chat.ts:92-117` `dispatch` 为 `switch (f.event)`，未知字段自然忽略（§3.2
      「禁未知字段」是发送侧纪律）→ 新前端读旧流得 `false`、旧前端读新流不报错，可双侧同轮换契约；
      实现期仍以 `tests/ask-sse.test.ts` 三帧用例钉住（1.3）

## 1. 纯函数与词典（可测层）

- [x] 1.1 `lib/chat.ts` 增 `shouldFollowScroll({scrollTop, scrollHeight, clientHeight}, threshold=80) → boolean`
      与 `formatChatTime(iso, locale) → string` — 验证：`tests/chat.test.ts` 先写失败用例
      （贴底/距底 81px/内容未超视口三种输入；`zh`/`en` 两种 locale）再实现
- [x] 1.2 `copy/{en,zh}.ts` 成对新增 9 键：`ask.stop`、`ask.banner.stopped`、`ask.scrollToBottom`、
      `ask.contextWindow`、`ask.copy`、`ask.copied`、`ask.history.delete`、`ask.history.deleteConfirm`、
      `ask.history.deleteFailed` — 验证：`npx vitest run tests/copy.test.ts`（键集全等）
- [x] 1.3 `lib/ask.ts` 的 `AskFrame`/`narrowFrame` 加 `done.contextTruncated`（缺字段或非布尔 → `false`），
      `lib/chat.ts` 的 `AskOutcome.done` 与 `dispatch` 同轮透传 — 验证：`tests/ask-sse.test.ts`
      三种帧（true / false / 缺字段）＋ 一帧带未知多余键仍不丢 `done`
- [x] 1.4 `lib/track.ts` 白名单追加 `ai_answer_stop`，`docs/tracking-events.md` 补一行（口径：
      仅用户主动停止时发，断流不发） — 验证：`npm run typecheck` + 文档行存在

## 2. 聊天窗（前端）

- [x] 2.1 `AskPanel` / `SessionHistory` locale 改为首帧恒 `FALLBACK`、挂载后 `detectLocale()` 升级
      （A1；照 `polish-profile-page-ux` 判例写法） — 验证：`npm run typecheck`
- [x] 2.2 滚动跟随：消息区容器 ref ＋ 1.1 判据；上翻停跟随、显示「回到最新消息」、点击恢复
      — 验证：`npm run typecheck`（判据本身由 1.1 单测覆盖）
- [x] 2.3 停止生成：流式期「停止」→ `abortRef.current.abort()`；已收文本落为一条 assistant 消息
      ＋ `ask.banner.stopped`，无重试、无 `ai_answer_shown`，发 `ai_answer_stop`
      — 验证：`npm run typecheck` + `tests/chat.test.ts` 纯函数侧（若把"停止后如何组装消息"收进纯函数）
- [x] 2.4 可达性与消息细节：消息区 `role="log"`+`aria-live="polite"`＋稳定点播报（节流 ≥1200ms）；
      每条气泡 `<time dateTime>` 显示时间；assistant 答案复制入口；`textarea maxLength={2000}`
      — 验证：`npm run typecheck` + `grep -c "aria-live\|<time"` 计数留档
- [x] 2.5 [no-test：纯样式] 新建 `components/AskChat.module.css`，`AskPanel`/`SessionHistory` 弃全部
      内联 `style` 与硬编码色，改用 `:root` 令牌；`.page` 以 class 特异性压过 `globals.css` 的
      `main{max-width:40rem}`；≤840px 侧栏折叠为顶部横向条 — 验证：`sh scripts/check.sh` +
      `grep -c "style={{" 两文件应为 0`

## 3. 会话寻址与删除（前后端）

- [x] 3.1 后端 `DELETE /api/v1/chat/sessions/{id}` → 204；`ChatHistoryService.delete` 单事务先删
      `chat_messages` 再删 `chat_sessions`；非本人/不存在同形 404 `SESSION_NOT_FOUND`；
      `chat_images`/`ai_query_log` 零级联 — 验证：`BT/qa/ChatHistoryTest` 先红后绿
      （含重复删除 404、第三人 404、删后 messages 404、两表行数归零而 `ai_query_log` 行保留）
- [x] 3.2 契约门：`contract.snapshot.json` 重生成（＋1 operation），按结构化差集核对
      paths/ops 增删与既有状态码变化；204 无体 → `ResponseShapeWhitelistTest` 预期零改动 —
      验证：`mvn -B test -Dtest=OpenApiContractSnapshotTest+ResponseShapeWhitelistTest`
- [x] 3.3 BFF 1:1：`app/api/bff/chat/[...path]/route.ts` 补 `DELETE`（`auth: true, write: true`）
      — 验证：`tests/chat-bff.test.ts`（新建）先红后绿：匿名 401、缺 `x-bff-client` 403、透传 204/404
- [x] 3.4 侧栏删除：`SessionHistory` 行内删除 ＋ 二次确认（`ask.history.deleteConfirm`）＋ 失败提示；
      删当前会话后清 `?session` 回新会话 — 验证：`npm run typecheck`
- [x] 3.5 深链：`/ask?session=<id>` 进入即载入、选中/新建 `router.replace` 同步、404 原地提示并清参数
      — 验证：`npm run typecheck` + `npm run build` 通过（`/ask` 仍为 `ƒ`）

## 4. 上下文可见化（协议侧）

- [x] 4.1 后端装配 Prompt 时计丢弃条数，`done` 帧带 `contextTruncated` — 验证：`BT/qa/AskContractTest`
      /`AskFlowTest` 先红后绿（新会话首问 `false`、第 12 条起 `true`）
- [x] 4.2 前端渲染常驻提示（`ask.contextWindow`），仅在该标志为真时出现 — 验证：`npm run typecheck`
- [x] 4.3 手工同步 `specs/qa`（归档时随 delta 一并改）：§3.2 帧 schema 的 `done` 行加字段、
      §1 Out of Scope 把「对话删除」移除并保留「导出」 — 验证：`[no-test：纯文档]` `grep` 复核
      （`done` 行现为 `"contextTruncated":false`；Out of Scope 仅剩「对话导出」）

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（`RESULT: PASS`：`mvn test` + `tsc --noEmit` + `vitest`）；
      另跑 `npm run build` 确认 `/ask` 编译（`next build` 若顺带改写 `frontend/next-env.d.ts` 则 `git restore`）
      — 实测：`RESULT: PASS`（backend **494 tests / 0 failures / 5 skipped**、tsc 无输出、vitest **305 passed**）；
      `npm run build` 列 `/ask` 为 `ƒ`，改写掉的 `next-env.d.ts` 已 `git restore`
- [x] 9.2 轻量活体探针（`:8090`/`:3000`，用完即停，测试数据清净）：SSE 帧抓到 `contextTruncated`、
      删除会话 204 → 重删 404 → messages 404、`/ask?session=` SSR 200
      — 实测：`done` 帧 `{"contextTruncated":false,"finishReason":"fallback","event":"done"}`（dev 库
      `doc_embeddings` 为空 ⇒ 走兜底轨，`true` 一侧由 `AskContractTest` 真库钉死）；删 204 → 重删
      `404 SESSION_NOT_FOUND` → messages `404 SESSION_NOT_FOUND`；带 `x-bff-client: 1` 经 `:3000` BFF
      删除同样 204（缺该头 403 `BFF_CLIENT_REQUIRED` 亦实证）；`/ask?session=<id>` SSR 200。
      探针用 `:8099` 一次性 OpenAI 兼容桩 + `:8090`/`:3000` 全部用完即停，探针账号与其会话/消息/
      `ai_query_log`/`refresh_tokens` 行已删净
- [x] 9.3 按 `skills/requesting-code-review/` 自检 diff（重点：帧 schema 双侧同改、无新增顶层错误码、
      无内联 style 残留、词典无缺键）— 帧字段两侧同改（`AskStream.done` ↔ `lib/ask.ts` 投影 + 缺省 false）；
      零新增顶层错误码（复用 `SESSION_NOT_FOUND`，`contract.snapshot.json` 仅 +59 行的 delete operation）；
      两组件 `style={{` 计数 0；词典 en/zh 各 +9 键由 `tests/copy.test.ts` 键集恒等门把住。
      修一处自检发现：`AskService.lastWindow` 的 S2.2 javadoc 被新 `Window` record 顶成错位注释，已归位
- [x] 9.4 归档：delta 合入 `openspec/specs/qa/spec.md`（含 §3.2/§1 手工同步），目录移入
      `archive/YYYY-MM-DD-upgrade-ai-chat-window/`，`changes/README.md` 与 `specs/README.md` 同轮登记
      — 合入项：ADDED R9（S9.1–S9.4）＋ MODIFIED R1 S1.1／R2 S2.6、S2.7 整块替换 ＋ §3.2 `done` 行
      ＋ §1 Out of Scope ＋ §3.3 404 行补 S2.7 场景 ＋ §3.4 埋点补 `ai_answer_stop` ＋ 验收新增聊天窗一条

# Proposal: close-audit-gaps-2026-12-29

## Why（为什么现在做）

`docs/spec-coverage-audit.md`（2026-12-29 全量重审 · 12 能力 801 条）只剩 4 条 ❌，全部是"实现与规格互相
矛盾"或"规格自相矛盾"，不是功能缺失。留着有三笔实打实的债：

1. `articles` S9.6 与 `guides` S7.3 属**代码没做到自己 spec 写明的话**：前者 ai-assist 专属桶键形与
   `specs/articles` 及 `RateLimitConfig` 注释都不符（实现传裸 `sub`，两处都写 `u:<sub>`）；后者死信 error
   日志在任何日志文本里都查不到 traceId（MDC 只 put/remove，值从未出现在发射面）。
2. `search` S2.2 属**规格自身算错**：例子写「4 码点（3 个二元组）命中 2 个 ⇒ `keywordScore = 2/3 < 0.5`」，
   而 2/3 ≈ 0.667 明显 ≥ 门槛 0.5；实现与既有测试钉的是「命中 1 个 ⇒ 1/3」。这种算例留着会把下一个实现者
   引向"提高门槛"的错误修法。
3. `users` S4.3 属**规格落后于既定实现**：R4 正文自己写「`code` 有专用键用专用键，否则 `form.err.field`」，
   同一 Requirement 的 S4.3 却要求空昵称也给 `form.err.field`，与 `publicProfileFieldErrors`（空必填给
   `form.err.required`，`polish-profile-page-ux` 2.3 的既定行为）冲突。

审计基线不干净，下一次逐条核对就得先花力气分辨"这条 ❌ 是真没做，还是 spec 写错了"。

## What Changes（改什么）

- ai-assist 专属限流桶键形对齐规格：`qa/AssistService` 的 `tryAcquire` 传 `"u:" + userId`
  （`specs/articles` R9 S9.6 与 `RateLimitConfig` 注释都不动，改完两者同时为真）。
- 索引死信 error 日志**消息内**带 traceId：`guides/index/IndexConsumer` 的 dead-letter 那条 `log.error`
  补 `traceId={}`（取 `MDC.get("traceId")`），使 S7.3「error 日志含 MDC traceId」可被自动化测试观测。
- `specs/search` R2 S2.2 算例改为「命中其中 1 个二元组 ⇒ `keywordScore = 1/3 < 0.5`」（实现与测试不动）。
- `specs/users` R4 S4.3 THEN 改为按事实分派：空昵称 `form.err.required`、超长简介与 `http://` 头像 URL
  各 `form.err.field`（实现与词典键不动）。
- `docs/spec-coverage-audit.md` 四条 ❌ 翻 ✅（锚点、节内 COUNT 行、文首统计与 ❌ 表同步）。

## 非目标（明确不做什么）

- **不统一其余裸 `sub` 桶键**：`qa/AskService.java:146`、`auth/AuthController.java:189`、
  `auth/JwtAuthFilter.java:55` 三处的 spec 都未规定键形（不构成矛盾），本 change 只在"已知漂移"登记，不动手。
- **不改全站日志格式**：不给 `application.yml` 加 `logging.pattern.console`（那会改所有日志行的形状，且
  控制台渲染是 Spring Boot 自身契约、CI 里断不到）。
- **不动检索门槛与融合口径**：`KEYWORD_MIN`、R3 融合、`matchedBy` 判定一律不动。
- **不动前端表单文案区分**：不删 `form.err.required` 分支（删了就丢掉"必填"与"格式不对"两种事实的区分）。
- 不新增错误码、不改端点形状 ⇒ OpenAPI 契约快照零变化。

## 影响面

- 受影响 specs/capability：
  - `specs/search` R2（MODIFIED，仅 S2.2 算例数字与文字）
  - `specs/users` R4（MODIFIED，仅 S4.3 THEN 的字段级键分派）
  - `specs/articles` R9 S9.6 与 `specs/guides` R7 S7.3：**spec 不改**，是实现向规格对齐
- 受影响代码/系统：
  - `backend/src/main/java/com/myfirstproject/backend/qa/AssistService.java`（1 行 + 注释）
  - `backend/src/main/java/com/myfirstproject/backend/guides/index/IndexConsumer.java`（1 行日志）
  - 测试：`backend/src/test/java/com/myfirstproject/backend/qa/AssistContractTest.java`、
    `backend/src/test/java/com/myfirstproject/backend/guides/index/IndexPipelineTest.java`（或新增
    `BT/guides/index/DeadLetterLogTest.java`，取实现时更顺手者并在 tasks 里定名）
  - `docs/spec-coverage-audit.md`（4 行翻绿 + 统计/勘误表口径）
- 风险与回滚：
  - 键形变更只改桶内键字符串，不改阈值/响应/头；桶本就独立 ⇒ 用户可观测行为不变。唯一新断言是"以
    `u:<sub>` 打满 20 次后 assist 429"。回滚 = 还原一行。
  - 日志行加字段只影响文本；若有日志解析器按整行前缀匹配需知会（本仓无此类解析器）。回滚 = 还原一行。
  - 两条 spec 文本修订若被判"改错了方向"，回滚 = 还原 spec 两行并按反向口径另开 change（代码零改动）。

## 已知漂移登记（本 change 不动手）

- 裸 `sub` 桶键三处：`AskService.java:146`（`ask-per-min`）、`AuthController.java:189`（`email-send`，
  其 `RateLimitConfig` 注释即写「键=userId」，与代码一致）、`JwtAuthFilter.java:55`（过滤器内全局桶）。
- 全站日志文本仍不含 `%X{traceId}`（本 change 只保证死信那条 error 消息内可见 traceId）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-29，四点定调见各条 ❌；提交口径：两笔）

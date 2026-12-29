# Tasks: close-audit-gaps-2026-12-29

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 单测命令统一：`mvn -q -B -f backend/pom.xml -Dtest=<类名> test`（输出含 NUL，管道 `| tr -d '\000'`）。

## 1. articles R9 S9.6 —— ai-assist 专属桶键形（代码向 spec 对齐）

- [x] 1.1 RED：在 `backend/src/test/java/com/myfirstproject/backend/qa/AssistContractTest.java` 新增
      `s9_6_bucketKeyIsUserPrefixed_reachesLimitViaPrefixedKey`——注册后 autowire
      `@Qualifier("aiAssistLimiter")` 的桶，用 `tryAcquire("u:" + userId)` 连打 20 次打满，再调 `assist(...)`
      断言 429 `RATE_LIMITED`。— 验证：该用例**红**（现实现传裸 `sub`，打满 `u:` 键不影响裸键，仍得 200）。
- [x] 1.2 GREEN：`backend/src/main/java/com/myfirstproject/backend/qa/AssistService.java:70` 改为
      `aiAssistLimiter.tryAcquire("u:" + userId)`，并把 :68 注释补一句"键 `u:<sub>`（articles S9.6）"。
      — 验证：1.1 用例转绿；`-Dtest=AssistContractTest test` 全类绿（既有 20 次真实调用那条仍绿）。

## 2. guides R7 S7.3 —— 死信 error 日志消息内可见 traceId

- [x] 2.1 RED：在 `backend/src/test/java/com/myfirstproject/backend/guides/index/IndexPipelineTest.java`
      的 `// ---- S7.3 ----` 段内新增 `s7_3_deadLetterErrorLog_carriesTraceId`：挂 logback
      `ListAppender<ILoggingEvent>` 到 `(ch.qos.logback.classic.Logger)
      LoggerFactory.getLogger(IndexConsumer.class)`（`finally` 里 `stop()` + `detachAppender()`），
      复用 `publishedGuide()` / `setEmbedProps()` / `FAIL_MODE` 连打 6 次 `drainBatch()` 使该
      outbox 行进入 `FAILED`，再从 appender 取 ERROR 事件，断言存在一条 formatted message 匹配
      `traceId=([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})`。
      — 验证：该用例**红**（现死信日志 `IndexConsumer.java:148-149` 只有
      `attempts/sourceType/sourceId/outboxId/err` 五字段，消息文本里查不到 traceId）。
- [x] 2.2 GREEN：`IndexConsumer.java:148-149` 的死信 `log.error` 追加 ` traceId={}` 与实参
      `MDC.get("traceId")`（`MDC.remove` 在 :157 的 `finally`，仍在同一调用栈内，取值有效）。
      — 验证：2.1 用例转绿；`-Dtest=IndexPipelineTest test` 全类绿（既有 S7.3 退避/死信那条不受影响）。

## 3. spec deltas 就地合入（实现与测试零改动）

- [x] 3.1 [no-test] `openspec/specs/search/spec.md` R2 的 S2.2：WHEN 改「chunk 仅命中其中 **1 个**
      二元组」、THEN 改「`keywordScore = 1/3 < 0.5`」（与 `SearchService.java:274-294`
      `total = max(2, qcps.length - 1)` 及 `SearchServiceKeywordTest.partialBelowHalf` 钉住的事实一致）。
      同一份改动以 `## MODIFIED Requirements` + 同名 `### Requirement: R2 混合检索两条腿` **整块**
      落在 `changes/close-audit-gaps-2026-12-29/specs/search/spec.md`。
      — 验证：新 delta 的 Requirement 标题与正文标题逐字同名；`grep -n "2/3" openspec/specs/search/spec.md` 无命中。
- [x] 3.2 [no-test] `openspec/specs/users/spec.md` R4 的 S4.3 THEN：三处文案键改为按事实分派——
      空昵称 `form.err.required`、301 码点简介与 `http://` 头像 URL 各 `form.err.field`（三者均
      `aria-invalid="true"`、不发 PATCH），消除与同 Requirement 正文「`code` 有专用键用专用键」的自相矛盾。
      同一份改动以 MODIFIED 整块落在 `changes/close-audit-gaps-2026-12-29/specs/users/spec.md`。
      — 验证：`frontend/src/lib/userModule.ts:163` 与 `frontend/tests/user-module.test.ts:59` 不改仍绿
      （`npx vitest run tests/user-module.test.ts`）。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（末行 `RESULT: PASS`），展示真实输出。
- [x] 9.2 按 `skills/requesting-code-review/` 自检 `git diff`（改动行数应与 proposal 影响面一致，无顺手改）。
- [x] 9.3 `docs/spec-coverage-audit.md`：4 条 ❌ 改 ✅（articles S9.6 / guides S7.3 / search S2.2 /
      users S4.3），同步锚点、节内 `COUNT` 行、文首统计（801／✅801／❌0）与 ❌ 表；重跑锚点与
      COUNT 机械复核脚本口径，确认逐节条数不变（本 change 不改条目数）。
- [x] 9.4 归档：`git mv openspec/changes/close-audit-gaps-2026-12-29 openspec/changes/archive/2026-12-29-close-audit-gaps-2026-12-29`，
      复跑 `sh scripts/check.sh` 回到"无进行中 change"仍 PASS。
- [x] 9.5 提交（两笔，顺序固定）：
      ① `docs: spec↔code 全量重审（12 能力 801 条）` — 仅 `docs/spec-coverage-audit.md` 的重审刷新，
      属上一轮交付、当前仍在工作树未提交；
      ② `fix: 清零审计 4 条缺口（assist 桶键形 / 死信日志 traceId / search 与 users spec 算例）` —
      本 change 的代码+测试+spec 合入+归档+审计文档翻绿。
      若用户要求合成一笔或另有提交口径，以用户指示为准。

# Tasks: add-summary-and-inline-writing-hints

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。每项隐含"先写失败测试再实现"（TDD）。
> 命令面：单跑类 `cd backend && mvn -o -B test -Dtest='A,B'`（如需 `-Djacoco.skip=true` 属
> `harness/guardrails.md`「跳过检查」项——只用于定位单跑，收尾门必须带 jacoco 跑全量）；
> 前端单跑 `cd frontend && npx vitest run tests/x.test.ts`；统一门 `sh scripts/check.sh`。
> 完成即在本文件该项下追加"完成实录"（先红原文 + 绿数值），与既有 change 同判例。

## 1. 后端：第四 kind `summary`（TDD）

- [x] 1.1 先写失败测试（`BT/qa/AssistContractTest.java` 追加 4 例，对应 delta 的 S9.2/S9.3/S9.4/S9.5 摘要面）：
  ① `kind=summary` 200 且键集恰 `{kind,summary}`；② `kind:"summary"` 现在**合法** ⇒ 原 S9.3 用例里
  `summarize` 反例改钉为 `kind:"tone"`，并断言 `fieldErrors[].message` 逐一点名四个取值含 `summary`；
  ③ 摘要生成物 >200 码点 ⇒ 502 `LLM_UNAVAILABLE` 且响应体不含生成片段（禁"截断代替 502"）；
  ④ 摘要生成物送审被拒 ⇒ 400 `MODERATION_REJECTED` 且不回显摘要（证明 `summary` 进 `suggestionText` 取样面）。
  — 验证：`cd backend && mvn -o -B test -Dtest='AssistContractTest'` **必须先红**（现值域三值 ⇒ ①③④ 得 400）
  - 先红实测：`mvn -o -B test -Dtest=AssistContractTest -Djacoco.skip=true` → `Tests run: 24, Failures: 6, Errors: 0`。
    六条红态逐条对得上"功能不存在"而非笔误：`s9_2_eachKindHasItsOwnExactResponseShape` 与
    `s9_7_fourSuccessfulCalls_leaveEveryTableUntouched` 均在摘要那一腿 `expected: 200 but was: 400`；
    `s9_3_kindOutsideFourValues…` 红在 `"Must be one of: title, tags, polish."` 缺 `summary`；
    `s9_5_generatedOutputRejected…forAllFourKinds` 与新增的 `s9_3_summaryWithBlankOrOverLongContent…`
    红在 `expected: "content"/"MODERATION_REJECTED" but was: "kind"/"VALIDATION_FAILED"`（值域先拦）。
    自查纠正：`s9_4_summaryOverLimit…` 首跑红因是我自己的算术笔误（`LEAK-SUMMARY-` 前缀 13 字符按 12 记，
    208 写成 207），改测试后仍是同一条 502 断言——不构成"先于测试写生产代码"。
    顺带补两例不在 4 例清单内、但 delta S9.3 末句要求的 `kind` 缺失/`null` 同判：该例首跑即绿
    （既有实现已把 `text(missing)` 归一成 `""` 后拦在 kind），属既有行为的登记性钉，非新功能。
- [x] 1.2 实现 `B/qa/AssistService.java`：`KINDS` 加 `summary`、kind 校验文案同步四值、`systemPrompt`
  摘要支（"ONLY the summary text, same language, ≤200 characters, add no facts"）、
  新增 `SUMMARY_MAX_CODEPOINTS=200` + `summaryData(...)`（全超限 ⇒ 502，不截断）、
  `suggestionText(...)` 覆盖 `summary` 键。流水线六步次序与桶零改动。
  — 验证：1.1 四例转绿；`AssistContractTest` 全类绿
  - 落地后：`Tests run: 24, Failures: 0, Errors: 0, Skipped: 0`（同一命令、同一 `-Djacoco.skip=true`，
    收尾门按 1.4 带 jacoco 复跑）。日志侧证：`ai_assist kind=summary …` 与
    `ai_assist unusable output: summary output exceeds 200 codepoints` 各出现一次。
  - 实现期发现（写成注释留在代码里，不靠提交信息承载）：`suggestionText` 若漏掉 `summary` 分支，
    `data.get("content")` 返回 `null` 会被 `String.valueOf` 变成字符串 `"null"` 送去审核——审核放行，
    于是那一 kind 拿到免审通行证。红态 `expected: "MODERATION_REJECTED" but was: "VALIDATION_FAILED"`
    只证明"没走到审核"，证明不了这条陷阱，故把陷阱本身写进该方法的 Javadoc。
  - 附带两处口径同步（同一条腿的必要部分，非顺手重构）：kind 错误文案改由 `KINDS` 现拼，值域再扩
    不会出现"提示只列三个合法值"；`userPrompt` 的"带 title"支从 `tags` 扩到 `tags|summary`，
    否则 design 请求例里的 `title` 会被静默丢弃。
- [x] 1.3 契约面：`BT/contract/ResponseShapeWhitelistTest.java` 加摘要键集钉（恰 `{kind,summary}`）；
  重生成快照 `cd backend && mvn -o -B test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true`
  并按 `specs/api-contract` R3 人工审阅 diff（预期只有 `kind` 描述/枚举取值变化，端点与状态码零增减）。
  — 验证：快照 diff 逐行过目后确认；`OpenApiContractSnapshotTest` 绿
  - 键集钉：`assistResponsesExposeExactlyWhitelistedKeysPerKind` 加摘要腿（恰 `{kind,summary}` 两键 +
    `summary` 非空白），类 Javadoc 与 `@DisplayName` 的"三 kind"同步为四 kind；
    `ToolChatClientTest` 类 Javadoc 的"assist 三面"同步为四面（同一处事实，不留半旧描述）。
  - 快照 diff 实测**恰 2 行**：`/api/v1/ai/assist` 的 `description`（补四值取值域 + 四套键集 +
    "summary 无豁免"）与 `summary`（`（标题/标签/润色）`→`（标题/标签/润色/摘要）`）；
    `paths=83 operations=110` 不变，无端点/状态码/schema 结构变化。
  - 与 1.3 预期的小偏差（登记，不改结论）：本端点以 `String` 原文读体、无请求 DTO，`kind` 在 OpenAPI 里
    本来就是 `type: string` 而无 `enum`，所以快照变化是 `@Operation` 的**散文**而非枚举取值。
    值域的强约束面在契约测试（1.1 的 `s9_3_kindOutsideFourValues…` 断言文案含四个值），不在 schema。
  - 绿数值：`mvn -o -B test -Dtest=ResponseShapeWhitelistTest,OpenApiContractSnapshotTest`
    → `Tests run: 23, Failures: 0, Errors: 0`（21 + 2）。
    注意 Maven 多类分隔符是逗号，`-Dtest='A+B'` 直接 BUILD FAILURE。
- [ ] 1.4 后端段全量：`cd backend && mvn -o -B test`（带 jacoco，覆盖率地板 LINE≥0.90 只升不降 ⇒
  摘要支必须被 1.1 的用例真正走到）
  — 验证：0 failures / 0 errors，jacoco 不跌破

## 2. 前端：写作过程提示层（零模型调用，TDD）

- [ ] 2.1 先写失败测试 `FT/writing-hints.test.ts`：S10.2 的五种输入逐项断言（含"无问题 ⇒ 空数组"）、
  阈值边界成对钉（119/120 与 121 码点、800/801 码点单块、5/6 个标签）、条数 ≤4、`warn` 先于 `info`、
  同输入两次调用逐项相等；S10.1 的源码断言（`writing-hints.ts` 源码不含 `apiFetch`/`fetch(`/`XMLHttpRequest`）。
  — 验证：`cd frontend && npx vitest run tests/writing-hints.test.ts` 先红（模块不存在）
- [ ] 2.2 实现 `F/lib/writing-hints.ts`（`HintCode` 六值域、纯函数、常量阈值）+
  `F/lib/copy/{en,zh}.ts` 加 `writingHints.*` 六条键（中英同源，键缺一条即测试红）。
  — 验证：2.1 全绿
- [ ] 2.3 先写失败测试扩 `FT/assist-form.test.ts`：S10.3 开关纯函数（默认态、切换、持久化读写用注入的
  storage 假件、关闭态"旧建议一并撤下"）、**提交门双向钉**（同一草稿开/关两态判定逐次相等）、
  S10.4（提示不改 state：提示计算函数无副作用）；`FT/ai-assist.test.ts` 加第四 kind 的请求体与
  `{kind,summary}` 解析、`kind` 不匹配时抛错。
  — 验证：两个文件先红
- [ ] 2.4 接线 `F/components/ArticleForm.tsx`：开关按钮（含持久化）、提示层渲染（`role="status"`，
  与提交错误面 `role="alert"` 分开）、摘要建议腿（`ASSIST_KINDS` 四值、busy 只动自己那一格）；
  摘要建议区只展示 + 可复制，SHALL NOT 提供"写入某字段"的动作（S9.10）。
  — 验证：`cd frontend && npx tsc --noEmit && npx vitest run`

## 3. 门与自检

- [ ] 3.1 `sh scripts/check.sh` → 末行 `RESULT: PASS`（贴原文）
- [ ] 3.2 按 `skills/requesting-code-review/` 自检整个 diff（重点：摘要腿是否绕过任一审核步骤、
  开关是否意外进提交门、提示层是否混入网络引用）
- [ ] 3.3 覆盖审计登记：`docs/spec-coverage-audit.md` 的 `articles` 节按 delta 合入后的新条目补登记
  （R9 摘要面 + R10 四场景），锚点用合入后的现行行号并按文末「复核方法」第 3 步机械复校

## 4. 归档（用户验收后）

- [ ] 4.1 deltas 合入 `openspec/specs/articles/spec.md`：MODIFIED 块整块替换 R9（原 304-351 行区段），
  ADDED 的 R10 追加至 Requirements 末尾
- [ ] 4.2 人工同步两处非 Requirement 文本（delta 机制不覆盖）：`spec.md:39` In Scope 第⑥项改为
  "四 kind 建议 + 写作过程提示层 + 作者开关"；`spec.md:40-41` Out of Scope 改写为
  "不覆盖组件实现与视觉细节；R9 S9.9/S9.10 与 R10 收的是可判定的前端行为口径"
- [ ] 4.3 目录移入 `openspec/changes/archive/2026-12-31-add-summary-and-inline-writing-hints/`
  （按 `openspec/AGENTS.md`）

## 未纳入本 change（发现即登记，不顺手做）

- 实时提示若将来要调模型：前置是"从全局 `auth-write-per-min` 豁免"的 filter 层改造，须另开 change
- `articles` 若要真存摘要：新迁移 + R1 写体白名单 + 读面形状 + 列表回显，独立 change
- 运营级关停（`AI_ASSIST_ENABLED`）：需先定"关闭时端点返什么"并往 `specs/error-codes.md` 加码

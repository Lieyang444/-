# Proposal: add-summary-and-inline-writing-hints

## Why（为什么现在做）

`specs/articles` R9 已经把发帖 AI 写作辅助的三条腿落地（生成标题、推荐标签、润色），但作者实际写稿时仍会撞到三件事：

1. **没有摘要**。`AssistService.KINDS` 只有 `title/tags/polish`（`B/qa/AssistService.java:42`），
   S9.3 还把 `kind:"summarize"` 钉成 400。作者要对外分享一句话概括时只能自己从正文里剪。
2. **建议只在"点按钮"那一刻存在**。写作过程中得不到任何提示——正文只有两行、标签填了 7 个、
   段落糊成一整块，都要等作者自己想起来点一下才发现。
3. **辅助面常驻、作者关不掉**。`F/components/ArticleForm.tsx:27` 把三条腿硬编码常驻，
   不想用 AI 的作者只能忽略它。"能不能不用 AI"目前是事实上的否。

这三件事不改大架构，但不补上，"AI 辅助写作"这句话就只覆盖了一半场景。

## What Changes（改什么）

- **新增第四类建议 `summary`**：`kind ∈ {title, tags, polish, summary}`，产物键集 `{kind, summary}`
  （单串、≤200 码点）。它与三条既有腿走同一条流水线——输入审 → 生成 → 产出侧守卫 → 输出审 → 专属桶，
  全超限同样 502 `LLM_UNAVAILABLE`，仍然零落库。
- **写作过程中的实时提示层（零模型调用）**：编辑页按当前 `title`/`content`/`tags` 给出本地启发式提示
  （缺标题、正文过短、标签数越界、超长单段、疑似占位符等）。**不发网络请求、不吃任何限流桶**，
  提示文案走 copy 字典（中英双语），提示只提示、不代作者改一个字。
- **作者侧开关**：编辑页一个持久开关（localStorage 记忆）。关掉即不渲染建议区与提示层；
  表单字段、提交按钮禁用条件、发帖流程与关闭前**逐字节一致**。

## 非目标（明确不做什么）

- **不做"打字即调模型"**。每次 assist 调用仍吃全局写预算 `auth-write-per-min` 一格
  （`B/config/RateLimitConfig.java:79` 原文如实登记），边打字边调会把作者自己的发帖额度挤掉，
  与"不影响正常发帖流程"直接相抵。要真正解耦得改 filter 层计桶口径 ⇒ 另开 change。
- **不给 `articles` 加 `summary` 列**，不动 R1 写体白名单 `{title, content, coverImage, tags, status}`
  （`openspec/specs/articles/spec.md:53`）。摘要是"给人看的一段话"，本 change 不给它落点。
- **不做服务端 env 总闸**：不新增顶层错误码、不动 `specs/error-codes.md`、不动 `specs/api-contract`。
  关停成本已由既有的凭据缺失降级（502 `LLM_UNAVAILABLE`）承担。
- **不改 assist 既有语义**：专属桶 20/分、审核 fail-closed 四态、零落库、标签取值域限定字典、
  S9.9 采纳门（建议不改 state、AI 永不代发布）一条都不放宽。
- 不覆盖另一条"社区帖"面：`/posts` 只有读面（`B/home/PostsController.java` 无写端点），无发帖页。

## 影响面

- 受影响 specs/capability：`specs/articles`——R9 MODIFIED（kind 值域 3→4，连带
  **S9.2 / S9.3 / S9.4** 三条 Scenario 整块修订 + 新增 **S9.10** 摘要的采纳口径）、
  **R10 ADDED**（写作过程提示层与作者开关，S10.1–S10.4）。整块 delta 见
  `changes/add-summary-and-inline-writing-hints/specs/articles/spec.md`。
  `specs/error-codes.md` **零新增顶层码**（复用 `VALIDATION_FAILED`/`LLM_UNAVAILABLE`/`MODERATION_*`）。
- 受影响代码/系统：
  - 后端：`B/qa/AssistService.java`（`KINDS`、kind 错误文案、`systemPrompt` 摘要支、
    `summaryData` 产出守卫、`suggestionText` 覆盖摘要以便输出审）；无迁移、无新表、无新桶、无新配置键。
  - 契约：`backend/src/test/resources/openapi/contract.snapshot.json` 重生成（请求体形状不变，
    `kind` 描述与枚举取值变）；`BT/contract/ResponseShapeWhitelistTest.java` 加摘要键集钉。
  - 前端：新增 `F/lib/writing-hints.ts`（提示计算纯函数）；`F/lib/ai-assist.ts`（第四 kind 请求/解析）；
    `F/lib/assist-form.ts`（开关状态与采纳门纯函数）；`F/components/ArticleForm.tsx`（接线）；
    `F/lib/copy/{en,zh}.ts`（提示与开关文案键）。
  - 测试：`BT/qa/AssistContractTest.java`、`FT/ai-assist.test.ts`、`FT/assist-form.test.ts`、
    新增 `FT/writing-hints.test.ts`。
- 风险与回滚：
  - **值域变更撞既有钉子**：S9.3 拿 `kind:"summarize"` 当非法反例，扩值域后它变合法 ⇒ delta 里
    把该反例换成 `kind:"tone"`（钉的是"未登记 kind 值必拒"这一层，不是那个字符串）。
  - **开关不得变成发帖门的一部分**：S9.9 是硬门，开关只控制建议面渲染；用同一条纯函数判提交门，
    测试双向钉（开着关着提交门逐次相等）。
  - **提示层退化成隐性调用**：`writing-hints.ts` 禁 import 任何 fetch/apiFetch，用源码断言钉死。
  - 回滚：无迁移、无数据变更 ⇒ 单提交 revert 即回到现状（`articles` 表与 R1 白名单未动）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-30，确认口径：按 tasks.md 顺序执行 §1→§3）

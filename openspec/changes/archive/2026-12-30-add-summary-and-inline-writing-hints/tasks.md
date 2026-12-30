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
- [x] 1.4 后端段全量：`cd backend && mvn -o -B test`（带 jacoco，覆盖率地板 LINE≥0.90 只升不降 ⇒
  摘要支必须被 1.1 的用例真正走到）
  — 验证：0 failures / 0 errors，jacoco 不跌破
  - 绿数值：`Tests run: 653, Failures: 0, Errors: 0, Skipped: 6` → `jacoco:0.8.16:report` →
    `jacoco:0.8.16:check` → `BUILD SUCCESS`（`Total time: 02:10 min`）。地板只升不降成立：
    摘要三条腿（200 键集 / >200 码点 502 / 产出侧送审被拒）在 1.1 就是契约级用例，覆盖率没靠
    "新增生产代码未被走到"稀释——若那条支是死代码，check 会先把分数拖下去。
  - 过程登记（非结论）：第一次后台跑的任务 ID 在上下文压缩后失效（`No task found with ID`），
    取不回当时输出，故按同一命令重跑一次取回上面的数值；本次未加 `-Djacoco.skip=true`。
    日志里的 `RedisConnectionException: localhost:6379` 属既有降级路径噪声（本机无 Redis），
    不影响判定——6 条 Skipped 是既有条件跳过，与本 change 无关。

## 2. 前端：写作过程提示层（零模型调用，TDD）

- [x] 2.1 先写失败测试 `FT/writing-hints.test.ts`：S10.2 的五种输入逐项断言（含"无问题 ⇒ 空数组"）、
  阈值边界成对钉（119/120 与 121 码点、800/801 码点单块、5/6 个标签）、条数 ≤4、`warn` 先于 `info`、
  同输入两次调用逐项相等；S10.1 的源码断言（`writing-hints.ts` 源码不含 `apiFetch`/`fetch(`/`XMLHttpRequest`）。
  — 验证：`cd frontend && npx vitest run tests/writing-hints.test.ts` 先红（模块不存在）
  - 先红实测：`Error: Cannot find module '../src/lib/writing-hints'`（与归档 change 同判例——
    失败原因是"功能不存在"，不是断言笔误）。
  - 超出清单的三条钉（写测试时判断能挡住真实漂移才加）：`empty` 与其余码互斥、提示体恰
    `{code,level}` 两键且不含正文哨兵、入参冻结成语句后运行不被改动；另把 S10.1 从"源码断言"
    扩成两条腿——源码断言挡"以后有人 import 请求门面"，把 `globalThis.fetch` 换成一调用就抛的
    假件挡"以后有人绕开 import 直接调 fetch"。
  - 阈值同源改为测试钉：模块不 `import { MAX_TAGS }`（见 2.2 的零依赖理由），故加
    `expect(MAX_HINT_TAGS).toBe(MAX_TAGS)` 钉住两处数字不许各自漂移。
  - 测试自身的一处算术纠正：用例名说"正文 600 码点"而构造实为 590（`A quiet morning at
    Jingshan.` 28 + 分隔 2 + 560），把 560 改成 570 让构造与名字对齐——不变量本身两侧都成立，
    但一个说 600 却造出 590 的用例，下次没人敢信它的边界。
- [x] 2.2 实现 `F/lib/writing-hints.ts`（`HintCode` 六值域、纯函数、常量阈值）+
  `F/lib/copy/{en,zh}.ts` 加 `writingHints.*` 六条键（中英同源，键缺一条即测试红）。
  — 验证：2.1 全绿
  - 落地后：`npx tsc --noEmit` 无输出 + `npx vitest run tests/writing-hints.test.ts tests/copy.test.ts`
    → `Test Files 2 passed (2) / Tests 24 passed (24)`（writing-hints 21 + copy 键集 3）。
  - 键面比清单多 5 条：除 `writingHints.*` 六条，另加 `aiAssist.summary` / `.summaryNote` /
    `.on` / `.off` 四条（2.4 的摘要腿与开关按钮要用）与 `writingHints.title`（提示区标题）。
    先加键再接线是有意的——`zh: Record<CopyKey,string>` 少任一键即编译失败，字典这一层
    本身就是"中英不许漂移"的门（`tests/copy.test.ts` 再钉一次键集）。
  - 设计取舍（写成注释留在模块里）：本模块**运行时零依赖**，只 `import type { CopyKey }`；
    代价是阈值 5 复制一份、由测试钉同源。理由是一旦 import `ai-assist.ts`，"提示层零网络"
    就退化成"运行时恰好没走到那条分支"的不可静态检查断言。
  - 两条实现期发现：① `hintCopyKey(code): CopyKey` 返回模板字面量类型 ⇒ 字典少任一键直接编译不过，
    比运行时断言更早；② S10.1 的源码断言按字面查本文件，所以模块注释里也不能出现那些门面的名字
    （首版注释写了它，会把该断言自己弄红，已改措辞）。
  - 上限 4 条是结构性保证而非裁剪技巧：`empty` 与其余互斥、`shortBody`/`longBlock` 互斥
    （越短的正文不可能有 >800 码点的块）⇒ 同场最多 4 条，`slice(0, MAX_HINTS)` 只是护栏。
- [x] 2.3 先写失败测试扩 `FT/assist-form.test.ts`：S10.3 开关纯函数（默认态、切换、持久化读写用注入的
  storage 假件、关闭态"旧建议一并撤下"）、**提交门双向钉**（同一草稿开/关两态判定逐次相等）、
  S10.4（提示不改 state：提示计算函数无副作用）；`FT/ai-assist.test.ts` 加第四 kind 的请求体与
  `{kind,summary}` 解析、`kind` 不匹配时抛错。
  — 验证：两个文件先红
  - 落地为**三个文件**（偏离清单里的"两个文件"，理由：两种红要分开看）。R10 的开关/面板/提示面
    另起 `FT/assist-toggle.test.ts`——那边的红是"能力还不存在"（逐条红），而 `assist-form.test.ts`
    的红只是"规格从三 kind 扩到四 kind"的既有钉同步（`IDLE_BUSY` 键集、`withBusy` 三处形状、
    `_shapes` 三→四）。混在一个文件里就分不清"红得对"和"红得可疑"。
  - 先红实测：`npx vitest run tests/assist-toggle.test.ts tests/assist-form.test.ts tests/ai-assist.test.ts`
    → `Test Files 3 failed (3) / Tests 26 failed | 48 passed (74)`。26 条红全部落在新增面上：
    assist-toggle 19 条（开关持久化 7、面板迁移 4、提交门与签名 3、S10.4 提示 2、组件接线 4——
    组件接线的 4 条按 design 属 2.4，但 TDD 要求它们先红在这里）、assist-form 4 条（四 kind 同步）、
    ai-assist 3 条（摘要形状 / 不裁剪 / 请求腿）。同时 `tsc --noEmit` 也红：`"summary"` 还不在
    `AssistKind` 里、四个新导出还不存在——编译期与运行期两条红互相印证。
  - 首跑即绿的登记性钉（既有行为的锁，不是新功能）：四种 kind 的请求体白名单同形、
    `kind` 不匹配双向抛、`summary` 空值抛、"提交门入参面只有 {busy, form}"（`submitDisabled`
    既有签名本来就接不到开关）。这几条现在绿正是"第四 kind 复用同一条流水线"的证据。
  - 提交门双向钉写了两版：第一版是 `submitDisabled(x) === submitDisabled(x)` 的自比自（空转），
    换成与 R1 原式独立复算对表 + `submitDisabled.length === 2` + 函数体源码不含开关标识符。
    三件套合起来才真挡住"以后有人把 enabled 塞进提交门"。
  - 存储注入的理由写进实现注释：真 `localStorage` 在 node 里不存在，而"隐私模式禁存储 / 配额满"
    是一碰就抛的真实失败模式，只有注入才能测到它必须回落默认态、不许抛。
- [x] 2.4 接线 `F/components/ArticleForm.tsx`：开关按钮（含持久化）、提示层渲染（`role="status"`，
  与提交错误面 `role="alert"` 分开）、摘要建议腿（`ASSIST_KINDS` 四值、busy 只动自己那一格）；
  摘要建议区只展示 + 可复制，SHALL NOT 提供"写入某字段"的动作（S9.10）。
  — 验证：`cd frontend && npx tsc --noEmit && npx vitest run`
  - lib 面在这一项里补齐（design 概述就把开关定在 `assist-form.ts`）：`StorageLike` /
    `ASSIST_ENABLED_KEY` / `DEFAULT_ASSIST_ENABLED` / `parse|serialize|read|write` 四只 +
    `toggleAssistEnabled` + `AssistPanel` / `initialPanel` / `toggleAssistPanel` / `visibleHints`；
    `ai-assist.ts` 补 `AssistKind` 第四值、`AssistSuggestion` 第四 shape、`parseAssistData` 摘要支。
  - 三个实现期判断（都写进了代码注释，不靠提交信息承载）：
    ① 摘要**不在前端裁剪**——200 码点是服务端的裁决（超限即 502），前端再切一刀只是多一处真值源，
    而且摘要不进任何表单字段，没有"被自家 400 拒收"需要提前挡；
    ② `applySuggestion` 的摘要支**返回同一个对象引用**而非新对象：S9.10 说"采纳也不改字段"，
    返回同引用连一次多余重渲染都不产生；
    ③ 存储适配器 `browserStorage()` 落在 lib 而不是组件里——禁用存储的浏览器连 `localStorage`
    的 getter 都会抛，取属性本身必须包在 try 里；顺带让"键名与存储真值源只有一处"可被源码断言钉住。
  - 开关与旧建议：`enabled` / 四格 `busy` / 已到达的 `suggestion` 合成一个 `AssistPanel`，
    于是 S10.3 的"切换时旧建议一并撤下"是一次状态迁移（`toggleAssistPanel`），不是组件里两个
    setState 的巧合顺序；`generate` 里再挡一道 `!panel.enabled`，把"关闭态不发请求"拦在离网络最近处。
  - 踩坑一次（同一类陷阱第二次，已改成不脆弱的断言）：`role="status"` / `role="alert"` 的**出现次数**
    断言被 JSX 注释与 Javadoc 里的字面写法各误伤一次。断言改为锚在元素标签上
    （`<div role="status"` 一处、`<p role="alert"` 一处且只渲染 `tt(errorKey)`）——
    "哪个元素带哪种 live region 语义"才是要钉的，属性词出现几次不是。
  - 埋点未扩：`docs/tracking-events.md` 只登记了 `article_ai_title_request`，摘要腿不顺手发新事件名
    （登记在前、发放在后，见 `docs/tracking-events.md`）；采纳事件 `article_ai_suggest_apply` 的
    `kind` 值域自然含 `summary`（走不到那条路径，除非以后给摘要加落点）。
  - 绿数值：`npx tsc --noEmit` 无输出 + `npx vitest run` → `Test Files 33 passed (33) /
    Tests 411 passed (411)`。

## 3. 门与自检

- [x] 3.1 `sh scripts/check.sh` → 末行 `RESULT: PASS`（贴原文）
  - 原文（末两段）：
    ```
      [ok]   backend: mvn test
      [ok]   frontend: tsc --noEmit
      [ok]   frontend: vitest
    RESULT: PASS
    ```
    `Total time: 2m 16s`；§1–§3（关键文件 / 技能 frontmatter / 进行中 change 结构）全 ok，
    本 change 目录在 §3 被点名两次（proposal.md + tasks.md）——即"结构合规"这一层也过了。
- [x] 3.2 按 `skills/requesting-code-review/` 自检整个 diff（重点：摘要腿是否绕过任一审核步骤、
  开关是否意外进提交门、提示层是否混入网络引用）
  - 范围：diff 共 18 文件 / +1283 −112，逐文件都能指回 1.x–2.x 的某一项；调试残留 grep
    （`TODO|FIXME|console.log|System.out|printStackTrace|.only(|debugger`）在 `src/` 只命中两处，
    都是**内容**不是残留——`writing-hints.ts` 的占位符正则字面量与测试里那条解释性注释。
  - 摘要腿未绕过任何审核（读 `B/qa/AssistService.java` 全文核对流水线）：专属桶 → MALFORMED →
    UNKNOWN_FIELD → kind 值域 → content 上限 → **输入审** → `generate` → `summaryData` 产出守卫 →
    **输出审** → slf4j。摘要腿只在第 7 步换了一支（`summaryData`），第 5/6/8 步全是同一条代码路径；
    `suggestionText` 的取值链含 `summary` 键（少这一支会把 `null` 变成字符串 `"null"` 送去审核，
    等于免审通行证——已写进该方法 Javadoc，并由 `s9_5_generatedOutputRejected…forAllFourKinds` 钉住）。
  - 开关未进提交门（三重独立取证，不靠"我看过了"）：① `F/components/ArticleForm.tsx:274` 的
    `disabled={submitDisabled(busy, { title, content, tags })}` 真值源唯一，签名里没有 `enabled`；
    ② `FT/assist-toggle.test.ts` 钉 `submitDisabled.length === 2` 且**函数体源码不含**
    `enabled/panel/Panel/localStorage/hint/Hint/writingHints`；③ 同一份草稿开/关两态与 R1 原式
    独立复算逐次相等。另：`FT/assist-form.test.ts` 的 diff 里 `submitDisabled` 那一节**一行未动**
    ——四 kind 扩张没有触碰发帖门。
  - 提示层未混入网络引用：`F/lib/writing-hints.ts` 全文只有 `import type { CopyKey }`（编译期抹除），
    运行时零依赖；S10.1 因此写成两条腿——源码断言挡"以后有人 import 请求门面"，
    把 `globalThis.fetch` 换成即调即抛的假件挡"绕开 import 直接调"。
  - 其余六项：测试（assist-form 的 diff 是纯扩张：`toHaveLength(3)`→`(4)`、`IDLE_BUSY` 键集加
    `summary`，无一条断言被放宽或跳过）；错误处理（摘要空/非串在解析层抛、>200 码点服务端 502、
    存储写失败返回 `false` 不抛、读垃圾值回落默认）；安全（无新密钥、无新 SQL——`AssistService` 里
    jdbc 仍只有那一条 SELECT；新 localStorage 键只存一个布尔偏好，与本仓"token 永不进浏览器"
    （HttpOnly Cookie 归 BFF）不冲突，React 对摘要文本按子节点转义）；数据（零迁移、零表改动）；
    命名（`AssistPanel`/`writingHints.*`/`aiAssist.*` 与既有术语同族；唯一有意重复是
    `MAX_HINT_TAGS` 与 `MAX_TAGS` 同值 5，为让提示模块保持运行时零依赖，已由
    `expect(MAX_HINT_TAGS).toBe(MAX_TAGS)` 钉同源）；文档（无新环境变量、无新命令 ⇒
    `project.md`/`harness/env.md`/`commands.md` 无需回写；`docs/tracking-events.md` 按"登记在前、
    发放在后"未扩事件名，理由记在 2.4）。
- [x] 3.3 覆盖审计登记：`docs/spec-coverage-audit.md` 的 `articles` 节按 delta 合入后的新条目补登记
  （R9 摘要面 + R10 四场景），锚点用合入后的现行行号并按文末「复核方法」第 3 步机械复校
  - **可在合入前完成的部分已做**：本 change 动了 9 个被审计引用的文件，按 `9076c58^` 与 HEAD 两版
    逐行对齐（`difflib` 映射，不按 hunk 手算）机械平移 **48 处**锚点、实改文档 21 行；逐处核对
    平移前后所指行的内容**逐字相同**且**无一例前移**；仅 1 处端点内容不等
    （`ArticleForm.tsx:44-47` 旧面"注释 + `assistBusy` + `suggestion` 两只 state" ⇒ 新面"四行注释 +
    合成后的 `panel` 一只 state"），手工定为 `51-55`，不当作机械平移的产物。复跑文末第 3 步 ⇒
    清单 §1–§12 内 **0 缺文件、0 越界**（全文档另 4 处不合规锚点全在文末勘误段，是它引用的
    "旧版写坏的锚点"反例本身）。文档头部的"行号均为 2026-12-29 现行号"已补该日重取说明。
  - **合入后补写已完成（与 4.1 同轮）**：§4 102 → **112 条**（实测清单行 112、✅ 112、❌ 0）、
    全文 801 → **811 条**、清单 811 → **821 行**；WHEN/THEN 648 → **658**（WHEN 326 + THEN 332，其中
    `articles` 56+56）。R9 摘要面**不另起场景行**——四条腿分别挂在 S9.2/S9.3/S9.4/S9.5 既有四行上
    （形状／值域／超限／审核各一条腿）；新增行只有 S9.10（2 行）与 R10 的 S10.1–S10.4（8 行），
    全部沿用"无 DOM 单测"括注：取证落在 `F/lib/writing-hints.ts` 全文（运行时零依赖）、
    `F/lib/assist-form.ts` 的 R10 段与 `FT/writing-hints.test.ts`、`FT/assist-toggle.test.ts`，
    组件面另有源码断言（`F/components/ArticleForm.tsx:51-55`／`152-156`／`194-196`／`212-223`／`253-260`）。
    复跑文末第 3 步 ⇒ 清单 §1–§12 内 **1779 处锚点 / 2191 个行号区间，0 缺文件、0 越界**；
    文首「统计」「取证口径」与文末「复核方法」第 3 步三处数值同步为该次数值。
  - 补写时收紧 **4 处旧锚点跨度**（前三处不是行号位移，是旧写法本就指偏；越界的机械尺抓不到，
    只有逐处核对内容才抓得到）：`BT/qa/AssistContractTest.java:533-566`→`533-562`（旧终点越进下一节注释）、
    `BT/contract/ResponseShapeWhitelistTest.java:828-873`→`866-917`（旧区间把 facts 采集面 S13.7 用例整段圈进来，
    而本次要引的摘要键集钉 `906-913` 原本还在区间外）、`BT/qa/AssistContractTest.java:458-483`→`458-478`
    （旧终点落在 `names(...)` 助手上）；第 4 处是 spec 侧：R9 块整块替换后那句 `u:<sub>` 从 312 行下移到
    **313** 行，文档里两处引用一并改。
  - 上面"顺带发现两处既有缺陷"的第 ① 项**当时判断不足**：漏改的 `> 复核 COUNT` 不是 1 处而是 **4** 处
    （§4 `✅=101 ❌=1`、§7 `✅=102 ❌=1`、§11 `✅=21 ❌=1`、§12 `✅=41 ❌=1`），四节的表头与正文在
    `close-audit-gaps-2026-12-29` 翻绿后都已无 ❌——那次只翻了正文标记。本 change 只改自己必须触碰的
    §4 那行（它正好是本次要扩条的那一行），§7/§11/§12 按规则 5/7 继续只登记。第 ② 项（§8 那处
    `FT/home.test.ts:68-80,107-` 悬空尾横线）仍只登记；机械尺按"形状良好"整体不匹配它，因此不会被悄悄改坏。
  - 新登记的口径缺口（**不在本 change 修**）：`openspec/specs/` 现有 **13** 个能力，`quality-gates`（8 条，
    2026-12-29 由 `add-jacoco-coverage-gate` 合入）从未入本清单 ⇒ `specs/` 全量机械计数实为 **819** 条。
    已在文首「统计」加限定句说明"逐能力相等"只对 §1–§12 那十二项成立，补 §13 需先为非产品能力
    定取证口径，另开 change。

## 4. 归档（用户验收后）

- [x] 4.1 deltas 合入 `openspec/specs/articles/spec.md`：MODIFIED 块整块替换 R9（原 304-351 行区段），
  ADDED 的 R10 追加至 Requirements 末尾
  - 机械拼接不做人工重写：保留 spec 1–302 行 + delta 的 R9 块 + delta 的 R10 块。合入后**逐行对表**：
    `spec.md` 第 305 行起到文件末尾，与 delta 去掉 `## MODIFIED`／`## ADDED` 两个节头后的内容
    `difflib` 比对**完全相同**（唯一差异是文件末尾那个换行）。351 → **387 行**；`R9` 在 305、`R10` 在 360；
    S9 场景 10 个、S10 场景 4 个；`grep -c` WHEN=**56**、THEN=**56** ⇒ 与 §4 补登后的 112 条逐能力相等。
  - 两处需要判断的地方都按"delta 说什么就合什么"处理并登记：① delta 的 R9 标题仍是原名
    （`（生成标题 / 推荐标签 / 润色）`），没随第四 kind 改名 ⇒ MODIFIED 整块替换照抄不改标题；
    "标题少列一个 kind"属可改进项，不在合入时顺手改。② 第一遍拼接把 delta 的 `## ADDED Requirements`
    节头一起带进了 spec（spec 文件不用 delta 语法），发现后删掉该行，再复跑上面的逐行对表才过。
- [x] 4.2 人工同步两处非 Requirement 文本（delta 机制不覆盖）：`spec.md:39` In Scope 第⑥项改为
  "四 kind 建议 + 写作过程提示层 + 作者开关"；`spec.md:40-41` Out of Scope 改写为
  "不覆盖组件实现与视觉细节；R9 S9.9/S9.10 与 R10 收的是可判定的前端行为口径"
  - §1 措辞与 delta 正文对齐：⑥ 收 R9 四 kind 建议 + R10 提示层与开关，并写明两者收的是**可判定的
    前端行为口径**（纯函数输入输出、状态迁移、源码断言），不覆盖组件实现与视觉细节。
  - 同步后复扫残留：`grep -n "三类建议|三 kind|三种 kind"` 在 `openspec/specs/articles/spec.md` **0 命中**，
    `grep -n "kind ∈"` 只命中 307 行的四值一条 ⇒ §1 与 R9/R10 无半旧描述并存。
  - 同轮更新 `openspec/specs/README.md` 的 `articles` 行（判例 `e077d02`/`f33acd2`/`854f72a`）：登记本次合入
    内容 + 现 10 Requirement / 56 Scenario，并登记该表的既有漂移——它此前停在 2026-12-26，
    `add-ai-writing-and-attraction-tools`（`ece0ec2`，2026-12-29）合入 R9 时漏更本行
    （`git log -S "R9 发帖 AI 写作辅助"` 定位合入提交，`git log -- openspec/specs/README.md` 证明该提交未改此表）。
- [x] 4.3 目录移入 `openspec/changes/archive/2026-12-30-add-summary-and-inline-writing-hints/`
  （按 `openspec/AGENTS.md`）
  - `git mv` 整体移入（四个文件 design/proposal/tasks + `specs/articles/spec.md` 均以 `R` 记录，历史不断）。
  - **登记与预案的偏差**：本行原写 `2026-12-31-…`，实际归档为 `2026-12-30-…`。归档目录名按 AGENTS.md
    取**归档当日**，而非 tasks 起草时预写的日期；判例 `archive/2026-12-29-add-jacoco-coverage-gate/`
    由合入提交 `854f72a`（2026-12-29）当日建立，`archive/2026-12-29-add-ai-writing-and-attraction-tools/`
    同理（合入提交 `ece0ec2`，同日）。
  - 归档后 `openspec/changes/` 下仅剩 `add-weekly-fact-auto-refresh`（§4–§9 未批准，本 change 不触碰）；
    `scripts/check.sh` §3 会遍历 changes 目录结构，故归档后复跑统一门（结果记入提交信息与审计头部「统一门」行）。

## 未纳入本 change（发现即登记，不顺手做）

- 实时提示若将来要调模型：前置是"从全局 `auth-write-per-min` 豁免"的 filter 层改造，须另开 change
- `articles` 若要真存摘要：新迁移 + R1 写体白名单 + 读面形状 + 列表回显，独立 change
- 运营级关停（`AI_ASSIST_ENABLED`）：需先定"关闭时端点返什么"并往 `specs/error-codes.md` 加码

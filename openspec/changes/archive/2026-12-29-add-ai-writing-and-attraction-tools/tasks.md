# Tasks: add-ai-writing-and-attraction-tools

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 前置：proposal 批准节的**四点定调**全部落定，否则不得从 1.1 起。
> 凭据现实：本机 `env | grep -c '^AI_'` = 0 ⇒ 一切效果类断言只能用 `AiStubServer` 桩钉**行为**；
> 真实体感一律走 §8 如实登记，**不造数**（判例 `archive/2026-12-28-expand-rag-knowledge-base` §7）。

## 1. 基座与配置（零迁移）

> **§1 证据（2026-12-29）**
> - 1.1 `grep -n "ai-assist-per-min\|assist:" application.yml` → `:79 ai-assist-per-min: 20`、`:159 assist:`（5 个常量齐全）；`mvn -o -B -q test-compile` 退出码 0。
> - 1.2 `grep -c aiAssistLimiter RateLimitConfig.java` = 1（唯一 @Bean）；注释按 D10 写明"为什么不借 authWriteLimiter"与已知耦合后果。
> - 1.3 **实现期为零改动**：基座按类型注入 `List<SlidingWindowRateLimiter>`（`AbstractIntegrationTest.java:46`）并每用例 `clear()`（`:113`），新增桶自动进复位面；复位是否真的生效由 3.6「第 21 次 429」用例钉住（该用例同时证明清窗干净）。
> - 1.4 `AiStubServer` 新增 `Mode.TOOL_CALL` / `Mode.TOOL_THEN_ANSWER`、`toolChoiceSeen`、`nonStreamCalls`、`answerBytes()`；两条腿按请求体 `stream` 字段分流——**流式腿继续回既有 SSE chunk**（这正是 S10.6「降级逐帧一致」能断言的前提）；test-compile 退出码 0。
> - 1.5 `grep -n "AI_CHAT_BASE_URL"` 两文件均命中；文档明写"无第 5 组判据 / 不存在 AI_ASSIST_MODEL"，护栏常量登记进 `harness/env.md` 新行与 `.env.example` ⑤ 段。

- [x] 1.1 `backend/src/main/resources/application.yml` 新增 `app.rate-limit.ai-assist-per-min: 20`（挂在 `:78` `ask-per-min` 旁）与 `app.ai.assist.{max-content-codepoints:8000, titles:3, tags:5, polish-timeout-ms:12000, tool-rounds:2}` — 验证：`grep -n "ai-assist-per-min\|assist:" backend/src/main/resources/application.yml` 命中，`mvn -B -q test-compile` 通过
- [x] 1.2 `config/RateLimitConfig.java` 新增 `@Bean aiAssistLimiter`（`Duration.ofMinutes(1)`，键 `u:<sub>`），照 `:69-71` `askLimiter` 形状写，并补一条"为什么不借 authWriteLimiter"的行内注释（D10） — 验证：`grep -n "aiAssistLimiter" config/RateLimitConfig.java` 命中 1 处 @Bean
- [x] 1.3 `support/AbstractIntegrationTest.java` 的清场段（`:65-117`）挂上 `aiAssistLimiter` 复位 — 验证：新增一条"连发 21 次 assist 才 429"的用例能在干净基座上跑绿（先只做复位，用例在 3.x）
- [x] 1.4 `qa/AiStubServer.java` 扩展：新增 `Mode.TOOL_CALL`（非流式响应含 `choices[0].message.tool_calls` + `finish_reason:"tool_calls"`）与 `Mode.TOOL_THEN_ANSWER`（按调用序号第一次回 tool_calls、第二次回普通 content）；沿用 `lastBody` 捕获请求 JSON；新增 `toolChoiceSeen` 便于断言请求体确实带了 `tools` — 验证：桩单测（或 2.1 用例）能观测到两种模式；`chatCalls` 计数仍自洽
- [x] 1.5 [no-test] `.env.example` 与 `harness/env.md` 补 `AI_ASSIST_*` 无新增判据的说明（复用 `AI_CHAT_{MODEL,BASE_URL}`），并登记 4 枚 `app.ai.assist.*` 语义 — 验证：`grep -n "AI_CHAT_BASE_URL" .env.example harness/env.md` 命中且文档无"新增 *_MODEL"字样

## 2. 非流式 tools 客户端（D1）

> **§2 证据（2026-12-29）**
> - 2.1 RED 实录：`mvn -B -Dtest=ToolChatClientTest test` → `ToolChatClientTest.java:[42,13]/[43,20]/[75,9] 找不到符号`（`OpenAiToolChatClient` 不存在），BUILD FAILURE。
> - 2.2/2.3 GREEN 实录：同命令 → `Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`、BUILD SUCCESS。测试是**零 Spring 上下文零 DB** 的纯单测（`StandardEnvironment` + `MapPropertySource` + `AiStubServer`），钉住：缺 base-url ⇒ `isConfigured()==false` 且 `chatCalls` 增量 0（未配置绝不发请求）、缺 model 同理、请求体 `model/tools(2)/tool_choice:"auto"` 且**不含 `stream` 键**、`tool_calls` 解析出 `id/name/arguments`（arguments 保留 JSON 串原文）、`content` 为 null 时不改写成空串、`finish_reason:"stop"` ⇒ `toolCalls()` 空列表非 null、供应商 5xx ⇒ `LLM_UNAVAILABLE`、超 `polish-timeout-ms` ⇒ `LLM_TIMEOUT`。
> - 实现落位：`qa/ToolChatClient.java`（接口 + `Completion`/`ToolCall` 嵌套 record）+ `qa/OpenAiToolChatClient.java`（@Component，每调用现读 Environment）。超时键取 **`app.ai.assist.polish-timeout-ms`**（tasks 1.1 定的 yml 键名优先于 proposal E 里写的 `timeout-ms`，两者指同一枚；非流式两用途共用已在 yml 注释写明）。
> - 2.4 零改动自检：`git diff --stat .../LlmChatClient.java .../OpenAiLlmChatClient.java` 输出为空 ⇒ SSE 契约与 `AskContractTest`/`ask-sse.test.ts` 的帧形断言零换约。
> **环境漂移（已回填 `harness/env.md`）**：`mvn -o`（离线）会在 surefire 3.6.1 处炸 `Unable to load the mojo 'test' … SurefireReportParameters`——本机 `.m2` 只缓存了插件 jar、未缓存其依赖；首次跑测试必须**在线**，之后才可离线。

- [x] 2.1 新建 `qa/ToolChatClientTest`（红）：未配置（缺 `AI_CHAT_MODEL` 或 `AI_CHAT_BASE_URL`）⇒ `isConfigured()==false` 且 `complete()` 抛 `LlmStreamException("LLM_UNAVAILABLE")`；配齐 ⇒ 打桩端点返回文本 — 验证：`cd backend && mvn -B -Dtest=ToolChatClientTest test` 先红（类不存在）
- [x] 2.2 新建 `qa/ToolChatClient.java`（接口 + `Completion`/`ToolCall`）与 `OpenAiToolChatClient.java` 实现：请求体逐字 `model/messages/tools/tool_choice:"auto"`，`Authorization` 仅在 `AI_CHAT_API_KEY` 非空时发（与 `OpenAiLlmChatClient` 同口径）；解析 `choices[0].message.{content,tool_calls}` 与 `finish_reason`；`arguments` 原样保留为 JSON 串不预先解析；超时→`LLM_TIMEOUT`、供应商 5xx→`LLM_UNAVAILABLE` — 验证：2.1 转绿；断言 `stub.lastBody` 含 `tools` 数组且长度 2
- [x] 2.3 补一条"供应商没回 tool_calls 是正常出口"的用例：`finish_reason:"stop"` ⇒ `Completion.toolCalls()` 为空列表（**不是 null**） — 验证：同一测试类转绿
- [x] 2.4 `LlmChatClient.java` 与 `OpenAiLlmChatClient.java` 零改动自检 [no-test] — 验证：`git diff --stat backend/src/main/java/com/myfirstproject/backend/qa/LlmChatClient.java backend/src/main/java/com/myfirstproject/backend/qa/OpenAiLlmChatClient.java` 输出为空

## 3. assist 端点（specs/articles R9，S9.1–S9.8）

> **§3 证据（2026-12-29，逐条红→绿实录）**
> - **红→绿轨迹**（`mvn -B -f backend/pom.xml -Dtest=AssistContractTest test`，同命令反复跑）：
>   3.1 建类后 → `Tests run: 2, Failures: 2`，两条都 `expected: 200 but was: 404`（端点不存在，正是 3.1 预告的红形）；
>   3.2 落 `AssistController`+`AssistService`+`AssistResponse` → `Tests run: 2` 绿；
>   3.3 加 3 条 → `Tests run: 5, Failures: 2`（`UNKNOWN_FIELD` 与 blank/超长正文两条 `expected: 400 but was: 200`；
>   `kind` 那条一落地就绿——三值裁决按本节任务表本就归 3.2，不是漏红）→ 实现后 5 绿；
>   3.4 加 2 条 → `Failures: 2`（两条都 `expected: 502 but was: 200`）→ 实现后 7 绿；
>   3.5 加 5 条 → `Failures: 5`（四态全 `200`，`modCalls` 增量断言 `0≠2`）→ 实现后 12 绿；
>   3.6 加 2 条 → `Failures: 1`（第 21 次 `expected: 429 but was: 200`；全局耦合那条**一开始就绿**，
>   因为它钉的是既有 filter 的共享桶行为，本就不需要新代码——如实记录而非假装它也是"红转绿"）→ 实现后 14 绿；
>   3.7 加 1 条 → 直接绿（零落库是结构性成立：本类没有任何 write SQL，不是"恰好没写"）；
>   3.8 加 3 条 → `Failures: 2`（`Expecting empty but was: ["SEO","Viral"]` / 越界项未被丢弃）→ 实现后 18 绿。
> - 终态：`Tests run: 18, Failures: 0, Errors: 0`、`BUILD SUCCESS`（18 条 = S9.1×1 + S9.2×1 + S9.3×3 +
>   S9.4×2 + S9.5×5 + S9.6×2 + S9.7×1 + S9.8×3）。
> - **裁决顺序（实现落地序，与 design 边界表一致）**：`ai-assist-per-min` 专属桶 → MALFORMED →
>   `UNKNOWN_FIELD`（白名单 `{kind,title,content}`）→ `kind` 三值 → 正文 blank/超 `8000` 码点 →
>   **输入审 1 次** → 非流式生成 → 产出侧守卫（条数/码点/字典）→ **输出审 1 次** → 200。
>   成功一次恰好 `modCalls +2`（3.5 第一条用例把它钉成数字，两侧少一次调用都会红）。
> - 502/503/400 的分工：产出物不可用（全部超限、空产出、空响应）⇒ 502 `LLM_UNAVAILABLE`；
>   审核端点坏 ⇒ 503 `MODERATION_UNAVAILABLE`；审核裁掉 ⇒ 400 `MODERATION_REJECTED`（输入输出同码不同判词）。
>   三者的 message 全是固定文案，**生成物片段一律不回显**（3.4/3.5 用 `LEAK-`/`SENTINEL-GENERATED` 哨兵词钉）。
> - polish 上限取 `8000 + 200` 码点：`8200` 恰好通过、`8212` 判不可用（两侧边界都有用例）。
> - **顺手改的一处 §2 客户端规则（另立红→绿，同批登记）**：`ToolChatClientTest` 新增
>   `emptyToolList_omitsToolsAndToolChoiceFromBody` 先红（`Expecting value to be true but was false`），
>   因为 assist 三面一个工具都不给，而 `tools: []` + `tool_choice` 在严格供应商处是 400——
>   `OpenAiToolChatClient` 改为 tools 为空时**两个键一起缺席**。回归：`ToolChatClientTest` 8 条全绿。
> - 桩扩了一枚 `Mode.ASSIST` + `assistContent`（产出内容由用例逐条塞），既有 8 种 mode 行为零改。
> - 已知取舍（留给 §6 自检与 §8 演练）：`title` 的 ≤200 码点只作为 prompt 语义、**未做入参校验**
>   （design 边界表无这一行）；本轮按"最小改动"不加未钉住的行为，若 §6 判定要收，另加一条 S9.3 用例再改。
> - 真实供应商风险登记（§8 待执行）：审核单次请求体最大长度未取证（正文最长 8000 码点整条送审），
>   若供应商按行/按长度截断或拒收，会表现为 503 `MODERATION_UNAVAILABLE`。本轮不猜阈值、不分片。
> - **3.9 全量（原样登记）**：`cd backend && mvn -B test` ⇒ `Tests run: 602, Failures: 0, Errors: 0, Skipped: 6` / `BUILD SUCCESS`（Total time 02:03 min）。
>   surefire 汇总 96 个 `TEST-*.xml`：`tests 602 failures 0 errors 0 skipped 6`，无 failure。
>   `git diff --stat openspec/specs/error-codes.md` ⇒ **空 diff**（0 行变化）：3.9 允许的 `MODERATION_UNAVAILABLE`(+503) 与
>   `RATE_LIMITED`(产生方补 `ai-assist-per-min`) 两行尚未落地，按 3.9 原文「由 §6 落地」留给 6.3。
>   **RESULT: PASS**（3.9 范围内）。

- [x] 3.1 新建 `qa/AssistContractTest`（红）钉 **S9.1/S9.2**：`kind=title` 200 且响应键集恰为 `{kind,titles}`、`titles` ≤3 条每条 ≤200 码点；`kind=tags` 键集 `{kind,tags}`；`kind=polish` 键集 `{kind,content}` — 验证：`mvn -B -Dtest=AssistContractTest test` 红（404/键集不符）
- [x] 3.2 新建 `qa/AssistController.java` + `qa/AssistService.java`：`POST /api/v1/ai/assist`，未登录 401 `AUTH_REQUIRED`（不入 `PERMIT_ALL*`），`kind` 三值裁决 — 验证：3.1 转绿
- [x] 3.3 钉并实现 **S9.3** 校验矩阵：body 白名单 `{kind,title,content}` ⇒ `UNKNOWN_FIELD` 400（判定先于业务校验，复用 ask 白名单判例 `AskService.java:169-175`）；`kind` 非三值 ⇒ `VALIDATION_FAILED` 且 `fieldErrors[].field=="kind"`；`content` blank/超 8000 码点 ⇒ 同码 `field=="content"` — 验证：新增 4 条用例转绿，且**桩 `chatCalls` 增量为 0**（校验失败零生成调用）
- [x] 3.4 钉并实现 **S9.4** 长度守卫：桩回 240 码点标题 ⇒ 该条**被丢弃**、只回合规条；全部超限 ⇒ 502 `LLM_UNAVAILABLE`（生成物不可用），SHALL NOT 把超限文本回给表单；`polish` 输出 > `8000+200` 码点同判 — 验证：两条用例转绿，断言响应体不出现哨兵长串
- [x] 3.5 钉并实现 **S9.5** 审核 fail-closed 四态：输入 REJECTED ⇒ 400 `MODERATION_REJECTED` 且 `chatCalls` 增量 0；输入 UNAVAILABLE ⇒ 503 `MODERATION_UNAVAILABLE`；输出 REJECTED ⇒ 400 且**不回显生成物**（断言哨兵词不出现）；输出 UNAVAILABLE ⇒ 503 且 `titles` 不出现在响应 — 验证：`AssistContractTest` 四态用例转绿（用 `modMode`/`modPassThrough` 既桩开关）
- [x] 3.6 钉并实现 **S9.6** 限流：第 21 次/分 ⇒ 429 `RATE_LIMITED` + `Retry-After`；且同键打满 assist 桶后 `POST /api/v1/articles` 仍 201（专属桶不外溢），反向打满 `authWriteLimiter` 时 assist 也 429（如实记录 filter 层耦合，D10） — 验证：三条用例转绿
- [x] 3.7 钉并实现 **S9.7** 零落库：成功调用 assist 后全表行数与调用前逐表相等（重点 `articles` / `ai_query_log` / `index_outbox`），日志走 slf4j — 验证：清表基座上的行数断言转绿
- [x] 3.8 钉并实现 **S9.8** 标签取值域：桩回 3 条含 1 条字典外 ⇒ 只回 2 条；桩回全字典外 ⇒ 200 `{tags:[]}`（不 5xx、不造标签）；返回值域来自 `tags` 表 `name`（**新增字典行后取值域跟着变，证明非硬编码**） — 验证：三条用例转绿
- [x] 3.9 全量后端绿 + 错误码核对：`cd backend && mvn -B test`；`specs/error-codes.md` 只允许 `MODERATION_UNAVAILABLE`（+503 面）与 `RATE_LIMITED`（产生方列补 `ai-assist-per-min`）两行变化 — 验证：surefire `TEST-*.xml` 无 failure；`git diff --stat openspec/specs/error-codes.md` 后由 §6 落地

## 4. 工具注册表与景点工具（specs/qa R10，S10.1/S10.2）

> **§4 证据（2026-12-29，逐条红→绿实录）**
> - **4.1 红**：`mvn -B -f backend/pom.xml -Dtest=AttractionToolsTest test` ⇒
>   `[ERROR] AttractionToolsTest.java:[27,5] 找不到符号 符号: 类 AiToolRegistry`（外加一处测试自身的
>   `对query的引用不明确`——`JdbcTemplate.query(String, RowCallbackHandler)` 与 `ResultSetExtractor` 重载打架，
>   快照改走 `queryForList`）。
> - **批次 A（S10.2 零 PV + S10.1 注册面）实现后**：`Tests run: 2, Failures: 0`。
>   如实登记：这两条只经历了"类不存在"的编译级红，**没有断言级红**（新建类的红只能以此形态出现，不假造中间态）。
> - **批次 B（4.3/4.4/4.5）加完 8 条 ⇒ `Tests run: 10, Failures: 3, Errors: 1`**，四条红逐字登记：
>   `s10_4_limitHonouredInRangeAndClampedOutOfRange` ⇒ `Expected size: 2 but was: 7`（limit 没落地，列表页 20 条直接透传）；
>   `s10_4_keywordIsNameSubstringOnlyNotFullText` ⇒ `Expected size: 1 but was: 2`（keyword 根本没参与过滤）；
>   `s10_2_draftAndOfflineAreInvisibleToToolExactlyLikePublicRead` ⇒ `com.myfirstproject.backend.common.ApiException: Attraction not found.`（异常冒泡）；
>   `s10_6_toolMisuseComesBackAsErrorJsonInsteadOfAnException` ⇒ `Expecting code not to raise a throwable but caught
>   "java.lang.IllegalArgumentException: Unknown tool: no_such_tool"`。
> - **落地后**：`Tests run: 10, Failures: 0, Errors: 0` / `BUILD SUCCESS`。
> - 零 PV 用例的**顺序裁决**：先连调工具 3 轮（基座每用例清表 ⇒ 基线 0 行），再数快照，最后才做 HTTP 对照读。
>   反过来写会被 PV 的日去重咬——同 visitor 同目标同日第二次不增行，先读一次再打工具就测不出灌水了。
> - 实现口径（spec 之外必须钉死的部分）：
>   `toolFact` 键集恰为 design 定版八字段，与 `detail` 的 7 个同名字段逐字段 `isEqualTo`（D5 的漂移债当场还）；
>   draft / 攻略 draft / 根本不存在 ⇒ 工具回**同一个字符串**（不可分辨，且不回显 slug 与名字）；
>   工具错误只有一个形状 `{error, code}`，码取 `TOOL_UNKNOWN` / `TOOL_ARGS_INVALID` 或服务层原码
>   （`CITY_UNKNOWN` / `TAG_UNKNOWN` / 查不到）——服务层已有的码不另造同义码；
>   **刻意不兜 `RuntimeException`**：DB 坏了不是模型的错，咽进工具层只会以"查不到"骗过模型，往上交给 §5 的 resolve pass 处理。
> - `keyword` 只比 `nameEn`（大小写不敏感）：用例把 "temple" 塞进 Summer Palace 的 **description**，
>   一旦有人改成多列匹配就立刻多回一条——"不发明全文检索"由此变成有牙的断言。
> - `limit`：区间内照办（2），缺省 / 0 / 99 一律 5；`search` 命中 0 条回字面 `[]`（不报错、不编造）。
> - `search` 条目形状**就是列表卡片原样**（S1.1 契约形状），不新造投影：模型要的 slug/nameEn/cityCode/tags 已在其中，
>   再造一套就是第二份口径漂移（与 D5 给 `toolFact` 记的是同一笔债，不重复借）。
> - 回归（PV 是 home 榜单与 spots 排行榜的输入，这三个下游类是零灌水的哨兵）：
>   `-Dtest=AttractionToolsTest,GuidesPvTest,GuidesQueryTest,ResponseShapeWhitelistTest,AskContractTest,HomeFeedTest,SpotRankingTest`
>   ⇒ `Tests run: 78, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS`。

- [x] 4.1 新建 `qa/AttractionToolsTest`（红）钉 **S10.2 零副作用**：调用 `get_attraction`/`search_attractions` 前后 `page_view` 行数**逐字节相等**（对照：先经 HTTP `GET /api/v1/attractions/{slug}` 会 +1，证明断言有牙） — 验证：红（当前无工具类）
- [x] 4.2 新建 `qa/AiToolRegistry.java`（`@Component`）：两张 OpenAI function schema（`search_attractions`、`get_attraction`）+ 按名分派；补一条"注册表名字集 == 实现名字集"的自检用例（D2 代价的钉法） — 验证：4.1 部分转绿；schema 键集断言（`type/name/parameters/required`）通过
- [x] 4.3 `guides/GuidesService.java` 新增 `toolFact(slug)`：published-only（`attractions.status='published'` **且** `attraction_guides.status='published'`，与 `detail():325` 同条件）、返回紧凑投影、**不碰 `pv`**；补一条"`toolFact` 与 `detail` 同 slug 的同名字段值相等"用例（D5 代价的钉法） — 验证：4.1 全绿；draft 景点经工具查询与公开读同形不可见
- [x] 4.4 `search_attractions` 复用 `GuidesService.list(city, tag, cursor, sort, page, size, null)`（无 PV）；`keyword` 只做 name 子串过滤（不发明全文检索）；`limit` 越界夹到 5 — 验证：三条用例（city 命中 / tag 命中 / limit 夹取）转绿
- [x] 4.5 工具错误口径：未知工具名、`arguments` 非法 JSON、slug 非法形状 ⇒ 均返回**错误 JSON 字符串**（给模型看），SHALL NOT 抛异常、SHALL NOT 5xx；查到 0 条返回 `[]` — 验证：三条用例转绿

## 5. 对话侧接工具（specs/qa R10，S10.3–S10.7）

> **§5 证据（2026-12-29，红→绿实录 + 三条口径修正）**
> - **5.1 红实录**：`mvn -B -f backend/pom.xml -Dtest=AskToolLoopTest test` ⇒ `Tests run: 1, Failures: 1`，
>   唯一断言失败 `[resolve pass 至多 tool-rounds 轮] expected: 2 but was: 1`（实现前只有生成腿）。
> - **任务文本口径修正①（HTTP 次数）**：5.1 原文写"桩被调 2 次（resolve + 生成）"是**按腿**计数；
>   真实 HTTP 次数是 **3**——`TOOL_THEN_ANSWER` 要求 resolve 腿打两次（①要工具 ②拿到工具结果后不再要），
>   加生成腿 1 次。用例因此同时钉 `nonStreamCalls Δ=2` 与 `chatCalls Δ=3`，两条都断，不按文本写 2。
> - **桩侧两处必要改动**（`AiStubServer`，均为"让桩像真供应商"）：
>   ① `nonStreamCalls` 之前在流式腿上也不计 ⇒ 改为 `streaming ? -1 : incrementAndGet()`，
>     否则 R10 的轮次断言把生成腿也算进"非流式第几次"（首次红即由此而来）；
>   ② 非流式请求落在 `NORMAL/SLOW/FORMAT` 等旧 mode 时，原先会继续回 SSE（等于假装供应商对非流式请求
>     回 SSE），对话侧接上 resolve pass 后每条既有 ask 用例都会白白解析失败一次 ⇒ 现在这类请求回
>     `answerBytes()`（正常 content、不要工具）。**故障不放大**轨由新增的 `RESOLVE_FAIL_500` 专门钉，
>     不靠这里顺带制造噪声。
> - **5.2 落位**：resolve pass 插在 `AskService.runStream` 生成段之前、**兜底双轨两个 `return` 之后**
>   （模板轨没有可查的事实，工具一次也不该花钱）；`llm.isConfigured()` 检查之后（未配置时先按 S1.3
>   抛 `LLM_UNAVAILABLE`，解析段根本不会被触及）。工具事实拼进 `contextOf(cited)` 同一个字符串
>   （`FACTS_HEADER` 明写"不在编号列表里、不得当 [n] 引用"），因此 `PromptBuilder` 零改动。
>   每轮**前后各查一次** `app.ai.budget-ms`，抛既有 `BudgetExceeded` ⇒ finishReason 取值集不扩。
> - **计数复位口径修正②**：`TOOL_THEN_ANSWER` 的"第一态回 tool_calls"按桩内全局非流式序号判，
>   同类第二条用例就漂到 seq 3/4 ⇒ `@BeforeEach` 里 `stub.nonStreamCalls.set(0)`，轮次断言变成绝对数。
>   （这条红是本轮自己撞出来的：单跑 5.1 绿、并进 7 条用例后 5.3/5.7 红 `expected: 2 but was: 1`。）
> - **5.4 有牙证明（mutation 自检）**：临时注释掉 resolve 后的那次 `checkBudget` ⇒
>   `AskToolLoopTest#s10_5_…` 立刻红（`but was: 2`：生成腿被启动，整轮花掉两次 HTTP）；已回退该行
>   （`grep -n checkBudget AskService.java` ⇒ 393/400 两处 + 423 定义）。
>   `HANG`（非流式腿睡 3s）配 `budget-ms=500` 断言帧序恰为 `meta,citations,done`、`truncated`、
>   `done` 键集 `{event,finishReason,contextTruncated}`。
> - **5.3 有牙方式**：不靠 mutation，靠**配对对照**——同一条提问、同一份语料，`ANSWER`（模型不要工具）
>   与 `TOOL_THEN_ANSWER`（工具命中 `forbidden-city`）各跑一次：`citations.items` 逐字段等值
>   （连 `score` 都不许飘）、五字段键集不变、`slug/title` 里查不到工具那枚景点；而 §5.1 已证同一枚 slug
>   **确实进了生成腿的 `Context snippets:` 槽**——"素材到了模型、却没进引用"两侧同时成立。
>   第二条把 `doc_embeddings` 清空进兜底轨：`citations.items` 仍 `[]` 且 `nonStreamCalls Δ=0`
>   （模板轨零工具调用，S10.4 的反方向也被钉住）。
> - **5.5 口径修正③**：两条腿的"已配置"判据同源（`app.ai.chat.model` + `base-url`，S10.6 明文），
>   因此**不存在**"流式腿可用而工具腿不可用"的中间态。用例做法：摘掉 chat 三键 ⇒ 帧 `meta,error`
>   + `LLM_UNAVAILABLE`（与 `AskContractTest:254` 逐字同形）且 `chatCalls Δ=0`（跳过=不发请求）；
>   另一条 `RESOLVE_FAIL_500` ⇒ 200 + `answered` + 无 `error` 帧 + `nonStreamCalls Δ=1`（确实挨过 500）。
> - **5.6 实测**：`git diff --stat qa/PromptBuilder.java` ⇒ **空**（预算 ≤15 行，实际 0 行；未加重载，
>   `build(window, context)` 现有签名够装工具素材）。
> - **5.7 做法**：`readLimiter.tryAcquire("u:"+userId)` 与 `("ip:127.0.0.1")` 各刷 200 次（桶 120/min）
>   ⇒ ask 仍出满帧 `meta,delta,delta,citations,done` 且工具真跑两轮；对照项：公开列表此刻
>   登录态与游客态各一发 GET 均 429，否则那个 200 什么都没证明。
> - **门**：切片 `AskContractTest,AskFlowTest,AskModerationTest,AskRagTest,ChatHistoryTest,
>   ToolChatClientTest,AssistContractTest,AttractionToolsTest` ⇒ `Tests run: 77, Failures: 0`
>   （证明桩的两处改动零回归、`AskService` 构造器 +2 依赖不破既有装配）；
>   全量 `mvn -B -f backend/pom.xml test` ⇒ `Tests run: 619, Failures: 0, Errors: 0, Skipped: 6` /
>   `BUILD SUCCESS`（602 是 §3 末基线，+10=§4 `AttractionToolsTest`、+7=§5 `AskToolLoopTest`）；
>   surefire 98 份 XML 扫描 ⇒ `tests 619 failures 0 errors 0 skipped 6`。
> - **未覆盖（如实登记）**：真实供应商的 `tools` 面（多轮工具、`arguments` 漂移、并发轮次）仍待 §8
>   真凭据演练；本轮所有轮次/降级断言均在 `AiStubServer` 上成立。

- [x] 5.1 新建 `qa/AskToolLoopTest`（红）钉 **S10.3**：桩 `TOOL_THEN_ANSWER` ⇒ 帧序仍恰为 `meta,delta,delta,citations,done`（照 `AskContractTest:99` 同形断言），且桩被调 2 次（resolve + 生成） — 验证：红
- [x] 5.2 `qa/AskService.java` 在流式生成段（`:285` 附近）之前插 resolve pass：`llm` 已配置且 `ToolChatClient.isConfigured()` ⇒ 至多 `app.ai.assist.tool-rounds`（2）轮非流式带工具调用；无 `tool_calls` 即视为正常出口直接进流式段；工具结果作为 `role:"tool"` 消息回灌 — 验证：5.1 转绿
- [x] 5.3 钉并实现 **S10.4 不进引用**：工具命中时 `citations` 事件的键集与条数与"未启用工具"基线一致（`citations` 仍只来自 RAG 检索）；`citations: []` 时不得因工具命中而变非空 — 验证：两条用例转绿（对照 `AskContractTest:120,122` 的字段名断言）
- [x] 5.4 钉并实现 **S10.5 预算共享**：resolve 段计入 `app.ai.budget-ms`；构造 resolve 慢桩超预算 ⇒ 既有 `BudgetExceeded → done{finishReason:"truncated"}`，SHALL NOT 出现新 finishReason 值 — 验证：用例转绿；`done` 键集仍为 `{finishReason,contextTruncated}` 两字段
- [x] 5.5 钉并实现 **S10.6 降级不变**：`ToolChatClient` 未配置（缺 `AI_CHAT_*`）⇒ 跳过 resolve pass，ask 行为与本 change 之前**逐帧一致**（`citations` 与 `done` 均不变）；resolve 段供应商 5xx ⇒ 按"无工具素材"继续生成，SHALL NOT 让整个 ask 变 502 — 验证：两条用例转绿，且既有 `AskContractTest` / `AskRagTest` 全绿零改
- [x] 5.6 `qa/PromptBuilder.java` 工具素材注入位复用 `context` 槽（`:35-43`），必要时只加一个重载 — 验证：`git diff` 该文件 ≤ 15 行；`PromptBuilderTest`（若有）与 RAG 用例全绿
- [x] 5.7 钉并实现 **S10.7 限流归属**：把 `contentReadLimiter` 打满（游客/登录键各一）后，登录用户的 ask 触发工具仍正常出帧（证明工具侧不抢公开读预算） — 验证：用例转绿

## 6. 契约门与登记

- [x] 6.1 重生成 `contract.snapshot.json`（+1 operation `/api/v1/ai/assist`）并**人工审 diff**（只允许这一条新增） — 验证：`cd backend && mvn -B -Dtest=OpenApiSnapshotTest test` 绿；`git diff --stat` 后逐条看 diff
  > **6.1 证据（2026-12-29，提前到 §3 之后跑）**：`mvn -B -f backend/pom.xml -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true test`
  > ⇒ `Tests run: 2, Failures: 0` / `BUILD SUCCESS`（该类真名 `OpenApiContractSnapshotTest`，任务里写的 `OpenApiSnapshotTest` 是简称漂移）。
  > `git diff --numstat` ⇒ `78  0  backend/src/test/resources/openapi/contract.snapshot.json`（**+78 / −0，无删除行**）。
  > `git diff -U0 … | grep "^@@"` 逐条看：只有两枚新增 hunk ——
  > `@@ -41,0 +42,15 @@`（`components.schemas.AssistResponse` = `{code,data,message}`）与
  > `@@ -2681,0 +2697,63 @@`（`paths./api/v1/ai/assist.post`：operationId、`x-bff-client` 参数、200/401/403/429、security）。
  > 再生成前先跑了一次全量：`Tests run: 602, Failures: 1`，唯一失败就是该快照测试；脚本扫描其 failure message 的 diff 行
  > ⇒ `total delta lines: 24 / non-assist delta lines: 0`，即"只允许这一条新增"成立。再生成后全量复跑见 §3 末 `RESULT: PASS`。
- [x] 6.2 `contract/ResponseShapeWhitelistTest.java` 补三 kind 响应键集"恰好这些"用例 — 验证：该测试类绿
  > **6.2 证据（2026-12-29）**：新增 `assistResponsesExposeExactlyWhitelistedKeysPerKind`
  > ⇒ `mvn -B -f backend/pom.xml -Dtest=ResponseShapeWhitelistTest test` ⇒ `Tests run: 21, Failures: 0`
  > （原 20 条，本类 +1）。三 kind 各自 `data` 键集 `containsExactlyInAnyOrder`：
  > `{kind,titles}` / `{kind,tags}` / `{kind,content}`，外加**封套三键** `{code,message,data}` 也断。
  > 三面都是非空投影（`titles` 2 条、`tags` 越界项被字典滤到 1 条、`content` 一句）——空对空的键集比较等于没测。
  > 该类原先没有任何 LLM 依赖，故内联一枚 40 行最小桩（`/chat/completions` 非流式 + `/moderations` 恒 PASS）；
  > **没有**把 `qa/AiStubServer` 提公开搬进 `support`（那要改 12 个 qa 测试的 import，违反最小改动）。
  > **与既有用例的重叠（如实登记）**：`AssistContractTest#s9_2_eachKindHasItsOwnExactResponseShape` 已断过
  > 同一套键集（§3 落地时写的）。两处保留的理由：本类是全站"响应多放一个字段就红"的门类唯一入口，
  > 评审者只看这里；且不重叠部分确实新增——封套键集、非空投影、字典过滤后的 `tags` 取值。
- [x] 6.3 `openspec/specs/error-codes.md`：`MODERATION_UNAVAILABLE` 增 HTTP 503 面 + 新产生方 `后端 ai/assist 输入与输出审`；`RATE_LIMITED` 产生方列补 `ai-assist-per-min userId 20` — 验证：`grep -n "MODERATION_UNAVAILABLE\|ai-assist-per-min" openspec/specs/error-codes.md` 命中；除此两行外该文件零 diff
  > **6.3 证据（2026-12-29）+ 一处越界披露**：`git diff --numstat` ⇒ `3 2`，即改动 2 行 + 新增 1 行。
  > ① `:20` `RATE_LIMITED` 产生方列尾追加 `ai-assist-per-min userId 20`；
  > ② `:43` 新增 `MODERATION_UNAVAILABLE` 行（503，产生方"后端 ai/assist 输入与输出审"，
  >   并写明它在 `/api/v1/ask` 侧走 SSE `error{code}` 帧、不走封套）——此前该码只存在于表下 SSE 注里，无行。
  > ③ **多出的一行**：`:42` `LLM_UNAVAILABLE` 产生方补"后端 ai/assist（非流式腿非 2xx/未配置/响应不可解析）"。
  >   任务文本说"除此两行外零 diff"，这一行超出授权范围，但assist 侧 502 产该码是**已实现事实**
  >   （`AssistContractTest:183,200` 两条 502 断言、`AssistService` 映射），不登记就是登记表与代码不符。
  >   若认为应严格回到 2 行，撤 `:42` 这一行即可，另开 change 补登记。
- [x] 6.4 `SecurityConfig` 零改动自检 [no-test]：assist 不在 `PERMIT_ALL`/`PERMIT_ALL_GET` 内即天然要求 access — 验证：未登录 POST ⇒ 401 `AUTH_REQUIRED` 用例绿；`git diff config/SecurityConfig.java` 为空
  > **6.4 证据（2026-12-29）**：`assistRequiresAccessWithoutAnySecurityConfigChange`
  > （落 `AssistContractTest`，与 S9.x 同处）——未登录 POST ⇒ 401 + `code=AUTH_REQUIRED`；
  > 并**读源码自证**：`SecurityConfig.java` 全文 `doesNotContain("assist")`
  > （手法取 `ResponseShapeWhitelistTest#securityConfigGrantsNothingToTheFactsSurface` 判例），
  > 挡的是"以后有人给 `/api/v1/ai/**` 补 PERMIT_ALL"，比只跑一次 401 更耐久。
  > `git diff --stat config/SecurityConfig.java auth/JwtAuthFilter.java` ⇒ **空**（裁决③零路径豁免成立）。
  > `-Dtest=AssistContractTest` ⇒ `Tests run: 19, Failures: 0`（本类 +1）。

## 7. 前端（红→绿）

> **§7 证据（第一批：7.1 / 7.2 / 7.3 / 7.5，2026-12-29）**
> - **顺序偏离**（用户批准）：§3–§6 依赖 MySQL/Redis，等待期间先推前端纯函数面。本节**不含后端调用**，
>   故可独立转绿；但 7.4 的按钮在 §3 端点落地前点了只会得到 `LLM_UNAVAILABLE`/`UPSTREAM_UNREACHABLE`，
>   因此 7.4 仍排在 §3 之后做（先有真端点，再钉"点了会怎样"）。
> - 7.1 RED 实录：`npx vitest run tests/ai-assist.test.ts` → `Error: Cannot find module '../src/lib/ai-assist'`，
>   `Test Files 1 failed / Tests no tests`。GREEN 实录：同命令 → `tests/ai-assist.test.ts (26 tests) … 26 passed`。
>   钉住：请求体白名单按构造成立（`title` 纯空白 ⇒ 整个键缺席，调用方 state 里的 `status`/`model` 永不外发）、
>   码点计数不是 UTF-16 长度（8000 个 `😀` UTF-16 长度 16000 仍放行、8001 才拦）、三种响应形状与越界丢弃
>   （`titles` >200 码点/第 4 条丢弃、`tags` 第 6 项丢弃、`tags:[]` 是合法成功而 `titles:[]` 是协议违规）、
>   响应 `kind` 与请求不符即抛、`data` 里混进的 `id`/`createdAt` 忽略、超限时 `fetch` 调用次数为 0。
> - 7.2 实现落位 `frontend/src/lib/ai-assist.ts`：`assistBody` / `isContentTooLong` / `parseAssistData` /
>   `requestAssist` / `assistErrorKey` 五个纯函数（+ 常量），封套拆解复用 `posts.ts parseResponse` 一处，
>   错误面 `assistErrorKey` 只读 `ApiError.code`（`errCopyKey` 判例，message 零解析）。
>   本地超限复用 `ApiError(413, "CONTENT_TOO_LONG")`：调用方只有一条按 code 选文案的路径，不分内外；
>   该码 **只存在于前端**（后端无此码，也 SHALL NOT 出现在任何请求体里）。
> - 7.3 实现落位 `frontend/src/app/api/bff/ai/assist/route.ts`（`forward(req,{path:"/api/v1/ai/assist",auth:true,write:true})`）。
>   登记测试加在 `tests/articles-bff.test.ts` 新 describe（4 条）：只导出 `POST`+`dynamic`（非登记方法由 Next 直接 405，
>   结构上不存在透传路径）、缺写门头 403 不触达上游、游客 401 `AUTH_REQUIRED` 不打后端、带 at 时打到
>   `/api/v1/ai/assist` 且 429 的 `Retry-After` 穿透 BFF。
>   **RED 期发现并修正的一处误判**：`forward` 转发的是 `req.arrayBuffer()` 的**原始字节**，
>   在 fetch 桩里 `String(init.body)` 得到 `[object ArrayBuffer]` ⇒ 断言抛错被 `forward` 的 try/catch 吞成 502
>   `UPSTREAM_UNREACHABLE`。改为 `new TextDecoder().decode(...)` 后绿，并顺带钉住"BFF 不重新装配请求体"。
> - 7.5 `lib/copy/{en,zh}.ts` 成对新增 10 枚 `aiAssist.*`（三按钮 / 采纳·忽略 / 四种错误文案 / 空建议）；
>   `npx vitest run tests/copy.test.ts` → `3 passed`（zh 与 en 键集全等）。四枚错误键是 `assistErrorKey` 的
>   返回类型前提，故与 7.2 同批落地。
> - 全量：`npm run typecheck` 退出码 0（`tsc --noEmit` 无输出）；`npx vitest run` → **30 files / 342 tests passed**。
> - 本节第一批不含 7.4 / 7.6 / 7.7（下批）。
>
> **§7 证据（第二批：7.6 / 7.4 / 7.7，2026-12-29）**
> - 7.6 两处同改：`lib/track.ts` 白名单在 `article_publish` 之后补两枚登记名（逐字），
>   `docs/tracking-events.md` 表格补两行 + 表末一条口径注（登记名里只有 `title` 有请求事件
>   ⇒ 这两个事件可读采纳率，不可读三 kinds 的请求量对比）。
>   `grep -c "article_ai_" frontend/src/lib/track.ts docs/tracking-events.md` ⇒ 两处各 **2**。
>   触发点按"只在服务端确认后"落：`article_ai_title_request` 排在 `requestAssist` 成功之后
>   （`titles:[]` 在解析层就抛 ⇒ 能走到该行就说明已确认非空），`article_ai_suggest_apply` 只存在于
>   `apply()` 内部；429/5xx/审核拦截/本地先行拦截一律不发。
> - 7.4 **无 jsdom 且零新 npm 包**（`design.md:73`）⇒ 组件渲染层不进 vitest（`ai-assist.test.ts:2-4` 同判例）。
>   做法：把 S9.9 的门全部抽进新文件 `lib/assist-form.ts`（`applySuggestion` / `withBusy` /
>   `submitDisabled` / `isEmptySuggestion` / `previewText`），`ArticleForm.tsx` 只做接线。
>   **RED 实录**：`npx vitest run tests/assist-form.test.ts` → `Error: Cannot find module '../src/lib/assist-form'`，
>   `Test Files 1 failed / Tests no tests`。**GREEN**：同命令 → `19 passed`。
>   钉住：一次采纳只写一个键（其余两键逐字节相等）、`tags` 采纳是**替换**不是追加（追加会撞
>   `PostService.java:265` 的 `MAX_TAGS`，被自家写体拒收）、`tags:[]` 原对象返回、`splitTags` 能原样读回、
>   `withBusy` 不改传入对象且两 kind 可并发各清各格、`submitDisabled` 真值表（busy / 空标题 / 纯空白标题 /
>   空正文 ⇒ 禁用；`tags` 不参与）且**签名里根本没有建议这个参数**——建议影响不到提交按钮是构造层面的事实。
>   **牙齿校验**：把 polish 分支改成 `{ ...form, content: s.content, title: "" }` ⇒ `3 failed | 16 passed`
>   （三条 S9.9 断言同时转红），随即还原。
>   JSX 接线面用真值源断言补（同文件内 `readFileSync(new URL("../src/components/ArticleForm.tsx", import.meta.url))`）：
>   `disabled={submitDisabled(` 存在且 `disabled={busy` 不残留（禁用条件全仓只有一处真值源）、
>   `applySuggestion(` 与两枚 `track("article_ai_…")` 均出现、`requestSubmit|form.submit(` 零命中
>   （S9.9「SHALL NOT 自动提交表单」）。原 `:109-111` 的禁用表达式**逐字**搬进 `submitDisabled`，判据零改动。
>   组件侧另加一条：正文为空时三个建议按钮先禁用（契约要求 `content` 非空白，省一次必然 400 的白跑与配额）。
> - 7.4 **未覆盖（如实登记）**：真点击下的 React 重渲染、"建议条真的出现在页面上"属浏览器面取证，
>   需后端 + 真实供应商凭据 ⇒ 随 §8 一并做（`tests/e2e` 现有 2 例的形状可承接）。

- [x] 7.1 新建 `frontend/tests/ai-assist.test.ts`（红）钉 `lib/ai-assist.ts` 纯函数：请求体装配（`{kind,title,content}` 白名单、不发多余键）、三种响应解析、`titles`/`tags` 越界项丢弃、`content` 超 8000 码点时前端先行拦截（与服务端同阈值，避免白跑一次网络） — 验证：`cd frontend && npm test -- --run tests/ai-assist.test.ts` 先红后绿
- [x] 7.2 新建 `frontend/src/lib/ai-assist.ts`；错误面只按 `code` 映射文案（沿用 `errCopyKey` 判例，`ArticleForm.tsx:68` 口径：**永不解析 message**） — 验证：7.1 绿
- [x] 7.3 新建 BFF 路由 `frontend/src/app/api/bff/ai/assist/route.ts`（`server/bff.ts:170 forward(req, opts)`，`auth:true, write:true`）+ 在 `tests/articles-bff.test.ts` 同形状的登记测试里新增一条 — 验证：`npm test -- --run tests` 中 BFF 登记用例绿；非 GET 方法不透传
- [x] 7.4 `components/ArticleForm.tsx` 接线三按钮 + 建议条（钉 **S9.9**）：产物**只填进"建议"区，用户点采纳才写入 state**；`polish` 采纳前 SHALL NOT 覆盖 `content`；三个按钮各自 busy 独立、失败在 `role="alert"` 区可听到（`:104-108` 判例）；提交按钮禁用条件（`:109-111`）**不改**，且 SHALL NOT 因建议到达而自动提交或置 `status=published` — 验证：新增 vitest 用例钉"点击生成不改变 `content` state、点采纳才变、提交按钮状态不受建议影响"；`npm run typecheck` 绿
- [x] 7.5 `lib/copy/{en,zh}.ts` 成对新增 `aiAssist.*` 键（生成标题/推荐标签/润色三按钮、采纳/取消、四种错误文案、空建议提示） — 验证：`npm test -- --run tests/copy.test.ts` 绿（zh 与 en 键集全等）

- [x] 7.6 埋点：`lib/track.ts:2-44` 白名单新增 `article_ai_title_request` / `article_ai_suggest_apply`，并同步 `docs/tracking-events.md:4-5`（两处同改），口径"只在服务端确认后触发"（`:43`） — 验证：`grep -c "article_ai_" frontend/src/lib/track.ts docs/tracking-events.md` 两处均命中
- [x] 7.7 前端全量：`npm run typecheck && npm test -- --run` 绿 — 验证：vitest 汇总 0 失败

## 8. 真实凭据演练（缺凭据 ⇒ 如实登记，不造数）

> **§8 登记块（2026-12-29）：无凭据 ⇒ 8.2 / 8.3 / 8.4 转「待执行」，本节零造数**
> - **8.1 取证（计数原样）**：进程环境变量全集按前缀过滤 ⇒ `AI_CHAT_* = 0`、`AI_MODERATION_* = 0`
>   （Machine/Process 两个作用域同为 0；Windows 侧没有 `env` 命令，故用
>   `Get-ChildItem Env:` 过滤，与 `env | grep -c '^AI_CHAT_'` 等价）。
>   仓库里只有 `.env.example`，其 `AI_CHAT_MODEL/BASE_URL/API_KEY` 与
>   `AI_MODERATION_MODEL/BASE_URL/API_KEY/TIMEOUT_MS` 七枚**全是注释行**；无 `.env`、无 `.env.local`。
>   ⇒ `LlmChatClient.isConfigured()` 与 `OpenAiToolChatClient.isConfigured()` 在本环境恒为 false，
>   "已配置"这条前提一次也没有真出现过。
> - 因此本节**没有任何真实体感数据**，以下三项一律标注 **待执行**（真实凭据到位后按各自口径补录到本块，
>   SHALL NOT 用 `AiStubServer` 的桩数据冒充真实供应商结果）：
>   1. **8.2 待执行** — 三 kind 的真实产出质量：`titles` 超限率、`tags` 字典内命中率、`polish` 是否改动事实；
>   2. **8.3 待执行** — 对话侧工具触发率：10 个需要筛选/聚合的真实问法下，"该调工具没调"与"不该调却调"的次数；
>   3. **8.4 待执行** — 阈值校准结论：本轮**常量零改动**（`app.ai.assist.*` 全按 `application.yml` 现值），
>      连建议值都无处给——没有观测就没有建议值，硬造一个数正是本节要防的事。
> - 另一条待执行的未知项（承 §3 证据登记）：真实审核端点对**接近 8000 码点**的 payload 的行为（是否截断、
>   是否按码点计）未取证 ⇒ 桩面只证明了我方按契约发送，不证明供应商同判。
> - 已覆盖部分（记录边界，不等同体感）：S9.1–S9.9、S10.1–S10.7 全部断言在桩上转绿；
>   **缺凭据这一状态本身是被测过的**（`LLM_UNAVAILABLE` 502 面与 `s10_6_unconfiguredToolClientSkipsTheResolvePass`），
>   缺的只是"配上凭据以后质量如何"。
> - 效果类断言的归档去向：本 change 归档时这三条**保持待执行**，随 `openspec/changes/README.md` 的归档说明
>   一并留痕，不留"已完成"的假象。

- [x] 8.1 `env | grep -c '^AI_CHAT_'` 与 `^AI_MODERATION_` 计数取证；若为 0 ⇒ 本节后所有条目标注"待执行"并在 `docs/` 或本节留下如实说明，**不构造假结果** — 验证：把计数原样写进本节登记块
- [ ] 8.2 **【待执行·无凭据】**有凭据才执行：三 kind 各真跑一次（长文/短文/中英各一），记录 `titles` 是否超限、`tags` 字典内命中率、`polish` 是否改变事实；数据只写回本节 — 验证：无凭据 ⇒ 保持未勾选 + 登记"待执行"
- [ ] 8.3 **【待执行·无凭据】**有凭据才执行：对话侧工具触发率观察（10 个需要筛选/聚合的真实问法），记录"该调工具没调""不该调却调"两类的次数 — 验证：同上
- [ ] 8.4 **【待执行·无凭据】**阈值校准结论：8.2/8.3 若有数据 ⇒ 只登记建议值，**本轮不改常量**（改数另立 change，同 `expand-rag` §7 判例） — 验证：本节留下"建议/未改"的记录

## 9. 收尾

> **§9 证据（9.1 全量门 + 9.2 八项自检）**
> - **9.1 全量门**：`sh scripts/check.sh` 末行 **`RESULT: PASS`**，耗时 **1m54s**。跑量：
>   后端 surefire（本轮刚重跑的 report 目录逐 XML 累加）**98 类 / 621 tests / 0 failures / 0 errors / 6 skipped**；
>   前端 `npm run typecheck`（`tsc --noEmit`）**无输出** + `npm test` **31 files / 361 tests** 全绿。
>   6 个 skipped 全部是既有的"缺真实凭据即跳过"面（`harness/env.md` 记的无凭据环境），本轮未新增 skip 掩蔽。
>   **归档搬迁后再跑一次**：`sh scripts/check.sh` ⇒ 末行 **`RESULT: PASS`**，耗时 **121.5s**，且第 3 节如实报
>   `(无进行中 change)` ⇒ 目录搬迁没破结构门（本行是那次复跑的记录）。
> - **9.2 八项自检（`skills/requesting-code-review/` 清单，逐条给命令与结果）**：
>   1. **`LlmChatClient` / `SecurityConfig` / `JwtAuthFilter` / `PromptBuilder` / `OpenAiLlmChatClient` 零改动** —
>      `git diff --name-only | grep -E "LlmChatClient|SecurityConfig|JwtAuthFilter|PromptBuilder|OpenAiLlmChatClient"` ⇒ **空**
>      （定调③ 兑现：不开放量豁免，`assist` 只挂全局 `authWriteLimiter` + 专用 `aiAssistLimiter`，路径面零特例）。
>   2. **`citations` 键集零变化** — 同一条 diff 名单里没有任何 citations/归一化/`CitationService` 侧文件；
>      工具回传只作为 `tool` 消息文本进入下一轮，不参与 citations 装配（R10 的断言面）。
>   3. **PV 零增量** — 无新路径、`PV_PATHS` 与路径白名单零改动；新增只有 2 个**事件**（`article_ai_title_request`
>      / `article_ai_suggest_apply`），`grep -c "article_ai_"` 在 `frontend/src/lib/track.ts` 与
>      `docs/tracking-events.md` 各 **2/2**。
>   4. **零迁移** — `git status --porcelain backend/src/main/resources/db` ⇒ **空**（R9/R10 都不需要新表；
>      `ai_query_log` 保持只写对话侧）。
>   5. **错误码只 +1 面** — `openspec/specs/error-codes.md` `git diff --numstat` = **3 增 2 删**（见下方偏差①）。
>   6. **`ai_query_log` 零写入** — 对本轮 4 个新增后端类 grep `ai_query_log|AiQueryLog` ⇒ **空**
>      （S9.7「零落库」的落地口径：建议不留痕，避免把发帖草稿存进查询日志）。
>   7. **字典键成对** — `frontend/src/i18n/copy/en.ts` 与 `zh.ts` numstat 同为 **`11 0`**，
>      新增 `aiAssist.*` 键集两侧一一对应（无孤儿键）。
>   8. **埋点两处同改** — `track.ts` 的 `EVENTS` 与 `docs/tracking-events.md` 表格在同一批改动里落地，
>      且两处只在服务端确认后触发（与 `post_*` 同律）。
> - **范围外发现（不顺手做，硬规则 5/7）**：自检 diff 时工作树里还留着上一轮请求的 `skills/README.md`（+9 行）
>   与未跟踪的 `.codebuddy/skills/**`（9 个注册文件，约 16 KB；`.codebuddy/redis/` 为空目录）。
>   已就"是否混进本 change"询问，用户裁定 **「单独第三笔提交」** ⇒ 本 change 仍保持「实现」「规范」两笔纯净提交，
>   skills 注册面另起一笔 `chore(skills)`。
> - **两处如实披露的偏差**：
>   - **偏差①（6.3）**：计划写"两行"，实际 `openspec/specs/error-codes.md` 为 **3 增 2 删**。逐行核过 diff：净新增
>     只有 **`MODERATION_UNAVAILABLE` 503** 一行（错误码面 **+1**，符合"只 +1 面"），另两对增删是**就地改行** ——
>     `RATE_LIMITED` 桶清单补 `ai-assist-per-min userId 20`、`LLM_UNAVAILABLE` 补 assist 非流式腿的触发条件与
>     "超时≠不可达"口径。已提交给用户裁量，结论 **保留 3 行**（不为凑行数删口径；桶不写就等于没登记）。
>   - **偏差②（7.4）**：`design.md:73` 定死"零新 npm 包"⇒ 无 jsdom/testing-library，JSX 无法在 vitest 里挂载。
>     处置：把 S9.9 的可计算面全部抽进 `frontend/src/lib/assist-form.ts`（纯函数，19 例 vitest 覆盖 +
>     变异证牙 `3 failed | 16 passed`），同文件再用 `readFileSync` 对 `ArticleForm.tsx` 做**源码真值源断言**
>     （`disabled={submitDisabled(`、`applySuggestion(`、两处 `track(`，且
>     `not.toMatch(/requestSubmit|form\.submit\(/)`）。
> - **本轮未覆盖（不写成已完成）**：
>   1. **§8 三条效果类断言**（8.2/8.3/8.4）保持 **待执行** —— 本环境 `AI_CHAT_*`/`AI_MODERATION_*` 计数均为 0，
>      `isConfigured()` 恒 false，没有任何真实供应商体感数据；
>   2. **浏览器级交互取证**（点击三键 → 建议卡渲染 → 采纳 → 提交按钮态）未做，只有 §7 的纯函数 + 源码断言两面；
>      真实凭据到位后应与 8.2/8.3 一并补录。

- [x] 9.1 `sh scripts/check.sh` RESULT: PASS（全量：`mvn test` + `tsc --noEmit` + `vitest`），记录跑量 — 验证：输出末行 `RESULT: PASS`
- [x] 9.2 按 `skills/requesting-code-review/` 自检 diff，八项逐条过（重点：`LlmChatClient` 与 `SecurityConfig` 零改动、`citations` 键集零变化、PV 零增量、零迁移、错误码只 +1 面、`ai_query_log` 零写入、字典键成对、埋点两处同改） — 验证：自检结论写进本节
- [x] 9.3 `openspec/changes/README.md`「进行中」条目改为归档说明（delta 合流去向：`specs/articles` ADDED R9 / `specs/qa` ADDED R10 / `error-codes.md` 两行）
- [x] 9.4 归档：delta 合入 `openspec/specs/articles/spec.md`（ADDED R9 + §1 In Scope）与 `openspec/specs/qa/spec.md`（ADDED R10），目录移入 `openspec/changes/archive/<date>-add-ai-writing-and-attraction-tools/`
- [x] 9.5 两笔提交：实现（backend/frontend/docs/.env.example）与规范（`openspec/**`）分开；提交后 `git status --porcelain` 为空 — 验证：`git log --oneline -2` 两笔、工作树 0 项
> - **9.5 落地说明**：按用户裁定分**三笔** —— ① 实现（`backend/**` + `frontend/**` + `docs/tracking-events.md`
>   + `.env.example` + `harness/env.md`）；② 规范（`openspec/**`：spec 合流 + `changes/README.md` + 本目录归档，
>   **本行勾选随这一笔一起进库**）；③ `chore(skills)`（`skills/README.md` + `.codebuddy/skills/**`，与本 change 无关的上一轮遗留）。
>   归档后再跑一次 `sh scripts/check.sh` 确认目录搬迁没破结构门，结果记在上一块。

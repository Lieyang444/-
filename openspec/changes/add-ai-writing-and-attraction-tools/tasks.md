# Tasks: add-ai-writing-and-attraction-tools

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 前置：proposal 批准节的**四点定调**全部落定，否则不得从 1.1 起。
> 凭据现实：本机 `env | grep -c '^AI_'` = 0 ⇒ 一切效果类断言只能用 `AiStubServer` 桩钉**行为**；
> 真实体感一律走 §8 如实登记，**不造数**（判例 `archive/2026-12-28-expand-rag-knowledge-base` §7）。

## 1. 基座与配置（零迁移）

- [ ] 1.1 `backend/src/main/resources/application.yml` 新增 `app.rate-limit.ai-assist-per-min: 20`（挂在 `:78` `ask-per-min` 旁）与 `app.ai.assist.{max-content-codepoints:8000, titles:3, tags:5, polish-timeout-ms:12000, tool-rounds:2}` — 验证：`grep -n "ai-assist-per-min\|assist:" backend/src/main/resources/application.yml` 命中，`mvn -B -q test-compile` 通过
- [ ] 1.2 `config/RateLimitConfig.java` 新增 `@Bean aiAssistLimiter`（`Duration.ofMinutes(1)`，键 `u:<sub>`），照 `:69-71` `askLimiter` 形状写，并补一条"为什么不借 authWriteLimiter"的行内注释（D10） — 验证：`grep -n "aiAssistLimiter" config/RateLimitConfig.java` 命中 1 处 @Bean
- [ ] 1.3 `support/AbstractIntegrationTest.java` 的清场段（`:65-117`）挂上 `aiAssistLimiter` 复位 — 验证：新增一条"连发 21 次 assist 才 429"的用例能在干净基座上跑绿（先只做复位，用例在 3.x）
- [ ] 1.4 `qa/AiStubServer.java` 扩展：新增 `Mode.TOOL_CALL`（非流式响应含 `choices[0].message.tool_calls` + `finish_reason:"tool_calls"`）与 `Mode.TOOL_THEN_ANSWER`（按调用序号第一次回 tool_calls、第二次回普通 content）；沿用 `lastBody` 捕获请求 JSON；新增 `toolChoiceSeen` 便于断言请求体确实带了 `tools` — 验证：桩单测（或 2.1 用例）能观测到两种模式；`chatCalls` 计数仍自洽
- [ ] 1.5 [no-test] `.env.example` 与 `harness/env.md` 补 `AI_ASSIST_*` 无新增判据的说明（复用 `AI_CHAT_{MODEL,BASE_URL}`），并登记 4 枚 `app.ai.assist.*` 语义 — 验证：`grep -n "AI_CHAT_BASE_URL" .env.example harness/env.md` 命中且文档无"新增 *_MODEL"字样

## 2. 非流式 tools 客户端（D1）

- [ ] 2.1 新建 `qa/ToolChatClientTest`（红）：未配置（缺 `AI_CHAT_MODEL` 或 `AI_CHAT_BASE_URL`）⇒ `isConfigured()==false` 且 `complete()` 抛 `LlmStreamException("LLM_UNAVAILABLE")`；配齐 ⇒ 打桩端点返回文本 — 验证：`cd backend && mvn -B -Dtest=ToolChatClientTest test` 先红（类不存在）
- [ ] 2.2 新建 `qa/ToolChatClient.java`（接口 + `Completion`/`ToolCall`）与 `OpenAiToolChatClient.java` 实现：请求体逐字 `model/messages/tools/tool_choice:"auto"`，`Authorization` 仅在 `AI_CHAT_API_KEY` 非空时发（与 `OpenAiLlmChatClient` 同口径）；解析 `choices[0].message.{content,tool_calls}` 与 `finish_reason`；`arguments` 原样保留为 JSON 串不预先解析；超时→`LLM_TIMEOUT`、供应商 5xx→`LLM_UNAVAILABLE` — 验证：2.1 转绿；断言 `stub.lastBody` 含 `tools` 数组且长度 2
- [ ] 2.3 补一条"供应商没回 tool_calls 是正常出口"的用例：`finish_reason:"stop"` ⇒ `Completion.toolCalls()` 为空列表（**不是 null**） — 验证：同一测试类转绿
- [ ] 2.4 `LlmChatClient.java` 与 `OpenAiLlmChatClient.java` 零改动自检 [no-test] — 验证：`git diff --stat backend/src/main/java/com/myfirstproject/backend/qa/LlmChatClient.java backend/src/main/java/com/myfirstproject/backend/qa/OpenAiLlmChatClient.java` 输出为空

## 3. assist 端点（specs/articles R9，S9.1–S9.8）

- [ ] 3.1 新建 `qa/AssistContractTest`（红）钉 **S9.1/S9.2**：`kind=title` 200 且响应键集恰为 `{kind,titles}`、`titles` ≤3 条每条 ≤200 码点；`kind=tags` 键集 `{kind,tags}`；`kind=polish` 键集 `{kind,content}` — 验证：`mvn -B -Dtest=AssistContractTest test` 红（404/键集不符）
- [ ] 3.2 新建 `qa/AssistController.java` + `qa/AssistService.java`：`POST /api/v1/ai/assist`，未登录 401 `AUTH_REQUIRED`（不入 `PERMIT_ALL*`），`kind` 三值裁决 — 验证：3.1 转绿
- [ ] 3.3 钉并实现 **S9.3** 校验矩阵：body 白名单 `{kind,title,content}` ⇒ `UNKNOWN_FIELD` 400（判定先于业务校验，复用 ask 白名单判例 `AskService.java:169-175`）；`kind` 非三值 ⇒ `VALIDATION_FAILED` 且 `fieldErrors[].field=="kind"`；`content` blank/超 8000 码点 ⇒ 同码 `field=="content"` — 验证：新增 4 条用例转绿，且**桩 `chatCalls` 增量为 0**（校验失败零生成调用）
- [ ] 3.4 钉并实现 **S9.4** 长度守卫：桩回 240 码点标题 ⇒ 该条**被丢弃**、只回合规条；全部超限 ⇒ 502 `LLM_UNAVAILABLE`（生成物不可用），SHALL NOT 把超限文本回给表单；`polish` 输出 > `8000+200` 码点同判 — 验证：两条用例转绿，断言响应体不出现哨兵长串
- [ ] 3.5 钉并实现 **S9.5** 审核 fail-closed 四态：输入 REJECTED ⇒ 400 `MODERATION_REJECTED` 且 `chatCalls` 增量 0；输入 UNAVAILABLE ⇒ 503 `MODERATION_UNAVAILABLE`；输出 REJECTED ⇒ 400 且**不回显生成物**（断言哨兵词不出现）；输出 UNAVAILABLE ⇒ 503 且 `titles` 不出现在响应 — 验证：`AssistContractTest` 四态用例转绿（用 `modMode`/`modPassThrough` 既桩开关）
- [ ] 3.6 钉并实现 **S9.6** 限流：第 21 次/分 ⇒ 429 `RATE_LIMITED` + `Retry-After`；且同键打满 assist 桶后 `POST /api/v1/articles` 仍 201（专属桶不外溢），反向打满 `authWriteLimiter` 时 assist 也 429（如实记录 filter 层耦合，D10） — 验证：三条用例转绿
- [ ] 3.7 钉并实现 **S9.7** 零落库：成功调用 assist 后全表行数与调用前逐表相等（重点 `articles` / `ai_query_log` / `index_outbox`），日志走 slf4j — 验证：清表基座上的行数断言转绿
- [ ] 3.8 钉并实现 **S9.8** 标签取值域：桩回 3 条含 1 条字典外 ⇒ 只回 2 条；桩回全字典外 ⇒ 200 `{tags:[]}`（不 5xx、不造标签）；返回值域来自 `tags` 表 `name`（**新增字典行后取值域跟着变，证明非硬编码**） — 验证：三条用例转绿
- [ ] 3.9 全量后端绿 + 错误码核对：`cd backend && mvn -B test`；`specs/error-codes.md` 只允许 `MODERATION_UNAVAILABLE`（+503 面）与 `RATE_LIMITED`（产生方列补 `ai-assist-per-min`）两行变化 — 验证：surefire `TEST-*.xml` 无 failure；`git diff --stat openspec/specs/error-codes.md` 后由 §6 落地

## 4. 工具注册表与景点工具（specs/qa R10，S10.1/S10.2）

- [ ] 4.1 新建 `qa/AttractionToolsTest`（红）钉 **S10.2 零副作用**：调用 `get_attraction`/`search_attractions` 前后 `page_view` 行数**逐字节相等**（对照：先经 HTTP `GET /api/v1/attractions/{slug}` 会 +1，证明断言有牙） — 验证：红（当前无工具类）
- [ ] 4.2 新建 `qa/AiToolRegistry.java`（`@Component`）：两张 OpenAI function schema（`search_attractions`、`get_attraction`）+ 按名分派；补一条"注册表名字集 == 实现名字集"的自检用例（D2 代价的钉法） — 验证：4.1 部分转绿；schema 键集断言（`type/name/parameters/required`）通过
- [ ] 4.3 `guides/GuidesService.java` 新增 `toolFact(slug)`：published-only（`attractions.status='published'` **且** `attraction_guides.status='published'`，与 `detail():325` 同条件）、返回紧凑投影、**不碰 `pv`**；补一条"`toolFact` 与 `detail` 同 slug 的同名字段值相等"用例（D5 代价的钉法） — 验证：4.1 全绿；draft 景点经工具查询与公开读同形不可见
- [ ] 4.4 `search_attractions` 复用 `GuidesService.list(city, tag, cursor, sort, page, size, null)`（无 PV）；`keyword` 只做 name 子串过滤（不发明全文检索）；`limit` 越界夹到 5 — 验证：三条用例（city 命中 / tag 命中 / limit 夹取）转绿
- [ ] 4.5 工具错误口径：未知工具名、`arguments` 非法 JSON、slug 非法形状 ⇒ 均返回**错误 JSON 字符串**（给模型看），SHALL NOT 抛异常、SHALL NOT 5xx；查到 0 条返回 `[]` — 验证：三条用例转绿

## 5. 对话侧接工具（specs/qa R10，S10.3–S10.7）

- [ ] 5.1 新建 `qa/AskToolLoopTest`（红）钉 **S10.3**：桩 `TOOL_THEN_ANSWER` ⇒ 帧序仍恰为 `meta,delta,delta,citations,done`（照 `AskContractTest:99` 同形断言），且桩被调 2 次（resolve + 生成） — 验证：红
- [ ] 5.2 `qa/AskService.java` 在流式生成段（`:285` 附近）之前插 resolve pass：`llm` 已配置且 `ToolChatClient.isConfigured()` ⇒ 至多 `app.ai.assist.tool-rounds`（2）轮非流式带工具调用；无 `tool_calls` 即视为正常出口直接进流式段；工具结果作为 `role:"tool"` 消息回灌 — 验证：5.1 转绿
- [ ] 5.3 钉并实现 **S10.4 不进引用**：工具命中时 `citations` 事件的键集与条数与"未启用工具"基线一致（`citations` 仍只来自 RAG 检索）；`citations: []` 时不得因工具命中而变非空 — 验证：两条用例转绿（对照 `AskContractTest:120,122` 的字段名断言）
- [ ] 5.4 钉并实现 **S10.5 预算共享**：resolve 段计入 `app.ai.budget-ms`；构造 resolve 慢桩超预算 ⇒ 既有 `BudgetExceeded → done{finishReason:"truncated"}`，SHALL NOT 出现新 finishReason 值 — 验证：用例转绿；`done` 键集仍为 `{finishReason,contextTruncated}` 两字段
- [ ] 5.5 钉并实现 **S10.6 降级不变**：`ToolChatClient` 未配置（缺 `AI_CHAT_*`）⇒ 跳过 resolve pass，ask 行为与本 change 之前**逐帧一致**（`citations` 与 `done` 均不变）；resolve 段供应商 5xx ⇒ 按"无工具素材"继续生成，SHALL NOT 让整个 ask 变 502 — 验证：两条用例转绿，且既有 `AskContractTest` / `AskRagTest` 全绿零改
- [ ] 5.6 `qa/PromptBuilder.java` 工具素材注入位复用 `context` 槽（`:35-43`），必要时只加一个重载 — 验证：`git diff` 该文件 ≤ 15 行；`PromptBuilderTest`（若有）与 RAG 用例全绿
- [ ] 5.7 钉并实现 **S10.7 限流归属**：把 `contentReadLimiter` 打满（游客/登录键各一）后，登录用户的 ask 触发工具仍正常出帧（证明工具侧不抢公开读预算） — 验证：用例转绿

## 6. 契约门与登记

- [ ] 6.1 重生成 `contract.snapshot.json`（+1 operation `/api/v1/ai/assist`）并**人工审 diff**（只允许这一条新增） — 验证：`cd backend && mvn -B -Dtest=OpenApiSnapshotTest test` 绿；`git diff --stat` 后逐条看 diff
- [ ] 6.2 `contract/ResponseShapeWhitelistTest.java` 补三 kind 响应键集"恰好这些"用例 — 验证：该测试类绿
- [ ] 6.3 `openspec/specs/error-codes.md`：`MODERATION_UNAVAILABLE` 增 HTTP 503 面 + 新产生方 `后端 ai/assist 输入与输出审`；`RATE_LIMITED` 产生方列补 `ai-assist-per-min userId 20` — 验证：`grep -n "MODERATION_UNAVAILABLE\|ai-assist-per-min" openspec/specs/error-codes.md` 命中；除此两行外该文件零 diff
- [ ] 6.4 `SecurityConfig` 零改动自检 [no-test]：assist 不在 `PERMIT_ALL`/`PERMIT_ALL_GET` 内即天然要求 access — 验证：未登录 POST ⇒ 401 `AUTH_REQUIRED` 用例绿；`git diff config/SecurityConfig.java` 为空

## 7. 前端（红→绿）

- [ ] 7.1 新建 `frontend/tests/ai-assist.test.ts`（红）钉 `lib/ai-assist.ts` 纯函数：请求体装配（`{kind,title,content}` 白名单、不发多余键）、三种响应解析、`titles`/`tags` 越界项丢弃、`content` 超 8000 码点时前端先行拦截（与服务端同阈值，避免白跑一次网络） — 验证：`cd frontend && npm test -- --run tests/ai-assist.test.ts` 先红后绿
- [ ] 7.2 新建 `frontend/src/lib/ai-assist.ts`；错误面只按 `code` 映射文案（沿用 `errCopyKey` 判例，`ArticleForm.tsx:68` 口径：**永不解析 message**） — 验证：7.1 绿
- [ ] 7.3 新建 BFF 路由 `frontend/src/app/api/bff/ai/assist/route.ts`（`server/bff.ts:170 forward(req, opts)`，`auth:true, write:true`）+ 在 `tests/articles-bff.test.ts` 同形状的登记测试里新增一条 — 验证：`npm test -- --run tests` 中 BFF 登记用例绿；非 GET 方法不透传
- [ ] 7.4 `components/ArticleForm.tsx` 接线三按钮 + 建议条（钉 **S9.9**）：产物**只填进"建议"区，用户点采纳才写入 state**；`polish` 采纳前 SHALL NOT 覆盖 `content`；三个按钮各自 busy 独立、失败在 `role="alert"` 区可听到（`:104-108` 判例）；提交按钮禁用条件（`:109-111`）**不改**，且 SHALL NOT 因建议到达而自动提交或置 `status=published` — 验证：新增 vitest 用例钉"点击生成不改变 `content` state、点采纳才变、提交按钮状态不受建议影响"；`npm run typecheck` 绿
- [ ] 7.5 `lib/copy/{en,zh}.ts` 成对新增 `aiAssist.*` 键（生成标题/推荐标签/润色三按钮、采纳/取消、四种错误文案、空建议提示） — 验证：`npm test -- --run tests/copy.test.ts` 绿（zh 与 en 键集全等）
- [ ] 7.6 埋点：`lib/track.ts:2-44` 白名单新增 `article_ai_title_request` / `article_ai_suggest_apply`，并同步 `docs/tracking-events.md:4-5`（两处同改），口径"只在服务端确认后触发"（`:43`） — 验证：`grep -c "article_ai_" frontend/src/lib/track.ts docs/tracking-events.md` 两处均命中
- [ ] 7.7 前端全量：`npm run typecheck && npm test -- --run` 绿 — 验证：vitest 汇总 0 失败

## 8. 真实凭据演练（缺凭据 ⇒ 如实登记，不造数）

- [ ] 8.1 `env | grep -c '^AI_CHAT_'` 与 `^AI_MODERATION_` 计数取证；若为 0 ⇒ 本节后所有条目标注"待执行"并在 `docs/` 或本节留下如实说明，**不构造假结果** — 验证：把计数原样写进本节登记块
- [ ] 8.2 有凭据才执行：三 kind 各真跑一次（长文/短文/中英各一），记录 `titles` 是否超限、`tags` 字典内命中率、`polish` 是否改变事实；数据只写回本节 — 验证：无凭据 ⇒ 保持未勾选 + 登记"待执行"
- [ ] 8.3 有凭据才执行：对话侧工具触发率观察（10 个需要筛选/聚合的真实问法），记录"该调工具没调""不该调却调"两类的次数 — 验证：同上
- [ ] 8.4 阈值校准结论：8.2/8.3 若有数据 ⇒ 只登记建议值，**本轮不改常量**（改数另立 change，同 `expand-rag` §7 判例） — 验证：本节留下"建议/未改"的记录

## 9. 收尾

- [ ] 9.1 `sh scripts/check.sh` RESULT: PASS（全量：`mvn test` + `tsc --noEmit` + `vitest`），记录跑量 — 验证：输出末行 `RESULT: PASS`
- [ ] 9.2 按 `skills/requesting-code-review/` 自检 diff，八项逐条过（重点：`LlmChatClient` 与 `SecurityConfig` 零改动、`citations` 键集零变化、PV 零增量、零迁移、错误码只 +1 面、`ai_query_log` 零写入、字典键成对、埋点两处同改） — 验证：自检结论写进本节
- [ ] 9.3 `openspec/changes/README.md`「进行中」条目改为归档说明（delta 合流去向：`specs/articles` ADDED R9 / `specs/qa` ADDED R10 / `error-codes.md` 两行）
- [ ] 9.4 归档：delta 合入 `openspec/specs/articles/spec.md`（ADDED R9 + §1 In Scope）与 `openspec/specs/qa/spec.md`（ADDED R10），目录移入 `openspec/changes/archive/<date>-add-ai-writing-and-attraction-tools/`
- [ ] 9.5 两笔提交：实现（backend/frontend/docs/.env.example）与规范（`openspec/**`）分开；提交后 `git status --porcelain` 为空 — 验证：`git log --oneline -2` 两笔、工作树 0 项

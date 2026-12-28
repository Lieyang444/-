# Tasks: expand-rag-knowledge-base

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 验证一律走轻量手段（`harness/guardrails.md`：不自动跑浏览器 E2E，视觉与交互留用户手工走查）。
> **顺序硬约束**：阶段 1（迁移）必须先于阶段 2（装配）——往 `ENUM('guide','card')` 塞
> `'attraction'` 会被 MySQL 判 1265 `Data truncated`。

## 0. 前置取证（不改代码）

- [x] 0.1 dev 库普查取证「RAG 从未生效」：`index_outbox` 57 行全 PENDING（DONE 0 / FAILED 0）、
      `doc_embeddings` 0 行、`MAX(indexVersion)` NULL，且 57 = published guides 35 + cards 22
      ⇒ 入队侧正常、消费侧从未执行。结论固化进 `design.md` §0
- [x] 0.2 配置面失配取证：`application.yml:128-131`（`AI_EMBED_MODEL/BASE_URL/API_KEY`）对
      `.env.example:21-28`（`AI_BASE_URL`/`AI_API_KEY`/`MODERATION_*`）——六枚 base-url/api-key
      名字对不上；`harness/env.md:26` 把责任推给 `.env.example`。判定：代码命名更优（四端点可分
      供应商），**文档向代码对齐**（design D5）
- [x] 0.3 景点字段覆盖取证：published 35 个中 `ticketPriceNote` 35/35、`transport` 34/35、
      `description` 34/35、`openHours` 24/35；`openHours` 形状 `[{day,open,close}]`（guides R6 `:84`）、
      `transport` 形状 `[{mode,line,station,note}]`（`V9__transport.sql` 注释）。支撑 D2 事实卡口径
      与"空字段整行跳过"的必要性；同时据实测覆盖推翻 D6「景点本体不入索引」的立论前提（原前提是
      景点行只有名称+空壳字段）
- [x] 0.4 规模取证（决定不换索引方案）：guide `bodyMd` 合计 18,669 码点、均值 533，card 均值 373，
      切块目标 800 ⇒ 每篇 ≈1 chunk，理论语料 57 chunk；扩容后 ≈92 chunk，仍低于
      `VectorSearchBenchmarkTest` 已钉的 400 chunk（P50 0.30ms / P95 0.90ms）→ D3/D5 裁决维持
- [x] 0.5 三处静默坑取证：`IndexConsumer.bodyOf:152-156` `default → throw`；
      `AskService.resolveCitations:453` 硬编码 `List.of("guide","card")` 且 meta 缺失即 `continue`
      （新来源漏改则"能命中但少引用"且零报错）；`RagSearchService.cosine` 以 `Math.min(a.length,
      b.length)` 容忍不等长（换模型即静默错分数）。三者均已写进 delta 条款
- [ ] 0.6 [no-test：取证] 复核 `articles` / `article_comments` / `posts` / `comments` 存量与审核现状
      （dev 实测 articles 0、三类评论 0；A4 闸门见 `specs/articles:32`、`specs/community:278-279`），
      确认非目标「UGC 不入索引」的口径写死在 proposal，实现期不外溢到 posts/comments —
      验证：结论以提案文本为准，无代码动作

## 1. 迁移与配置面纠偏

- [ ] 1.1 新建 `V26__rag_knowledge_base.sql`：`index_outbox.sourceType` 与 `doc_embeddings.sourceType`
      的 ENUM 加宽至 `('guide','card','attraction','article')`；`doc_embeddings` 加
      `dimension SMALLINT UNSIGNED NOT NULL`（紧邻 `embedding` 之后）— 验证：
      `BT/guides/SchemaMigrationTest` 先红后绿（断言两表 ENUM 取值域含四个成员 + `dimension` 列
      存在且 NOT NULL；沿用该测试既有的 `information_schema` 查法）
- [ ] 1.2 [no-test：纯文档] `.env.example` 的 AI 段改写为代码实读的 12+1 枚变量
      （`AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}` + `AI_MODERATION_TIMEOUT_MS`），
      注释写清「`*_MODEL` + `*_BASE_URL` 齐备=已配置；`*_API_KEY` 可空以兼容本地无鉴权端点」；
      `harness/env.md:26` 同步该口径，删掉"`AI_*` 随 add-ai-assistant 启用"这种不含变量名的推责措辞
      — 验证：`grep -c '^# AI_' .env.example` 计数与 `application.yml:128-152` 的 `${AI_...}` 占位符
      逐一对齐（列清单贴进本行勾选备注）
- [ ] 1.3 修 `OpenAiEmbeddingClient` 类注释 `:24-25` 的"三者任一缺省=未配置"→ 与 `isConfigured()`
      一致（model + base-url；api-key 可空）— 验证：[no-test：纯注释] `grep` 复核，判定逻辑零改动

## 2. 装配扩容（sourceType 从 2 值到 4 值）

- [ ] 2.1 `IndexConsumer.bodyOf` 加 `case "attraction"`：按 design §3 口径渲染事实卡
      （固定字段序、`字段名: 值` 逐行、NULL/空字段整行跳过、`openHours` 取 `[{day,open,close}]`、
      `transport` 取 `[{mode,line,station,note}]`）；只读 `attractions`，**一行 `bodyMd` 都不拼**
      — 验证：新建 `BT/guides/AttractionFactCardTest`（或并入 `IndexPipelineTest`）先红后绿：
      全字段景点 ⇒ 断言渲染文本含全部行且顺序固定；仅 `ticketPriceNote` 有值 ⇒ 断言只出一行、
      无空行残留
- [ ] 2.2 `bodyOf` 加 `case "article"`：`articles.title` 一行 + `content` 原文，仅 `status='published'`
      — 验证：同测试类补两例（published 命中、draft 返回 null 走空装配）
- [ ] 2.3 **空装配等价 DELETE**：`bodyOf` 返回 null/空文本时删该文档全部向量行 + `markDone`，
      不写新行、不进死信；同步改掉 `:106-110` 那句对 `article` 已失效的「admin 无 DELETE」注释
      — 验证：测试先红后绿（先塞一版旧向量行，再触发空装配，断言 `doc_embeddings` 该文档行数归 0
      且 outbox 该行为 DONE 而非 FAILED）
- [ ] 2.4 `AdminContentService` 补景点本体入队点：`publishAttraction:158`（UPSERT）、
      `patchAttraction:102`（仅已 published 态，口径同 `patchGuide:302-304`）、
      `offlineAttraction:171`（补 attraction 的 `op=DELETE`；该处今天只替其 published 攻略入队
      `("guide",gid,"DELETE")`（`:182`），景点本体自己从不出现在 outbox 里）— 验证：
      `BT/guides/AdminGuidesTest` 补断言：publish 后 outbox 出现 `(attraction,id,UPSERT,version++)` 行；
      已 published 景点 PATCH 后 version++；offline 同时产生 attraction 与各 guide 的 `op=DELETE` 行；
      draft 景点 create/patch **零 outbox 行**
- [ ] 2.5 `post/PostService` 补文章入队点：`create:94`（`status=published` 才入队）、
      `update:117`（进入 published → UPSERT；退出 published → DELETE；published 内正文改动 → UPSERT）、
      `delete:163` → `op=DELETE`；同事务写入，沿用 `AdminContentService.enqueue():627-633` 的
      `COALESCE(MAX(version),0)+1` 口径（该 `enqueue` 提为可复用件，不在两处复制 SQL）
      — 验证：新建/扩展文章索引测试：draft 创建零行；draft→published 一行 UPSERT；
      published→draft 一行 DELETE；删除后 `doc_embeddings` 该文档行数归 0
- [ ] 2.6 `doc_embeddings` INSERT 落 `dimension`（取 `vectors.get(i).length`）— 验证：
      `IndexPipelineTest` 断言新写入行的 `dimension` 等于桩向量长度

## 3. 维度守卫（把静默错乱改成显式降级）

- [ ] 3.1 `RagSearchService` 快照装载时计算库内维度（单一值 / 混用）；`search()` 入口若
      查询向量维度 ≠ 快照维度、或快照维度混用 ⇒ 返回 `Result(null, List.of())`（走 S4.1 兜底轨），
      并 warn 一条含两个维度的日志 — 验证：`BT/qa/AskRagTest` 先红后绿：库里灌 1536 维桩向量、
      查询向量给 8 维 ⇒ `citations: []` 且 `finishReason:"fallback"`（**不再是错乱的高分命中**）
- [ ] 3.2 `cosine` 保留不等长容忍但加前置守卫断言（调用点已保证等长）；注释写明"不等长即调用方
      漏守卫，属实现缺陷而非运行期事实" — 验证：[no-test：口径声明] 由 3.1 的降级用例覆盖实际行为

## 4. 索引运维面（guides R12）

- [ ] 4.1 新建 `AdminIndexController`：`GET /api/v1/admin/index/health` → 200，形状按 design §3
      （`configured` 取 `EmbeddingClient.isConfigured()`、`indexVersion` 取 `MAX(indexVersion)`、
      `documents`/`chunks`/`dimension` 取自当前单一版本快照、`outbox` 五计数、`lastError` 取最近
      FAILED 行的 `lastError`）；空库/未配置一律 200 带 `null`，**不得 5xx**
      — 验证：新建 `BT/guides/IndexAdminHealthTest` 先红后绿：空库 200（`indexVersion:null`、
      计数 0）、灌入后计数正确、非 operator 403、匿名 401
- [ ] 4.2 `POST /api/v1/admin/index/reindex` → 200 `{enqueued, configured}`：对全部可索引文档
      （published guides/cards/attractions + published articles）逐文档入队 UPSERT；
      已有 `PENDING`/`FAILED` 行的文档跳过；不新建批量嵌入路径 — 验证：同测试类：
      首次 `enqueued` = 文档数、连点第二次为 0、`configured:false` 仍 200 且行确实入队
- [ ] 4.3 契约门：`contract.snapshot.json` 重生成（`mvn -B test -Dtest=OpenApiContractSnapshotTest
      -Dopenapi.snapshot.update=true`），按结构化差集核对 **+2 operation** 与申报状态码；
      `ResponseShapeWhitelistTest` 补两个新响应体的"恰好这些键"断言 — 验证：
      `mvn -B test -Dtest=OpenApiContractSnapshotTest+ResponseShapeWhitelistTest`
- [ ] 4.4 `specs/error-codes.md` 核对（预期**零新增**：health/reindex 只复用 401/403 既有码）；
      `specs/qa §3.3` 亦零改动 — 验证：[no-test：纯文档] `git diff --stat` 该文件为空或仅注释性说明

## 5. 引用面接住新来源（协议零变更）

- [ ] 5.1 `AskService.resolveCitations` 的来源循环从 `List.of("guide","card")` 扩到四类并补两条
      标题/定位符 SQL（`attraction`→`attractions.nameEn`/`slug`；`article`→`articles.title`/`id`）
      — 验证：`BT/qa/AskRagTest` 先红后绿：桩向量命中共四类来源 ⇒ `citations.items` **四条齐全**
      （钉死"漏一类即静默少一条"这个坑），并断言 article 条目的 `slug` 等于其 `sourceId`
- [ ] 5.2 前端 `CitationCard.tsx` 的 `KIND` 加 `attraction`（probe `attractions`、href
      `/attractions/{slug}`）与 `article`（probe `articles`、href `/articles/{slug}`）；
      `label` 联合类型随之扩两键；`probe/[...path]/route.ts` 的 `PUBLIC_KINDS` 加 `articles`
      — 验证：新建 `tests/citation.test.ts`（纯函数侧，若把 KIND 查表收进 `lib/chat.ts` 则可测）
      + `npm run typecheck`；探测面用 `tests/bff.test.ts` 侧补一条 `articles` 白名单用例
- [ ] 5.3 `lib/copy/{en,zh}.ts` 成对新增 `ask.source.attraction`、`ask.source.article`
      — 验证：`npx vitest run tests/copy.test.ts`（键集恒等门）

## 6. 检索质量门（qa-recall）

- [ ] 6.1 新建 `BT/qa/QaRecallEvalTest`（`@EnabledIfSystemProperty(named="qa.eval", matches="on")`）：
      一组"库内确实有答案"的题（覆盖开放时间/票价/交通/攻略正文/文章正文五类），报
      `topScore`、命中来源类型、阈值 0.5 之上的命中率，写回 `docs/eval/qa-recall.md`；
      缺 `AI_EMBED_*` / `AI_CHAT_*` 时**如实登记"待执行"**，不造数（沿用 `QaEvalTest` 的诚实模式）
      — 验证：`mvn -B test -Dtest=QaRecallEvalTest`（CI 默认跳过）；`-Dqa.eval=on` 在配好端点时能出表
- [ ] 6.2 CI 侧确定性覆盖（不进 eval 门）：用桩 `EmbeddingClient`（按文本哈希造确定性向量）
      为 `attraction`/`article` 各钉一条"提问→命中→引用五字段齐全"的端到端用例 — 验证：
      `mvn -B test -Dtest=AskRagTest`（真实 CI 必跑，不依赖外部端点）
- [ ] 6.3 手工同步 `specs/qa §4 验收`：把"越界编造率 0"之外补一条"`qa-recall` 轨已建立、
      阈值调参待其出数后另案" — 验证：[no-test：纯文档] `grep` 复核该行存在

## 7. 首次真实排空演练（配置就绪后，一次性）

- [ ] 7.1 按 1.2 更正后的 `.env.example` 配 `AI_EMBED_*`，观察 `GET /admin/index/health`：
      `pending` 由 57 递减至 0、`documents`/`chunks`/`dimension` 出现真实值；`doc_embeddings` 行数 > 0
      — 验证：health JSON 与 `SELECT COUNT(*), MAX(indexVersion) FROM doc_embeddings` 对账（贴进勾选备注）
- [ ] 7.2 `POST /admin/index/reindex` 把 35 张景点事实卡灌进索引，再发三类真实问题
      （开放时间 / 票价 / 交通）到 `POST /api/v1/ask`，确认 `citations` 出现 `sourceType:"attraction"`
      且答案不再走 `fallback` — 验证：抓 SSE `citations` + `done` 两帧原文贴进勾选备注
- [ ] 7.3 记一份阈值观察（不改常量）：把 7.1/7.2 期间的 `topScore` 分布写进
      `docs/eval/qa-recall.md` 的观察段，作为下一案调参的输入 — 验证：文档存在且明确标注
      "本轮不改 0.5/0.3"

## 9. 收尾

- [ ] 9.1 `sh scripts/check.sh` 全绿（`RESULT: PASS`：`mvn test` + `tsc --noEmit` + `vitest`）；
      如顺带改写 `frontend/next-env.d.ts` 则 `git restore`
- [ ] 9.2 轻量活体探针（`:8090`/`:3000`，用完即停，测试数据清净）：health 端点 200 形状实测、
      reindex 连点幂等（第二次 `enqueued:0`）、`attraction` 引用的 citations 帧实测、
      探测面 `/api/bff/probe/articles/{id}` 的 200/404 两态
- [ ] 9.3 按 `skills/requesting-code-review/` 自检 diff（重点：citations 帧字段零增删、
      零新增顶层错误码与限流桶、`resolveCitations` 四类齐全、词典 en/zh 成对、阈值常量未被动、
      迁移只扩张不改旧语义）
- [ ] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（MODIFIED R7 整块 + ADDED R12）与
      `openspec/specs/qa/spec.md`（MODIFIED R3 整块），并同轮手工同步 `specs/qa §1 In Scope`／
      `§3.1` 表说明、`specs/guides` 模块边界「覆盖⑦」与「依赖现状」、`.env.example`、`harness/env.md`、
      `specs/error-codes.md`（预期零改）；目录移入 `archive/YYYY-MM-DD-expand-rag-knowledge-base/`，
      `changes/README.md` 与 `specs/README.md` 同轮登记

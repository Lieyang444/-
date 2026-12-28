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
- [x] 0.6 [no-test：取证] 复核 `articles` / `article_comments` / `posts` / `comments` 存量与审核现状
      （dev 实测 articles 0、三类评论 0；A4 闸门见 `specs/articles:32`、`specs/community:278-279`），
      确认非目标「UGC 不入索引」的口径写死在 proposal，实现期不外溢到 posts/comments —
      验证：结论以提案文本为准，无代码动作
      — 实测：`proposal.md:112` 写死「UGC 不入索引：`posts` / `comments` / `article_comments`
      一律排除」；实现期 `PostService` 新增的 4 处 `outbox.enqueue` 目标全为 `"article"`
      （`git diff` 逐行核），`V26` 的 `sourceType` ENUM 也只有四值，`post`/`comment` 连入队都进不去

## 1. 迁移与配置面纠偏

- [x] 1.1 新建 `V26__rag_knowledge_base.sql`：`index_outbox.sourceType` 与 `doc_embeddings.sourceType`
      的 ENUM 加宽至 `('guide','card','attraction','article')`；`doc_embeddings` 加
      `dimension SMALLINT UNSIGNED NOT NULL`（紧邻 `embedding` 之后）— 验证：
      `BT/guides/SchemaMigrationTest` 先红后绿（断言两表 ENUM 取值域含四个成员 + `dimension` 列
      存在且 NOT NULL；沿用该测试既有的 `information_schema` 查法）
      — 实测：红态两处（`applied()` 缺 `"26"`、`index_outbox.sourceType` 仍
      `enum('guide','card')`）→ 落 `V26` 后 `mvn test -Dtest=SchemaMigrationTest` 22/22 绿；
      新用例并断言 outbox 可写 `attraction`/`article`、`'bogus'` 仍 1265 拒
- [x] 1.2 [no-test：纯文档] `.env.example` 的 AI 段改写为代码实读的 12+1 枚变量
      （`AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}` + `AI_MODERATION_TIMEOUT_MS`），
      注释写清「`*_MODEL` + `*_BASE_URL` 齐备=已配置；`*_API_KEY` 可空以兼容本地无鉴权端点」；
      `harness/env.md:26` 同步该口径，删掉"`AI_*` 随 add-ai-assistant 启用"这种不含变量名的推责措辞
      — 验证：`grep -c '^# AI_' .env.example` 计数与 `application.yml:128-152` 的 `${AI_...}` 占位符
      逐一对齐（列清单贴进本行勾选备注）
      — 实测：`.env.example` 现含 14 枚 `^# AI_`（`AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}`
      12 枚 + `AI_MODERATION_TIMEOUT_MS` + `AI_VISION_TIMEOUT_MS`，后者是 152 行同法实读、补登记）；
      与 `application.yml` 占位符集合差集为空（另有 `AI_PING_MS/AI_BUDGET_MS/AI_DAILY_QUOTA/AI_IMAGE_CLEANUP_MS`
      四枚纯运行参数，在末尾说明行集中列出、不逐个占行）。`harness/env.md:26` 与 `docs/architecture.md:197-198`
      同步纠偏（后者原也登记 `AI_BASE_URL`/`MODERATION_*` 旧失配名，一并删；旧名在 `.env.example` 与
      architecture 表内均标注「已废」并给出正确前缀分组）
- [x] 1.3 修 `OpenAiEmbeddingClient` 类注释 `:24-25` 的"三者任一缺省=未配置"→ 与 `isConfigured()`
      一致（model + base-url；api-key 可空）— 验证：[no-test：纯注释] `grep` 复核，判定逻辑零改动
      — 实测：`grep -n '三者任一' OpenAiEmbeddingClient.java` 返回 0；`isConfigured()` 方法体零改动
      （`model`+`base-url` 两条件），`mvn -B compile` 绿；注释新增"半配置(有 base-url 无 key)→ 401 →
      S7.3 退避进 FAILED → health 面可见"的降级口径，为 4.x 埋点

## 2. 装配扩容（sourceType 从 2 值到 4 值）

- [x] 2.1 `IndexConsumer.bodyOf` 加 `case "attraction"`：按 design §3 口径渲染事实卡
      （固定字段序、`字段名: 值` 逐行、NULL/空字段整行跳过、`openHours` 取 `[{day,open,close}]`、
      `transport` 取 `[{mode,line,station,note}]`）；只读 `attractions`，**一行 `bodyMd` 都不拼**
      — 验证：新建 `BT/guides/AttractionFactCardTest`（或并入 `IndexPipelineTest`）先红后绿：
      全字段景点 ⇒ 断言渲染文本含全部行且顺序固定；仅 `ticketPriceNote` 有值 ⇒ 断言只出一行、
      无空行残留
      — 实测：渲染器独立成 `BT/guides/index/AttractionFactCard.java`（`IndexConsumer` 内 `new`
      复用，不引新 bean）；用例并入 `IndexPipelineTest`（该基座已有 outbox/桩 `EmbeddingClient`
      接线，另建类要复制整套假数据）：`s7_6_attractionFactCardRendersFieldLinesInFixedOrder`
      逐行 `containsExactly` 校八行（名称→城市→开放时间→到达方式→票价→短导语→地址，
      `openHours` 归并成 `Open: Mon 08:30–17:00`、`transport` 每项一行 `Getting in: ...`）
      并顺带钉 `dimension == 3`；`s7_6_sparseAttractionSkipsWholeLinesWithoutEmptyResidue`
      只给 `nameEn/cityCode/ticketPriceNote` ⇒ 断言 `containsExactly` 三行、零空行残留
- [x] 2.2 `bodyOf` 加 `case "article"`：`articles.title` 一行 + `content` 原文，仅 `status='published'`
      — 验证：同测试类补两例（published 命中、draft 返回 null 走空装配）
      — 实测：`s7_7_articleCorpusIsTitlePlusRawMarkdownOnlyWhenPublished` 一例覆盖两态
      （published ⇒ 装配体 `# {title}` + 原文；改回 draft ⇒ 落 2.3 的空装配 DELETE 分支）；
      源行消失与状态非 published 在 `articleBody` 里同一路径返回 `null`
- [x] 2.3 **空装配等价 DELETE**：`bodyOf` 返回 null/空文本时删该文档全部向量行 + `markDone`，
      不写新行、不进死信；同步改掉 `:106-110` 那句对 `article` 已失效的「admin 无 DELETE」注释
      — 验证：测试先红后绿（先塞一版旧向量行，再触发空装配，断言 `doc_embeddings` 该文档行数归 0
      且 outbox 该行为 DONE 而非 FAILED）
      — 实测：`s7_2_emptyAssemblyDropsOldVectorsAndMarksDone`（先灌 1 行旧向量 ⇒ 触发空装配 ⇒
      行数归 0、outbox 该行为 DONE、`log` 出现 `index empty-assembly treated as DELETE ... dropped=1`）
      与 `s7_2_hardDeletedSourceRowIsNotDeadLetter`（源行硬删后 `attempts` 仍 0，不进退避/死信）；
      `:106-110` 那句「admin 无 DELETE」的失效注释已随分支重写删净（`grep -n 'admin.*无 DELETE'`
      返回 0），类注释 `:27` 同步「UPSERT 遇空装配亦走此路径」
- [x] 2.4 `AdminContentService` 补景点本体入队点：`publishAttraction:158`（UPSERT）、
      `patchAttraction:102`（仅已 published 态，口径同 `patchGuide:302-304`）、
      `offlineAttraction:171`（补 attraction 的 `op=DELETE`；该处今天只替其 published 攻略入队
      `("guide",gid,"DELETE")`（`:182`），景点本体自己从不出现在 outbox 里）— 验证：
      `BT/guides/AdminGuidesTest` 补断言：publish 后 outbox 出现 `(attraction,id,UPSERT,version++)` 行；
      已 published 景点 PATCH 后 version++；offline 同时产生 attraction 与各 guide 的 `op=DELETE` 行；
      draft 景点 create/patch **零 outbox 行**
      — 实测：`AdminGuidesTest.s7_1_attractionOwnOutboxEnqueuePoints` 逐点校 `version` 序列
      （draft create/patch ⇒ `count == 0`；publish ⇒ `containsExactly(1)`；published PATCH ⇒
      `containsExactly(1, 2)`；offline ⇒ attraction `op=DELETE` 1 行 + 其 published 攻略
      `op=DELETE` 1 行）；`AdminGuidesTest` 15/15 绿
- [x] 2.5 `post/PostService` 补文章入队点：`create:94`（`status=published` 才入队）、
      `update:117`（进入 published → UPSERT；退出 published → DELETE；published 内正文改动 → UPSERT）、
      `delete:163` → `op=DELETE`；同事务写入，沿用 `AdminContentService.enqueue():627-633` 的
      `COALESCE(MAX(version),0)+1` 口径（该 `enqueue` 提为可复用件，不在两处复制 SQL）
      — 验证：新建/扩展文章索引测试：draft 创建零行；draft→published 一行 UPSERT；
      published→draft 一行 DELETE；删除后 `doc_embeddings` 该文档行数归 0
      — 实测：`enqueue` 的 `COALESCE(MAX(version),0)+1` 口径提为 `common/IndexOutbox.java`
      （`enqueue` + `hasPending`，供 4.2 reindex 幂等复用），`AdminContentService` 的私有 `enqueue`
      改为委派、`PostService` 注入同一件，两处零复制 SQL；新建 `BT/post/ArticleIndexTest` 4 例
      （draft 零行 ⇒ publish UPSERT(v1) ⇒ published 内正文改动 UPSERT(v2)；published→draft DELETE；
      硬删 UPSERT,UPSERT,DELETE 且 `articles` 行归 0；403/404 前后 outbox 快照逐等 ⇒ 零副作用）。
      「删除后 `doc_embeddings` 行数归 0」不在此类重复起桩，由消费者侧
      `IndexPipelineTest.s7_2_*` 两例覆盖（该类已在类注释里写明这一分工）
- [x] 2.6 `doc_embeddings` INSERT 落 `dimension`（取 `vectors.get(i).length`）— 验证：
      `IndexPipelineTest` 断言新写入行的 `dimension` 等于桩向量长度
      — 实测：`s7_6_attractionFactCardRendersFieldLinesInFixedOrder` 断言新写入行
      `dimension == 3`（桩向量长度），`s7_6_sparseAttractionSkipsWholeLinesWithoutEmptyResidue`
      钉稀疏文档（1 行 ⇒ 1 chunk）也落 `dimension == 3`，无豁免分支；`IndexPipelineTest` 10/10 绿（新增 5 例 + 既有计数按新现实
      校准：景点 publish 现在同时产生 guide 与 attraction 两行，`drainBatch` 1→2、pending 2→3、
      `LAST_INPUT_SIZES` `containsExactly(1, 1)`；`outboxRow(version)` 助手 SQL 加
      `sourceType = 'guide'` 以免撞 attraction 行）

## 3. 维度守卫（把静默错乱改成显式降级）

- [x] 3.1 `RagSearchService` 快照装载时计算库内维度（单一值 / 混用）；`search()` 入口若
      查询向量维度 ≠ 快照维度、或快照维度混用 ⇒ 返回 `Result(null, List.of())`（走 S4.1 兜底轨），
      并 warn 一条含两个维度的日志 — 验证：`BT/qa/AskRagTest` 先红后绿：库里灌 1536 维桩向量、
      查询向量给 8 维 ⇒ `citations: []` 且 `finishReason:"fallback"`（**不再是错乱的高分命中**）
      — 实测（形状按桩改小：`AiStubServer` 的查询向量固定 2 维，故把"1536 维库 vs 8 维查询"等
      价换成"8 维库 vs 2 维查询"，缺陷形状一致且不必造 1536 长度字面量）：
      `AskRagTest.dimensionMismatchDegradesToFallbackInsteadOfGarbageScores` 红态原文即取证——
      守卫前 8 维 chunk 拿到 `score: 0.9837`，比同库内真 2 维那条 `0.95` **还高**（`Math.min`
      截断后分母只算了前两个分量），且 0.9837 > 0.5 直接进 answered 引用；
      `mixedDimensionsInSnapshotDegradeWholeSnapshot` 钉同版混用时连同维那条也不放行。
      实现：换版时随快照算一次 `SELECT DISTINCT dimension`（不进每查询热路径），
      单一值=该值、混用/未记账(0)=判为不可信、空快照=-1；两条 warn 均带 `query=` 与 `corpus=`
      两个维度（沿用 `MailSenderTest` 的 `ListAppender` 判例断言）；绿态 7/7，
      qa 包整体 68 例 0 失败（5 skip = eval/真实供应商门）。
      顺带修 `V26` 的连带破坏：`dimension NOT NULL` 无默认值 ⇒ strict mode 下
      8 处测试直接 INSERT `doc_embeddings` 全部 1364 失败（`AskContract/AskFlow/AskModeration/
      AskRag/ChatHistory/ChatImage/QaEval/QaRealProviderSmoke/VectorSearchBenchmark`），
      一律改为按向量实算维度记账（`OM.readTree(vector).size()` / `DIM`），不靠给列加默认值绕过
- [x] 3.2 `cosine` 保留不等长容忍但加前置守卫断言（调用点已保证等长）；注释写明"不等长即调用方
      漏守卫，属实现缺陷而非运行期事实" — 验证：[no-test：口径声明] 由 3.1 的降级用例覆盖实际行为
      — 实测：`cosine` 方法体零改动，Javadoc 登记"等长由 `search` 的维度守卫保证、新增调用点必须
      先过守卫"并写入 0.9837 这个实测反例（不写抽象警告）；类注释同步 S7.8 降级口径延伸

## 4. 索引运维面（guides R12）

- [x] 4.1 新建 `AdminIndexController`：`GET /api/v1/admin/index/health` → 200，形状按 design §3
      （`configured` 取 `EmbeddingClient.isConfigured()`、`indexVersion` 取 `MAX(indexVersion)`、
      `documents`/`chunks`/`dimension` 取自当前单一版本快照、`outbox` 五计数、`lastError` 取最近
      FAILED 行的 `lastError`）；空库/未配置一律 200 带 `null`，**不得 5xx**
      — 验证：新建 `BT/guides/IndexAdminHealthTest` 先红后绿：空库 200（`indexVersion:null`、
      计数 0）、灌入后计数正确、非 operator 403、匿名 401
      — 实测：服务体独立成 `guides/index/IndexHealthService.java`（控制器只做映射）；
      `s12_1_emptyIndexIs200WithNulls`（`configured:false` + `indexVersion/dimension/lastError`
      三 `null` + `oldestPendingSeconds:null`「无积压 ⇒ null，不是 0」）、
      `s12_1_countsReflectCurrentVersionOnly`（v7 计 2 docs/3 chunks/dim 2、v6 残留不计；
      pending 1/done 1/failed 1/`maxAttempts` 3/`oldestPendingSeconds` ∈ [125,140]）、
      `s12_1_mixedDimensionSurfacesMarker`（`dimension:null` + `lastError:"mixed-dimension"`）、
      `s12_1_lastErrorFromMostRecentFailedRow`。红态为 404（路由不存在）；门两例（匿名 401 /
      非 operator 403）因门先于路由匹配而天然先绿，仍留在类里防后续放开
- [x] 4.2 `POST /api/v1/admin/index/reindex` → 200 `{enqueued, configured}`：对全部可索引文档
      （published guides/cards/attractions + published articles）逐文档入队 UPSERT；
      已有 `PENDING`/`FAILED` 行的文档跳过；不新建批量嵌入路径 — 验证：同测试类：
      首次 `enqueued` = 文档数、连点第二次为 0、`configured:false` 仍 200 且行确实入队
      — 实测：`s12_2_reindexCoversFourSourcesAndIsIdempotent` 首点 `enqueued == 4`（card 1 +
      attraction 2（含攻略自己那个景点）+ article 1；guide 因已有 `PENDING` 行被 `hasPending`
      跳过；两枚 draft 不进可索引面）、连点第二次 `enqueued == 0` 且 outbox 总行数仍为 5；
      `s12_2_reindexWithUnconfiguredEmbedStillEnqueues` 断言 `configured:false` 仍 200 且行确实落库。
      可索引面走 `IndexHealthService.indexableDocs()` 四条 `status='published'` SQL，未新建批量
      嵌入通道（沿用 `IndexConsumer` 的 LIMIT 50 / 退避 / 换版）
- [x] 4.3 契约门：`contract.snapshot.json` 重生成（`mvn -B test -Dtest=OpenApiContractSnapshotTest
      -Dopenapi.snapshot.update=true`），按结构化差集核对 **+2 operation** 与申报状态码；
      `ResponseShapeWhitelistTest` 补两个新响应体的"恰好这些键"断言 — 验证：
      `mvn -B test -Dtest=OpenApiContractSnapshotTest+ResponseShapeWhitelistTest`
      — 实测：快照重生成后结构化差集为 **op 100 → 102、ADDED 恰 2 条、REMOVED/CHANGED 0**
      （`python` 逐 op 比 `responses` 键集，比对基线取 `git show HEAD:`）：
      `GET /api/v1/admin/index/health` ⇒ `200/401/429`、`POST /api/v1/admin/index/reindex`
      ⇒ `200/401/403/429`，与既有 admin 面逐条同形（`GET /api/v1/admin/attractions` 同样不申报
      403 —— `OpenApiConfig` 的全局 customizer 只给写方法补 403，非 operator 的 GET 实际仍由
      `AdminGateInterceptor` 返 403，此为既有全局口径，本 change 不为其单独开口子）。
      `ResponseShapeWhitelistTest.indexAdminResponsesExposeExactlyWhitelistedKeys` 锁 health 七键
      （含内层 `outbox` 五键）与 reindex 双键 ⇒ 该类 17 例全绿；快照比对态复跑 2 例全绿
- [x] 4.4 `specs/error-codes.md` 核对（预期**零新增**：health/reindex 只复用 401/403 既有码）；
      `specs/qa §3.3` 亦零改动 — 验证：[no-test：纯文档] `git diff --stat` 该文件为空或仅注释性说明
      — 实测：`git diff --stat -- openspec/specs/error-codes.md` 与 `git status --short -- openspec/specs/`
      皆空（新链路的 401/403/429 全部来自 `AdminGateInterceptor` 既有码，控制器与服务体不抛
      `BizException`，`grep` 该二类零命中）

## 5. 引用面接住新来源（协议零变更）

- [x] 5.1 `AskService.resolveCitations` 的来源循环从 `List.of("guide","card")` 扩到四类并补两条
      标题/定位符 SQL（`attraction`→`attractions.nameEn`/`slug`；`article`→`articles.title`/`id`）
      — 验证：`BT/qa/AskRagTest` 先红后绿：桩向量命中共四类来源 ⇒ `citations.items` **四条齐全**
      （钉死"漏一类即静默少一条"这个坑），并断言 article 条目的 `slug` 等于其 `sourceId`
      — 实测：红态原文 `Expected size: 4 but was: 2`（attraction 0.7 / article 0.6 两条**分数照样
      进了 ranked 候选**，却在 `resolveCitations` 里因查不到 meta 被静默跳过——正是提案点名的坑）。
      绿态实现：循环值域改 `List.of("guide","card","attraction","article")`，SQL 分派提为
      `metaSql(type, ph)`（三列恒为 id, title, 对外定位符；`article` 第三列给 `id`），
      值域外来源 `continue` 而非猜一张卡；`AskRagTest` 8/8 绿，落库 `chat_messages.citations`
      同步断言四条
- [x] 5.2 前端 `CitationCard.tsx` 的 `KIND` 加 `attraction`（probe `attractions`、href
      `/attractions/{slug}`）与 `article`（probe `articles`、href `/articles/{slug}`）；
      `label` 联合类型随之扩两键；`probe/[...path]/route.ts` 的 `PUBLIC_KINDS` 加 `articles`
      — 验证：新建 `tests/citation.test.ts`（纯函数侧，若把 KIND 查表收进 `lib/chat.ts` 则可测）
      + `npm run typecheck`；探测面用 `tests/bff.test.ts` 侧补一条 `articles` 白名单用例
      — 实测：`KIND` 查表按计划收进 `lib/chat.ts`（导出 `citationKind` + `CitationKind`），
      组件只消费；探测面白名单加 `articles`（第三条、仍是两段式收窄）。
      **偏离申报**：探测面那两条用例落在新建的 `tests/citation.test.ts` 而不是 `tests/bff.test.ts`
      ——该文件按注释只钉 `forward` 的通用语义（单飞刷新/Cookie 剥离），登记面用例历来随各自
      `*-bff.test.ts` 走；本改动属引用面，与 KIND 用例同处更连贯。红态 5 缺 1（`citationKind`
      未定义 + `articles` 未入白名单导致探测根本不打后端），绿态该类 6 例、`typecheck` 干净、
      前端全量 311 例通过
- [x] 5.3 `lib/copy/{en,zh}.ts` 成对新增 `ask.source.attraction`、`ask.source.article`
      — 验证：`npx vitest run tests/copy.test.ts`（键集恒等门）
      — 实测：en 加 `Attraction`/`Article`、zh 加「景点」/「文章」，紧挨既有两键同段插入；
      `tests/copy.test.ts` 3 例（含 zh/en 键集恒等门）通过

## 6. 检索质量门（qa-recall）

- [x] 6.1 新建 `BT/qa/QaRecallEvalTest`（`@EnabledIfSystemProperty(named="qa.eval", matches="on")`）：
      一组"库内确实有答案"的题（覆盖开放时间/票价/交通/攻略正文/文章正文五类），报
      `topScore`、命中来源类型、阈值 0.5 之上的命中率，写回 `docs/eval/qa-recall.md`；
      缺 `AI_EMBED_*` / `AI_CHAT_*` 时**如实登记"待执行"**，不造数（沿用 `QaEvalTest` 的诚实模式）
      — 验证：`mvn -B test -Dtest=QaRecallEvalTest`（CI 默认跳过）；`-Dqa.eval=on` 在配好端点时能出表
      — 实测：`Tests run: 1, Skipped: 1`（默认门）⇒ 换 `-Dqa.eval=on` 实跑得
      `[qa-recall] 待执行：缺 AI_EMBED_* / AI_CHAT_* / AI_MODERATION_*，未造数` 并写出
      `docs/eval/qa-recall.md`。三组端点全要求（不只 embed+chat）：审核未配置时 ask 直接
      fail-closed，那时的"零命中"是审核挂了而非检索差，写进报告即造假。语料经真实写面
      （admin 建景点/攻略 + 用户发文章）落地，排空手动驱动 `drainBatch()`；报告另含「排空失败」
      分支（贴死信 `lastError`）。`docs/eval/README.md` 加轨行与运行命令
- [x] 6.2 CI 侧确定性覆盖（不进 eval 门）：用桩 `EmbeddingClient`（按文本哈希造确定性向量）
      为 `attraction`/`article` 各钉一条"提问→命中→引用五字段齐全"的端到端用例 — 验证：
      `mvn -B test -Dtest=AskRagTest`（真实 CI 必跑，不依赖外部端点）
      — 实测：`AskRagTest.newSourcesSurviveAssemblyThroughCitation`——经 `IndexOutbox` 入队 +
      真驱动 `IndexConsumer.drainBatch()`（返回 2）产出真实 `doc_embeddings` 行，再走 ask，
      断言 citations 恰好 attraction/article 两条且每条键集
      `containsExactlyInAnyOrder(sourceType, sourceId, title, slug, score)`（`itemsOf` 用 `Map.of`
      组帧 ⇒ 键序无定义，只能校"恰好这五个"）；attraction 的 `slug` 为景点 slug、article 的
      `slug` 等于其 `sourceId`。`AskRagTest` 9/9 绿
- [x] 6.3 手工同步 `specs/qa §4 验收`：把"越界编造率 0"之外补一条"`qa-recall` 轨已建立、
      阈值调参待其出数后另案" — 验证：[no-test：纯文档] `grep` 复核该行存在
      — 实测：`openspec/specs/qa/spec.md` §验收 末新增 A-检索质量一行（含「阈值调参…待该轨出数后
      另案」原句）；`grep -n "阈值调参" openspec/specs/qa/spec.md` 命中该行。此项属 §验收 手工同步，
      与 9.4 的 R3 delta 合流是两处不同改动

## 7. 首次真实排空演练（配置就绪后，一次性）

> **本轮状态：待执行（缺真实凭据，未造数）。** 7.x 全部三条的前置条件是「外部 embedding / chat /
> moderation 端点可达」，实施环境不具备，取证如下（可复跑）：
> `ls -a | grep '^\.env'` 只有 `.env.example`（无 `.env`）；`env | grep -c '^AI_'` = 0。
> 口径与 `harness/env.md:26` 一致：`AI_EMBED_*` 缺失时索引消费者静默空转，
> `docs/eval/qa-recall.md` 亦因此停在「待执行」。
> **不为凑绿而伪造分数**：桩 `AiStubServer` 的 `/embeddings` 恒回 `[1,0]`，在此之上任何
> `topScore` 分布与命中率都是常量而非观测，写进 7.3 只会污染下一案的调参输入。
> 具备条件后的执行顺序就是下面三条原文，逐条把 health JSON / SSE 两帧原文贴回本条备注。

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

- [x] 9.1 `sh scripts/check.sh` 全绿（`RESULT: PASS`：`mvn test` + `tsc --noEmit` + `vitest`）；
      如顺带改写 `frontend/next-env.d.ts` 则 `git restore`
      — 实测：2026-12-28 `RESULT: PASS`（exit 0，1m41s），三段 `[ok] backend: mvn test`／
      `[ok] frontend: tsc --noEmit`／`[ok] frontend: vitest`；surefire 汇总 85 类 /
      **518 例 / 0 failures / 0 errors / 6 skipped**，报告 mtime 全落在同一次跑的 93s 窗口内
      （15:26:19–15:27:52，排除吃到旧报告）；`frontend/next-env.d.ts` 未被改写（`git status` 无该项）
- [x] 9.2 轻量活体探针（`:8090`/`:3000`，用完即停，测试数据清净）：health 端点 200 形状实测、
      reindex 连点幂等（第二次 `enqueued:0`）、`attraction` 引用的 citations 帧实测、
      探测面 `/api/bff/probe/articles/{id}` 的 200/404 两态
      — 实测（探针用户经 `ADMIN_USER_IDS` 注入后重启后端，双服务用完即停）：
      ① health `200` 恰七键 `[chunks,configured,dimension,documents,indexVersion,lastError,outbox]`、
      `outbox` 恰五键 `{pending:57,done:0,failed:0,oldestPendingSeconds:358250,maxAttempts:0}`，
      `configured:false`、`indexVersion`/`dimension`/`lastError` 为 `null`、`documents`/`chunks` 为 0
      ⇒ S12.1「未配置/空库 SHALL 200 而非 5xx」实测成立；那 57 条积压（2026-12-24 起）正是 S7.4
      改前"不报错也就看不见"的那批，如今一眼可见。
      ② reindex 连点：1st `200 {"enqueued":35,"configured":false}`（published 景点 35 个）、
      2nd `200 {"enqueued":0,"configured":false}` ⇒ S12.2 幂等（不重复计费）成立。
      ③ 探测面两态：`GET :3000/api/bff/probe/articles/{id}` → `200` 原样透传文章体；
      `GET :3000/api/bff/probe/articles/probe9x-nope` → `404 {"code":"ARTICLE_NOT_FOUND"}`
      （后端码原样透传，即 S3.3 灰卡的触发态）。顺带取证 2.2 入队点：文章 create 同事务落
      `index_outbox` 一行 `article`/`UPSERT`/`PENDING`。
      ④ **`attraction` 引用的 citations 帧活体不可得（如实登记，非遗漏）**：`AI_EMBED_*` 缺失 ⇒
      索引 0 行（见 ① 的 `documents:0`），且 `AI_MODERATION_*` 缺失 ⇒ fail-closed 把任何问题判
      `MODERATION_REJECTED`，两个前提都堵住出帧路径。该帧由
      `AskRagTest.newSourcesSurviveAssemblyThroughCitation` 覆盖——真 `IndexConsumer.drainBatch()`
      产出真 `doc_embeddings` 行后断言真 SSE 帧的五字段。与 §7 同一阻塞源。
      ⑤ 附带发现（**预先存在、本 change 未触及该路径**）：`POST /api/v1/ask` 带
      `Accept: text/event-stream` 时业务异常渲染为 **500**（堆栈
      `AskService.validateAndPrepare:195` 抛 `ApiException(BAD_REQUEST, "MODERATION_REJECTED")`），
      去掉该头即正常 `400 MODERATION_REJECTED` —— SSE 端点的错误体内容协商问题；本 change 在
      `AskService` 的 hunk 全在第 446 行之后，与 195 行无关，登记为后续案不在本 change 夹带。
      数据清净：探针用户、2 篇探针文章、其 `index_outbox` 新增行（id≥96）、`ai_query_log` 探针行
      已全部删除，复核后 `index_outbox` 回到 57 条 PENDING、`articles` 回到 0 行
- [x] 9.3 按 `skills/requesting-code-review/` 自检 diff（重点：citations 帧字段零增删、
      零新增顶层错误码与限流桶、`resolveCitations` 四类齐全、词典 en/zh 成对、阈值常量未被动、
      迁移只扩张不改旧语义）
      — 逐条核（命令与命中数即证据）：
      ① citations 帧字段零增删：`git diff -U0 -- AskService.java` 中匹配
      `sourceType|"slug"|"score"|"title"|itemsOf|citations` 的增删行 **0 条**（发送侧组帧代码未动）。
      ② 零新增顶层错误码：`git diff --stat -- openspec/specs/error-codes.md` 为空，
      `git diff --name-only -- openspec/specs/` 只含 `qa/spec.md`（6.3 的手工同步）；
      新增控制器/服务不抛 `BizException`。零新增限流桶：`git diff -U0 -- backend/src/main` 中
      `^\+.*(RateLimit|rate-limit|permitAll|PERMIT_ALL)` **无命中**（两端点复用 R8 admin 桶）。
      ③ `resolveCitations` 四类齐全：`metaSql` 四 case 齐（guide/card/attraction/article）+
      `default -> null`（值域外的历史行宁可不引用也不猜一张卡）。
      ④ 词典成对：`ask.source.attraction`、`ask.source.article` 各两份（en `Attraction`/`Article`，
      zh `景点`/`文章`），新增行共 4 条且两文件各 2 条。
      ⑤ 阈值常量未被动：`git diff -- backend/src/main` 中匹配
      `ANSWER_MIN|CARD_MIN|CANDIDATES|topK` 的增删行 **0 条**。
      ⑥ 迁移只扩张：V26 全文 3 条语句 = 2×`MODIFY COLUMN sourceType ENUM('guide','card',
      'attraction','article')`（旧 2 值域的严格超集，既有行零影响）+ 1×`ADD COLUMN dimension`
      （该表 dev/test 均 0 行 ⇒ 无回填风险）；无 `DROP`/`UPDATE`/`DELETE`。
      ⑦ 无调试残留：diff 新增行无 `System.out`/`printStackTrace`/`TODO`/`FIXME`/`console.log`；
      `QaRecallEvalTest` 的 3 处 `System.out.println` 是评测轨的报告输出，与既有
      `VectorSearchBenchmarkTest` 的 `System.out.printf("[vector-bench] …")` 同形。
      ⑧ SQL 参数化：新增拼接 SQL 只有 `IN (ph)` 形态，`ph` 由 `Collections.nCopies(n,"?")` 生成，
      值一律走绑定参数。
- [x] 9.4 归档：delta 合入 `openspec/specs/guides/spec.md`（MODIFIED R7 整块 + ADDED R12）与
      `openspec/specs/qa/spec.md`（MODIFIED R3 整块），并同轮手工同步 `specs/qa §1 In Scope`／
      `§3.1` 表说明、`specs/guides` 模块边界「覆盖⑦」与「依赖现状」、`.env.example`、`harness/env.md`、
      `specs/error-codes.md`（预期零改）；目录移入 `archive/YYYY-MM-DD-expand-rag-knowledge-base/`，
      `changes/README.md` 与 `specs/README.md` 同轮登记
      — 实测：`specs/guides/spec.md` 的 R7 整块换成 S7.1–S7.9（含 S7.6 事实卡、S7.7 文章、S7.8 维度、
      S7.9 重建），`### Requirement: R12 RAG 索引运维面`（S12.1–S12.4）落在 R11 之后；
      `specs/qa/spec.md` 的 R3 整块换成 S3.1–S3.5。手工同步：guides 模块边界「覆盖⑦」补四类语料＋
      新增「⑫RAG 索引运维面」、「依赖现状」补"积压可见"与被依赖方改为 qa；
      guides §数据结构新增「RAG 语料面：`V26…`」一行（含上线次序：装配分支必须晚于迁移）；
      qa §1 In Scope 补 ③ 的四类来源与 ⑩ 评测轨、§3.1 补 `doc_embeddings` 形状扩张登记
      （枚举加宽 + `dimension`，本能力侧零迁移）；`.env.example` 与 `harness/env.md` 的名称纠偏
      在 1.2 已落。`openspec/specs/error-codes.md` **零改**（`git diff --stat` 为空，与预期一致）。
      `specs/guides` 与 `specs/qa` 的 §验收 各补一条带证据的勾。目录已 `git mv` 至
      `openspec/changes/archive/2026-12-28-expand-rag-knowledge-base/`，`changes/README.md`
      的「进行中」段改为归档陈述（含 §7 未执行的如实说明），`specs/README.md` 同轮登记

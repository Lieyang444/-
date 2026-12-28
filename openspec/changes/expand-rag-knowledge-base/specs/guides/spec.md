# Spec Delta: guides（expand-rag-knowledge-base）

> 本能力的既有条款为 `- **Sx.y**：…` 散文式条目（口径见 `docs/spec-coverage-audit.md` §6 与
> `archive/2026-12-28-upgrade-ai-chat-window/specs/qa/spec.md` 同判例），本 delta 沿用同一形状，
> 不引入 `#### Scenario:` 块。
> 相对原文的全部差异：R7 的 S7.1（sourceType 域 + 景点/文章触发面）、S7.2（空装配等价 DELETE）、
> S7.4（"不报错"不等于"看不见"）改写，并追加 S7.6 景点事实卡 / S7.7 文章装配 / S7.8 维度一致性；
> S7.3、S7.5 逐字保留；ADDED R12 索引运维面。

## MODIFIED Requirements

> 写与 `openspec/specs/guides/spec.md` 中**同名** Requirement 的修改后全文（整块替换）。

### Requirement: R7 RAG 索引管道

- **S7.1 发布/更新触发**：转 published 或 published 内容 PATCH 的**同事务**写 `index_outbox`
  （sourceType∈{guide,card,attraction,article}，op=UPSERT，version++）；景点与文章本轮纳入触发面：
  `attractions` 的 publish／（已 published 态）PATCH／offline 三处 SHALL 入队（此前该三处**零入队**，
  景点侧从未产生过 outbox 行），`articles` 的 create(published)／update(进出 published 或正文改动)／
  delete SHALL 入队；`draft` 态内容 SHALL NOT 产生任何 outbox 行（与 `specs/articles` 的 draft
  存在性零泄漏同口径，索引 SHALL NOT 成为该口径的旁路）。入队口径两处同源，SHALL NOT 复制两套
  `COALESCE(MAX(version),0)+1` SQL。消费者异步：按 sourceType 装配正文文本（guide/card 取 `bodyMd`，
  attraction 取事实卡文本见 S7.6，article 取标题+正文见 S7.7）→ Markdown 切块（目标 800 码点、
  重叠 100、标题边界优先，emoji 码点不劈叉）→ 嵌入 → 按 `(sourceType,sourceId,newVersion)` 整批写入
  （每行 SHALL 落 `dimension`=该向量长度）→ 提交点后删旧 version 行（**按文档原子换版**，
  检索只见单一版本）。
- **S7.2 下线触发**：同事务 op=DELETE；消费者删除该文档全部向量行。**装配结果为空文本 SHALL 等价于
  op=DELETE**（删旧行、不写新行、outbox 置 DONE）：UPSERT 遇空装配若只置 DONE 而不删旧行，
  旧版本向量会继续可检索，形成"内容已空/已下架却仍被引用"——比答不出更伤。
  `articles` 为硬删表（`specs/articles` DELETE 端点真删行），故"源行消失"在本文是正常态而非数据事故，
  SHALL NOT 一律按死信处理。
- **S7.3 嵌入失败**：单文档退避重试（1m/5m/15m/1h/6h）5 次后进死信（outbox=FAILED+error 日志含 MDC
  traceId）；**攻略公开读全程不受影响**（内容可用性优先于索引新鲜度——裁决记录）。
- **S7.4 无 embedding 配置**：outbox 积压不报错、不阻塞发布；配置就绪后自动排空（drainBatch）。
  **"不报错"SHALL NOT 等于"看不见"**：积压量、最老积压时长、失败数、当前索引版本与维度
  SHALL 经 R12 健康面可见。机理登记：`drainBatch()` 未配置时直接 `return 0`（不置状态、不计数），
  因此"配错变量名"这类事故在零观测面下与"什么都没发生"完全同形——本条是 S7.4 的成立前提而非附带说明。
- **S7.5 一致性口径**：本地环境发布→消费侧可检索 ≤60s（实测秒级）；问答侧引用可达闭环归
  add-ai-assistant。
- **S7.6 景点事实卡装配**：`attraction` 的语料 SHALL 为由 `attractions` 结构化字段派生的**事实卡文本**，
  口径固定为：字段序固定（名称 → 城市 → 开放时间 → 到达方式 → 票价 → 短导语 → 地址），每字段渲染为
  一行 `字段名: 值`，**NULL/空字段整行跳过**（实测覆盖非 100%：published 35 个中 `ticketPriceNote`
  35/35、`transport` 34/35、`description` 34/35、`openHours` 24/35）；`openHours`
  （`[{day,open,close}]` ≤7）与 `transport`（`[{mode,line,station,note}]` ≤6）SHALL 展开为可读行而非
  JSON 字面量；SHALL NOT 拼接任何 `bodyMd`（攻略正文由 `guide` 语料承载，两者不重叠）。
  同景点的事实卡与该景点的攻略是**不同 sourceType**，`uq_chunk` 含 `sourceType` ⇒ 互不覆盖、
  互不去重，允许在同一答案里同时被引用（一条给"怎么逛"、一条给"几点开门"）。
  **裁决沿革登记**：`drafts/attraction-guides/spec.md` D6 原裁「景点本体不入索引，会产出噪声 chunk」，
  其动机（异构字段直切成块确实产噪声）保留，但其立论前提（景点行只有名称+空壳字段）已被上组覆盖率
  实测推翻；本条的回应是**改装配口径而非推翻结论**——渲染为自含语义的行式事实卡后，单个 chunk 内
  不再混装异构字段。
- **S7.7 文章装配**：`article` 的语料 SHALL 为 `articles.title` 一行 + `articles.content` 原文
  （`content` 即 Markdown 源，MEDIUMTEXT），SHALL NOT 剥离 Markdown 标记（与 guide/card 同口径：
  索引存原文、渲染侧转义）；仅 `status='published'` 可入索引，`draft` SHALL NOT 产生 outbox 行，
  `draft→published` 入 UPSERT、`published→draft` 入 DELETE。
  UGC 面（`posts`/`comments`/`article_comments`）SHALL NOT 入索引——A4 上线闸门（审核未接线不得公开
  部署 UGC，`specs/community` R 末与 `specs/articles` A4），且"进索引"等于给审核面开旁路：
  命中 chunk 会原样进 prompt 并被复述进答案。
- **S7.8 维度一致性**：`doc_embeddings` SHALL 落 `dimension SMALLINT UNSIGNED NOT NULL`
  （=该行向量长度，写入时取，禁止事后推断）；同一 `(sourceType,sourceId,indexVersion)` 批次内维度
  SHALL 一致；换 embedding 模型后旧行 SHALL NOT 与新查询向量混算——消费侧守卫见 `specs/qa` R3 S3.1
  （不等长 SHALL 判为"未发生检索"而非算出分数）；运维侧 SHALL 经 R12 看到当前维度并触发 S7.9 重灌。
- **S7.9 全量重建**：SHALL 经 R12 的 reindex 端点触发，且 SHALL 复用本 Requirement 的 outbox 路径
  （退避、死信、原子换版、`LIMIT`/轮询限速），SHALL NOT 另起第二条索引写入路径（批量脚本或独立任务）。

## ADDED Requirements

### Requirement: R12 RAG 索引运维面

系统 SHALL 提供 operator 专属的索引健康读面与重建触发面，使 S7.4 的"不报错"不再等于"看不见"。

- **S12.1 健康读面**：`GET /api/v1/admin/index/health` → 200
  `{configured, indexVersion, dimension, documents, chunks, outbox:{pending,done,failed,
  oldestPendingSeconds,maxAttempts}, lastError}`。`configured` 取嵌入端点判据（`model` + `base-url`
  齐备，同 S7.4）；`indexVersion` 取当前单一索引版本；`documents`/`chunks` 取该版本下的文档数与 chunk
  数；`dimension` 为该版本内一致的向量维度，**库内维度不一致时 SHALL 报 `null`** 并在 `lastError`
  位置给出 `mixed-dimension` 标记串；`lastError` 取最近一条 FAILED 行的 `lastError`（无则 `null`，
  原样 ≤500 码点）。**未配置或空库 SHALL 返回 200 带 `null`/0 计数，SHALL NOT 返回 5xx**
  （观测面不得因"没料"而失败，与 R8「PV/embedding 异常永不升级为 5xx」同源）。
- **S12.2 全量重建**：`POST /api/v1/admin/index/reindex` → 200 `{enqueued, configured}`。
  SHALL 对当前全部可索引文档（published 的 guides/cards/attractions + published 的 articles）
  按 S7.1 入队 UPSERT；SHALL NOT 引入第二套批量嵌入路径（D7 口径）；SHALL 幂等——已存在
  `PENDING`/`FAILED` 行的文档 SHALL NOT 重复入队（连续两次调用第二次的 `enqueued` SHALL 为 0，
  避免重复计费）；`configured=false` 时 SHALL 照常入队（S7.4 排空语义）并在响应体如实报
  `configured:false`，SHALL NOT 为此新增 4xx 错误码（"补配后自动排空"是既有正确行为，不是错误）。
- **S12.3 门禁与限流**：两端点 SHALL 落在 `/api/v1/admin/**` 的 operator 门（`ADMIN_USER_IDS`）内，
  匿名 401、非 operator 403；SHALL 复用 R8 既有 admin 桶（30 次/min/operator），
  SHALL NOT 新增限流桶、SHALL NOT 新增顶层错误码。
- **S12.4 观测零扰动**：本 Requirement SHALL NOT 改变 `ai_query_log`、PV 记录、`index_*` 既有日志
  语义，SHALL NOT 改变 S7.3 的退避档位与死信判据。

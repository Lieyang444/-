# Spec Delta: qa（expand-rag-knowledge-base）

> 本能力的既有条款为 `- **Sx.y**：…` 散文式条目（同 `archive/2026-12-28-upgrade-ai-chat-window/specs/qa/spec.md`
> 判例），本 delta 沿用同一形状，不引入 `#### Scenario:` 块。
> 相对原文的全部差异（仅 R3 一块）：S3.1 追加**维度守卫**（不等长降级为"未发生检索"）；S3.2 的
> `sourceType` 取值域由 `{guide, card}` 扩为 `{guide, card, attraction, article}`、`slug` 语义澄清为
> 对外定位符、并新增"四类来源标题/定位符解析齐全"约束；S3.3 追加新来源的探测面口径；S3.4 追加维度
> 一致性归口；新增 S3.5 检索质量评测轨。R1/R2/R4–R9 零改动，SSE 帧 schema（§3.2）与阈值常量零改动。

## MODIFIED Requirements

> 写与 `openspec/specs/qa/spec.md` 中**同名** Requirement 的修改后全文（整块替换）。

### R3 RAG 检索与引用卡

- **S3.1 检索**：每问对 `doc_embeddings` 做向量检索，`topK=5`、相似度阈值 `0.5`；
  返回按分数降序。检索在应用层完成（`doc_embeddings.embedding` 为 JSON 列，`RagSearchService.cosine`
  逐条算相似度；未引 Spring AI `SimpleVectorStore`，也未用 MySQL 原生 VECTOR——2026-12-25 按
  `drafts/attraction-guides` D5 校准措辞，行为不变）。
  **维度守卫**：若装载快照的向量维度与本次查询向量维度不一致，或快照内维度本身不一致（换 embedding
  模型后的典型态），系统 SHALL 判为**未发生检索**（`topScore=null`、候选为空 → 走 R4 S4.1 兜底轨），
  SHALL NOT 用不等长向量算相似度——按较短长度截断得到的分数是**错乱而非降级**，会自信地引用错文档，
  比答不出更伤（与 S4.3 禁编造同源）。未配置嵌入端点 / 嵌入调用失败 / 索引库为空三种情形仍按既有口径
  降级为无命中。
- **S3.2 引用卡**：`citations` 事件 = `[{sourceType, sourceId, title, slug, score}]`，
  ≤5 条且**按文档去重**（同文档多 chunk 只留最高分；去重键为 `sourceType + sourceId`）；
  `sourceType ∈ {guide, card, attraction, article}`（装配口径归 `specs/guides` R7）；
  无命中 → `citations: []`（空数组，不发 null）。
  **本事件五字段 SHALL NOT 增删**（§3.2 定版帧 schema、禁未知字段是发送侧纪律，改一字段即双侧换契约）。
  `slug` 的语义为**对外定位符**（不是数据库列名的承诺）：guide / card / attraction 取各自 `slug`，
  `article` 取 `articles.id`（`specs/articles` §1 明文一期不做 slug，其对外详情路径即 `/articles/{id}`）。
  标题与定位符的解析 SHALL 覆盖全部四种 `sourceType`；SHALL NOT 出现"向量能命中、引用却静默少一条"
  的实现（该解析若按来源类型分派，漏一类的典型症状是查不到 meta 便跳过该条且零报错——SHALL 由
  四类来源同答的契约用例钉死）。
- **S3.3 软引用降级**：引用目标其后被下线/删除 → 详情 404；前端渲染引用卡时 404 →
  显示"内容已下架"灰卡（不报错、不阻塞正文）。服务端不回填修历史 citations（只增不改）。
  来源值域扩充后，前端同源探测面 SHALL 同步覆盖新来源（`attraction` 复用既有的 `attractions` 探测面；
  `article` 走 `/api/v1/articles/{id}`，恰为两段式路径，符合探测面白名单不收窄即不透传的既有约束），
  探测面白名单 SHALL NOT 扩成任意透传口。文章转 `draft` 后该探测返 404 `ARTICLE_NOT_FOUND`，
  SHALL 与"已下架"渲染为同一灰卡形态。
- **S3.4 版本一致性**：索引原子换版（guides R7）保证一次检索只见单一 `indexVersion` 的 chunk；
  换版进行中的并发检索要么全旧要么全新，禁止混合两版内容进同一答案。
  同一版本批次内的向量维度一致性由 `specs/guides` R7 S7.8 保证，本能力侧的兜底是 S3.1 的维度守卫。
- **S3.5 检索质量评测轨**：系统 SHALL 有一条"库内确实有答案"的检索质量评测轨（`qa-recall`，
  门控 `-Dqa.eval=on`，CI 默认跳过，报告写回 `docs/eval/qa-recall.md`），报命中率、命中来源类型分布
  与分数分布，覆盖 S3.2 四类来源各至少一类问题。该轨 SHALL NOT 进入 CI（与 `QaEvalTest` /
  `QaRealProviderSmokeTest` 同门控理由：依赖外部模型端点）；缺嵌入/对话端点配置时 SHALL 如实登记
  "待执行"，SHALL NOT 造数。**阈值调参不属于本条**：`ANSWER_MIN=0.5` / `CARD_MIN=0.3` 等常量
  出自归档提案的拍定值、从未被真实命中分布校验，本 change 只建立观测轨，改数另立 change。

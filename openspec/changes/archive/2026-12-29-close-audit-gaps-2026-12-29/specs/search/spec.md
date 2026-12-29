# Spec Delta: search（close-audit-gaps-2026-12-29）

> 仅修 S2.2 的算例数字（规格自相矛盾：2/3 ≈ 0.667 并不 < 0.5）。实现
> `SearchService.keywordScore`（`total = max(2, qcps.length - 1)`）与既有测试
> `SearchServiceKeywordTest.partialBelowHalf`（钉 1/3）零改动，改后三者同真。
> Requirement 正文、S2.1、S2.3 逐字未改；R1/R3–R6 零改动。

## MODIFIED Requirements

### Requirement: R2 混合检索两条腿
系统 SHALL 在单一 `indexVersion` 快照上并行计算两条腿的分数：向量腿 SHALL 复用既有 `RagSearchService.search(q)` 的 `ranked`（最多 12 条、cosine 分数原样），不改其快照/维度守卫/候选上限算法；关键词腿 SHALL 在同一快照的 `chunkText` 上做大小写无关的**查询二元组覆盖**匹配，`keywordScore = 命中二元组数 / 查询二元组总数`（单码点查询命中得 1），按分数降序截取上限 20 条进入候选池；两腿均可用且分数均 ≥ 0.5 时项 SHALL 标 `matchedBy:"both"`，仅向量 ≥ 0.5 标 `vector`，仅关键词 ≥ 0.5 标 `keyword`；两腿均未达门槛而按 R3 仍以 `fused > 0` 保留的弱命中项，SHALL 按较大贡献腿命名（`vectorScore > keywordScore` 记 `vector`，否则记 `keyword`），向量腿降级为 0 分时 SHALL NOT 记 `vector`（与 R4 同律）。

#### Scenario: S2.1 两腿同时命中标 both
- **WHEN** 播种 chunk 的向量为 `[1,0]`、`chunkText` 含查询二元组覆盖 ≥ 0.5，`q` 嵌入为桩向量 `[1,0]`
- **THEN** 该项 `score = max(vectorScore, keywordScore)`，`matchedBy` 为 `both`；向量腿候选条数 ≤ 12、关键词候选截取 20。

#### Scenario: S2.2 关键词腿分数 = 二元组覆盖率
- **WHEN** 查询为 4 码点（3 个二元组），chunk 仅命中其中 1 个二元组
- **THEN** 该项 `keywordScore = 1/3 < 0.5`，不计为关键词有效命中；若向量有效则 `matchedBy` 为 `vector`，否则该项不因关键词命中而保留。

#### Scenario: S2.3 单码点查询关键词覆盖
- **WHEN** 查询为 1 个码点（如 `塔`）且 `chunkText` 含该码点
- **THEN** 该 chunk `keywordScore = 1`（视为关键词有效命中）。

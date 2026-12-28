# qa-recall 检索质量报告

> 由 `BT/qa/QaRecallEvalTest` 生成（`mvn -B test -Dtest=QaRecallEvalTest -Dqa.eval=on`）。
> 本轨只观测不改常量：`ANSWER_MIN=0.5` / `CARD_MIN=0.3` 的调参另立 change。
> 生成时间（UTC）：2026-12-28T07:13:05.236756700

## 状态：待执行（未造数）

缺以下端点配置，评测无法产出有意义的命中分布：

- AI_EMBED_*
- AI_CHAT_*
- AI_MODERATION_*

为什么不能拿桩向量代跑：本仓库的桩 `EmbeddingClient` 恒回 `[1,0]`，任何语料的
余弦都是 1.0，命中率必然 100%——那不是观测，是给一个未校验过的阈值背书。

配置齐备后重跑本类即可覆盖本文件（题集与语料已在用例里固定，五类来源各至少一题）。

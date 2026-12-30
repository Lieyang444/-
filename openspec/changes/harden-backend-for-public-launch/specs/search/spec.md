# Delta: search

## ADDED Requirements

### Requirement: R9 搜索结果 SHALL 排除非公开内容

融合去重后、组装投影前，系统 SHALL 以一条有界批量查询（`IN` 规模 ≤ 融合结果上限）复核候选文章的当前状态，
仅保留公开可读项——下架/删除内容 SHALL NOT 依赖 outbox 对索引的异步 DELETE 最终一致窗口来决定公网可见性。

#### Scenario: S9.1 下架即时不可搜
- **WHEN** 文章转为非公开状态后立刻以命中其标题的关键词执行 search
- **THEN** 结果不含该文章（无"先搜到再 404"的窗口），其余命中项正常返回

#### Scenario: S9.2 正常命中不受影响
- **WHEN** 全部候选均为公开可读
- **THEN** 结果集、排序与投影键集与既有一致（复核查询不改变形状，规模 ≤ 融合上限）

# Delta: community

## MODIFIED Requirements

### Requirement: R7 评论查询：按帖查顶层分页、按父查回复分页

系统 SHALL 提供两个匿名可读的查询：`GET /api/v1/posts/{id}/comments?page&size` 返回该帖**顶层**
（`parentCommentId IS NULL`）且**未软删**的评论分页；`GET /api/v1/comments/{parentId}/replies?page&size`
返回该评论下**未软删**的回复分页。两者封套固定为 `{list, total, page, size}`，`list` 项为 R6 的投影，
排序 `createdAt ASC`；`page` 从 1 起，`size` 默认 20、上限 50（越界按 articles 同一口径收敛或拒绝）。
回复查询的 `parentId` SHALL 先过存在性判定：父评论不存在或已软删 ⇒ 404 `COMMENT_NOT_FOUND`
（与 R8 及 articles 侧同码同形，SHALL NOT 返回 200 空页）。

#### Scenario: S7.1 顶层列表不含回复与已删项
- **WHEN** 某帖下有 2 条顶层评论（其中 1 条已软删）与 3 条回复，GET 顶层列表
- **THEN** 返回 200，`list` 长度 1、`total` 为 1，`list` 内无 `parentCommentId` 非 null 的项

#### Scenario: S7.2 按父评论查回复
- **WHEN** GET `/api/v1/comments/{顶层评论 id}/replies?page=1&size=20`
- **THEN** 返回 200，`list` 为该父评论下未软删回复，按 `createdAt ASC`，`total` 为回复总数

#### Scenario: S7.3 分页参数越界
- **WHEN** `size=0` / `size=999` / `page=abc`
- **THEN** 分别按 `VALIDATION_FAILED`（`field=page|size`）或收敛到上限 50 处理，且响应键集仍为
  `{list,total,page,size}`

#### Scenario: S7.4 父评论不存在或已软删
- **WHEN** GET `/api/v1/comments/{不存在 id}/replies`，或父评论已被软删
- **THEN** 404 `COMMENT_NOT_FOUND`（与作者删评后的形态一致；不再 200 空页）

# Design: close-spec-coverage-gaps

## D1 封套化治理门禁落在 check.sh 第 3 节

`api-contract R6 S6.2` 是流程条款，无后端 handler 可挂。让它在 CI 中可判定：
- `openspec/changes/templates/proposal.md` 的「影响面」增加显式必填：涉及成功体统一封套时，
  必须逐条列出受影响的能力 spec 与其 Scenario 编号，并声明整块修订；
- `scripts/check.sh` 第 3 节遍历进行中 change：若 `proposal.md` 同时出现「成功体」「封套」且声明要统一/包成封套，
  则要求 proposal 中出现 `specs/<capability>` 与 `S\d+(\.\d+)?` 引用、且 `specs/` 目录下存在对应能力 delta 文件，
  否则 `[FAIL]` 并给出驳回理由；普通 change（不含封套化措辞）零影响。
- 门禁用合成正反 change 目录验证后清理，不留测试残渣。

## D2 articles 回复面：父评论存在性门，不查软删标记

`ArticleCommentService.listReplies` 在 `Paging.of` 之前检查 `ArticleAccessGate.isUuidShape(parentId)`
与 `comments.existsById(parentId)`；任一不成立抛 `COMMENT_NOT_FOUND`（与 `softDelete` 同码同判词）。
刻意不检查 `deletedAt`：S3.2 要求父体已软删时其回复仍能通过唯一入口读取。
判定序保持「限流(controller) → 父评论存在性 → 分页参数」，与 `listTopLevel` 的「文章门 → 分页参数」同形。

## D3 spots 回复面：父评论归属门，不查软删标记

`AttractionEngagementService.listReplies` 在 `Paging.of` 之前先做 `requireAttraction(slug)`，
再按形状校验 `commentId` 并查 `SELECT attractionId FROM attraction_comments WHERE id = ?`；
无行或 `attractionId` 不等于当前景点 id → `COMMENT_NOT_FOUND`。
同样不检查 `deletedAt`（S8.2 与 articles R4 同口径）。跨景点发评论仍沿用现有字段级 400。

## D4 qa 过期图片：孤儿删除 + 引用行载荷清扫

V7 `fk_cm_image` 为 RESTRICT，且历史消息只增不改，故不能整行删除被引用的图片。
`purgeExpired()` 改为单事务两步：
1. `UPDATE chat_images SET body = X'', visionDescription = '' WHERE expiresAt <= ?`
   （只清扫载荷，保留 `id`/`userId`/`mime`/`sizeBytes`/`expiresAt` 壳行供 FK 与归属审计）；
2. 现有 `DELETE ... LEFT JOIN chat_messages ... WHERE ci.expiresAt <= ? AND cm.id IS NULL LIMIT 500`
   删除无引用的过期孤儿行。
`AskService` 的 `expiresAt > now` 门保证过期后 `ask` 引用仍为 404 `IMAGE_NOT_FOUND`。
`qa` R5 S5.2 同步改写为「BLOB + visionDescription 同删：无引用整行删除、有引用清空载荷保留壳行」，
实现与规格一致，消除灰带。

## D5 证据与归档

按 TDD 先写红态测试再改实现；`sh scripts/check.sh` 全绿后把 `api-contract` 与 `qa` 的 MODIFIED 块合入
`openspec/specs/`，归档 change，刷新 `docs/spec-coverage-audit.md` 到 666/666，并分实现/文档两笔提交。

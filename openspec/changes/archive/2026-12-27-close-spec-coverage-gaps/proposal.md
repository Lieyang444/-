# Proposal: close-spec-coverage-gaps

## Why（为什么现在做）

`docs/spec-coverage-audit.md` 对 `openspec/specs/*/spec.md` 全量 666 条规格项逐条核对后，发现 5 条 ❌：
两条是回复面缺少父评论存在性/归属 404 门（真实行为偏差），一条是过期图片清理与 FK RESTRICT 冲突
（规格与实现不一致），两条是 `api-contract R6 S6.2` 的封套化治理条款只有散文要求、没有可执行门禁。
规格是系统当前行为的唯一事实源，这 5 条不闭合会持续让审计与契约判定失真。

## What Changes（改什么）

- `api-contract R6 S6.2`：在 `openspec/changes/templates/proposal.md` 显式列出「受影响能力 spec + Scenario 编号 + 整块修订」
  的必填要求；在 `scripts/check.sh` 第 3 节加可执行闸门，检出「提案只改实现不改 spec 就把成功体包成统一封套」并驳回；
  R6 S6.2 正文登记该门禁。
- `articles R3 S3.4`：`GET /api/v1/article-comments/{parentId}/replies` 对不存在或非法形状的 `{parentId}`
  返回 404 `COMMENT_NOT_FOUND`（与 `DELETE` 同判词）；父体已软删仍可读其回复（S3.2 不变）。
- `spots R8 S8.3`：`GET /api/v1/attractions/{slug}/comments/{commentId}/replies` 校验 `{commentId}` 存在且属于 `{slug}`，
  跨景点或非法形状一律 404 `COMMENT_NOT_FOUND`；同景点父体已软删仍可读其回复（S8.2 不变）。
- `qa R5 S5.2`：`ChatImageService.purgeExpired()` 对被 `chat_messages` 引用的过期图片清空 `body` 与 `visionDescription`
  （保留 FK 壳行），对无引用的过期孤儿行整行删除；同步修订 S5.2 措辞，消除「必须删整行」与 FK RESTRICT 的冲突。
- 更新 `docs/spec-coverage-audit.md` 至 666/666。

## 非目标（明确不做什么）

- 不改任何成功体形状，不引入全站 `{code,message,data}` 封套（`api-contract R6` 本身即禁止）。
- 不改 `chat_images`/`chat_messages` 表结构与 FK RESTRICT，不给消息加 TTL。
- 不改跨景点 `parentCommentId` 发评论现有的 400 `VALIDATION_FAILED`（`spots R8` 只要求读面 404）。
- 不改 `articles` 回复面不重走文章门的语义，不改任何前端页面与 BFF 路由。

## 影响面

- 受影响 specs/capability：`specs/api-contract` R6 S6.2、`specs/qa` R5 S5.2；
  `specs/articles` R3 S3.4 与 `specs/spots` R8 S8.3 已有明文，本次仅补齐实现（无 spec delta）。
- 受影响代码/系统：`scripts/check.sh`、`openspec/changes/templates/proposal.md`、
  `backend/src/main/java/com/myfirstproject/backend/post/ArticleCommentService.java`、
  `backend/src/main/java/com/myfirstproject/backend/spotengagement/AttractionEngagementService.java`、
  `backend/src/main/java/com/myfirstproject/backend/qa/ChatImageService.java` 与对应测试、审计文档。
- 风险与回滚：回复面新增一次主键存在性查询（ Invalid/未知 id 早退 404），软删父体的回复已由专门用例守住；
  过期图片壳行保留空 `body`/`visionDescription`，`ask` 过期 404 门不变；回滚即还原三个服务方法与门禁脚本。

## 批准

- [x] 用户已确认修复 5 条 ❌（2026-12-27「确认修复」），同意按 tasks.md 进入实现

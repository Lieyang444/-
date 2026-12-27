# Tasks: close-spec-coverage-gaps

## 1. 治理门禁（api-contract R6 S6.2）
- [x] 1.1 `openspec/changes/templates/proposal.md` 增加「成功体统一封套须列受影响 spec + Scenario 编号并整块修订」的必填提示
- [x] 1.2 `scripts/check.sh` 第 3 节增加封套化提案闸门；用临时合成 change 目录验证正反两例（放行普通 change、驳回无 spec delta 的封套化提案），清理临时目录
- [x] 1.3 spec delta `specs/api-contract/spec.md` MODIFIED R6 登记该门禁

## 2. 回复面父评论门（articles R3 S3.4 / spots R8 S8.3）
- [x] 2.1 红态：补 `ArticleCommentTest` 用例（不存在/非法 parentId → 404 `COMMENT_NOT_FOUND`，软删父体仍 200）与 `AttractionCommentTest` 用例（A 景点读 B 景点评论 id → 404 `COMMENT_NOT_FOUND`，同景点软删父体仍 200），实跑确认红
- [x] 2.2 绿态：`ArticleCommentService.listReplies` 与 `AttractionEngagementService.listReplies` 加父评论存在性/归属门，实跑转绿
- [x] 2.3 后端全量 `mvn -f backend/pom.xml test` 通过，契约快照/白名单零变化确认

## 3. 过期图片载荷清扫（qa R5 S5.2）
- [x] 3.1 红态：`ChatImageTest` 更新为「过期孤儿整行删除、被引用过期行 `body` 与 `visionDescription` 清空、未过期行不变」，实跑确认红
- [x] 3.2 绿态：`ChatImageService.purgeExpired()` 先清扫过期载荷再删过期孤儿；实跑转绿
- [x] 3.3 spec delta `specs/qa/spec.md` MODIFIED R5 S5.2 改写为孤儿删除 + 引用行载荷清扫

## 9. 收尾
- [x] 9.1 `sh scripts/check.sh` 全绿
- [x] 9.2 更新 `docs/spec-coverage-audit.md` 为 666/666，复核逐条清单无 ❌
- [x] 9.3 deltas 合入 `openspec/specs/`，更新 `openspec/changes/README.md` 与 `openspec/specs/README.md`，归档到 `openspec/changes/archive/2026-12-27-close-spec-coverage-gaps/`
- [x] 9.4 分两笔提交（实现与测试 / 文档合流与归档），工作区干净

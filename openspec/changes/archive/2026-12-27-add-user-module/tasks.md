# Tasks: add-user-module

## 1. Schema（V25）
- [x] 1.1 写 `backend/src/main/resources/db/migration/V25__user_module.sql`（users 三加列 + `user_interest_tags` + `notifications` + `dm_conversations` + `dm_messages`，FK 全 RESTRICT）
- [x] 1.2 `SchemaMigrationTest` 红→绿：钉 V25 版本、列型/可空/索引/FK、唯一键 `(userA,userB)` 与 ENUM 值集
- [x] 1.3 全量 `mvn -f backend/pom.xml test` 确认既有迁移测试不漂移

## 2. 后端个人中心（`usermodule` 包）
- [x] 2.1 红→绿：`UserProfileService`/`UserProfileController` 实现 `GET|PATCH /api/v1/users/me/profile` 与 `GET /api/v1/users/search`，含白名单、字段校验、标签目录与归属门；`UserProfileTest` 全绿
- [x] 2.2 确认 `auth` R5 `/api/v1/auth/me` 与 R6 `trip-profile` 零改动

## 3. 后端消息通知
- [x] 3.1 红→绿：`NotificationService`/`NotificationController` 实现列表、未读数、单条已读、全部已读与 `emit`；`NotificationTest` 覆盖归属/幂等/404
- [x] 3.2 在 community `VoteService`/`CommentService`/`FavoriteService`、post `ArticleVoteService`/`ArticleCommentService`/`ArticleFavoriteService`、spotengagement `AttractionEngagementService.createComment/favorite` 九处成功写后挂通知钩子（跳过自己；通知异常不影响主写）；通知集成测试红→绿
- [x] 3.3 核验九个既有参与面端点的响应/状态码/契约门零变化

## 4. 后端站内信
- [x] 4.1 `RateLimitConfig` 增 `dmWriteLimiter`/`dmReadLimiter` 与 `application.yml` 阈值
- [x] 4.2 红→绿：`DirectMessageService`/`DirectMessageController` 实现 5 端点（创建/列表/历史/发送/已读），规范化用户对、64KB 体积闸、2000 码点、归属 404 同形；`DirectMessageTest` 全绿

## 5. 契约门与错误码
- [x] 5.1 `ResponseShapeWhitelistTest` 钉 12 条新端点精确响应键集
- [x] 5.2 `OpenApiContractSnapshotTest` 重生成并核对结构化差集：仅新增路径/操作，既有操作与状态码变化 0
- [x] 5.3 `openspec/specs/error-codes.md` 登记 `NOTIFICATION_NOT_FOUND`/`CONVERSATION_NOT_FOUND` 两码及 `USER_UNKNOWN` 附加码

## 6. 前端基础（纯函数、词典、BFF）
- [x] 6.1 红→绿：`frontend/src/lib/userModule.ts`（DTO、校验与纯函数）+ `tests/user-module.test.ts`
- [x] 6.2 `copy/{en,zh}.ts` 成对新增 `profilePublic.*`、`notifications.*`、`messages.*`，`tests/copy.test.ts` 全绿
- [x] 6.3 12 条 `/api/bff/*` 路由 1:1 登记 + `tests/user-module-bff.test.ts` 全绿

## 7. 前端页面
- [x] 7.1 `/profile` 增「个人资料」表单（头像 URL、昵称、简介、兴趣标签多选），与既有行程档案并存
- [x] 7.2 新增 `/notifications` 页面（互动列表、未读标记、全部已读、空态）
- [x] 7.3 新增 `/messages` 页面（用户搜索发起会话、会话列表、历史记录、发送文字、标记已读）
- [x] 7.4 `tsc --noEmit` 与 `npm test` 全绿

## 9. 收尾
- [x] 9.1 `sh scripts/check.sh` 全绿
- [x] 9.2 dev 活体探针（临时端口、用完即停）：三子功能端到端 200/201/204 + 未读数 + 通知钩子 + 跨用户 404 取证
- [x] 9.3 `specs/users/spec.md` delta 合入 `openspec/specs/users/spec.md`，更新两份 README 与 `error-codes.md`，归档至 `openspec/changes/archive/2026-12-27-add-user-module/`
- [x] 9.4 分两笔提交（实现与测试 / 文档合流与归档），工作区干净

# Proposal: add-user-module

## Why（为什么现在做）

WanderChina 目前只有行程档案（`auth` R6 `/api/v1/users/me/trip-profile`）与登录身份
（`/api/v1/auth/me` 返回 `{id,email,createdAt}`），用户之间没有任何可见的社交身份与互动闭环：
被点赞/被评论没有回执，站内无法私信同行者，个人页也无法展示头像、昵称、简介与兴趣标签。
需要补齐「个人中心 + 消息通知 + 站内信」三件用户模块能力，让互动与沟通留在站内。

## What Changes（改什么）

User 2026-12-27 四项裁决：**头像 URL + 固定标签目录（复用现有 `tags` 10 个 slug）**、**帖子/文章/景点的赞·评论·收藏全量通知（不给自己发）**、**双人唯一会话 + 用户搜索选人（REST 轮询）**、**单 change 一次落地**。

- **个人中心**：V25 给 `users` 加 `nickname`、`bio`、`avatarUrl` 三列并建 `user_interest_tags`（FK→`users`/`tags(slug)`）；新增 `GET|PATCH /api/v1/users/me/profile`（白名单 `{nickname,bio,avatarUrl,interestTags}`，`https://` 头像 URL、昵称 ≤40、简介 ≤300、标签 ≤10 且必须来自 `tags` 目录）与 `GET /api/v1/users/search?q=`（最多 20 条，排除自己）。`/profile` 页新增「个人资料」表单与既有行程档案并存。
- **消息通知**：V25 建 `notifications` 表；新增 `GET /api/v1/notifications`、`GET /api/v1/notifications/unread-count`、`POST /api/v1/notifications/{id}/read`、`POST /api/v1/notifications/read-all`（均需登录、仅操作本人通知）。在社区帖与文章与景点的投票/评论/收藏写成功后投递通知（跳过自己，通知写失败仅记日志、不影响主操作）；新增 `/notifications` 页面，支持互动列表、未读标记与一键已读。
- **站内信**：V25 建 `dm_conversations`（规范化无序用户对 `(userA,userB)` 唯一）与 `dm_messages`；新增 `POST /api/v1/dm/conversations`（201 首次 / 200 既有）、`GET /api/v1/dm/conversations`、`GET /api/v1/dm/conversations/{id}/messages`、`POST /api/v1/dm/conversations/{id}/messages`、`POST /api/v1/dm/conversations/{id}/read`。新增 `/messages` 页面，支持用户搜索发起会话、会话列表、历史记录、发送文字与标记已读。
- **BFF 与契约**：所有新端点 1:1 登记 `/api/bff/*`；契约快照与响应白名单按新面补钉；错误码只新增 `NOTIFICATION_NOT_FOUND`、`CONVERSATION_NOT_FOUND`（`USER_UNKNOWN` 作为 `fieldErrors[].code` 复用 `VALIDATION_FAILED`）。

## 非目标（明确不做什么）

- 不改 `auth` R5 `/api/v1/auth/me` 的 `{id,email,createdAt}` 与 `auth` R6 `trip-profile` 契约；不新增全站成功封套（遵守 `api-contract` R6）。
- 不做头像文件上传/对象存储（仅 `https://` URL）、不做自由文本兴趣标签、不做通知推送/WebSocket/长轮询（仅 REST 列表与轮询）。
- 不做群聊、附件/图片私信、消息撤回/编辑、通知偏好设置、消息全文检索或审核管线接入（私信为站内私密 UGC，与现有评论面同口径；A4 范围仍为公开 UGC 与 AI 输出）。
- 不改既有参与面端点的请求/响应形状与状态码，只在其成功写后附加异步语义等价的通知投递。

## 影响面

- 受影响 specs/capability：**新建 `specs/users`**（R1 个人中心、R2 消息通知、R3 站内信、R4 BFF 与前端）；`specs/error-codes.md`、`specs/README.md`、`changes/README.md` 登记。
- 受影响代码/系统：V25 迁移；`backend/.../usermodule` 新包 + `community`/`post`/`spotengagement` 九个写成功点的通知钩子 + `RateLimitConfig` 两把私信桶；`contract.snapshot.json`、`ResponseShapeWhitelistTest`、`SchemaMigrationTest`；`frontend/src/lib/`、`copy/{en,zh}.ts`、`/api/bff/*`、`/profile`、`/notifications`、`/messages`。
- 风险与回滚：通知钩子放事务提交后且异常吞掉记日志，主写路径零新增失败模式；私信会话表用规范化用户对唯一键防并发双会话；回滚需回滚 V25（dev 库备份）并撤下新路由与新 BFF 登记。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-27「批准并实现」，四项裁决见 What Changes）

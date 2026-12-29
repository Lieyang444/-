# Spec Delta: users（close-audit-gaps-2026-12-29）

> 仅修 S4.3 的字段级键分派，使其与同 Requirement 正文「`code` 有专用键用专用键，
> 否则 `form.err.field`」以及实现 `frontend/src/lib/userModule.ts:163`（空必填 →
> `form.err.required`，被 `frontend/tests/user-module.test.ts:59` 钉住）一致。
> WHEN 不变（仍是空昵称 + 301 码点简介 + `http://` 头像 URL）；S4.1、S4.2、正文四段逐字未改。

## MODIFIED Requirements

### Requirement: R4 BFF 与前端 SHALL 1:1 登记并呈现三子功能
前端 SHALL 对 R1–R3 的 12 条后端端点 1:1 登记 `/api/bff/*` 路由并复用 `forward`（浏览器 JS 全程不可见令牌，`specs/bff-credentials` 不变）。`/profile` 页 SHALL 在既有行程档案之外提供「个人资料」表单（头像 URL、昵称、简介、固定目录兴趣标签多选）；SHALL 提供 `/notifications`（互动通知列表、未读标记、全部已读、空态）与 `/messages`（用户搜索发起会话、会话列表、历史记录、发送文字、标记已读）。文案遵循 A1：`copy/{en,zh}.ts` 键集一致，locale 首帧恒 `FALLBACK`、挂载后再升级，不产生 SSR 水合失配；后端不可用或空态时显示词典提示，不白屏、不造假数据。

`/profile` 两表单 SHALL 把「未登录」与「加载不出来」呈现为不同事实：会话缺失（`/auth/me` 与档案 GET 返回 401 族）显示登录提示与指向 `/login` 的链接；上游故障/网络失败（非 401）显示 `profile.unavailable` / `profilePublic.unavailable` 与 `form.retry` 重试入口，重试成功回到就绪态，重试失败停留同一文案——SHALL NOT 用登录提示掩盖加载失败。

两表单的输入校验 SHALL 落到被判定失败的**具体字段**：本地校验失败（不发请求）与后端 `fieldErrors`（`auth` S6.4/S6.5/S6.6、R1 的 `TAG_UNKNOWN`）SHALL 归一为字段 → 词典键映射，在对应控件下方显示该文案并置 `aria-invalid`（`code` 有专用键用专用键，否则 `form.err.field`）；顶层 `auth.err.VALIDATION_FAILED`（"请检查标出的字段。"）SHALL 仅在至少一个字段被如此标出时出现。昵称/简介/头像 URL 输入 SHALL 带与 R1 同口径的 `maxLength`（40/300/500 码点）。入境日期可填窗口（`auth` S6.5：今日−90d ～ 今日+365d）SHALL 以常驻词典提示 `profile.entryDateHint` 表达，SHALL NOT 依赖原生 `min`/`max` 约束校验气泡（其文案不经 `copy/{en,zh}.ts`）。

`trip_profiles` 四列无清空语义（`auth` S6.3：显式 `null` 不触碰该列），故行程档案 SHALL NOT 提供可操作的假清空：某列已有值时其占位空选项 SHALL `disabled`（选项集与数量恒定，不隐藏），并常驻显示 `profile.noClearHint`。两表单 SHALL 共用同一套样式与地标结构：页面级 `<main>` 包住两个 `<section aria-labelledby>`，标题/正文/输入/按钮/提示同源同一 CSS 模块（不再使用页内内联样式或全站 `main` 宽度）。

#### Scenario: S4.1 BFF 1:1 与鉴权边界
- **WHEN** 登录态经 BFF 依次调个人资料 GET/PATCH、用户搜索、通知四端点与私信五端点；匿名经 BFF 调同一组端点
- **THEN** 登录态各端点状态与后端一致且响应不含 `accessToken`/`refreshToken`；匿名一律 401 `AUTH_REQUIRED`，缺 `x-bff-client: 1` 的写请求得 403 `BFF_CLIENT_REQUIRED`

#### Scenario: S4.2 三页面呈现与双语
- **WHEN** 登录用户访问 `/profile`、`/notifications`、`/messages`，以中文浏览器首帧加载并发送/标读交互
- **THEN** `/profile` 呈现可编辑的个人资料与既有行程档案；`/notifications` 展示通知与未读标记并可一键已读；`/messages` 可搜索用户发起会话、查看历史与发送文字；首帧 FALLBACK(en)、挂载后 zh 无失配；空态/不可用显示词典文案

#### Scenario: S4.3 状态区分与字段级校验
- **WHEN** 已登录用户访问 `/profile` 而档案 GET 返回 5xx，随后点重试；又在个人资料表单提交空昵称 + 301 码点简介 + `http://` 头像 URL；再把已有城市改选为占位空选项
- **THEN** 失败期显示 `profile.unavailable` / `profilePublic.unavailable` 与 `form.retry`（不出现"登录后…"字样），重试后回到就绪态；提交时空昵称得 `form.err.required`、301 码点简介与 `http://` 头像 URL 各得 `form.err.field` 且各自 `aria-invalid="true"`、不发 PATCH；城市下拉的占位空选项为 `disabled` 且表单内可见 `profile.noClearHint`

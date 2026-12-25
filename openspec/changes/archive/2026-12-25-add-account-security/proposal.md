# Proposal: add-account-security

## Why（为什么现在做）

2026-12-24 归档的 `add-auth-security-and-status` 落了两样**目前没有入口**的东西：

1. **`email_unverified` 是死枚举。** `users.status` 有四态、`JwtAuthFilter` 会按它回 403 `EMAIL_UNVERIFIED`（`specs/auth` S9.4），但 S9.7 自己写明"注册仍默认 `active`……邮箱验证与锁定/注销的触发入口属后续 change"。到今天，**没有任何代码能把用户置入或迁出这个态**——闸门、错误码、字典文案、BFF 透传全部就位，等一个生产者。挂着不管的代价：它是一份"看起来已实现"的安全能力，实际覆盖率 0。
2. **用户改不了密码。** 后端只有 register/login/refresh/logout/me 五个端点（`AuthController.java:61-133`），没有改密。密码泄露后用户无法自救；更糟的是现有语义下改密（即便手工改库）**不吊销 refresh**，攻击者手里的 `rt` 还能续 30 天（`refresh_tokens.expiresAt = +2592000s`）。

好消息是改密所需的能力已在库里：`AuthService.java:136` 已有"按 userId 一次性吊销全部未吊销 refresh"的 UPDATE（现在被 logout 用），改密复用即可，不需要新管道。

## What Changes（改什么）

**改密（R11）**

- 新增 `POST /api/v1/auth/password/change`（需有效 access；body `{currentPassword,newPassword}`）。
- 边界沿用既有：`newPassword` 走 S1.4 同一条 8–72 码点校验（`AuthService.java:191`），`currentPassword` 错 → 401 `INVALID_CREDENTIALS`（复用既有码，不新增）。
- 成功 → 204，并且 SHALL 吊销该用户**全部** refresh 族（复用 `AuthService.java:136` 的 UPDATE）。语义后果明确写进文案：改密后所有设备下次 `me` 即 401，需重登。
- BFF 新增 `api/bff/auth/password/change/route.ts` 薄壳；调用成功后 SHALL 清 `at`/`rt` Cookie（与 logout 同一清理路径），前端 SHALL 在成功后跳 `/login`。
- 限流：与 login 同桶（爆破改密 = 爆破密码）。

**邮箱验证（R12）**

- 新增表 `email_verifications`（`tokenHash` 只存 SHA-256，明文只出现在发信通道一次）、`users.emailVerifiedAt DATETIME(3) NULL`；迁移 **`V11__email_verification.sql`**（号位裁决见「影响面」）。
- 两个端点：
  - `POST /api/v1/auth/email-verification/send`（需认证；幂等：已是 `active` 且 `emailVerifiedAt` 非空 → 204 no-op 不重发；有效 token 未过期时复用同一 token；限流独立桶）
  - `POST /api/v1/auth/email-verification/verify`（body `{token}`；成功 → `email_unverified → active` + 写 `emailVerifiedAt` + 消费该 token；过期/已用/未知 token 三者同形 400 `VERIFICATION_INVALID`，不区分以防探测）
- **注册策略默认不变**：`EMAIL_VERIFICATION_REQUIRED` 默认 `false`，注册仍是 S1.1 立即 `active`、立即签发 token——本 change 不回退已生效契约。置 `true` 时注册返回 201 但**不签 token**、状态置 `email_unverified`，并自动发一次验证信。
- 发信通道必须裁决（本机无 SMTP）：定义 `MailSender` 接口 + 两个实现——`LogMailSender`（默认，把验证链接打到应用日志，dev 可复制粘贴完成验证）与 `SmtpMailSender`（仅当 `spring.mail.host` 配置存在时启用）。**不引入任何外部发信凭据**。
- 前端：`/settings/password` 改密表单页（依赖 `add-auth-pages` 的路由页范式与 `AuthForm` 抽取）；`/verify-email?token=…` 落地页；未验证账户在 `AccountWidget` 显示一条提示 + 重发按钮。

## 非目标（明确不做什么）

- **不做找回密码**（忘记密码）：需要真实可达邮箱与"未认证即可触发"的邮件端点，属另一轮设计（含账号存在性防探测的新裁决），本 change 刻意不碰。
- 不做第三方登录、2FA/TOTP、admin 侧强制锁定/注销入口（`locked`/`deleted` 的触发入口仍留后续 change，本 change 只补 `email_unverified` 的生产者）。
- 不接真实 SMTP 服务商、不写邮件模板渲染引擎（`LogMailSender` 输出纯文本一行链接）。
- 不改 R9 的四态枚举与 200/423/401/403 映射本身（只更新 S9.7 里"触发入口属后续 change"这句已过期措辞）。
- 不做邮箱地址变更（换绑邮箱）——`email` 是 UNIQUE 登录主键，换绑牵动防探测与既有会话语义。
- 不改 `Argon2id` 参数与 `JWT_SECRET`/HS256 体系。

## 影响面

- 受影响 specs/capability：`specs/auth`（ADDED R11 改密、ADDED R12 邮箱验证、MODIFIED R9 仅更新 S9.7 末句）；`specs/error-codes.md`（新增 `VERIFICATION_INVALID`、`VERIFICATION_REQUIRED` 视实现需要）；`specs/bff-credentials`（新端点 Cookie 归属登记，`Path` 复用 `/api/bff/auth`）。
- **号位预留**：本 change 占 **R11/R12**；R10 已让给同日提案的 `add-auth-pages`，两份提案归档时不撞号。
- 受影响代码：后端 `auth/`（新端点 + 校验 + 吊销复用）、`mail/`（新接口两实现）、迁移 `V11__email_verification.sql`、`application.yml`（`EMAIL_VERIFICATION_REQUIRED`、`spring.mail.*` 可选）；前端新增 `api/bff/auth/password/change/route.ts`、`api/bff/auth/email-verification/{send,verify}/route.ts`、`app/settings/password/page.tsx`、`app/verify-email/page.tsx`、`components/AccountWidget.tsx`、`lib/copy/{en,zh}.ts`。
- **迁移号位裁决**：`db/migration` 与 `db/seed` 共用同一版本空间（Flyway 按版本号排序），当前最高号是 `db/seed/V10__seed_transport.sql`，故本 change 取 **V11**——与 `specs/guides` 已登记的"号位顺延"同一判例。
- 依赖与顺序：`add-account-security` 的前端部分依赖 `add-auth-pages` 先落地（路由页范式 + `AuthForm` 单一实现）；按 `changes/README.md`「一次只推进一个 change」，本 change 在 `add-auth-pages` 归档后才进入 apply。
- 风险与回滚：
  - 打开 `EMAIL_VERIFICATION_REQUIRED=true` 会让新注册用户拿不到 token、`me` 全 403 → 默认 `false`，且该开关只在注册路径生效，不影响存量 `active` 用户；出问题关开关即回到现网行为，无需回滚迁移。
  - 改密吊销全族 = 多端同时掉线（**这是有意的安全语义**，不是 bug）→ 文案必须写明；回滚只回代码，已改的密码不回退。
  - 验证 token 泄露面：DB 只存哈希、明文仅出现在日志/邮件一行、TTL 30min、一次性消费；验证成功即消费全部该邮箱的有效 token。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-25，按 `changes/README.md` 的 apply 顺序批准 `add-account-security`）

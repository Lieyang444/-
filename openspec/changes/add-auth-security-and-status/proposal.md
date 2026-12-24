# Proposal: add-auth-security-and-status

## Why（为什么现在做）

`openspec/specs/auth/spec.md` 的 R7 只禁止了 `passwordHash`/`jti`/`familyId` 外泄，尚未把 `password_hash`/`salt`/`verification_code` 列为显式响应红线；`users` 表也尚无账户状态列，锁定、注销、未验证邮箱三类账户无法在认证链路上获得各自确定的 HTTP 语义（423/401/403）。上线前需要把这两条安全与状态契约先固化成可验收的 spec，再进入实现。

## What Changes（改什么）

- 新增 R8：auth 全端点任意响应（成功/错误/5xx/嵌套）与日志、异常链禁止出现 `password_hash`、`salt`、`verification_code` 及驼峰/大小写变体与哈希值回显。
- 新增 R9：`users.status` 四态 `active/locked/deleted/email_unverified`，映射 `200/423/401/403`；`deleted` 复用既有 401 防探测同形，状态判定按最新 DB 值执行且位于凭据校验之后。
- 修改 R7：扩展禁用字段集并指向 R8。

## 非目标（明确不做什么）

- 不实现邮箱验证流程、验证码签发/核验、管理员锁定与用户自助注销的触发入口（仅落地状态列与响应裁决）。
- 不修改既有成功响应 `user` 对象形状（不加 `status` 字段）；不回退 S1.1 注册即 `active` 的已生效行为。
- 不实现按设备登出、2FA、JWT_SECRET 双密钥轮换。

## 影响面

- 受影响 specs/capability：`specs/auth`（R7 修改，R8/R9 新增）、`specs/bff-credentials`（透传 423/403）、`error-codes.md`（归档时汇入 `ACCOUNT_LOCKED`/`EMAIL_UNVERIFIED`）。
- 受影响代码/系统：后端 `V8__auth_status.sql`、`AuthService`/`AuthController`/认证过滤器/全局异常处理；前端 BFF 透传与 `copy/{en,zh}.ts` 的 `auth.err.*`。
- 风险与回滚：状态判定插在凭据校验之后可防账户状态枚举；`deleted` 复用既有 401 避免探测；迁移为加列+默认值回填，回滚可通过删除该列并恢复旧过滤器（迁移不可逆时按备份恢复）。

## 批准

- [ ] 用户已审阅本 proposal、spec delta 与 tasks.md，同意进入实现

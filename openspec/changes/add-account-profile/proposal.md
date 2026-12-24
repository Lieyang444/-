# Proposal: add-account-profile（账户与档案，MVP §6.1）

## Why

AI 助手"提问需登录"（A3）、社区下期 CRUD、会话历史归属，全部压在这个横切地基上；
没有权威的用户实体与 JWT 链路，`add-ai-assistant` 的 F1/F5 验收无从谈起。

## What Changes

- **后端 `auth/` 模块**：Argon2id 密码散列；register/login/refresh/logout/me 五端点；
  accessToken 15min（HS256，`JWT_SECRET`）+ refreshToken 30d **一次性 jti 轮换 + 重放整族吊销**。
- **后端 `profile/` 模块**：`trip_profiles` 1:1 四字段（cityCode/entryDate/docType/paymentSetupStatus），
  PATCH upsert 语义。
- **架构 v2 落地**（继承 `revise-stack-nextjs`）：后端**只认 `Authorization` Header**，收到 Cookie 凭据一律 401；
  Cookie/BFF 逻辑全在 Next 侧（本 change 的 BFF 实施项属 revise-stack tasks §3，本 change 只交付后端契约与测试）。
- **前端**：BFF auth 路由 + 登录/注册浮层 + 档案页表单（A1 字典 key 全量入 copy）。

## 影响面

- A3 鉴权约定首次实装；todo spec 1.2 的"最小登录链路"被本 change 覆盖并取代（todo 复用同一套 auth）。
- 依赖：`cities` 表由 `add-attraction-guides` 建（cityCode 外键）；本 change 实施排在其迁移之后，
  或先以应用层校验白名单过渡（tasks 登记）。
- 错误码新增：`EMAIL_TAKEN / INVALID_CREDENTIALS / REFRESH_REUSED / TOKEN_INVALID / TRIP_PROFILE_*`
  → 归档时汇入 error-codes.md。
- A4 审核范围声明：本模块无 UGC 展示面、无 AI 输出（email 不入审核）。
- A5 埋点新增：`auth_register`、`auth_login_success`、`auth_login_fail`、`auth_logout`、`profile_save`。

## 非目标（显式声明）

- 邮箱验证/找回密码（本期无邮件基建，密码重置走人工）；手机号/第三方 OAuth；多设备会话管理页
  （登出=全端下线，见 spec R4）；删除账号；admin 角色体系（管理端鉴权随 guides 的 admin 定义）。

## 批准

- [x] 用户已批准进入实施（2026-12-24）

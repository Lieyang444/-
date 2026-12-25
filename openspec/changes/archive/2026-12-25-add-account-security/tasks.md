# Tasks: add-account-security

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> **前置**：`add-auth-pages` 已归档（路由页范式 + `AuthForm` 单一实现）。

## 1. 数据层

- [ ] 1.1 新增 `backend/src/main/resources/db/migration/V11__email_verification.sql`：建 `email_verifications(id CHAR(36) PK, userId CHAR(36) NOT NULL FK→users, tokenHash CHAR(64) NOT NULL UNIQUE, expiresAt DATETIME(3) NOT NULL, consumedAt DATETIME(3) NULL, createdAt DATETIME(3))` + `KEY idx_user(userId, expiresAt)`；`ALTER TABLE users ADD COLUMN emailVerifiedAt DATETIME(3) NULL AFTER status` — 验证：`SchemaMigrationTest` 新增断言（表/列存在、`tokenHash` UNIQUE、`expiresAt` NOT NULL）先红后绿；号位必须 > 现最高号 V10（`db/seed` 与 `db/migration` 同版本空间）
- [ ] 1.2 回填 `harness/env.md` 与 `specs/auth` 数据结构段的表定义（V11 落地后） — 验证：文档与 `DESC email_verifications` 逐字段一致 [no-test：纯文档登记]

## 2. 改密（R11）

- [ ] 2.1 接口测试先红：`PasswordChangeTest` 覆盖 S11.1 正常 204 / S11.2 旧密码错 401 `INVALID_CREDENTIALS` / S11.3 新密码越界 400 `VALIDATION_FAILED`（`fieldErrors.field=password`）/ S11.4 新旧相同 400 / S11.5 未知字段 400 / S11.6 无凭据 401 — 验证：`mvn -B -Dtest=PasswordChangeTest test` 全红（未实现）
- [ ] 2.2 `AuthController` 加 `POST /password/change` + `AuthService.changePassword(...)`：Argon2 校验旧密码 → 边界沿用 `AuthService.java:191`（8–72）→ 更新 `passwordHash` → 复用 `AuthService.java:136` 吊销该 userId 全部未吊销 refresh — 验证：2.1 全绿
- [ ] 2.3 限流：改密挂 login 同桶 — 验证：新增一条"连打 6 次 → 429 `RATE_LIMITED`"用例转绿
- [ ] 2.4 旧密码错误的响应体与 S2.2 字节一致（含 dummy Argon2 时间抹平路径） — 验证：测试比对响应体与既有 login 401 封套同形
- [ ] 2.5 BFF `frontend/src/app/api/bff/auth/password/change/route.ts` 薄壳；成功后清 `at`/`rt` Cookie（复用 logout 清理路径） — 验证：`curl` 经 :3000 改密后 `Set-Cookie` 两条均为过期值；后续 `me` → 401

## 3. 邮箱验证（R12）

- [ ] 3.1 `MailSender` 接口 + `LogMailSender`（默认）+ `SmtpMailSender`（`spring.mail.host` 存在才 `@ConditionalOnProperty` 启用） — 验证：单测断言默认上下文选到 `LogMailSender`，且日志行含一次性链接、不含密码字段（R8 白名单）
- [ ] 3.2 token 生成/校验纯逻辑：SecureRandom 32B → 明文只返回一次、DB 存 SHA-256；TTL 30min；一次性消费 — 验证：单测覆盖过期/已用/未知三者返回同一码 `VERIFICATION_INVALID`（同形，不可区分）
- [ ] 3.3 接口测试先红：`EmailVerificationTest` 覆盖 S12.1 send 幂等（已 active → 204 不重发）/ S12.2 send 未过期复用同一 token / S12.3 verify 成功迁 `email_unverified→active` 且写 `emailVerifiedAt` / S12.4 verify 三类无效同形 400 / S12.5 `email_unverified` 账户 login 403 `EMAIL_UNVERIFIED`（复用既有闸门，不签 token）/ S12.6 send 限流 429 — 验证：`mvn -B -Dtest=EmailVerificationTest test` 先全红
- [ ] 3.4 实现 send/verify 两端点 + `EMAIL_VERIFICATION_REQUIRED`（默认 `false`）注册分支：`true` 时注册 201 但**不签 token**、状态置 `email_unverified` 并自动 send 一次 — 验证：3.3 全绿 + `RegisterTest` 既有 S1.1（默认 false 路径）零修改仍绿
- [ ] 3.5 防状态探测复核：开启开关后，register 的重复邮箱 409 `EMAIL_TAKEN` 仍按既有语义返回（不得因"待验证"而改为 201 假成功，避免变成账号存在性 oracle） — 验证：新增用例断言 `email_unverified` 存量邮箱重复注册仍 409
- [ ] 3.6 BFF 两个薄壳路由 `auth/email-verification/{send,verify}/route.ts` — 验证：`curl` 经 :3000 完成 send→（读日志取链接）→verify→login 200

## 4. 前端

- [ ] 4.1 `/settings/password` 改密页（复用 `add-auth-pages` 的 RSC 页范式 + `safeNext`）；成功 → 清会话提示 + 跳 `/login` — 验证：vitest 组件测试 + typecheck
- [ ] 4.2 `/verify-email?token=…` 落地页：调 verify，成功显示已验证并刷新会话；失败按 `auth.err.VERIFICATION_INVALID` 出文案，永不解析 message — 验证：vitest
- [ ] 4.3 `AccountWidget` 未验证提示条 + 重发按钮（仅当 `me` 返回可判定的未验证信号时显示；`me` 契约不新增字段 → 由 send 端点的 204/403 组合判定） — 验证：vitest；若需给 `me` 加字段则**先改 spec 再写码**，默认方案不加
- [ ] 4.4 `copy/en.ts` + `copy/zh.ts` 同步新增键（改密表单、成功/失败文案、验证页三态） — 验证：`frontend/tests/copy.test.ts` 键集锁绿

## 9. 收尾

- [ ] 9.1 `scripts/check.sh` 全绿（需本机 MySQL :3306）
- [ ] 9.2 活体演练（`EMAIL_VERIFICATION_REQUIRED=true` 与 `false` 各一轮）：注册→（日志取链接）→验证→登录→改密→旧凭据登录 401→新凭据登录 200→其它设备 rt 重放 401 — 验证：逐环节 curl 证据
- [ ] 9.3 错误码登记：`VERIFICATION_INVALID`（及实际新增者）汇入 `openspec/specs/error-codes.md`，含前端 `auth.err.*` 文案键 — 验证：字典键与登记表一一对应
- [ ] 9.4 三方对照：`specs/auth` R11/R12/MODIFIED R9 ↔ 后端 Controller/Service ↔ 前端页面/BFF 路由逐条可指到实现
- [ ] 9.5 按 `skills/requesting-code-review/` 自检 diff
- [ ] 9.6 归档：ADDED R11/R12 追加、MODIFIED R9 整体替换同名 Requirement（含 S9.7 末句更新），目录移入 `changes/archive/YYYY-MM-DD-add-account-security/`，同步 `changes/README.md` 与 `specs/README.md`

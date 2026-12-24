# Tasks: add-auth-security-and-status

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD）；2026-12-24 用户 `apply` 批准后落地全绿。

## 1. 数据层与状态枚举

- [x] 1.1 `V8__auth_status.sql`：users 加 `status ENUM('active','locked','deleted','email_unverified') NOT NULL DEFAULT 'active'`，存量回填 active — 证据：`SchemaMigrationTest.migrationsAppliedFromEmptyDatabase`（含版本 "8"）+ `usersStatusDefaultsActiveAndEnumEnforced`
- [x] 1.2 后端 `UserStatus` 枚举与四态合法性校验（`fromDb` 未知值 fail-closed，不静默回落 active；迁移入口属后续 change） — 证据：`SchemaMigrationTest.usersStatusDefaultsActiveAndEnumEnforced`（非法/空值 DB 拒绝）+ `AuthStatusStateMachineTest.s9_7_enumConstraint`

## 2. 响应安全边界（R8 / R7）

- [x] 2.1 递归响应扫描测试：register/login/refresh/me/trip-profile 的 2xx、400、401、403、404、405、409、423、429、5xx 均零命中 `password_hash`/`salt`/`verification_code` 及驼峰/大小写变体、Argon2id 串 — 证据：`AuthResponseBoundaryTest.responsesNeverLeakForbiddenFields`（红→绿）
- [x] 2.2 显式白名单序列化 + 全局异常/日志脱敏（`LogRedactor`；不把原始 Throwable 交给日志） — 证据：`AuthResponseBoundaryTest.internalErrorEnvelopeAndLogAreRedacted`（含 Logback `IThrowableProxy` 扫描）+ 2.1 全绿

## 3. 状态机裁决（R9）

- [x] 3.1 状态闸门置入凭据/token 验签之后：active→既有成功码、locked→423 `ACCOUNT_LOCKED`、email_unverified→403 `EMAIL_UNVERIFIED`、deleted→401 同形 — 证据：`AuthStatusStateMachineTest.s9_1_activeNormal` / `s9_2_locked423` / `s9_3_deleted401NoLeak` / `s9_4_emailUnverified403`
- [x] 3.2 防探测矩阵：非 active 账户错密码恒 401 `INVALID_CREDENTIALS` 字节一致；429/400 前置优先；既有 token 在状态迁移后按最新状态拒绝；logout 恒 204 — 证据：`AuthStatusStateMachineTest.s9_5_orderAndNoStatusOracle` / `s9_6_existingTokenFollowsLatestStatus` / `s9_2_locked423`

## 4. 透传与登记

- [x] 4.1 BFF 透传 423/403（403/423 不触发静默刷新循环、原消息透传）+ `copy/{en,zh}.ts` 增补 `auth.err.ACCOUNT_LOCKED`/`auth.err.EMAIL_UNVERIFIED` — 证据：`tests/bff.test.ts` 新增 3 例（共 17 例）、`tests/copy.test.ts` 键集镜像检查、vitest 74/74 + typecheck
- [x] 4.2 `error-codes.md` 登记两个新码；`openspec/specs/README.md` 与 changes 登记同步 — 证据：`scripts/check.sh` RESULT: PASS（58.5s）

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿 — 证据：RESULT: PASS（58.5s；backend mvn test / frontend tsc / vitest 全绿）
- [x] 9.2 diff 自检：TDD 红→绿证据齐全；spec S9.5 与 design.md 随集中闸门落点同步修订（保持文档与代码一致）
- [x] 9.3 归档：R8/R9 与 R7 修改合入 `openspec/specs/auth/spec.md`，目录移入 `archive/2026-12-24-add-auth-security-and-status/`

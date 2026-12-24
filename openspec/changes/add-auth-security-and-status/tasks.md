# Tasks: add-auth-security-and-status

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD）；未经 proposal 批准不开始。

## 1. 数据层与状态枚举

- [ ] 1.1 `V8__auth_status.sql`：users 加 `status ENUM('active','locked','deleted','email_unverified') NOT NULL DEFAULT 'active'`，存量回填 active — 验证：Flyway 迁移测试 + `DESCRIBE users`
- [ ] 1.2 后端 `UserStatus` 枚举与四态合法性校验（含 `deleted` 终态） — 验证：枚举单元测试

## 2. 响应安全边界（R8 / R7）

- [ ] 2.1 写递归响应扫描测试：register/login/refresh/me/trip-profile 的 2xx、400、401、409、429、5xx 均零命中 `password_hash`/`salt`/`verification_code` 及驼峰/大小写变体、Argon2id 串；403/423 场景在 3.1 落地后补入同一测试 — 验证：`mvn -q -B test -Dtest=AuthResponseBoundaryTest`（红→绿）
- [ ] 2.2 DTO 白名单序列化 + 全局异常/日志脱敏（不输出哈希、盐、验证码、明文密码） — 验证：日志 appender 断言测试 + 2.1 全绿

## 3. 状态机裁决（R9）

- [ ] 3.1 状态闸门置入凭据/token 验签之后：active→既有成功码、locked→423 `ACCOUNT_LOCKED`、email_unverified→403 `EMAIL_UNVERIFIED`、deleted→401 同形 — 验证：`AuthStatusStateMachineTest` 四态 × login/refresh/me/受保护端点矩阵
- [ ] 3.2 防探测矩阵：非 active 账户错密码恒 401 `INVALID_CREDENTIALS` 字节一致；429/400 前置优先；既有 token 在状态迁移后按最新状态拒绝；logout 恒 204 — 验证：`AuthStatusStateMachineTest` 追加用例全绿

## 4. 透传与登记

- [ ] 4.1 BFF 透传 423/403（403 不触发静默刷新循环）+ `copy/{en,zh}.ts` 增补 `auth.err.ACCOUNT_LOCKED`/`auth.err.EMAIL_UNVERIFIED` — 验证：前端 vitest + typecheck
- [ ] 4.2 `error-codes.md` 登记两个新码；`openspec/specs/README.md` 与 changes 登记同步 — 验证：`scripts/check.sh`

## 9. 收尾

- [ ] 9.1 `scripts/check.sh` 全绿
- [ ] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff
- [ ] 9.3 归档：R8/R9 与 R7 修改合入 `openspec/specs/auth/spec.md`，目录移入 `archive/`

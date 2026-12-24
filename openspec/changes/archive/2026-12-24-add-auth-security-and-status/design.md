# Design: add-auth-security-and-status

## 方案概述

以 Flyway 加列引入 `users.status`（默认 `active`），在认证凭据/token 验签通过后读一次最新状态并按 R9 映射表裁决；响应侧以显式 DTO 白名单替代整对象序列化，并配响应/日志递归断言守住 R8。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| 状态判定在凭据校验之后 | 在查用户时立即按 status 返回 423/403 | 前置返回会让任意猜测 email 的人探测账户状态，违背 S2.2 探测防护；后置仅在密码/token 有效时暴露状态 |
| `deleted` 复用既有 401 码 | 新增 `ACCOUNT_DELETED` 401 | 独立码会把"已注销"事实泄露给持有凭据者，且破坏登录侧两路径字节一致要求 |
| 状态不进 `user` 响应体 | 在 `user` 增 `status` 字段 | 保持 S1.1/S2.1/S5.1 已生效响应形状，且减少账户属性暴露面 |
| snake_case 与 camelCase 双禁 | 只禁原文 snake_case | 全站 JSON 驼峰，而约束原文用 snake_case；双覆盖确保序列化层无绕过 |
| 423 用 `HttpStatus.LOCKED` | 复用 403 | 用户要求 423/403 分别对应 `locked`/`email_unverified`，需区分 |
| 受保护端点闸门集中在 `JwtAuthFilter`（429 桶之后） | 逐 service 插入 | 一处覆盖 me/trip-profile/ask/admin/SSE 全部 access 端点；代价是这些端点的 400 校验发生在状态裁决之后，auth 入口仍保持 400/凭据先于状态；`logout` 豁免以保持 S4.2 恒 204 |

## 数据/接口形状

```sql
ALTER TABLE users
  ADD COLUMN status ENUM('active','locked','deleted','email_unverified')
  NOT NULL DEFAULT 'active' COMMENT '账户状态；默认 active，存量回填 active';
```

```json
// locked（423）
{"code":"ACCOUNT_LOCKED","message":"This account is temporarily locked."}
// email_unverified（403）
{"code":"EMAIL_UNVERIFIED","message":"Please verify your email before continuing."}
// deleted（401，login 与 INVALID_CREDENTIALS 字节一致）
{"code":"INVALID_CREDENTIALS","message":"Incorrect email or password."}
```

判定序：`429 限流 → 400 MALFORMED_REQUEST → 400 UNKNOWN_FIELD → 凭据/token 验签 → status 裁决 → 业务响应`。

## 边界与失败模式

- `logout` 恒 204（S4.2 幂等），不因非 `active` 状态改码。
- BFF 仅透传 423/403，不对 403 触发「401→静默刷新→重放」循环。
- 状态读失败/DB 不可用时异常上抛形成 5xx fail-closed（不新增错误码），绝不默认按 `active` 放行。
- 状态变更须即时生效：不缓存签发时刻的状态快照。

# Capability: auth — 账户与档案（已生效行为）

> 合流自 archive/2026-12-24-add-account-profile。
> 测试锚点：backend AuthRegisterTest / AuthLoginTest / AuthRefreshTest / AuthLogoutMeTest / TripProfileTest / R7AuthRateLimitTest（另 CredentialPolicy*Test 9 例属 bff-credentials 能力）+ frontend tests/bff.test.ts、tests/account.test.ts。
> 契约背景：docs/architecture.md v2 §3（封套/驼峰/ISO8601 毫秒/未知字段拒绝）与 §4.2（后端只认 Header 凭据；Cookie/BFF 属前端侧）。模块内部字段命名驼峰，DB 列同步驼峰。

## 模块边界

**覆盖：** ①register ②login ③refresh（一次性轮换） ④logout（全端下线） ⑤me ⑥trip-profile GET ⑦trip-profile PATCH（upsert） ⑧认证类限流。
**明确不做（本期）：** 邮箱验证、找回密码/改密（人工）、手机号/第三方 OAuth、多设备会话管理页、删除账号、2FA、admin 角色体系、JWT_SECRET 轮换（双密钥验证）。
**依赖现状：** `cities` 表已落地（guides V3）；`trip_profiles.cityCode` FK 闭环已兑现（V3 `fk_tp_city`+存量脏值洗除，add-attraction-guides tasks 1.1）；应用层预检查询 cities 表给 `CITY_UNKNOWN` 400（白名单常量退役），FK 兜底。
**被依赖：** add-ai-assistant（提问鉴权 + 会话归属）、社区（下期）。

## Requirements

> 判定顺序全局固定：限流 429 → MALFORMED_REQUEST → UNKNOWN_FIELD → 业务校验 → 认证类。

### Requirement: R1 注册 `POST /api/v1/auth/register`
系统 SHALL 接受 email+password 注册并即时签发双 token（即注册即登录；token 由 BFF 转 Cookie）。email 入库前 SHALL 做 `trim → lowercase → NFC` 规范化；响应体 SHALL NOT 含 passwordHash 及任何 token 之外的内部字段。

#### Scenario: S1.1 正常注册
- **WHEN** 提交未注册 email + 合规 password
- **THEN** 201 `{user:{id,email,createdAt},accessToken,refreshToken}`，且响应体不含 passwordHash

#### Scenario: S1.2 email 重复
- **WHEN** 规范化后 email 已存在（含大小写/首尾空白差异）
- **THEN** 409 `EMAIL_TAKEN` + `fieldErrors[{field:"email"}]`
- **灰带声明：** 注册接口必然暴露 email 存在性（行业惯例，产品接受）；探测防护只约束登录侧（S2.2）。

#### Scenario: S1.3 email 非法
- **WHEN** 格式不匹配 `^[^\s@]+@[^\s@]+\.[^\s@]+$` 或长度 >254
- **THEN** 400 `VALIDATION_FAILED`（field=email）

#### Scenario: S1.4 密码越界
- **WHEN** 长度 <8 或 >72 个 Unicode 码点
- **THEN** 400（field=password）；不强制复杂度（NIST 800-63B），明文永不入日志

#### Scenario: S1.5 未知字段
- **WHEN** body 含 `userId`/`role` 等未登记字段
- **THEN** 400 `UNKNOWN_FIELD`（全局契约；越权注入由设计拒绝）

#### Scenario: S1.6 注册限流
- **WHEN** 同 IP 注册 >10 次/小时
- **THEN** 429 `RATE_LIMITED` + `Retry-After`（剩余秒数）；垃圾体同 429（判定序前置）

### Requirement: R2 登录 `POST /api/v1/auth/login`
系统 SHALL 以规范化 email + Argon2id 校验密码，成功签发 access（TTL 15min）/refresh（TTL 30d）。

#### Scenario: S2.1 正常
- **THEN** 200 `{user,accessToken,refreshToken}`

#### Scenario: S2.2 探测防护
- **WHEN** email 不存在 与 WHEN password 错误
- **THEN** 两个 401 `INVALID_CREDENTIALS` 响应体**字节一致**（错误封套白名单头除外）
- **AND** email 不存在时服务端仍执行一次 dummy Argon2 校验（PasswordHasherTest 断言恒执行），抹平时间差

#### Scenario: S2.3 大小写归一
- **WHEN** `Alice@X.com` 以注册时 `alice@x.com` 的密码登录
- **THEN** 登录成功（规范化匹配）

#### Scenario: S2.4 爆破限流
- **WHEN** 同一 email 累计 5 次失败/15min
- **THEN** 其后该 email 所有登录尝试（含密码正确）一律 429 + `Retry-After`；一次成功登录即清零计数

#### Scenario: S2.5 顺序裁决
- **THEN** 限流判定先于凭据校验（429 不泄露"密码其实对了"）

#### Scenario: S2.6 重复登录允许
- **WHEN** 已持有效会话再次登录成功
- **THEN** 产生新 refresh 族；旧族不受影响（多设备并行，登出才全下线）

### Requirement: R3 刷新 `POST /api/v1/auth/refresh`（`Authorization: Bearer <refreshToken>`，由 BFF 注入）
系统 SHALL 对 refresh token 做一次性轮换：旧 jti 立即吊销，新 refresh 同 familyId 续族。

#### Scenario: S3.1 正常轮换
- **THEN** 200 新双 token；旧 jti 立即 revoked，新 refresh 同 `familyId` 续族

#### Scenario: S3.2 重放即族吊销
- **WHEN** 携带已使用/已吊销的 jti
- **THEN** 401 `REFRESH_REUSED`，且该 family 全部未过期 refresh 吊销（该设备族失效）

#### Scenario: S3.3 类型错配
- **WHEN** accessToken 打 refresh 端点
- **THEN** 401 `TOKEN_INVALID`（typ 校验）

#### Scenario: S3.4 rt 过期
- **WHEN** 30d 自然到期
- **THEN** 401 `TOKEN_INVALID`；客户端清态跳登录

#### Scenario: S3.5 并发裁决
- **WHEN** 同一 rt 并发双发（正常客户端经 BFF 单飞锁不会发生）
- **THEN** 恰一个 200、另一个走 S3.2（DB 行级原子轮换：UPDATE...revokedAt IS NULL affected-rows 裁决）
- **裁决记录：** 此即设备级异常信号，宁可误伤要求重登

### Requirement: R4 登出 `POST /api/v1/auth/logout`（接受 access 或 refresh 任一有效 Bearer）
系统 SHALL 吊销该用户**全部** refresh 族（本期无按设备登出，全端下线，MVP 简化声明）；BFF 清双 Cookie。

#### Scenario: S4.1 正常
- **THEN** 204，且该用户全部 refresh 族吊销

#### Scenario: S4.2 幂等
- **WHEN** 无凭据/凭据已失效
- **THEN** 仍 204（no-op）；登出永不因"未登录"报错

### Requirement: R5 当前用户 `GET /api/v1/auth/me`
系统 SHALL 依据 access token 的 `sub` 返回当前用户，归属不经请求参数。

#### Scenario: S5.1 有效 access
- **THEN** 200 `{id,email,createdAt}`

#### Scenario: S5.2 凭据不可用
- **WHEN** 缺失/过期/typ=refresh
- **THEN** 401 `AUTH_REQUIRED`（统一触发 BFF 静默刷新；不细分过期原因，避免探测面）

### Requirement: R6 Trip 档案 `GET|PATCH /api/v1/users/me/trip-profile`
系统 SHALL 以 PATCH 承担 upsert（PUT 不提供——架构 §3.1 本期禁 PUT，灰带裁决记录于归档 change）；归属一律取自 JWT `sub`。

#### Scenario: S6.1 未建档 GET
- **THEN** 200 `{exists:false, cityCode:null, entryDate:null, docType:null, paymentSetupStatus:null, updatedAt:null}`（不用 404，档案页统一渲染）

#### Scenario: S6.2 首次 PATCH
- **WHEN** 合法字段 upsert 建档
- **THEN** 200 全字段 + `updatedAt`；PUT → 405

#### Scenario: S6.3 部分更新
- **WHEN** PATCH 仅提交部分字段
- **THEN** 其余保留原值（缺 key/显式 null 均不触碰）

#### Scenario: S6.4 cityCode 未知
- **WHEN** 不在 cities 表（DB 查询预检；FK `fk_tp_city` 兜底）
- **THEN** 400 `VALIDATION_FAILED` + `fieldErrors[{field:"cityCode", code:"CITY_UNKNOWN"}]`

#### Scenario: S6.5 entryDate 越界
- **WHEN** 非 `YYYY-MM-DD`、早于(今日−90d) 或晚于(今日+365d)（UTC 基准，闭区间）
- **THEN** 400（field=entryDate）。窗口含义：已到游客 +90 天宽限 / 行前最长一年

#### Scenario: S6.6 枚举校验
- **WHEN** docType ∉ {passport,travelDocument,other} 或 paymentSetupStatus ∉ {none,alipay,wechat,both}
- **THEN** 400（各归其字段）

#### Scenario: S6.7 userId 不可见
- **WHEN** body 出现 userId
- **THEN** 400 `UNKNOWN_FIELD`（跨用户在本模块由设计不可达，无 403/404 归属场景）

### Requirement: R7 全局防线
已认证写操作 SHALL 限 30 次/min/用户、读 120 次/min/用户（与 S1.6/S2.4 叠加，取先命中者）；任何响应/日志 SHALL NOT 含 passwordHash、jti、familyId；5xx 仅 `{code:"INTERNAL",固定英文文案,traceId}`。

#### Scenario: R7 读写桶
- **WHEN** 超桶
- **THEN** 429 + `Retry-After`

#### Scenario: Cookie 形态凭据
- **WHEN** 请求携带 Cookie 凭据而无 Authorization Header
- **THEN** 401（架构 v2 §4.2 后端侧落地；细则见 capability bff-credentials）

## 数据结构与契约（现状）

### 表（MySQL 8.4，utf8mb4_0900_ai_ci；`email` UNIQUE 在该 collation 下天然大小写不敏感，应用层规范化双保险）

```sql
users:          id CHAR(36) PK,            -- UUIDv7（时间有序，索引友好）
                email VARCHAR(254) NOT NULL UNIQUE,
                passwordHash VARCHAR(255) NOT NULL,   -- Argon2id 编码串（含参数）
                createdAt DATETIME(3), updatedAt DATETIME(3)
refresh_tokens: id CHAR(36) PK, userId CHAR(36) NOT NULL FK→users,
                jti CHAR(36) NOT NULL UNIQUE, familyId CHAR(36) NOT NULL,
                expiresAt DATETIME(3) NOT NULL, revokedAt DATETIME(3) NULL, createdAt DATETIME(3),
                KEY idx_user(userId, expiresAt), KEY idx_family(familyId)
trip_profiles:  userId CHAR(36) PK FK→users,          -- 1:1
                cityCode CHAR(6) NULL FK→cities.code, -- FK 已生效（V3 fk_tp_city）
                entryDate DATE NULL,
                docType ENUM('passport','travelDocument','other') NULL,
                paymentSetupStatus ENUM('none','alipay','wechat','both') NOT NULL DEFAULT 'none',
                createdAt DATETIME(3), updatedAt DATETIME(3)
```

### API 契约要点

- `PATCH` body 仅允许四字段（全可选）；`cityCode` 格式 `^[A-Z]{2}-[A-Z]{2}$`。
- JWT（HS256，`JWT_SECRET`）：access `{sub,typ:"access",iat,exp:+900s,iss:"my-first-project"}`；refresh `{sub,typ:"refresh",jti,fid,exp:+2592000s,iss:同上}`。
- BFF Cookie（前端侧契约，登记供三方对照）：`at`（15min，HttpOnly;SameSite=Lax;Path=/api/bff）；`rt`（30d，HttpOnly;SameSite=Lax;Path=/api/bff/auth;Secure@prod）。
- cityCode 合法集=cities 表内容（guides V3+V4 种子 8 城：CN-BJ/CN-SH/CN-XA/CN-CD/CN-CQ/CN-HZ/CN-GZ/CN-SZ）；应用层 DB 预检+FK 双保险。
- 前端埋点（A5 事件）：`auth_register` / `auth_login_success` / `auth_login_fail` / `auth_logout` / `profile_save`。

# Spec Delta: auth — 账户与档案（ADDED）

> 继承：`openspec/project.md` A1–A6；`docs/architecture.md` v2 §3（封套/驼峰/ISO8601 毫秒/未知字段拒绝）
> 与 §4.2（后端只认 Header 凭据；Cookie/BFF 属前端侧）。模块内部字段命名驼峰，DB 列同步驼峰。

## 1. 模块边界

**In Scope：** ①register ②login ③refresh（一次性轮换） ④logout（全端下线） ⑤me ⑥trip-profile GET
⑦trip-profile PATCH（upsert） ⑧认证类限流（防爆破）。
**Out of Scope：** 邮箱验证、找回密码/改密（本期人工）、手机号/第三方 OAuth、多设备会话管理页、
删除账号、2FA、admin 角色体系（随 guides 的 admin 鉴权定义）、JWT_SECRET 轮换（双密钥验证属后续）。
**依赖：** `cities` 表由 add-attraction-guides 建；本模块可先行实施，cityCode 用应用层白名单过渡（§3.2），
guides 迁移后切 FK。**被依赖：** add-ai-assistant（提问鉴权 + 会话归属）、社区（下期）。

## 2. 核心场景（WHEN/THEN/AND；判定顺序全局：限流 429 → MALFORMED → UNKNOWN_FIELD → 业务校验 → 认证类）

### R1 注册 `POST /api/v1/auth/register`

- **S1.1 正常**：WHEN 提交未注册 email + 合规 password，THEN 201 `{user:{id,email,createdAt},accessToken,refreshToken}`（即注册即登录；token 由 BFF 转 Cookie），AND email 入库前做 `trim → lowercase → NFC` 规范化，AND 响应体不含 passwordHash 及任何 token 之外的内部字段。
- **S1.2 email 重复**：WHEN 规范化后 email 已存在（含大小写/首尾空白差异），THEN 409 `EMAIL_TAKEN` + `fieldErrors[{field:"email"}]`。**灰带声明**：注册接口必然暴露 email 存在性（行业惯例，产品接受）；探测防护只约束登录侧（S2.2）。
- **S1.3 email 非法**：格式不匹配 `^[^\s@]+@[^\s@]+\.[^\s@]+$` 或长度 >254，THEN 400 `VALIDATION_FAILED`（field=email）。
- **S1.4 密码越界**：WHEN 长度 <8 或 >72 个 Unicode 码点，THEN 400（field=password）；**不强制复杂度**（NIST 800-63B），且明文永不入日志。
- **S1.5 未知字段**：body 含 `userId`/`role` 等，THEN 400 `UNKNOWN_FIELD`（全局契约；越权注入由设计拒绝）。
- **S1.6 注册限流**：同 IP >10 次/小时，THEN 429 + `Retry-After`（剩余秒数）。

### R2 登录 `POST /api/v1/auth/login`

- **S2.1 正常**：THEN 200 `{user,accessToken,refreshToken}`；accessToken TTL 15min，refreshToken TTL 30d。
- **S2.2 探测防护**：WHEN email 不存在 与 WHEN password 错误，THEN 两个 401 `INVALID_CREDENTIALS` 响应体**字节一致**（错误封套白名单头除外），AND email 不存在时服务端仍执行一次 dummy Argon2 校验（单测断言恒执行），抹平时间差。
- **S2.3 大小写归一**：`Alice@X.com` 与注册时 `alice@x.com` 登录成功（规范化匹配）。
- **S2.4 爆破限流**：同一 email 累计 5 次失败/15min，THEN 其后该 email 所有登录尝试（含密码正确）一律 429 + `Retry-After`；一次成功登录即清零计数。
- **S2.5 顺序裁决**：限流判定先于凭据校验（429 不泄露"密码其实对了"）。
- **S2.6 重复登录允许**：已持有效会话再次登录成功，产生新 refresh 族；旧族不受影响（多设备并行，登出才全下线）。

### R3 刷新 `POST /api/v1/auth/refresh`（`Authorization: Bearer <refreshToken>`，由 BFF 注入）

- **S3.1 正常轮换**：THEN 200 新双 token；旧 jti 立即 revoked，新 refresh 同 `familyId` 续族。
- **S3.2 重放即族吊销**：WHEN 携带已使用/已吊销的 jti，THEN 401 `REFRESH_REUSED`，AND 该 family 全部未过期 refresh 同事务吊销（该设备族失效；全族=全端下线在 R4 另述）。
- **S3.3 类型错配**：accessToken 打 refresh 端点，THEN 401 `TOKEN_INVALID`（typ 校验）。
- **S3.4 rt 过期**：30d 自然到期，THEN 401 `TOKEN_INVALID`；客户端清态跳登录。
- **S3.5 并发裁决**：同一 rt 并发双发（正常客户端经 BFF 单飞锁不会发生），THEN 恰一个 200、另一个走 S3.2（DB 行级原子轮换）；**此即设备级异常信号，宁可误伤要求重登**。

### R4 登出 `POST /api/v1/auth/logout`（接受 access 或 refresh 任一有效 Bearer）

- **S4.1 正常**：THEN 204，AND 该用户**全部** refresh 族吊销（本期无按设备登出，全端下线，MVP 简化声明）；BFF 清双 Cookie。
- **S4.2 幂等**：无凭据/凭据已失效，THEN 仍 204（no-op）；BFF 照常清 Cookie。登出永不因"未登录"报错。

### R5 当前用户 `GET /api/v1/auth/me`

- **S5.1**：有效 access，THEN 200 `{id,email,createdAt}`。
- **S5.2**：缺失/过期/typ=refresh，THEN 401 `AUTH_REQUIRED`（统一触发 BFF 静默刷新；不细分过期原因，避免探测面）。

### R6 Trip 档案 `GET|PATCH /api/v1/users/me/trip-profile`

- **S6.1 未建档 GET**：200 `{exists:false, cityCode:null, entryDate:null, docType:null, paymentSetupStatus:null, updatedAt:null}`（不用 404，档案页统一渲染）。
- **S6.2 首次 PATCH**：合法字段即 upsert 建档，THEN 200 全字段 + `updatedAt`；**PUT 不提供**（架构 §3.1 本期禁 PUT，upsert 由 PATCH 承担——灰带裁决记录于此）。
- **S6.3 部分更新**：PATCH 仅提交部分字段，其余保留原值。
- **S6.4 cityCode 未知**：不在 cities（或过渡白名单），THEN 400 `VALIDATION_FAILED` + `fieldErrors[{field:"cityCode", code:"CITY_UNKNOWN"}]`。
- **S6.5 entryDate 越界**：非 `YYYY-MM-DD`、早于(今日−90d) 或晚于(今日+365d)，THEN 400（field=entryDate）。窗口含义：已到游客 +90 天宽限 / 行前最长一年。
- **S6.6 枚举校验**：docType ∈ {passport,travelDocument,other}；paymentSetupStatus ∈ {none,alipay,wechat,both}；否则 400。
- **S6.7 userId 不可见**：归属一律取自 JWT `sub`；body 出现 userId → UNKNOWN_FIELD（跨用户在本模块**由设计不可达**，无 403/404 归属场景）。

### R7 全局防线

- 已认证写操作 30 次/min/用户，读 120 次/min/用户，超限 429 + `Retry-After`（与 S1.6/S2.4 叠加，取先命中者）。
- 任何响应/日志不含 passwordHash、jti、familyId；5xx 仅 `{code:"INTERNAL",固定英文文案,traceId}`。
- 携带 Cookie 形态凭据而无 Header → 401（架构 v2 §4.2 后端侧落地）。

## 3. 数据结构

### 3.1 表（MySQL 8.4，utf8mb4_0900_ai_ci；`email` UNIQUE 在该 collation 下天然大小写不敏感，应用层规范化双保险）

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
                cityCode CHAR(6) NULL FK→cities.code, -- 过渡期应用层白名单
                entryDate DATE NULL,
                docType ENUM('passport','travelDocument','other') NULL,
                paymentSetupStatus ENUM('none','alipay','wechat','both') NOT NULL DEFAULT 'none',
                createdAt DATETIME(3), updatedAt DATETIME(3)
```

### 3.2 API 契约要点

- `PATCH` body 仅允许四字段（全可选）；`cityCode` 格式 `^[A-Z]{2}-[A-Z]{2}$`。
- JWT（HS256，`JWT_SECRET`）：access `{sub,typ:"access",iat,exp:+900s,iss:"my-first-project"}`；
  refresh `{sub,typ:"refresh",jti,fid,exp:+2592000s,iss:同上}`。
- BFF Cookie（前端侧契约，此处登记供三方对照）：`at`（15min，HttpOnly;SameSite=Lax;Path=/api/bff）；
  `rt`（30d，HttpOnly;SameSite=Lax;Path=/api/bff/auth;Secure@prod）。
- 过渡白名单（cities 就绪前）：`CN-BJ CN-SH CN-XA CN-CD CN-CQ CN-HZ CN-GZ CN-SZ`。

### 3.3 新增错误码（归档汇入 error-codes.md）

| code | HTTP | 场景 |
|---|---|---|
| `EMAIL_TAKEN` | 409 | S1.2 |
| `INVALID_CREDENTIALS` | 401 | S2.2（两路径字节一致） |
| `TOKEN_INVALID` | 401 | S3.3/S3.4 |
| `REFRESH_REUSED` | 401 | S3.2/S3.5 |
| fieldErrors.code `CITY_UNKNOWN` | 400 | S6.4 |

### 3.4 埋点（A5，前端触发）

`auth_register` / `auth_login_success` / `auth_login_fail` / `auth_logout` / `profile_save`。

## 4. 验收标准（可勾选；全部以接口测试/E2E 证据为准）

- [x] A1 S1.1–S7 每条场景存在同名接口测试且全绿（1:1 映射表贴 PR） — 证据 2026-12-24：映射表见 tasks 4.1；59/59 绿（check.sh）
- [x] A2 探测防护双证据：未知 email 与错密码的 401 响应体字节一致；单测断言 dummy Argon2 恒执行 — 证据：s2_2_identicalUnauthorized（字节断言）+ PasswordHasherTest（dummy 恒执行）
- [x] A3 重放矩阵：同 rt 并发双发成功数==1；族吊销后该族全部 rt → `REFRESH_REUSED` — 证据：s3_5_concurrentDoubleSpend、s3_2_reuseRevokesFamily
- [x] A4 Cookie 属性 E2E：at/rt 的 Path/HttpOnly/SameSite 逐项匹配 §3.2；全流程 `document.cookie` 无 token — 证据 2026-12-24：属性逐项断言于 vitest（bff.test.ts "双 Cookie 属性"用例）；浏览器全链路（注册→档案→刷新）后 `document.cookie===""`、localStorage/sessionStorage 均空（CDP Runtime.evaluate）
- [x] A5 限流断言：S1.6/S2.4 命中 429 且带 `Retry-After` 头 — 证据：s1_6（第 11 次 429，Retry-After∈[1,3600]，垃圾体同 429 证判定序前置）、s2_4（第 6 次含正确密码 429，Retry-After≤900）、r7_readLimit/r7_writeLimit
- [x] A6 性能（预热后单并发各 100 采样）：login P95 ≤ 300ms（Argon2id 预算内）、me P95 ≤ 20ms、PATCH profile P95 ≤ 50ms — 实测 2026-12-24（dev 库，节奏限 429 零命中）：login p50=91ms/p95=106ms/max=121ms；me p50=3.7ms/p95=4.6ms/max=6.9ms；PATCH p50=7.6ms/p95=8.6ms/max=29ms
- [x] A7 `sh scripts/check.sh` 全绿；`spec ↔ TS ↔ DTO` 三方对照评审记录附于 tasks 4.1 — 证据 2026-12-24：RESULT: PASS；评审记录（含 me 路由漂移纠正）在 tasks 4.1

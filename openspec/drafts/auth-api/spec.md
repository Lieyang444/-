# Spec 草案: Auth 后端 API 设计（注册 / 登录 / Token 验证）

> **状态：API 参考规格（2026-12-24 apply 定稿）**，已与现行实现逐条对齐；已生效行为的事实源仍以 `openspec/specs/auth/spec.md`（R1–R9）为准，本稿提供面向页面/调用方的接口速查视角。
> **依据**：登录注册浮层 `frontend/src/components/AuthModal.tsx`、请求封装 `frontend/src/lib/api.ts` 与 `session.ts`、BFF `frontend/src/server/bff.ts`、`docs/architecture.md` §3–§4、`backend/src/main/java/com/myfirstproject/backend/auth/*`。
> **核心范围**：注册、登录、Token 验证（access 验签与 refresh 轮换）。登出、Trip 档案仅列接口边界，不展开。
> **原则**：已实现并可运行的接口不重新设计、不重复实现；本稿把现行契约系统化，供后续扩展评审。§3 的开放问题不预设结论，需各自立 change 后才进入 apply。

## 1. 设计讨论摘要

### 1.1 从已有登录/注册页面推导接口

`AuthModal` 只有两个输入（`email` / `password`）与两种模式（login / register），提交 `POST /api/bff/{auth/login,auth/register}`，成功即视为已认证并回调 `onAuthed`，失败只按 `ApiError.code` 映射到 `auth.err.<code>` 文案（`errCopyKey`），**不解析 `message`**（A1）。页面不接触任何 token：BFF 从后端响应剥离 `accessToken`/`refreshToken` 写入 HttpOnly Cookie，并以后端 `Authorization: Bearer` 转发。

由此，后端需要三组核心能力：**签发（register/login）**、**验签与身份读取（access → me / 受保护端点）**、**换发与吊销（refresh 轮换）**；浏览器侧会话存在性由 `GET /api/bff/auth/me` 体现。

### 1.2 接口清单

| 方法 | 后端路径（BFF 对应） | 请求 | 成功响应 | 关键错误 | 页面/调用方 |
|---|---|---|---|---|---|
| `POST` | `/api/v1/auth/register`（`/api/bff/auth/register`） | `{email,password}` | 201 `{user:{id,email,createdAt},accessToken,refreshToken}` | 400 `VALIDATION_FAILED`/`MALFORMED_REQUEST`/`UNKNOWN_FIELD`、409 `EMAIL_TAKEN`、429 `RATE_LIMITED` | `AuthModal` 注册态 |
| `POST` | `/api/v1/auth/login`（`/api/bff/auth/login`） | `{email,password}` | 200 `{user,accessToken,refreshToken}` | 400 `MALFORMED_REQUEST`/`UNKNOWN_FIELD`/`VALIDATION_FAILED`、401 `INVALID_CREDENTIALS`、403 `EMAIL_UNVERIFIED`、423 `ACCOUNT_LOCKED`、429 `RATE_LIMITED` | `AuthModal` 登录态 |
| `POST` | `/api/v1/auth/refresh`（`/api/bff/auth/refresh`） | Header `Authorization: Bearer <refreshToken>`（无 body） | 200 `{accessToken,refreshToken}`；BFF 换发双 Cookie 后 204 | 401 `TOKEN_INVALID`/`REFRESH_REUSED`、403 `EMAIL_UNVERIFIED`、423 `ACCOUNT_LOCKED` | BFF 单飞刷新（`refreshOnce`） |
| `GET` | `/api/v1/auth/me`（`/api/bff/auth/me`） | Header `Authorization: Bearer <accessToken>` | 200 `{id,email,createdAt}` | 401 `AUTH_REQUIRED`、403 `EMAIL_UNVERIFIED`、423 `ACCOUNT_LOCKED` | `fetchMe()` / `AccountWidget` / `HeroCta` |

> 边界登记：`POST /api/v1/auth/logout`（204 幂等，吊销全族）与 `GET|PATCH /api/v1/users/me/trip-profile` 属同一凭据体系，但不纳入本稿核心范围。

### 1.3 字段约束

| 字段 | 位置 | 约束（服务端权威） | 失败响应 |
|---|---|---|---|
| `email` | register / login body | 必填 string；`trim → lowercase → NFC` 规范化；匹配 `^[^\s@]+@[^\s@]+\.[^\s@]+$` 且长度 ≤254；`users.email` UNIQUE（collation `utf8mb4_0900_ai_ci` 大小写不敏感 + 应用层规范化双保险） | 400 `VALIDATION_FAILED` + `fieldErrors[{field:"email"}]`；重复 409 `EMAIL_TAKEN`（仅 register） |
| `password` | register / login body | 必填 string；8–72 个 Unicode 码点；不限制字符集/复杂度（NIST 800-63B）；Argon2id 编码入库；明文永不入日志 | 400 `VALIDATION_FAILED` + `fieldErrors[{field:"password"}]` |
| 未知字段 | 全部 JSON body | 白名单严格 `{email,password}`，出现 `userId`/`role`/`nickname`/`password_hash` 等一律拒（不忽略） | 400 `UNKNOWN_FIELD` + `fieldErrors[{field}]` |
| JSON 形态 | 全部 JSON body | 必须为合法 JSON object；非 JSON / 数组 / 空体 → `MALFORMED_REQUEST`；字段存在但非 string → `VALIDATION_FAILED` | 400 |
| `Authorization` | refresh / me / 受保护端点 | `Bearer <token>` 大小写敏感前缀；只认 Header，**拒收 Cookie 凭据**（401）；access 与 refresh `typ` 隔离，打错端点 401 | 401 `AUTH_REQUIRED`（access 入口）/ `TOKEN_INVALID`（refresh 端点） |
| JWT claims | 内部 | access：`{sub,typ:"access",iat,exp:+900s,iss}`；refresh：`{sub,typ:"refresh",jti,fid,exp:+2592000s,iss}`；HS256 + `JWT_SECRET` | 验签失败按所在端点 401 同形 |
| `users.status` | 内部，不出响应 | `active/locked/deleted/email_unverified`（V8 ENUM，默认 `active`）；现读现判，不缓存签发时快照 | `active`→200；`locked`→423 `ACCOUNT_LOCKED`；`deleted`→401 同形；`email_unverified`→403 `EMAIL_UNVERIFIED` |

### 1.4 错误处理策略

1. **全局判定顺序（服务端强制）**：`429 限流 → 400 MALFORMED_REQUEST → 400 UNKNOWN_FIELD → 业务字段校验 → 认证/凭据校验 → 账户状态裁决`。login 的 email 爆破桶在凭据校验前消费，429 不泄露"密码其实对了"；状态裁决在凭据/token 验签之后，错密码恒 401，防账户状态枚举。
2. **统一错误封套**（`project.md` 接口约定 / `architecture.md` §3.4）：`{code, message, fieldErrors?:[{field,message,code?}], traceId?}`；`code` 为 UPPER_SNAKE 稳定契约，客户端只依赖 `code` + HTTP status，不解析 `message`；5xx 固定 `{code:"INTERNAL", 固定英文 message, traceId}`。429 必带 `Retry-After`。
3. **错误码矩阵（核心 API）**：

| HTTP | code | 触发条件 | 前端行为（`errCopyKey`） |
|---|---|---|---|
| 400 | `MALFORMED_REQUEST` | 坏 JSON / 非对象 / 空体 | 显示通用表单错 |
| 400 | `UNKNOWN_FIELD` | body 含白名单外字段 | 显示通用表单错 + `fieldErrors` |
| 400 | `VALIDATION_FAILED` | email 格式/长度、password 越界、字段类型错 | 按 `fieldErrors` 标字段 |
| 401 | `INVALID_CREDENTIALS` | login email 不存在或密码错，及 `deleted` 账户 | 显示凭据错；两路径字节一致 + dummy Argon2 抹平时间差 |
| 401 | `AUTH_REQUIRED` | access 缺失/过期/typ 错、Cookie 凭据、`deleted` 的 me | BFF 静默 refresh（单飞锁）→ 成功重放；失败清 Cookie |
| 401 | `TOKEN_INVALID` | refresh 验签失败/过期/类型错配、`deleted` 的 refresh | 客户端清态跳登录 |
| 401 | `REFRESH_REUSED` | refresh jti 已消费/吊销 → 同 `familyId` 整族吊销 | 清态跳登录 |
| 403 | `EMAIL_UNVERIFIED` | `email_unverified` 状态 | 提示验证邮箱；BFF 不触发刷新循环 |
| 409 | `EMAIL_TAKEN` | register 规范化 email 已存在（含并发 UNIQUE 兜底） | 提示邮箱已注册（产品接受暴露存在性） |
| 423 | `ACCOUNT_LOCKED` | `locked` 状态 | 提示账户暂时锁定 |
| 429 | `RATE_LIMITED` | register 同 IP >10/h；login 同 email 5 失败/15min；已认证读 120/min、写 30/min | 按 `Retry-After` 退避 |
| 5xx | `INTERNAL` / `UPSTREAM_UNREACHABLE` | 未捕获异常 / BFF 连不上后端 | 通用服务器错误，凭 `traceId` 定位 |

4. **安全边界**：任意响应与日志禁止出现 `password_hash`/`salt`/`verification_code` 及驼峰变体、Argon2id 编码串、jti、familyId；`GlobalExceptionHandler` 用 `LogRedactor` 脱敏且不把原始 Throwable 交给日志。
5. **BFF 与前端分工**：BFF 负责凭据 Cookie 化、token 剥离、写门 `x-bff-client: 1`、401 单飞刷新重放与 423/403 原样透传；前端 `apiFetch` 统一抛 `ApiError`，`AuthModal` 只做 `code → 词典` 分支，不散落 catch。

## 2. Requirements（草案，可验收行为）

> 判定序与字段约束沿用 §1.3–§1.4；以下每条对应现行实现契约，便于后续扩展直接追加 Scenario。

### Requirement: A1 注册签发
系统 SHALL 接受 `{email,password}` 注册，规范化后入库 Argon2id 并即时签发 access（15min）+ refresh（30d，新族），状态默认 `active`；响应体仅含白名单字段 `user:{id,email,createdAt}` 与双 token。

#### Scenario: A1.1 正常注册
- **WHEN** `POST /api/v1/auth/register` 提交未注册 email 与 8–72 码点 password
- **THEN** 201 `{user:{id,email,createdAt},accessToken,refreshToken}`；`users.status='active'`；响应递归零命中禁用凭据字段

#### Scenario: A1.2 重复 / 非法 / 未知字段
- **WHEN** 规范化后 email 已存在（含大小写/空白差异或并发撞 UNIQUE），或 email/password 越界，或 body 含 `nickname`/`role` 等未知字段
- **THEN** 依次返回 409 `EMAIL_TAKEN`（field=email）、400 `VALIDATION_FAILED`（fieldErrors 指明字段）、400 `UNKNOWN_FIELD`

#### Scenario: A1.3 限流
- **WHEN** 同 IP 注册 >10 次/小时
- **THEN** 429 `RATE_LIMITED` + `Retry-After`（垃圾体同样先被限流拦截）

### Requirement: A2 登录签发
系统 SHALL 以规范化 email + Argon2id 校验密码，成功清零爆破计数、开新 refresh 族并签发双 token；状态非 `active` 时按 R9 映射。

#### Scenario: A2.1 正常登录与大小写归一
- **WHEN** `active` 用户提交正确密码（email 大小写/首尾空白可与注册不同）
- **THEN** 200 `{user,accessToken,refreshToken}`；新 refresh 族入库，旧族不受影响

#### Scenario: A2.2 探测防护
- **WHEN** email 不存在或密码错误（无论该 email 对应账户处于何种状态）
- **THEN** 401 `INVALID_CREDENTIALS` 响应体字节一致；email 不存在时仍执行一次 dummy Argon2 校验抹平时间差

#### Scenario: A2.3 状态与安全裁决
- **WHEN** 凭据校验通过后账户为 `locked`/`deleted`/`email_unverified`，或同 email 5 次失败/15min
- **THEN** 分别 423 `ACCOUNT_LOCKED`、401 `INVALID_CREDENTIALS`（同形）、403 `EMAIL_UNVERIFIED`；限流命中则先返回 429 + `Retry-After`

### Requirement: A3 Token 验证与轮换
系统 SHALL 用 HS256 + `JWT_SECRET` 验签并隔离 `typ`；access 用于身份读取，refresh 用于一次性轮换；所有 token 认证 SHALL 现读 `users.status` 并按 R9 裁决。

#### Scenario: A3.1 access 验签与身份读取
- **WHEN** `GET /api/v1/auth/me` 携带有效 `typ=access` Bearer，且账户 `active`
- **THEN** 200 `{id,email,createdAt}`；归属只取 JWT `sub`，不接受请求参数传入 userId

#### Scenario: A3.2 access 失效 / 凭据形态错误
- **WHEN** access 缺失/过期/typ=refresh，或请求只携带 Cookie 凭据
- **THEN** 401 `AUTH_REQUIRED`（BFF 触发单飞 refresh→重放；失败则清 Cookie 回登录）

#### Scenario: A3.3 refresh 一次性轮换
- **WHEN** `POST /api/v1/auth/refresh` 携带有效 `typ=refresh` Bearer 且账户 `active`
- **THEN** 200 `{accessToken,refreshToken}`；旧 jti 立即 `revokedAt`，新 refresh 同 `familyId` 续族；BFF 写双 Cookie 并返回 204

#### Scenario: A3.4 重放 / 类型错配 / 过期 / 并发
- **WHEN** 携带已消费 jti、accessToken 打 refresh、refresh 自然到期、或同 jti 并发双发
- **THEN** 重放 401 `REFRESH_REUSED` 且同族全吊销；类型错配/过期 401 `TOKEN_INVALID`；并发经 DB 行级原子 `UPDATE...WHERE revokedAt IS NULL` 恰一成功

#### Scenario: A3.5 状态变更后既有 token
- **WHEN** 签发 token 后账户状态迁移为 `locked`/`deleted`/`email_unverified`
- **THEN** 到期前 refresh/me 仍按 DB 最新状态返回 423 / 401（同形）/ 403；`logout` 豁免保持 204 幂等

### Requirement: A4 错误封套与统一处理
系统 SHALL 对全部非 2xx 返回 `{code,message,fieldErrors?,traceId?}`，429 附 `Retry-After`，5xx 仅 `{code:"INTERNAL",固定英文文案,traceId}`，且客户端只按 `code` 分支。

#### Scenario: A4.1 字段级校验反馈
- **WHEN** register/login 的 email 或 password 不合规
- **THEN** 400 `VALIDATION_FAILED` + `fieldErrors[{field,message}]`，前端在对应输入旁显示本地化文案

#### Scenario: A4.2 服务端异常
- **WHEN** 出现未捕获异常
- **THEN** 500 `INTERNAL` + `traceId`，响应与日志均无禁用凭据字段/值

## 3. 与已生效实现核对及设计裁决

**已生效、无需重做**：A1–A4 全部已由 `openspec/specs/auth/spec.md` R1–R9 覆盖并落地（后端 `AuthController`/`AuthService`/`AuthStatusGate`/`JwtAuthFilter`/`GlobalExceptionHandler` + BFF `bff.ts` + `AuthModal`），后端接口测试与前端 vitest 全绿。

**设计裁决（2026-12-24 全部闭合；维持现行契约，不新增端点/字段）**：

| # | 议题 | 裁决 | 理由 |
|---|---|---|---|
| 1 | 邮箱验证触发入口 | **不做**（保留 `email_unverified` 预留态，注册仍默认 `active`） | 验证邮件依赖外部 SMTP/SaaS，违背 `project.md`「离线/弱网友好：不引入必须由外部 SaaS 才能跑通的核心链路」与 `specs/auth`「明确不做邮箱验证（本期）」；状态列与 403 裁决已具备，待有可靠发信通道时另立 change |
| 2 | 注册暴露 email 存在性 | **维持 409 `EMAIL_TAKEN`** | 行业惯例且产品已接受（R1 S1.2 灰带登记）；登录侧已严格执行凭据同形与 dummy Argon2 抹平时间差（S2.2），防探测重点在登录侧，改注册语义会破坏既有前端与契约测试 |
| 3 | 账户状态对端上可见性 | **不暴露 `status` 字段** | 保持最小账户信息暴露面与 S1.1/S2.1/S5.1 响应形状；403 `EMAIL_UNVERIFIED` / 423 `ACCOUNT_LOCKED` 已能经 `errCopyKey` 给出明确本地化引导，无需把内部枚举外泄 |
| 4 | 架构文档同步 | **已闭合** | `docs/architecture.md` §3.2/§3.4 已同步登记 `423 ACCOUNT_LOCKED`、`403 EMAIL_UNVERIFIED`、`deleted` 复用既有 401 同形，以及 403/423 不触发 BFF 静默刷新重放 |
| 5 | 字段扩展（昵称/邀请码/验证码等） | **不做**（继续严格 `{email,password}` 白名单） | 现有 `AuthModal` 只有 email/password，白名单拒绝未知字段（400 `UNKNOWN_FIELD`）是越权注入防线；任何新字段须经独立 change 同步后端白名单、DB 列、BFF、en/zh 词典与测试 |

> 后续若推翻任一裁决（例如引入邮箱验证或扩展注册字段），须按 `openspec/AGENTS.md` 立新 change（proposal → spec delta → tasks → review → apply → archive），不得直接改本稿或 `specs/auth/spec.md` 的事实源。

# Spec Delta: auth — 响应安全边界与用户状态机

> change-id: `add-auth-security-and-status`
> 目标能力：`openspec/specs/auth/spec.md`（R1–R7 已生效行为之上追加 R8/R9，并扩展 R7）
> 口径继承：错误封套 `{code,message,fieldErrors?,traceId?}`（project.md 接口约定）；JSON 字段驼峰，约束原文中的 `password_hash`/`salt`/`verification_code` 同时覆盖 snake_case 原名与驼峰等价名 `passwordHash`/`salt`/`verificationCode`；判定序沿用 specs/auth 的「限流 429 → MALFORMED_REQUEST → UNKNOWN_FIELD → 业务校验 → 认证类」。
> 本 delta 描述**待实现的目标行为**；归档时合入 `openspec/specs/auth/spec.md`，并登记新错误码至 `error-codes.md`。

## ADDED Requirements

### Requirement: R8 响应安全边界（禁止凭据与验证字段外泄）
系统 SHALL 保证 auth 模块（及所有复用认证体系的端点）的任何 HTTP 响应体——含 2xx 成功体、4xx 业务/认证错误体、5xx `INTERNAL` 兜底体、嵌套 `user` 对象与 `fieldErrors` 数组——均不包含字段名 `password_hash`、`salt`、`verification_code` 及其驼峰等价名 `passwordHash`、`verificationCode`（含任意大小写变体与任意嵌套层）；亦 SHALL NOT 以字段值形式回显 Argon2id 编码串、独立盐值或验证码明文。服务端日志、异常栈与 `traceId` 关联的诊断输出 SHALL NOT 出现上述字段或值。

#### Scenario: S8.1 成功响应白名单
- **WHEN** `POST /api/v1/auth/register` 返回 201 或 `POST /api/v1/auth/login`、`POST /api/v1/auth/refresh` 返回 200
- **THEN** 响应体仅含已登记键（`user:{id,email,createdAt}` / `accessToken` / `refreshToken`），递归扫描全部键与字符串值，零命中 R8 禁用集合

#### Scenario: S8.2 错误与 5xx 同样零命中
- **WHEN** auth 端点返回 400/401/403/409/423/429 或未捕获异常触发 5xx `INTERNAL`
- **THEN** 错误封套（含 `fieldErrors`、`traceId`）递归扫描零命中 R8 禁用集合；5xx 仍仅 `{code:"INTERNAL",固定英文文案,traceId}`（不因异常消息带出内部字段）

#### Scenario: S8.3 嵌套与命名变体
- **WHEN** 内部持久化对象或调试结构经任意序列化路径（含未来新增嵌套字段）进入响应
- **THEN** 序列化白名单先于 Jackson 默认反射序列化生效，禁用名大小写/驼峰变体与 Argon2id 串（`$argon2id$` 前缀）均不得出现

#### Scenario: S8.4 日志与诊断链
- **WHEN** 认证失败、数据库异常或限流触发日志输出
- **THEN** 日志/异常栈中不出现 `password_hash`/`salt`/`verification_code` 字段及明文密码、编码哈希、盐值、验证码；与既有 S1.4「明文永不入日志」叠加生效

### Requirement: R9 用户状态机与 HTTP 响应码映射
系统 SHALL 在 `users` 表维护 `status` 列，取值为且仅为 `active`、`locked`、`deleted`、`email_unverified` 四态（MySQL `ENUM` + 应用层枚举双重约束，新增行默认 `active`，存量行回填 `active`）；认证与受保护访问 SHALL 按账户当前状态映射 HTTP 响应码：

| status | HTTP | 语义 | 响应 `code` |
|---|---|---|---|
| `active` | 200（各端点既有成功码含 201/204） | 正常放行，按既有 R1–R6 契约执行 | — |
| `locked` | 423 | 账户被锁定，认证与受保护访问暂不可用 | `ACCOUNT_LOCKED` |
| `deleted` | 401 | 账户已注销，按「未认证/凭据失效」处理，不向调用方泄露注销事实 | 沿用所在端点既有 401 码（`INVALID_CREDENTIALS` / `AUTH_REQUIRED` / `TOKEN_INVALID`） |
| `email_unverified` | 403 | 邮箱未完成验证，禁止认证与受保护访问 | `EMAIL_UNVERIFIED` |

状态判定适用于 `POST /api/v1/auth/login`、`POST /api/v1/auth/refresh`、`GET /api/v1/auth/me` 及全部依赖 access token 的受保护端点；`POST /api/v1/auth/logout` 保持 S4.2 幂等 204，不因状态非 `active` 报错。状态为**服务端内部属性**，不新增到 S1.1/S2.1/S5.1 既有的 `user` 响应字段中。

#### Scenario: S9.1 active 正常放行
- **WHEN** `active` 用户以正确凭据调用 login / 以有效 access 调用 me
- **THEN** 按既有契约返回 200 `{user,accessToken,refreshToken}` / `{id,email,createdAt}`，不因状态检查引入额外字段或延迟语义变更

#### Scenario: S9.2 locked → 423
- **WHEN** 凭据校验通过后用户状态为 `locked`，或持有效 token 的账户状态为 `locked`
- **THEN** 返回 423 `ACCOUNT_LOCKED`（错误封套仅 `{code,message,traceId?}`，不含状态枚举之外的内部信息），且不签发任何新 token

#### Scenario: S9.3 deleted → 401 且不泄露注销事实
- **WHEN** login 凭据属于 `deleted` 用户且密码正确，或 `deleted` 用户的 token 到达 refresh/me/受保护端点
- **THEN** 一律返回 401；login 响应体与既有 S2.2 `INVALID_CREDENTIALS` 字节一致（含 dummy Argon2 校验路径的时间抹平语义），refresh/me 分别沿用 `TOKEN_INVALID`/`AUTH_REQUIRED` 同形，不返回 403/404 或任何可区分"已注销"的信号

#### Scenario: S9.4 email_unverified → 403
- **WHEN** 凭据校验通过后用户状态为 `email_unverified`，或持有效 token 的账户状态为 `email_unverified`
- **THEN** 返回 403 `EMAIL_UNVERIFIED`，不签发新 token；BFF 不对 403 触发静默刷新/重放循环

#### Scenario: S9.5 判定顺序与防状态探测
- **WHEN** 对非 `active` 账户提交错误密码，或请求已触发 429/400 前置闸门
- **THEN** 限流 429 先于状态判定；auth 入口的 MALFORMED_REQUEST/UNKNOWN_FIELD 400 与 login 凭据校验亦先于状态判定；密码错误一律 401 `INVALID_CREDENTIALS`，不得因账户处于 `locked`/`deleted`/`email_unverified` 而返回 423/403 或造成响应差异（防账户状态枚举）
- **裁决落点登记：** 受保护端点的状态闸门挂在 `JwtAuthFilter`（429 桶之后），故这类端点的 400 字段校验发生在状态裁决之后；auth 入口（login/register）的 400 与 login 凭据校验均先于状态裁决。

#### Scenario: S9.6 既有 token 按最新状态裁决
- **WHEN** 用户签发 token 时状态为 `active`，其后状态迁移为 `locked`/`deleted`/`email_unverified`
- **THEN** 该 token 到期前的 refresh/me/受保护请求仍按数据库最新状态返回 423/401/403，不因签发时快照放行

#### Scenario: S9.7 四态完备与迁移边界
- **WHEN** 写入或迁移 `users.status`
- **THEN** 仅允许四态枚举值，非法/空值被 DB CHECK 约束与应用层双重拒绝；合法迁移为 `→active`（注册/验证完成）、`active|locked→locked|deleted`、`email_unverified→active|deleted`，`deleted` 为终态不得迁出；本 change 仅落地状态列与响应裁决，注册仍默认 `active`（不回退已生效 S1.1），邮箱验证与锁定/注销的触发入口属后续 change

## MODIFIED Requirements

> 与 `openspec/specs/auth/spec.md` 中同名 Requirement 整块替换；原两场景全文保留，仅扩展禁用字段集合并指向 R8。

### Requirement: R7 全局防线
已认证写操作 SHALL 限 30 次/min/用户、读 120 次/min/用户（与 S1.6/S2.4 叠加，取先命中者）；任何响应与日志 SHALL NOT 含 `passwordHash`、`password_hash`、`salt`、`verificationCode`、`verification_code`、jti、familyId；5xx 仅 `{code:"INTERNAL",固定英文文案,traceId}`。响应安全边界的完整判定（含嵌套、大小写变体、值回显与错误/5xx）由 R8 约束。

#### Scenario: R7 读写桶
- **WHEN** 超桶
- **THEN** 429 + `Retry-After`

#### Scenario: Cookie 形态凭据
- **WHEN** 请求携带 Cookie 凭据而无 Authorization Header
- **THEN** 401（架构 v2 §4.2 后端侧落地；细则见 capability bff-credentials）

## 待登记错误码（归档时汇入 `error-codes.md`）

| Code | HTTP | 产生方 | 语义 | 来源 change |
|---|---|---|---|---|
| `ACCOUNT_LOCKED` | 423 | 后端 auth 状态闸门；BFF 透传 | 账户处于 `locked`，认证与受保护访问暂不可用（S9.2） | add-auth-security-and-status |
| `EMAIL_UNVERIFIED` | 403 | 后端 auth 状态闸门；BFF 透传 | 账户处于 `email_unverified`，需完成邮箱验证（S9.4） | add-auth-security-and-status |

> `deleted` 不新增错误码，按 S9.3 复用既有 401 码以保持防探测同形。前端 `copy/{en,zh}.ts` 的 `auth.err.*` 键与 BFF 透传白名单在对应 task 中同步增补。

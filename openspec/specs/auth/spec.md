# Capability: auth — 账户与档案（已生效行为）

> 合流自 archive/2026-12-24-add-account-profile、archive/2026-12-24-add-auth-security-and-status。
> 测试锚点：backend AuthRegisterTest / AuthLoginTest / AuthRefreshTest / AuthLogoutMeTest / TripProfileTest / R7AuthRateLimitTest / AuthStatusStateMachineTest / AuthResponseBoundaryTest / SchemaMigrationTest（另 CredentialPolicy*Test 9 例属 bff-credentials 能力）+ frontend tests/bff.test.ts、tests/account.test.ts。
> 契约背景：docs/architecture.md v2 §3（封套/驼峰/ISO8601 毫秒/未知字段拒绝）与 §4.2（后端只认 Header 凭据；Cookie/BFF 属前端侧）。模块内部字段命名驼峰，DB 列同步驼峰。

## 模块边界

**覆盖：** ①register ②login ③refresh（一次性轮换） ④logout（全端下线） ⑤me ⑥trip-profile GET ⑦trip-profile PATCH（upsert） ⑧认证类限流。
**明确不做（本期）：** 邮箱验证流程、找回密码/改密（人工）、手机号/第三方 OAuth、多设备会话管理页、用户自助删除账号的触发入口、2FA、admin 角色体系、JWT_SECRET 轮换（双密钥验证）。`users.status` 四态列与响应裁决已落地（R9），触发状态迁移的管理/验证入口属后续 change；注册仍默认 `active`。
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
已认证写操作 SHALL 限 30 次/min/用户、读 120 次/min/用户（与 S1.6/S2.4 叠加，取先命中者）；任何响应与日志 SHALL NOT 含 `passwordHash`、`password_hash`、`salt`、`verificationCode`、`verification_code`、jti、familyId；5xx 仅 `{code:"INTERNAL",固定英文文案,traceId}`。响应安全边界的完整判定（含嵌套、大小写变体、值回显与错误/5xx）由 R8 约束。

#### Scenario: R7 读写桶
- **WHEN** 超桶
- **THEN** 429 + `Retry-After`

#### Scenario: Cookie 形态凭据
- **WHEN** 请求携带 Cookie 凭据而无 Authorization Header
- **THEN** 401（架构 v2 §4.2 后端侧落地；细则见 capability bff-credentials）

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
- **THEN** 日志/异常栈中不出现 `password_hash`/`salt`/`verification_code` 字段及明文密码、编码哈希、盐值、验证码；与既有 S1.4「明文永不入日志」叠加生效（`LogRedactor` + 原始 Throwable 不进日志）

### Requirement: R9 用户状态机与 HTTP 响应码映射
系统 SHALL 在 `users` 表维护 `status` 列，取值为且仅为 `active`、`locked`、`deleted`、`email_unverified` 四态（MySQL `ENUM` + 后端 `UserStatus` 枚举双保险，新增行默认 `active`，存量行回填 `active`）；认证与受保护访问 SHALL 按账户当前状态映射 HTTP 响应码：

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

### Requirement: R10 Auth 页面路由与会话重定向
系统 SHALL 在前端提供两个可深链的同源页面：`GET /login` 与 `GET /register`；两页 SHALL 以 RSC 壳渲染，**首屏 HTML 即含邮箱与密码输入节点**（不得依赖客户端 JS 挂载后才出现表单）。表单提交 SHALL 走既有 `/api/bff/auth/login|register` 通路，凭据一律落在 `at`/`rt` HttpOnly Cookie（BFF 归属不变，见 `specs/bff-credentials`），页面代码 SHALL NOT 读取或存储任何 token 字段。

页面 SHALL 支持 `?next=<path>` 回跳目标，且 SHALL 只接受**同源根相对路径**：值必须以 `/` 开头、第二个字符既非 `/` 也非 `\`，且不含协议方案；不合此形的值（含 `//host`、`/\host`、`https://…`、`javascript:…`、数组多值取首个后仍非法者）SHALL 一律视为无 next 并回落 `/`。查询串内部的 `//`（如 `/foo?x=//evil.com`）不属危险形态，SHALL 原样保留。

会话与页面的相互裁决 SHALL 由客户端经 `/api/bff/auth/me` 结算后完成：已登录访问 `/login` 或 `/register` → 跳转到合法 `next` 或 `/`；未登录访问 `/profile` → 跳转到 `/login?next=/profile`。

**裁决落点为客户端，是 Cookie 作用域决定的事实而非选择**：`at` 的 `Path=/api/bff`、`rt` 的 `Path=/api/bff/auth`（`specs/bff-credentials`），浏览器对页面路由不送任何凭据 Cookie，故 RSC 服务端**看不到会话**，任何服务端判定都只会恒得"匿名"。放宽 `Path` 属安全契约变更，须另立 change 改 `specs/bff-credentials`。两条硬约束记录在 `changes/archive/2026-12-25-add-auth-pages/design.md`：其一，服务端看不到凭据；其二，即便看得到也不得在 RSC 内用 `rt` 刷新——RSC 不能写 Set-Cookie，刷新出的新 `rt` 无法落盘，旧 `rt` 再到达即命中 S3.2 家族吊销。

因此：会话判定与凭据轮换 SHALL 走同一条 BFF 通路（`fetchMe()`），SHALL NOT 存在第二条判定路径；`next` 的白名单收敛 SHALL 仍在服务端完成（早于任何跳转），客户端只接收已收敛过的值。

浮层形态（`AuthModal`，挂在 hero/ask 等即时转化位）SHALL 与页面**共用同一表单实现**（同一提交、错误码文案与埋点逻辑），系统 SHALL NOT 存在两套并行的 auth 提交实现。

#### Scenario: S10.1 匿名可深链且首屏有表单
- **WHEN** 匿名浏览器 `GET /login?next=/profile`
- **THEN** 返回 200，且未执行任何 JS 前的 HTML 源码中即可找到邮箱输入框与密码输入框（服务端渲染，非客户端挂载产物）；页面文案取 A1 字典，且**首帧语言 SHALL 恒取默认 `en`**，挂载后才按 `navigator.language` 升级为 zh
- **AND** 首帧不得直接采用浏览器语言：服务端出的是 en，首帧若出 zh 则 SSR 文本与水合文本失配，React 会重建整棵子树并连带丢掉表单的 `onSubmit`（zh 浏览器下点"登录"毫无反应、POST 从不发出，add-auth-pages 实测）

#### Scenario: S10.2 已登录访问认证页被跳回
- **WHEN** 持有效会话（`at`，或 `at` 已死但 `rt` 可刷新）的浏览器打开 `/login?next=/ask` 或 `/register`
- **THEN** 页面挂载后经 `/api/bff/auth/me` 结算，命中会话即跳转到 `/ask`（合法 next）或 `/`（无 next），不停留在认证页
- **AND** 该结算 SHALL 复用 BFF `/api/bff/auth/me` 的单飞刷新通路（`at` 死则刷新并落双 Cookie），SHALL NOT 在服务端另行消费 `rt`；跳转过程不产生额外的 token 签发
- **AND** 允许观察到"表单先出帧、随后被跳走"（凭据不到达页面路由，服务端无从提前判定，见本 Requirement 裁决落点段）

#### Scenario: S10.3 未登录访问受限页带回跳上下文
- **WHEN** 匿名浏览器打开 `/profile`
- **THEN** 页面挂载后经 `/api/bff/auth/me` 结算为未登录，跳转到 `/login?next=/profile`；用户完成登录后 SHALL 落在 `/profile`
- **AND** 该跳转 SHALL 由客户端发起（`/profile` 对匿名请求仍返回 200，凭据不到达页面路由，服务端无从判定）；档案数据本身 SHALL NOT 因页面可匿名加载而泄露任何用户内容

#### Scenario: S10.4 open redirect 拒绝
- **WHEN** `next` 取 `//evil.com`、`/\evil.com`、`https://evil.com/x`、`javascript:alert(1)` 任一
- **THEN** 该值 SHALL 判为无 next，登录/注册成功或已登录结算后的跳转目标 SHALL 回落 `/`；任何跳转（`router.replace`）的目标 SHALL 恒为同源、以单个 `/` 开头的路径
- **AND** 收敛 SHALL 发生在 `next` 进入任何跳转之前（`lib/next.ts` 纯函数 + 页面唯一入口），代码 SHALL NOT 存在绕过 `safeNext` 直接使用 `searchParams.next` 的跳转

#### Scenario: S10.5 表单失败仅按错误码出文案
- **WHEN** 页面提交命中后端 4xx（`INVALID_CREDENTIALS` / `EMAIL_TAKEN` / `VALIDATION_FAILED` / `RATE_LIMITED` 等）
- **THEN** 页面按 `auth.err.<code>` 字典键展示文案，未登记 code 回落 `auth.err.generic`，SHALL NOT 解析或展示后端 `message` 原文；停留在原页且 URL 上的 `next` 保持不变（登录上下文不丢）

#### Scenario: S10.6 浮层与页面单一实现
- **WHEN** 同一用户在 hero 浮层与 `/login` 页面分别完成登录
- **THEN** 两条路径产生的埋点事件名与 Cookie 结果完全一致（`auth_login_success`；`at`/`rt` 属性同 `specs/auth` API 契约要点登记值），且代码中提交逻辑只有一处定义

#### Scenario: S10.7 auth 主链路浏览器回归（不入自动门禁）
- **WHEN** 运行 `frontend/tests/e2e/auth.spec.ts`：以随机邮箱注册 → `/profile` 显示该邮箱 → 登出 → 经 `/login?next=/profile` 深链重新登录 → 跳回 `/profile` → 再登出回落匿名
- **THEN** 全链路各步断言成立；上游不可达时用例按运行时状态 skip 而非假断言
- **裁决：** 该 E2E SHALL NOT 纳入 `scripts/check.sh`（项目纪律：浏览器/E2E 验证不入自动门禁，交用户执行）

## 数据结构与契约（现状）

### 表（MySQL 8.4，utf8mb4_0900_ai_ci；`email` UNIQUE 在该 collation 下天然大小写不敏感，应用层规范化双保险）

```sql
users:          id CHAR(36) PK,            -- UUIDv7（时间有序，索引友好）
                email VARCHAR(254) NOT NULL UNIQUE,
                passwordHash VARCHAR(255) NOT NULL,   -- Argon2id 编码串（含参数；永不进响应/日志，R8）
                status ENUM('active','locked','deleted','email_unverified')
                        NOT NULL DEFAULT 'active',    -- V8__auth_status.sql；R9 四态映射 200/423/401/403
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

### 联通性实测（2026-12-25，活体 10 项全绿，非新增契约）

前端**无独立 auth 页面**是现行形态而非缺口：登录/注册为浮层（`components/AuthModal.tsx`）、会话读写在 `components/AccountWidget.tsx`，全部经 `lib/api.ts` 打同源 `/api/bff${path}`，401→刷新→重放与单飞锁全在 `server/bff.ts`；后端 5 个 auth 端点 + trip-profile 与 BFF 6 条路由 1:1 全覆盖。本轮以 curl 走 `:3000/api/bff/*`（与浏览器同一路线，MySQL 本机 :3306 在跑）实测：

| 环节 | 结果 |
|---|---|
| register | 201；响应体**无** `accessToken`/`refreshToken`（BFF `tokenIssue` 剥离），`at`/`rt` 两个 HttpOnly Cookie 落盘 |
| me（带 `at`） | 200 `{id,email,createdAt}` |
| me（删 `at` 只剩 `rt`） | 200 —— BFF 单飞刷新 + 重放生效，客户端零 refresh |
| trip-profile PATCH / GET | 200 / 200（`{"exists":true,"cityCode":"CN-SH","docType":"passport",…}`） |
| 重复注册 | 409 `EMAIL_TAKEN` + `fieldErrors[].field=email` |
| 错密码登录 | 401 `INVALID_CREDENTIALS` |
| email 非法注册 | 400 `VALIDATION_FAILED` + `fieldErrors[].field=email` |
| logout | 204；随后 me → 401 `AUTH_REQUIRED` |
| 匿名 me | 401 `AUTH_REQUIRED` |

行为改动一律另立 change（入口页面化见 `changes/add-auth-pages/`，改密与邮箱验证见 `changes/add-account-security/`）。

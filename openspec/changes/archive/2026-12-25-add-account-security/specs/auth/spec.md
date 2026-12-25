# Spec Delta: auth（add-account-security）

## ADDED Requirements

### Requirement: R11 修改密码 `POST /api/v1/auth/password/change`（需有效 access token）
系统 SHALL 提供改密端点：body 仅允许 `{currentPassword,newPassword}` 两字段（均必填），`newPassword` SHALL 复用注册侧同一边界（8–72 码点，`AuthService` 既有校验路径，不新增第二套规则）。校验顺序 SHALL 为：限流 → MALFORMED/UNKNOWN_FIELD 400 → 旧密码校验 → 新密码字段校验。成功 SHALL 返回 204 且 SHALL 吊销该用户名下**全部**未吊销 refresh token（复用既有按 userId 批量吊销路径），使所有已登录会话在下一次受保护请求时失效。

旧密码不正确 SHALL 返回 401 `INVALID_CREDENTIALS`，响应体 SHALL 与登录侧 S2.2 的 401 封套同形（含 dummy Argon2 校验的时间抹平语义），不得因"账号存在但旧密码错"产生可区分信号。`newPassword` 越界或缺失 → 400 `VALIDATION_FAILED` + `fieldErrors[].field = password`；`newPassword` 与 `currentPassword` 相同 → 400 `VALIDATION_FAILED`（同一 field）。该端点 SHALL 与 login 共用爆破限流桶。

BFF SHALL 提供 `POST /api/bff/auth/password/change` 薄壳，并在改密成功后清除 `at`/`rt` 两个 Cookie（与 logout 同一清理路径）。新密码明文 SHALL NOT 进入日志、响应或错误 `message`（R8）。

#### Scenario: S11.1 正常改密并全端下线
- **WHEN** `active` 用户以有效 access 提交正确的 `currentPassword` 与合规的 `newPassword`
- **THEN** 返回 204；该用户此前签发的所有 refresh token 均视为已吊销；用新密码 login 返回 200 并签发新 token 族；用旧密码 login 返回 401 `INVALID_CREDENTIALS`；改密前签发的 rt 到达 refresh 返回 401（与 S3.2/S3.4 同形），BFF 不进入刷新重放循环

#### Scenario: S11.2 旧密码错误不泄露账号状态
- **WHEN** 提交的 `currentPassword` 与库中不符
- **THEN** 返回 401，响应体与既有登录 401 封套同形；不返回 403/404，不透露该邮箱是否存在或其 `status`

#### Scenario: S11.3 新密码越界与同值拒绝
- **WHEN** `newPassword` 长度为 7 或 73，或缺失，或与 `currentPassword` 相同
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 指向 `password`；密码哈希与会话状态均不发生任何变更

#### Scenario: S11.4 未知字段与畸形请求
- **WHEN** body 含 `email`/`userId` 等第三字段，或 JSON 不可解析
- **THEN** 分别返回 400 `UNKNOWN_FIELD` / `MALFORMED_REQUEST`，且均先于旧密码校验发生

#### Scenario: S11.5 改密爆破限流
- **WHEN** 同一来源在窗口内连续提交改密直到触发 login 桶阈值
- **THEN** 返回 429 `RATE_LIMITED`；429 判定先于凭据与状态校验（与 S9.5 同一顺序）

#### Scenario: S11.6 无凭据与凭据失效
- **WHEN** 请求缺失 access token、token 过期，或账户状态非 `active`
- **THEN** 分别沿用 `AUTH_REQUIRED` / `TOKEN_INVALID` 401 与 R9 状态映射（`locked` → 423，`email_unverified` → 403），不执行任何密码写入

### Requirement: R12 邮箱验证
系统 SHALL 提供邮箱验证能力，使 `email_unverified` 态具备真实的生产者与出口（此前该态无任何入口）：新增 `email_verifications` 表存验证凭据，`users` 新增 `emailVerifiedAt DATETIME(3) NULL`。验证 token SHALL 由安全随机源生成，**数据库只存其单向哈希**，明文 SHALL 只在发送通道出现一次，TTL SHALL 为 30 分钟且 SHALL 一次性消费。

端点：`POST /api/v1/auth/email-verification/send`（需认证）与 `POST /api/v1/auth/email-verification/verify`（body `{token}`）。send SHALL 幂等：`emailVerifiedAt` 非空时返回 204 且不重发；存在未过期且未消费的 token 时 SHALL 不新增凭据行、不重复触发发送通道并同样返回 204——"复用同一凭据"因"DB 只存单向摘要、明文不可回读"只能以这组可观察语义兑现（凭据行数不增长、TTL 不因重复请求被延长）；send SHALL 有独立限流桶。verify 成功 SHALL 把状态由 `email_unverified` 迁至 `active` 并写入 `emailVerifiedAt`；token 过期、已消费、不存在三种情形 SHALL 返回**同一** 400 `VERIFICATION_INVALID` 且响应体不可区分（防验证凭据探测）。

注册策略 SHALL 由配置 `EMAIL_VERIFICATION_REQUIRED` 控制，**默认 `false`**：默认路径下注册即 `active`、立即签发 token（不回退已生效的 S1.1）。置 `true` 时注册 SHALL 返回 201 但**不签发 token**、状态置 `email_unverified`，并自动 send 一次；此时重复邮箱 SHALL 仍返回 409 `EMAIL_TAKEN`（不得因"待验证"降级为 201 假成功，以免该端点退化为账号存在性 oracle）。

发信通道 SHALL 抽象为接口，提供两种实现：默认实现只把验证链接写入应用日志（本机无 SMTP，供本地人工完成验证）；SMTP 实现仅在配置存在时启用。系统 SHALL NOT 引入外部发信凭据，验证链接 SHALL NOT 出现在响应体中。

#### Scenario: S12.1 已验证账户重复请求发送为 no-op
- **WHEN** `active` 且 `emailVerifiedAt` 非空的用户调用 send
- **THEN** 返回 204，不新增 `email_verifications` 行，不触发发送通道

#### Scenario: S12.2 有效期内重复请求不叠加凭据（复用既有凭据）
- **WHEN** 存在未过期未消费 token 时再次调用 send
- **THEN** 返回 204，该用户"未过期且未消费"的凭据行数不增长、发送通道不被再次触发（明文不可回读，故不重发也不换发）；既有凭据的 `expiresAt` 不因重复请求被延长

#### Scenario: S12.3 验证成功完成状态迁移
- **WHEN** 以有效未过期未消费的 token 调 verify
- **THEN** 返回 200/204，该用户状态由 `email_unverified` 迁为 `active`、`emailVerifiedAt` 写入 UTC 时间、该 token 被消费；随后 login SHALL 返回 200 并签发 token
- **AND** 同一 token 二次使用 SHALL 落入 S12.4 的三类同形失败之一

#### Scenario: S12.4 三类无效凭据同形拒绝
- **WHEN** token 已过期、已被消费、或数据库中不存在
- **THEN** 三者一律返回 400 `VERIFICATION_INVALID`，响应封套字段与文案完全一致，不透露该 token 属于哪一类；账户状态不变

#### Scenario: S12.5 未验证账户被状态闸门拦住
- **WHEN** 账户状态为 `email_unverified` 时调用 login / refresh / me 或任一受保护端点
- **THEN** 一律 403 `EMAIL_UNVERIFIED`、不签发新 token（沿用 R9 既有映射，本 change 不改动该映射）；BFF 对 403 不触发静默刷新重放
- **AND（实现期裁决，闸门唯一例外）** `POST /api/v1/auth/email-verification/send` 对 `email_unverified` 放行并返回 204：该态手上的 access 是注册时签的，若连"再要一封验证邮件"也被 403，则验证只有入口没有出口，前端的"重发"控件必然点不动。例外只此一态一路径——send 仍要求有效 access（不是匿名端点，不新增账号存在性探测面），`locked` 在该路径上仍返回 423、`deleted` 仍返回 401

#### Scenario: S12.6 开关关闭时注册行为零变化
- **WHEN** `EMAIL_VERIFICATION_REQUIRED=false`（默认）时注册新用户
- **THEN** 行为与既有 S1.1 逐字节一致：`active`、返回 `{user,accessToken,refreshToken}`、可立即访问受保护端点；既有注册测试 SHALL 无需修改即全绿

#### Scenario: S12.7 开关开启时的注册与防探测
- **WHEN** `EMAIL_VERIFICATION_REQUIRED=true` 时注册，随后用同一邮箱再次注册
- **THEN** 第一次返回 201 但响应不含 token 字段（由 BFF 落 Cookie 的行为同样不出现），账户为 `email_unverified`，并触发一次发送；第二次仍返回 409 `EMAIL_TAKEN`；关闭开关即恢复默认路径，存量数据无需回滚

## MODIFIED Requirements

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
- **THEN** 仅允许四态枚举值，非法/空值被 DB CHECK 约束与应用层双重拒绝；合法迁移为 `→active`（注册/验证完成）、`active|locked→locked|deleted`、`email_unverified→active|deleted`，`deleted` 为终态不得迁出；本 change 仅落地状态列与响应裁决，注册仍默认 `active`（不回退已生效 S1.1）
- **裁决更新（add-account-security）：** 邮箱验证的触发与出口已由 R12 落地——`email_unverified→active` 经 `POST /api/v1/auth/email-verification/verify` 真实发生，`→email_unverified` 仅在 `EMAIL_VERIFICATION_REQUIRED=true` 的注册路径发生（默认关闭，默认注册仍 `active`）；`locked`/`deleted` 的触发入口仍属后续 change，本表四态映射本身不变。

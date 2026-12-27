# Spec Delta: auth

## ADDED Requirements

### Requirement: R13 凭据代次闸门（改密即刻作废既有 access）
系统 SHALL 让"改密"成为一次可判定的**凭据代次推进**：`users` 增列
`passwordChangedAt DATETIME(3) NULL`（V21，纯加列、零回填）。该列 SHALL **只在**
`POST /api/v1/auth/password/change` 成功时写入（UTC 当前时刻，且与该次 `updatedAt` 同一个时刻值，
不出现第二个"改密时刻"事实源）；注册 SHALL NOT 写该列——NULL 的语义是"该账户只有一个凭据代次，
没有历史票需要吊销"，因此它同时准确覆盖"注册后从未改密的账户"与"V21 之前的存量行"两类。

受保护请求上，access 的 `iat` SHALL 与该列比较：该列非空且 `iat <= passwordChangedAt` 的 access
SHALL 被拒 **401 `TOKEN_INVALID`**，响应体 SHALL 与既有失效凭据出口字节同形
（`{"code":"TOKEN_INVALID","message":"Session is no longer valid. Please sign in again."}`），
SHALL NOT 新增顶层错误码——"被改密作废"与"自己过期"不值得对外区分，那本身是探测面。

判定 SHALL 复用 R9 状态闸门每请求已经发起的**那一次** `users` 查询（同一条 SQL 取 `status` 与
`passwordChangedAt`），SHALL NOT 为代次判定新增第二次 DB 往返。判定位置 SHALL 紧随 R7 限流桶与
R9 状态裁决之后（次序：429 → 423/403/状态 401 → 代次 401 → 业务），使 `locked`/`email_unverified`/
`deleted` 仍各自返回其专属状态码，不被一个更通用的 401 抢先抹掉。豁免面 SHALL 与状态闸门完全相同、
不得扩大：`POST /api/v1/auth/logout` 恒 204（S4.2 幂等）不受代次判定影响；
`POST /api/v1/auth/email-verification/send` 的 `EMAIL_UNVERIFIED` 例外（S12.5 括注）SHALL NOT
外溢到代次判定。

因 JWT `iat` 只有秒精度，`<=` 在"改密与重登落在同一秒"时会把当代次新签发的 access 一并判废
（方向保守，代价最多一次额外重登，BFF 重试恰一次即收敛）。该边界 SHALL 作为登记在案的取舍，
不视为缺陷；反之采用严格 `<` 会让"与改密同秒签发"的旧票一路活到自己的 `exp`——一整个 15 分钟窗口，
故 SHALL NOT 采用。

#### Scenario: S13.1 改密后旧 access 立即失效
- **WHEN** 用户持 access A 改密成功（204），随后用同一个 A 请求 `GET /api/v1/auth/me`
- **THEN** 返回 401，响应体逐字节为 `{"code":"TOKEN_INVALID","message":"Session is no longer valid. Please sign in again."}`；
  SHALL NOT 再返回 200（此为 2026-12-26 功能测试实测出的既存偏差：当时返回 200）
- **AND** 错误码集不变，`error-codes.md` 仅在该码的"产生方"列补记本路径（零增删行）

#### Scenario: S13.2 改密后重登的新 access 不被误伤
- **WHEN** 改密后用新密码 login 取得 access B（其 `iat` 晚于改密那一秒）
- **THEN** `GET /api/v1/auth/me` 返回 200，且 B 在其 `exp` 之前重复请求仍为 200（闸门只作废**上一代**票，
  不得把当代次票变成周期性的 401）

#### Scenario: S13.3 从未改密的账户行为逐字节不变
- **WHEN** `passwordChangedAt IS NULL` 的账户（注册后从未改密，或 V21 之前的存量行）携带其有效 access 访问受保护端点
- **THEN** 闸门不加严、照常裁决；既有 auth 与业务侧测试 SHALL 无需修改即全绿

#### Scenario: S13.4 代次判定不新增 DB 往返
- **WHEN** 任一携带 access 的受保护请求通过闸门
- **THEN** 该请求对 `users` 的查询次数 SHALL 与本 change 之前相同（恰一次），同一行同时供状态判定与代次判定

#### Scenario: S13.5 logout 恒 204 不因代次判定改变
- **WHEN** 改密成功后，用那个已被判废的旧 access 调 `POST /api/v1/auth/logout`
- **THEN** 仍返回 204（沿用 S4.2 幂等），SHALL NOT 变成 401

## MODIFIED Requirements

### Requirement: R11 修改密码 `POST /api/v1/auth/password/change`（需有效 access token）
系统 SHALL 提供改密端点：body 仅允许 `{currentPassword,newPassword}` 两字段（均必填），`newPassword`
SHALL 复用注册侧同一边界（8–72 码点，`AuthService` 既有校验路径，不新增第二套规则）。校验顺序
SHALL 为：限流 → MALFORMED/UNKNOWN_FIELD 400 → 旧密码校验 → 新密码字段校验。成功 SHALL 返回 204
且 SHALL 完成两件事：①吊销该用户名下**全部**未吊销 refresh token（复用既有按 userId 批量吊销路径）；
②把该用户的**凭据代次推进到当前时刻**（R13）。两件事共同使"所有已登录会话在下一次受保护请求时失效"
成为可判定的事实——refresh 通道因全族吊销失效、access 通道因代次闸门失效；缺任何一件，这句话都不成立。

旧密码不正确 SHALL 返回 401 `INVALID_CREDENTIALS`，响应体 SHALL 与登录侧 S2.2 的 401 封套同形
（含 dummy Argon2 校验的时间抹平语义），不得因"账号存在但旧密码错"产生可区分信号。`newPassword`
越界或缺失 → 400 `VALIDATION_FAILED` + `fieldErrors[].field = password`；`newPassword` 与
`currentPassword` 相同 → 400 `VALIDATION_FAILED`（同一 field）。该端点 SHALL 与 login 共用爆破限流桶。

BFF SHALL 提供 `POST /api/bff/auth/password/change` 薄壳，并在改密成功后清除 `at`/`rt` 两个 Cookie
（与 logout 同一清理路径）——Cookie 清理是**可用性**动作（省掉一次必然失败的往返），不再是"全端下线"
的唯一承担者。新密码明文 SHALL NOT 进入日志、响应或错误 `message`（R8）。

#### Scenario: S11.1 正常改密并全端下线
- **WHEN** `active` 用户以有效 access 提交正确的 `currentPassword` 与合规的 `newPassword`
- **THEN** 返回 204；该用户此前签发的所有 refresh token 均视为已吊销；`users.passwordChangedAt`
  写入本次改密时刻（R13）；**用改密前签发的 access 请求任一受保护端点返回 401 `TOKEN_INVALID`**（S13.1）；
  用新密码 login 返回 200 并签发新 token 族；用旧密码 login 返回 401 `INVALID_CREDENTIALS`；
  改密前签发的 rt 到达 refresh 返回 401（与 S3.2/S3.4 同形），BFF 不进入刷新重放循环

#### Scenario: S11.2 旧密码错误不泄露账号状态
- **WHEN** 提交的 `currentPassword` 与库中不符
- **THEN** 返回 401，响应体与既有登录 401 封套同形；不返回 403/404，不透露该邮箱是否存在或其 `status`；
  `passwordHash` 与 `passwordChangedAt` 均不变更（失败的改密不得推进代次、不得作废自己手上这张票）

#### Scenario: S11.3 新密码越界与同值拒绝
- **WHEN** `newPassword` 长度为 7 或 73，或缺失，或与 `currentPassword` 相同
- **THEN** 返回 400 `VALIDATION_FAILED`，`fieldErrors` 指向 `password`；密码哈希、凭据代次与会话状态
  均不发生任何变更

#### Scenario: S11.4 未知字段与畸形请求
- **WHEN** body 含 `email`/`userId` 等第三字段，或 JSON 不可解析
- **THEN** 分别返回 400 `UNKNOWN_FIELD` / `MALFORMED_REQUEST`，且均先于旧密码校验发生

#### Scenario: S11.5 改密爆破限流
- **WHEN** 同一来源在窗口内连续提交改密直到触发 login 桶阈值
- **THEN** 返回 429 `RATE_LIMITED`；429 判定先于凭据与状态校验（与 S9.5 同一顺序）

#### Scenario: S11.6 无凭据与凭据失效
- **WHEN** 请求缺失 access token、token 过期，或账户状态非 `active`
- **THEN** 分别沿用 `AUTH_REQUIRED` / `TOKEN_INVALID` 401 与 R9 状态映射（`locked` → 423，
  `email_unverified` → 403），不执行任何密码写入

# Tasks: add-account-security

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> **前置**：`add-auth-pages` 已归档（路由页范式 + `AuthForm` 单一实现）。

## 1. 数据层

- [x] 1.1 新增 `backend/src/main/resources/db/migration/V11__email_verification.sql`：建 `email_verifications(id CHAR(36) PK, userId CHAR(36) NOT NULL FK→users, tokenHash CHAR(64) NOT NULL UNIQUE, expiresAt DATETIME(3) NOT NULL, consumedAt DATETIME(3) NULL, createdAt DATETIME(3))` + `KEY idx_user(userId, expiresAt)`；`ALTER TABLE users ADD COLUMN emailVerifiedAt DATETIME(3) NULL AFTER status` — 验证：`SchemaMigrationTest` 新增断言（表/列存在、`tokenHash` UNIQUE、`expiresAt` NOT NULL）先红后绿；号位必须 > 现最高号 V10（`db/seed` 与 `db/migration` 同版本空间）
  - 先红实测：`mvn -B -Dtest=SchemaMigrationTest test` → `Tests run: 10, Failures: 2`（缺号位 `11` + `email_verifications` 列集不存在）；落地 V11 后 `Tests run: 10, Failures: 0, Errors: 0`
  - 实现期更正：`expiresAt` NOT NULL 的否证须**显式绑 NULL**（MySQL 1048/23000 → Spring `DataIntegrityViolationException`）；漏列走 1364/HY000 → `UncategorizedSQLException`，断错异常类型会误判为"约束没生效"
  - 附带：`AbstractIntegrationTest#resetDatabase` 增 `DELETE FROM email_verifications`（send 幂等判据不跨用例残留）；`migrationsAppliedFromEmptyDatabase` 版本列表补 `"11"`，注释同步为"V4/V6/V10 是 dev 库种子"
- [x] 1.2 回填 `harness/env.md` 与 `specs/auth` 数据结构段的表定义（V11 落地后） — 验证：文档与 `DESC email_verifications` 逐字段一致 [no-test：纯文档登记]
  - `specs/auth` §数据结构 已补 `users.emailVerifiedAt` 与 `email_verifications` 全列（含 `uq_ev_token`/`idx_user` 两个索引语义），与 `DESC email_verifications` + `information_schema.COLUMNS`（root/123456 @ `myfirstproject_test`）逐字段核对一致
  - `harness/env.md` 的环境变量行**推迟到 3.4** 与 `EMAIL_VERIFICATION_REQUIRED` 同时登记：先写文档等于登记一个当前无人读的开关，属文档先行失真


## 2. 改密（R11）

- [x] 2.1 接口测试先红：`PasswordChangeTest` 覆盖 S11.1 正常 204 / S11.2 旧密码错 401 `INVALID_CREDENTIALS` / S11.3 新密码越界 400 `VALIDATION_FAILED`（`fieldErrors.field=password`）/ S11.4 新旧相同 400 / S11.5 未知字段 400 / S11.6 无凭据 401 — 验证：`mvn -B -Dtest=PasswordChangeTest test` 全红（未实现）
  - 红实测：`Tests run: 6, Failures: 5`（端点不存在 → 404）。第 6 条 `s11_6` 在红态**恰好通过**：未注册路径同样被 Security `anyRequest().authenticated()` 与 JwtAuthFilter 状态闸门接住，所以 401/423/403 先于 404 出现——不是假绿，但它的"密码零写入"断言要等实现后才真正有意义
- [x] 2.2 `AuthController` 加 `POST /password/change` + `AuthService.changePassword(...)`：Argon2 校验旧密码 → 边界沿用 `AuthService.java:191`（8–72）→ 更新 `passwordHash` → 复用 `AuthService.java:136` 吊销该 userId 全部未吊销 refresh — 验证：2.1 全绿
  - 落地后 `Tests run: 6, Failures: 0`；`mvn -B -Dtest=com.myfirstproject.backend.auth.*Test test` → `Tests run: 54, Failures: 0`（既有 auth 用例零修改）
  - 实现期裁决（已写进代码注释）：缺席的 `currentPassword` 落 `invalidCredentials()` 同一出口并烧 dummy Argon2，**不**新增 `currentPassword` 字段级错误——spec 只承认 `fieldErrors.field=password`（指 newPassword），多一个字段名就等于给"你没填旧密码"开一个可区分信号面
- [x] 2.3 限流：改密挂 login 同桶 — 验证：新增一条"连打 6 次 → 429 `RATE_LIMITED`"用例转绿
  - 键是 **email 而非 sub**（同桶的物理前提）：R11 要求 429 先于 body 解析，而 access 只给 sub，故 `AuthService.assertChangeAllowed(userId)` 用一次 PK 点查取 email 再问桶（改密极低频，多一次点查换判定序成立）；429 后再补一条"同 email 登录也 429"作为同桶直证
  - 代价（有意，写进 S11.5 用例名）：把改密失败打满会连带吃掉该 email 的登录额度
- [x] 2.4 旧密码错误的响应体与 S2.2 字节一致（含 dummy Argon2 时间抹平路径） — 验证：测试比对响应体与既有 login 401 封套同形
  - `s11_2` 直接 `assertThat(changeBody).isEqualTo(loginBody)`，并另断"缺席 currentPassword"也是同一份字节
- [x] 2.5 BFF `frontend/src/app/api/bff/auth/password/change/route.ts` 薄壳；成功后清 `at`/`rt` Cookie（复用 logout 清理路径） — 验证：`curl` 经 :3000 改密后 `Set-Cookie` 两条均为过期值；后续 `me` → 401
  - 新增 `ForwardOpts.sessionEndOnSuccess`：2xx → 清双 Cookie 并原样回状态；**401 不再触发静默刷新重放**（旧密码错是业务拒绝，否则打错一次就白烧一次 rt 轮换、失败响应还挂着新 Cookie）
  - 契约改由 `tests/bff.test.ts` 3 条新用例锁（204 清 Cookie / 401 不刷新不清 Cookie / 429 透传 Retry-After）：`npm test` → `88 passed`（原 85），`npm run typecheck` 干净
  - 活体 curl（:3000 → :8090）与 9.2 一并做：双服务当前按用户要求未启动，不擅自重启


## 3. 邮箱验证（R12）

- [x] 3.1 `MailSender` 接口 + `LogMailSender`（默认）+ `SmtpMailSender`（`spring.mail.host` 存在才 `@ConditionalOnProperty` 启用） — 验证：单测断言默认上下文选到 `LogMailSender`，且日志行含一次性链接、不含密码字段（R8 白名单）
  - 先红实测：`mvn -B -Dtest=MailSenderTest test` → `COMPILATION ERROR`（`MailSender`/`LogMailSender`/`SmtpMailSender` 不存在）；落地后 `Tests run: 4, Failures: 0`
  - 实现期更正：通道选择**不用** `@ConditionalOnProperty`，改为 `MailConfig` 里 `ObjectProvider<JavaMailSender>.getIfAvailable()` 分支——Boot 的 `MailSenderAutoConfiguration` 本身就是"有 `spring.mail.host` 才造 bean"（已在 jar 内核对 `MailSenderCondition$HostProperty`），直接问 bean 在不在与它的判据同源，且不赌用户配置与自动配置的求值顺序；两通道必然恰好一个被选中
  - 依赖：`spring-boot-starter-mail`（4.2.1 由 BOM 管版本，已确认本地仓库可解析）；`from` 复用 `spring.mail.username`（SMTP 服务器普遍拒绝非本人身份的发信地址）
  - 正文模板唯一出处是 `MailSender.VerificationMail.forVerification(to, link, ttl)`，TTL 数值由调用方传入（不在邮件侧重抄 30）；`SmtpMailSender.message(...)` 抽成纯映射，不连服务器即可断言四字段
- [x] 3.2 token 生成/校验纯逻辑：SecureRandom 32B → 明文只返回一次、DB 存 SHA-256；TTL 30min；一次性消费 — 验证：单测覆盖过期/已用/未知三者返回同一码 `VERIFICATION_INVALID`（同形，不可区分）
  - 先红实测：`mvn -B -Dtest=EmailVerificationTokenTest test` → `COMPILATION ERROR`（`EmailVerificationService` 不存在）；落地后 `Tests run: 5, Failures: 0`
  - 消费用 `UPDATE ... WHERE tokenHash=? AND consumedAt IS NULL AND expiresAt > NOW(3)` 的 affected-rows 做原子裁决（与 `rotateRefresh` 同手法），0 行即 S12.4 的同形 400；形态不合法（非 64 位小写 hex）也走同一封套，连"这像不像一枚票"都不回答
  - 迁状态只承认 `email_unverified→active`（`CASE WHEN`），`locked` 不得被一次验证解锁（R9 S9.7 迁移边界）；`emailVerifiedAt` 一律补记
  - 顺序裁决：**先发信后落行**。反过来（先落行再发信）发信失败会把用户锁死 30 分钟——有效凭据在、重发是 no-op，可他没收到链接；现顺序最坏是"链接指向一枚还不存在的票"，重新申请即可恢复
  - 测试期自纠一处：`threeInvalidKindsAreIndistinguishable` 初版把"合法消费已把状态迁到 active"当成失败回归，改为记录三次失败前的状态再比对（`assertEquals(email_unverified)` 是断错了前置）
- [x] 3.3 接口测试先红：`EmailVerificationTest` 覆盖 S12.1 send 幂等（已 active → 204 不重发）/ S12.2 send 未过期复用同一 token / S12.3 verify 成功迁 `email_unverified→active` 且写 `emailVerifiedAt` / S12.4 verify 三类无效同形 400 / S12.5 `email_unverified` 账户 login 403 `EMAIL_UNVERIFIED`（复用既有闸门，不签 token）/ S12.6 send 限流 429 — 验证：`mvn -B -Dtest=EmailVerificationTest test` 先全红
  - 先红实测：`Tests run: 6, Failures: 5`（端点未注册 → send 返回 `{"code":"NOT_FOUND"}`）；第 6 条（S12.5）红态即绿——403 由既有 `AuthStatusGate` 给出，本次零改动，正是它本该复用的部分
  - 落地后 `Tests run: 6, Failures: 0`。`verify` 必须进 `SecurityConfig.PERMIT_ALL`：待验证账户按 R9 拿不到任何会话，匿名 verify 是它唯一的出口，否则"完成验证"这件事没有入口
  - 测试拿 token 只能走发信日志（DB 只存摘要）：按 logger **名字**挂 Logback `ListAppender`（不放宽 `LogMailSender` 可见性；改名会以"未捕获到发信日志"明确红）。这条路同时就是 9.2 活体演练取链接的路
- [x] 3.4 实现 send/verify 两端点 + `EMAIL_VERIFICATION_REQUIRED`（默认 `false`）注册分支：`true` 时注册 201 但**不签 token**、状态置 `email_unverified` 并自动 send 一次 — 验证：3.3 全绿 + `RegisterTest` 既有 S1.1（默认 false 路径）零修改仍绿
  - `app.email-verification.required`（`${EMAIL_VERIFICATION_REQUIRED:false}`）+ `link-base` 均以 `@Value` 构造期注入 ⇒ 开关是启动期语义，改它必须重启；`EmailVerificationRequiredRegisterTest` 用 `@TestPropertySource` 开独立上下文（运行时改 Environment 会让同一进程一半请求走 A 一半走 B，测的不是任何一种部署形态）
  - 开关开启时 register 响应**省略** `accessToken`/`refreshToken` 两键（键缺席而非 null——null 是在响应里造一个"有值但为空"的假字段）
  - 两个新桶（`RateLimitConfig`）：`emailVerifySendLimiter` 5/15min 键=userId（已认证，成本是一封信）；`emailVerifyLimiter` 30/min 键=IP（verify 匿名可达，IP 是匿名侧唯一可用键，防随机票刷 DB）
  - 验证：`EmailVerificationRequiredRegisterTest` → `Tests run: 3, Failures: 0`；默认路径由 `AuthRegisterTest` S1.1 零修改保持绿；全量 `mvn -B test` → `Tests run: 246, Failures: 0, Errors: 0, Skipped: 5`
  - 顺带收口 1.2 的推迟项：`harness/env.md` 与 `.env.example` 补登 `EMAIL_VERIFICATION_REQUIRED` / `EMAIL_VERIFICATION_LINK_BASE` / `SPRING_MAIL_*`（发信通道缺省即落日志）
- [x] 3.5 防状态探测复核：开启开关后，register 的重复邮箱 409 `EMAIL_TAKEN` 仍按既有语义返回（不得因"待验证"而改为 201 假成功，避免变成账号存在性 oracle） — 验证：新增用例断言 `email_unverified` 存量邮箱重复注册仍 409
  - `duplicateEmailStillConflictsWhenUnverified`：二次注册仍 409 `EMAIL_TAKEN`，且库里状态仍是 `email_unverified`（没被"假成功"改写）
- [x] 3.6 BFF 两个薄壳路由 `auth/email-verification/{send,verify}/route.ts` — 验证：`curl` 经 :3000 完成 send→（读日志取链接）→verify→login 200
  - send 挂 `auth:true, write:true`；verify 故意不挂 `auth`（同上：待验证账户无会话），只保留写门。上游三种 send 结果一律 204，BFF 不分辨也不解释；三类无效票同形 400 只透传状态码与 `code`
  - 契约改由 `tests/bff.test.ts` 新用例锁（`npm test` → `91 passed`，原 88；`npm run typecheck` 干净）；活体 curl 与 9.2 一并做——双服务按用户要求未启动，不擅自重启

## 4. 前端

- [x] 4.1 `/settings/password` 改密页（复用 `add-auth-pages` 的 RSC 页范式 + `safeNext`）；成功 → 清会话提示 + 跳 `/login` — 验证：vitest 组件测试 + typecheck
  - `src/lib/account.ts`（纯逻辑：`changePassword`/`verifyEmail`/`resendVerificationLink`/`verificationToken`/`isUnverifiedError`）+ `src/components/PasswordForm.tsx` + `src/app/settings/password/page.tsx`（RSC 壳）
  - 会话裁决在客户端（`fetchMe`→null → `router.replace("/login?next=/settings/password")`）：Cookie `at` 的 Path=/api/bff，页面路由上服务端永远看不到会话——add-auth-pages 实测的同一前提
  - 跳转可预测性裁决：204 后 BFF 已清 Cookie，不用计时器，直接 `router.replace("/login?changed=1")`；"改密成功请重新登录"的文案由登录页服务端出（`AuthPageShell` 新增 `notice` 槽，`changed` 只当布尔标志，值不进 DOM）
  - 无 React Testing Library（既有取舍：单测只测纯逻辑），渲染由 `next build` + 浏览器走查覆盖。`tests/account-security.test.ts` 14 条先红（`Cannot find module '../src/lib/account'`）后绿：`npm test` → `105 passed`（原 91），`npm run typecheck` 干净
- [x] 4.2 `/verify-email?token=…` 落地页：调 verify，成功显示已验证并刷新会话；失败按 `auth.err.VERIFICATION_INVALID` 出文案，永不解析 message — 验证：vitest
  - `src/app/verify-email/page.tsx` 服务端先过 `verificationToken` 形态闸门（非 64 位小写 hex 连请求都不发）；`VerifyPanel.tsx` 客户端三态 `checking→done|失败`，错误只按 `code` 取字典 `auth.err.*`
  - `useRef` 闸门防 StrictMode 双跑 effect——verify 是一次性票，双跑会白烧掉第一次核销后的重试机会
  - 成功后不自动跳转，给 `<Link href="/login">`：活会话会被 `AuthForm.resumeTo` 续回首页，这就是"刷新会话"的落点；`verifyEmail` 故意不带会话（与 BFF verify 路由不挂 `auth` 同构）
- [x] 4.3 `AccountWidget` 未验证提示条 + 重发按钮（仅当 `me` 返回可判定的未验证信号时显示；`me` 契约不新增字段 → 由 send 端点的 204/403 组合判定） — 验证：vitest；若需给 `me` 加字段则**先改 spec 再写码**，默认方案不加
  - **实现期更正（判据）**：不能用 send 做探针——`requestSend` 幂等判据是 `emailVerifiedAt IS NOT NULL`，默认部署（required=false）下存量用户该列全为 NULL，探针会**真发信**并吃掉 5/15min 额度，send 不是只读端点。改为直接用 `me` 自己回的 403 `EMAIL_UNVERIFIED`（`isUnverifiedError`）判定——`me` 契约零新增字段，不需要先改 spec
  - 前提：JwtAuthFilter 实现期豁免（仅 `EMAIL_UNVERIFIED` × 仅 send 路径放行，已回写 delta S12.5）——否则提示条"重发"按钮结构性点不动，成为死控件；`locked`/`deleted` 照旧全拦
  - 已知未闭合洞（登记于此）：required=true 下注册用户根本没有 token，链接丢失即无自救路径（login 403 / 重注册 409）——属"找回密码"，proposal 明确非目标，需另立 change 裁决防探测语义
  - 已登录分支同时补 `<Link href="/settings/password">` 入口
- [x] 4.4 `copy/en.ts` + `copy/zh.ts` 同步新增键（改密表单、成功/失败文案、验证页三态） — 验证：`frontend/tests/copy.test.ts` 键集锁绿
  - 新增 `auth.err.VERIFICATION_INVALID` + `password.*`（7 键）+ `verify.*`（5 键）+ `auth.verify.*`（4 键）；中英同时补——`zh` 是 `Record<CopyKey,string>`，缺键直接编译失败，键集一致由 `copy.test.ts` 逐字锁

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿（需本机 MySQL :3306）
  - `RESULT: PASS`（backend `mvn test` 246 用例 + frontend `tsc --noEmit` + vitest 105 passed 三层全 [ok]，2026-12-25）
- [x] 9.2 活体演练（`EMAIL_VERIFICATION_REQUIRED=true` 与 `false` 各一轮）：注册→（日志取链接）→验证→登录→改密→旧凭据登录 401→新凭据登录 200→其它设备 rt 重放 401 — 验证：逐环节 curl 证据
  - 经用户批准临时起后端 :8090 + 前端 :3000（生产 build），curl 一律经 :3000 BFF 且写请求带 `x-bff-client: 1`（首轮忘带头全线 403 `BFF_CLIENT_REQUIRED`——写门按契约工作，属演练脚本自纠）
  - **第一轮（required=false）**：register 201 + 落 at/rt → send 204（链接只进后端日志，响应体无）→ 日志取 64-hex token → verify 204 → 同 token 二次 verify 400 `VERIFICATION_INVALID`（S12.3→S12.4）→ login 200 → change 204 + **双 Cookie `Max-Age=0`** → me 401 `AUTH_REQUIRED` → 旧凭据 login 401 `INVALID_CREDENTIALS` → 新凭据 login 200 → 改密前签发 rt 重放 refresh 401 `REFRESH_REUSED`（S11.1 全链）→ DB `active` + `emailVerifiedAt` 非空
  - 演练语义自纠一处：curl 不带 `-c` 时 jar 不消化 Set-Cookie 删除，"改密后 me 401"须按浏览器语义（jar 收 `Max-Age=0` 即删 cookie → me 无凭据 401）重验通过；stateless access 在 15min TTL 内裸 Bearer 仍可用是 add-account-profile 既有语义，"会话终结"由 BFF 清 Cookie 兑现（S11.1 的"会话"即此口径，直连 API 客户端随 access 自然过期）
  - **第二轮（required=true，重启后端注入 env）**：register 201 且**响应无 token 键、BFF 无 Cookie 落地**（S12.7）→ login 403 `EMAIL_UNVERIFIED`（S12.5）→ 重复注册仍 409 `EMAIL_TAKEN`（3.5 防探测）→ 日志取注册自动发信链接 → verify 204 → login 200 + Cookie 闭环 → DB `active` + `emailVerifiedAt` 非空
  - 已知限制（非本 change 范围，proposal 非目标）：required=true 下注册不签 token，"链接丢失"无自救路径（login 403 / 重注册 409）——属"找回密码"，需另立 change；`email_unverified`×send 豁免由后端 `sendIsExemptForUnverifiedOnly` 直证（浏览器路径仅 required=false 存量用户可触达）
  - 演练介质（发信日志/cookie jar）用完即删，未入库；双服务演练后已关闭
- [x] 9.3 错误码登记：`VERIFICATION_INVALID`（及实际新增者）汇入 `openspec/specs/error-codes.md`，含前端 `auth.err.*` 文案键 — 验证：字典键与登记表一一对应
  - 新增行 `VERIFICATION_INVALID`（400，三类同形不透露类别，前端键 `auth.err.VERIFICATION_INVALID`）；`INVALID_CREDENTIALS` 行产生方补 `password/change` 并注明 S11.2 同形；`RATE_LIMITED` 行产生方补两个新桶（send userId 5/15min、verify IP 30/min，S12.6）
  - 本 change 无其他新增码：send 三种结果一律 204、改密越界复用 `VALIDATION_FAILED`、未知字段复用 `UNKNOWN_FIELD`，与字典实际新增键（仅 `auth.err.VERIFICATION_INVALID` 一个 err 键）一一对应
- [x] 9.4 三方对照：`specs/auth` R11/R12/MODIFIED R9 ↔ 后端 Controller/Service ↔ 前端页面/BFF 路由逐条可指到实现
  - **R11**：S11.1 → `AuthController.changePassword` + `AuthService.changePassword`（批量吊销复用 login 侧按 userId 路径）= `PasswordChangeTest.s11_1`；BFF `app/api/bff/auth/password/change/route.ts`（`sessionEndOnSuccess` 清双 Cookie）= `bff.test.ts` 3 条新用例；前端 `PasswordForm` 204 后跳 `/login?changed=1`。S11.2 → 同一 `invalidCredentials()` 出口 + dummy Argon2 = `s11_2` 逐字节比对 login 401。S11.3 → 边界复用 `AuthService` 注册侧 8–72（无第二套规则）= `s11_3/s11_4`。S11.4 → `CHANGE_PASSWORD_FIELDS` 白名单 = `s11_5`。S11.5 → `assertChangeAllowed` 挂 login 同桶（键=email）= `s11_6`（连打 6 次 429 + 同 email login 亦 429 同桶直证）。S11.6 → `JwtAuthFilter`+`AuthStatusGate` 零改动沿用
  - **R12**：S12.1/S12.2 → `EmailVerificationService.requestSend` 幂等判据（只看 `emailVerifiedAt`）+ 未过期凭据不重发 = `EmailVerificationTest.s12_1/s12_2`。S12.3 → `consume` 原子 UPDATE（affected-rows）+ `CASE WHEN` 迁状态 = `s12_3`。S12.4 → 形态闸门+SHA-256+0 行三类同形 = `s12_4` + `EmailVerificationTokenTest` 5 条；前端 `verify-email/page.tsx` 服务端形态闸门 + `VerifyPanel` 只按 `code` 取字典。S12.5 → 闸门复用（`s12_5`）+ 唯一例外豁免（`JwtAuthFilter` 仅 `EMAIL_UNVERIFIED`×send）= `sendIsExemptForUnverifiedOnly`。S12.6 → 默认 `false` 分支零改动（`AuthRegisterTest` S1.1 原样绿）。S12.7 → 注册开关分支 + 重复邮箱仍 409 = `EmailVerificationRequiredRegisterTest` 3 条（`@TestPropertySource` 独立上下文）。发信通道 → `MailConfig` `ObjectProvider` 分支 = `MailSenderTest` 4 条。数据层 → `V11__email_verification.sql` = `SchemaMigrationTest`
  - **MODIFIED R9**：S9.7 裁决更新末句由 `EmailVerificationService.consume`（`email_unverified→active` 唯一生产路径）与注册开关分支（`→email_unverified` 唯一入口）落地；四态映射表本身零改动，`AuthStatusGate` 未动、其既有用例全绿；BFF `verify` 路由故意不挂 `auth`（待验证账户无会话），`send` 挂 `auth:true` 且 403 不进刷新重放
  - 既有灰带（非本 change 引入，登记为后续项）：springdoc 对 204 handler 在快照里记 `200`（无响应体声明），`OpenApiContractSnapshotTest` 已按现状重生成锁基线；若要 204 如实入约需另立小 change
- [x] 9.5 按 `skills/requesting-code-review/` 自检 diff
  - 范围：diff 仅本 change（25 改 + 12 新增文件，后端 mail/auth/config、前端 lib/components/routes、openspec 登记）；无顺手重构、无调试残留（TODO/System.out/console 扫描为空）。`frontend/next-env.d.ts` 的 `.next/dev/types→.next/types` 是 `next build` 自动生成回写，非手工编辑
  - spec 一致：实现期两处裁决均已回写 delta（S12.5 send 豁免、R12"复用凭据"改可观察语义）；测试断言行为非实现；未为过测放宽断言（`s12_5` 改断 `password/change` 403 是消除与豁免裁决的自相矛盾，非放水）
  - 安全：无新密钥（token 摘要/Argon2/桶键全既有）；SQL 全参数化；密码明文与验证链接不进响应/日志（R8 白名单测试在位）；迁移仅 V11 新表 + users 加列，不触碰无关表
  - 文档：`harness/env.md`/`.env.example` 已登记新环境变量；`error-codes.md` 汇入（9.3）；`project.md` 无新增术语需求（send/verify/emailVerifiedAt 沿用 R12 用语）
- [x] 9.6 归档：ADDED R11/R12 追加、MODIFIED R9 整体替换同名 Requirement（含 S9.7 末句更新），目录移入 `changes/archive/YYYY-MM-DD-add-account-security/`，同步 `changes/README.md` 与 `specs/README.md`
  - R9 以 delta MODIFIED 全文整体替换（S9.7 末句"邮箱验证…属后续 change"改为裁决更新段）；R11/R12 原样追加于 R10 之后、数据结构段之前；数据结构段（`emailVerifiedAt`/`email_verifications`）在 1.2 已先行核对
  - `changes/README.md` 进行中只余 `add-todo-list`、归档表置顶本 change 摘要；`specs/README.md` auth 行合流来源补本 change、drafts 对齐范围 R1–R10→R1–R12

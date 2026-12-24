# Tasks: add-account-profile

> TDD：先接口测试（对照 spec Scenario 命名），后实现。BFF/前端项在 Next 包就绪前允许 MSW 桩先行。

## 1. 后端（auth）

- [x] 1.1 迁移：`users` + `refresh_tokens` 表（Flyway V1__auth.sql） — 验证：SchemaMigrationTest 4 例绿（test 库每 JVM 一次 clean→migrate 即空库重放证明；email UNIQUE 在 0900_ai_ci 下大小写不敏感实测）
- [x] 1.2 接口测试全套（对照 spec §2 R1–R4 场景逐条命名，含探测防护时序/重放吊销矩阵） — 验证：R1–R4 同名 25 例绿（R1/R2 13 例见 1.3；R3 AuthRefreshTest s3_1–s3_5+伪造 jti、R4 AuthLogoutMeTest s4_1/s4_2；另 S5 me 两例、R7 读写桶两例）。A2 双证据、A3 并发双发成功数==1（s3_5）与族吊销矩阵（s3_2）均在位
- [x] 1.3 实现：register/login（Argon2id + 常数时间防枚举）+ JWT 签发 — 验证：s1/s2 全绿；A2 双证据在位（s2_2 断言两路径 401 封套字节一致 + PasswordHasherTest 断言 dummy Argon2 恒执行）；P95≤300ms 留 4.1 收口实测（当前默认 Argon2 参数，若超标降 m 重标）
- [x] 1.4 实现：refresh 一次性轮换 + family 吊销 + logout 全族下线 — 验证：重放用例绿（UPDATE...revokedAt IS NULL affected-rows 原子裁决；败者吊销+401 REFRESH_REUSED；autocommit 逐语句而非共事务的理由见 AuthService 注释；逐语句最坏=该族全灭强制重登，fail-closed）。JwtAuthFilter 只认 access typ、验通占 R7 桶；me 归属取 AuthContext.sub
- [x] 1.5 限流：login 每 email 5 次失败/15min、register 每 IP 10 次/h → 429+Retry-After — 验证：s1_6（第 11 次 429+Retry-After∈[1,3600]，垃圾体同 429 证判定序前置）、s2_4（第 6 次含正确密码 429+Retry-After≤900；成功登录清零后再计满）、s2_5（429 体不含 token/user）。滑动窗口 Clock 种子于 RateLimitConfig，进程内桶仅单实例适用（多实例换 Redis 已登记灰带）
- [x] 1.6 Cookie 凭据拒收（架构 v2）：携带 Cookie 无 Header 一律 401 — 验证：复用 revise-stack 3.6 成果，CredentialPolicyFilterTest s6_1–s6_9 绿（order −150 先于安全链，permitAll 端点同样拒）

## 2. 后端（profile）

- [x] 2.1 迁移：`trip_profiles`（1:1） — 验证：V2__trip_profiles.sql + SchemaMigrationTest 4/4 绿（fk_tp_user→users 二级 FK、四业务列可空除 paymentSetupStatus NOT NULL DEFAULT 'none'——该缺省即 V2/spec 裁决，未建档起笔 INSERT 缺省回落 'none'，见 Service 注释）
- [x] 2.2 测试+实现：GET/PATCH upsert 与四字段校验矩阵（spec R6 全场景） — 验证：TripProfileTest 7/7 绿（S6.1 未建档全 null 非 404；S6.2 首次 PATCH upsert + PUT 405；S6.3 缺 key/显式 null 均不触碰；S6.4 CN-NJ/cn-bj/BJ → fieldErrors.code=CITY_UNKNOWN；S6.5 窗口 [今天-90,+365] 闭区间边界放行、越界/坏形状 400；S6.6 枚举白名单各归其字段；S6.7 body userId → UNKNOWN_FIELD）。cityCode 过渡期应用层白名单，guides 迁移后切外键（V3 起）。踩坑登记：Connector/J 9 getObject 返回 LocalDate/LocalDateTime 而非 java.sql.*（instanceof 双兼容）；merge 必须读原始行而非 HTTP 格式化出口

## 3. 前端（Next/BFF）

- [x] 3.1 BFF auth 路由：at/rt HttpOnly Cookie 写入/剥离/轮换/清除（架构 §4.2 属性逐项） — 验证：vitest bff.test.ts 14/14（双 Cookie 属性逐项、剥离、轮换、清除）+ 浏览器 E2E 2026-12-24（注册→登录态→刷新后会话存续）。XFF 透传已补：入站有 XFF 原样转发、无则不发明伪值（2 测试；无代理层时后端按 socket 地址归桶，外网部署前置 nginx 设 XFF = 灰带）
- [x] 3.2 登录/注册浮层 + 401→refresh→重放管线（含单飞锁） — 验证：管线在 server/bff.ts（"at 失效：单飞 refresh→轮换→重放"、"并发双请求共用一次 refresh"两测试）——"会话过期编辑不丢数据"由 BFF 重放承担，客户端零 refresh；AuthModal/AccountWidget/fetchMe（401=匿名语义，account.test.ts 7/7）；E2E 注册→档案保存→整页刷新登录态与数据均在。三方对照抓出并纠正一处漂移：me 路由曾误登记 `/users/me`，按 spec R5 归位 `/auth/me`（E2E 404 暴露）
- [x] 3.3 档案页表单 + 字典全量 key + 埋点 5 事件 — 验证：typecheck + build + vitest 24/24 全绿；档案页四字段表单（8 城/枚举选项）；en/zh 全量 key（zh 键集由类型强制对齐）；TRACK_EVENTS 白名单登记 5 事件，E2E 实测 `[track] auth_register`/`profile_save` 控制台输出（login_success/fail/logout 组件接线 + 白名单在册，收口冒烟补测）

## 4. 收口

- [x] 4.1 `sh scripts/check.sh` 全绿；spec↔TS↔DTO 三方对照评审 — 验证 2026-12-24：`sh scripts/check.sh` RESULT: PASS（mvn 59/59 + vitest 24/24 + typecheck + build）。**A1 场景↔测试 1:1 映射**：S1.1–S1.6→AuthRegisterTest.s1_1_normal…s1_6_registerRateLimit（另 malformedBodyEnvelope 证 MALFORMED 判定序）；S2.1–S2.6→AuthLoginTest.s2_1_normal…s2_6_repeatLoginNewFamily；S3.1–S3.5→AuthRefreshTest.s3_1_normalRotation…s3_5_concurrentDoubleSpend；S4.1/S4.2→AuthLogoutMeTest.s4_1_logoutRevokesAllFamilies/s4_2_idempotent；S5.1/S5.2→同文件 s5_1_me/s5_2_meUnauthorized；S6.1–S6.7→TripProfileTest.s6_1_getWithoutProfile…s6_7_unknownField；R7→R7AuthRateLimitTest.r7_readLimit/r7_writeLimit（Cookie 拒收 9 例归 revise-stack 已归档能力）。**三方对照评审**：spec §3.2 路由/字段 ↔ BFF 路由与 api.ts DTO ↔ 后端 Controller/响应逐条核对，抓出并纠正一处漂移——me 曾误登记 `/users/me`，按 spec R5 归位 `/api/v1/auth/me`（E2E 404 暴露，见 3.2）；错误码表逐码核对已汇入 specs/error-codes.md（13 行）。A6 实测数字见 spec §4；A7 全绿。行为已合入 specs/auth/spec.md

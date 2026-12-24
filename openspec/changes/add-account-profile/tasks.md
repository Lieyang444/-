# Tasks: add-account-profile

> TDD：先接口测试（对照 spec Scenario 命名），后实现。BFF/前端项在 Next 包就绪前允许 MSW 桩先行。

## 1. 后端（auth）

- [x] 1.1 迁移：`users` + `refresh_tokens` 表（Flyway V1__auth.sql） — 验证：SchemaMigrationTest 4 例绿（test 库每 JVM 一次 clean→migrate 即空库重放证明；email UNIQUE 在 0900_ai_ci 下大小写不敏感实测）
- [ ] 1.2 接口测试全套（对照 spec §2 R1–R4 场景逐条命名，含探测防护时序/重放吊销矩阵） — 验证：红→实现→绿。进度：R1/R2 同名 13 例绿（AuthRegisterTest s1_1–s1_6+malformed、AuthLoginTest s2_1–s2_6）；R3/R4 随 1.4 落地
- [x] 1.3 实现：register/login（Argon2id + 常数时间防枚举）+ JWT 签发 — 验证：s1/s2 全绿；A2 双证据在位（s2_2 断言两路径 401 封套字节一致 + PasswordHasherTest 断言 dummy Argon2 恒执行）；P95≤300ms 留 4.1 收口实测（当前默认 Argon2 参数，若超标降 m 重标）
- [ ] 1.4 实现：refresh 一次性轮换 + family 吊销 + logout 全族下线 — 验证：重放用例绿
- [x] 1.5 限流：login 每 email 5 次失败/15min、register 每 IP 10 次/h → 429+Retry-After — 验证：s1_6（第 11 次 429+Retry-After∈[1,3600]，垃圾体同 429 证判定序前置）、s2_4（第 6 次含正确密码 429+Retry-After≤900；成功登录清零后再计满）、s2_5（429 体不含 token/user）。滑动窗口 Clock 种子于 RateLimitConfig，进程内桶仅单实例适用（多实例换 Redis 已登记灰带）
- [x] 1.6 Cookie 凭据拒收（架构 v2）：携带 Cookie 无 Header 一律 401 — 验证：复用 revise-stack 3.6 成果，CredentialPolicyFilterTest s6_1–s6_9 绿（order −150 先于安全链，permitAll 端点同样拒）

## 2. 后端（profile）

- [ ] 2.1 迁移：`trip_profiles`（1:1） — 验证：二级 FK 到 users
- [ ] 2.2 测试+实现：GET/PATCH upsert 与四字段校验矩阵（spec R6 全场景） — 验证：矩阵逐条绿；cityCode 过渡期应用层白名单，guides 迁移后切外键

## 3. 前端（Next/BFF）

- [ ] 3.1 BFF auth 路由：at/rt HttpOnly Cookie 写入/剥离/轮换/清除（架构 §4.2 属性逐项） — 验证：浏览器全链路无 token 可见。附带（16C 登记）：BFF 转发须带 `X-Forwarded-For` 客户端真实 IP，否则后端 register 每 IP 限流会把同机 BFF 后的全站注册流量灌进同一个桶
- [ ] 3.2 登录/注册浮层 + 401→refresh→重放管线（含单飞锁） — 验证：会话过期编辑不丢数据
- [ ] 3.3 档案页表单 + 字典全量 key + 埋点 5 事件 — 验证：typecheck + build + vitest 绿

## 4. 收口

- [ ] 4.1 `sh scripts/check.sh` 全绿；spec↔TS↔DTO 三方对照评审 — 验证：评审记录写入本 tasks 备注后归档

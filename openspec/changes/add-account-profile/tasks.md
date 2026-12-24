# Tasks: add-account-profile

> TDD：先接口测试（对照 spec Scenario 命名），后实现。BFF/前端项在 Next 包就绪前允许 MSW 桩先行。

## 1. 后端（auth）

- [ ] 1.1 迁移：`users` + `refresh_tokens` 表（Flyway V1__auth.sql） — 验证：迁移在空库可重放，email 唯一索引生效
- [ ] 1.2 接口测试全套（对照 spec §2 R1–R4 场景逐条命名，含探测防护时序/重放吊销矩阵） — 验证：红→实现→绿
- [ ] 1.3 实现：register/login（Argon2id + 常数时间防枚举）+ JWT 签发 — 验证：1.2 绿，P95 login ≤ 300ms 单并发
- [ ] 1.4 实现：refresh 一次性轮换 + family 吊销 + logout 全族下线 — 验证：重放用例绿
- [ ] 1.5 限流：login 每 email 5 次失败/15min、register 每 IP 10 次/h → 429+Retry-After — 验证：压测脚本断言
- [ ] 1.6 Cookie 凭据拒收（架构 v2）：携带 Cookie 无 Header 一律 401 — 验证：集成用例

## 2. 后端（profile）

- [ ] 2.1 迁移：`trip_profiles`（1:1） — 验证：二级 FK 到 users
- [ ] 2.2 测试+实现：GET/PATCH upsert 与四字段校验矩阵（spec R6 全场景） — 验证：矩阵逐条绿；cityCode 过渡期应用层白名单，guides 迁移后切外键

## 3. 前端（Next/BFF）

- [ ] 3.1 BFF auth 路由：at/rt HttpOnly Cookie 写入/剥离/轮换/清除（架构 §4.2 属性逐项） — 验证：浏览器全链路无 token 可见
- [ ] 3.2 登录/注册浮层 + 401→refresh→重放管线（含单飞锁） — 验证：会话过期编辑不丢数据
- [ ] 3.3 档案页表单 + 字典全量 key + 埋点 5 事件 — 验证：typecheck + build + vitest 绿

## 4. 收口

- [ ] 4.1 `sh scripts/check.sh` 全绿；spec↔TS↔DTO 三方对照评审 — 验证：评审记录写入本 tasks 备注后归档

# Tasks: add-todo-list

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾；每项隐含 TDD（先写失败测试）。
> 前置：本 change 的 spec（v2）获用户批准后才动 `src/`。技术栈在 1.1 前回填 `openspec/project.md`。

## 1. 地基

- [ ] 1.1 技术栈定稿并回填 `openspec/project.md` 与 `harness/env.md` — 验证：check.sh 通过
- [ ] 1.2 按全局约定 A3 的最小登录（邮箱+密码，Spring Security + JWT 签发，测试账号固定注入）+ Bearer 校验 — 验证：401 未带/无效/过期三路测试
- [ ] 1.3 `todo` 表迁移（3.2 列类型映射：utf8mb4、DATETIME(3)、`idx_user_done_created`），可重复执行 — 验证：迁移跑两遍无错 + EXPLAIN 走索引
- [ ] 1.4 统一错误体过滤器（`{code,message,fieldErrors?,traceId?}`；5xx 固定文案脱敏 + traceId 入日志） — 验证：500 响应不含堆栈/SQL 断言
- [ ] 1.5 按用户滑动窗口限流（写 30/min、读 120/min，内存计数）+ 64KB body 闸门 — 验证：429+Retry-After、413 测试

## 2. 端点（对照 spec.md 第 2 节场景逐条先写测试）

- [ ] 2.1 POST /api/todos（8 Scenario：正常/trim/标题三类校验/类型错配/备注超长/未知字段/坏JSON/配额 5000） — 验证：对应测试全绿
- [ ] 2.2 GET /api/todos（静态数据集翻页、三过滤、status/limit 校验、**HMAC 签名 cursor**：篡改/跨用户/15min 过期均 INVALID_CURSOR） — 验证：同上
- [ ] 2.3 GET /api/todos/{id}（200/404/400；404 与写端点逐字节同构） — 验证：同上
- [ ] 2.4 PATCH /api/todos/{id}（部分更新、幂等无操作 200、notes:null、409 落后/超前、**同版本并发成功数==1**、NO_UPDATES、version 缺失、不可变/未知字段、判定顺序断言） — 验证：含双客户端并发脚本
- [ ] 2.5 DELETE /api/todos/{id}（204 物理删除、重复删除/删他人 404 同构；前端 404 静默契约以走查记录+注释固化） — 验证：同上

## 3. 收尾

- [ ] 3.1 性能：1 万条自有数据、单并发、预热 100 采样 1000，列表 P95<200ms；EXPLAIN 走 `idx_user_done_created`；压测脚本与输出存档进 change 目录 — 验证：存档文件存在
- [ ] 3.2 `scripts/check.sh` 全绿；按 `skills/requesting-code-review/` 自检 diff；按第 4 节验收清单逐条勾验
- [ ] 3.3 归档：deltas 合入 `openspec/specs/todo/`，目录移入 `changes/archive/`

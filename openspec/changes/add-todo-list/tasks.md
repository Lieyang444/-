# Tasks: add-todo-list

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾；每项隐含 TDD（先写失败测试）。
> 前置：本 change 的 spec 获用户批准后才动 `src/`。技术栈在 1.1 前回填 `openspec/project.md`。

## 1. 地基

- [ ] 1.1 技术栈定稿并回填 `openspec/project.md` 与 `harness/env.md` — 验证：check.sh 通过
- [ ] 1.2 最小登录（签发 JWT，测试账号固定注入） — 验证：401/通过两路测试
- [ ] 1.3 `todo` 表迁移（驼峰列 + `idx_user_created`），可重复执行 — 验证：迁移跑两遍无错

## 2. 端点（对照 spec.md 第 2 节场景逐条先写测试）

- [ ] 2.1 POST /api/todos（B1 全部 6 场景） — 验证：对应测试全绿
- [ ] 2.2 GET /api/todos（B2 全部 7 场景，含数据隔离） — 验证：同上
- [ ] 2.3 PATCH /api/todos/{id}（B3 全部 8 场景，含 409 current 快照） — 验证：双客户端并发脚本
- [ ] 2.4 DELETE /api/todos/{id}（B4 全部 4 场景） — 验证：物理删除可证实
- [ ] 2.5 统一错误体 + 404 逐字节一致断言 + 500 INTERNAL/traceId — 验证：验收清单异常路径项

## 3. 收尾

- [ ] 3.1 性能断言：1 万条自有数据 P95 < 200ms，执行计划走 `idx_user_created` — 验证：压测脚本输出
- [ ] 3.2 `scripts/check.sh` 全绿；按 `skills/requesting-code-review/` 自检 diff
- [ ] 3.3 归档：deltas 合入 `openspec/specs/todo/`，目录移入 `changes/archive/`

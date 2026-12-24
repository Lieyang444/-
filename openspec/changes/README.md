# changes/ — 进行中的变更

- 一个变更一个目录（kebab-case、动词开头）：`add-home-feed/`、`refactor-auth/`…
- 从 `templates/` 复制四个文件起步；模板用法见 `openspec/AGENTS.md`。
- 规则：一次只推进一个 change；未获用户批准不进入实现；完成即移入 `archive/`。

## 进行中

- `add-ai-assistant/` — Spring AI RAG 问答（SSE/引用/兜底/审核 fail-closed/反馈）（2026-12-24 已批准，实施排队：第 3 个）
- `add-todo-list/` — Todo 单用户私有待办清单（spec v2 已并入评审修订，待批准；与 MVP 的关系待用户裁决）

## 已归档

（命名按 AGENTS.md：`archive/YYYY-MM-DD-<change-id>/`）

- `archive/2026-12-24-add-auth-security-and-status/` — auth 响应安全边界（禁 `password_hash`/`salt`/`verification_code`）+ 用户四态 200/423/401/403 状态机（2026-12-24 完成：后端全量测试 + 前端 74/74 + check.sh PASS；R7 修改、R8/R9 合入 specs/auth，2 新码汇入 error-codes.md）
- `archive/2026-12-24-add-project-scaffold/` — 前后端分离骨架（2026-12-24 完成：双包编译/测试/构建全绿 + 冒烟 200/401）
- `archive/2026-12-24-revise-stack-nextjs/` — 技术栈基座修订（2026-12-24 完成：Next.js 16 + BFF 契约测试 15/15 + 后端凭据策略测试 9/9 + check.sh 全绿 + 双服务冒烟 9 项；CORS 默认关闭落地；行为已合入 specs/bff-credentials）
- `archive/2026-12-24-add-account-profile/` — 邮箱+密码注册登录（JWT/BFF）+ Trip 档案（2026-12-24 完成：后端 59/59 + vitest 24/24 + check.sh PASS + 浏览器 E2E 全链路 + A6 性能达标；行为已合入 specs/auth，13 错误码汇入 error-codes.md）
- `archive/2026-12-24-add-attraction-guides/` — 景点攻略 + 场景卡 + RAG 索引管道（2026-12-24 完成：后端 104/104 + vitest 36/36 + check.sh PASS + curl/DB 演练全绿（含 A8 实测/三方对照）；行为已合入 specs/guides，10 错误码汇入 error-codes.md）
- `archive/2026-12-24-add-home-feed/` — 首页/发现（聚合读故障隔离/榜单缓存/推荐位/入口埋点）（2026-12-24 完成：后端 128/128 + vitest 49/49 + check.sh PASS + curl/DB 演练全绿（含 P95 3组对照/破坏性演练）；行为已合入 specs/home，POST_NOT_FOUND 等汇入 error-codes.md）

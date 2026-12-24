# changes/ — 进行中的变更

- 一个变更一个目录（kebab-case、动词开头）：`add-home-feed/`、`refactor-auth/`…
- 从 `templates/` 复制四个文件起步；模板用法见 `openspec/AGENTS.md`。
- 规则：一次只推进一个 change；未获用户批准不进入实现；完成即移入 `archive/`。

## 进行中

- `revise-stack-nextjs/` — 技术栈基座修订：Next.js SSR+PWA / BFF / 零 CORS / MySQL VECTOR（契约已修订，实施迁移待批准）
- `add-account-profile/` — 邮箱+密码注册登录（JWT/BFF）、Trip 档案（起草中）
- `add-attraction-guides/` — 景点攻略 + 场景卡 + RAG 索引管道（起草中）
- `add-ai-assistant/` — Spring AI RAG 问答（SSE/引用/兜底/反馈）（起草中）
- `add-home-feed/` — 首页/发现（推荐位/榜单/入口）（起草中）
- `add-todo-list/` — Todo 单用户私有待办清单（spec v2 已并入评审修订，待批准；与 MVP 的关系待用户裁决）

## 已归档

- `archive/add-project-scaffold/` — 前后端分离骨架（2026-12-24 完成：双包编译/测试/构建全绿 + 冒烟 200/401）

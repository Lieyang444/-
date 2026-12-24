# Tasks: revise-stack-nextjs

> §1/§2 为契约文档修订（本 change 批准即执行完毕）；§3 为实现迁移，**须实施批准后才开始**。

## 1. 基座契约修订 [no-test]

- [x] 1.1 `docs/architecture.md` §0 决策表：前端形态/跨域策略/Token 存放三行改为本方案 — 验证：与 proposal §What 一致
- [x] 1.2 §2 目录树：`src/frontend` 更新为 Next App Router 结构（app/ + api/bff/ + server/） — 验证：与 §0 决策一致
- [x] 1.3 §3.4 错误管线：401 refresh 语义改由 BFF 承担；新增 SSE 断流分支 — 验证：覆盖"流中出错"路径
- [x] 1.4 §4 跨域与鉴权：三环境矩阵改零 CORS；鉴权流改 Cookie+BFF 转发；CSRF 结论更新 — 验证：无浏览器可读凭据残留
- [x] 1.5 §5 构建部署：前端产物改 standalone node；后端改仅内网 — 验证：公网入口唯一
- [x] 1.6 §6 环境变量：增 `BACKEND_API_BASE`/`PORT`/`AI_*`/`MODERATION_*`，删 `VITE_API_BASE` — 验证：无 NEXT_PUBLIC 后端地址

## 2. 回填登记 [no-test]

- [x] 2.1 `openspec/project.md` 技术栈行更新（Next.js SSR+PWA :3002 / Spring AI / MySQL VECTOR）
- [x] 2.2 `harness/env.md` + `.env.example`：前端端口 5173→3002，变量清单同步

## 3. 实施迁移（另行批准后执行，逐条按 TDD）

- [ ] 3.1 `frontend/`（根级）重建为 Next.js（App Router + TS + standalone 输出），删除 Vite 包 — 验证：`next build` + `typecheck` 绿，check.sh 第 4 节适配
- [ ] 3.2 BFF 认证：`/api/bff/auth/*`（register/login/refresh/logout）+ at/rt Cookie + Bearer 转发 — 验证：浏览器 DevTools 中无任何 token 可见
- [ ] 3.3 BFF 写操作通道：`x-bff-client` 头强制 + 429/400 透传语义 — 验证：CSRF 模拟用例（cross-site form/fetch）被拒
- [ ] 3.4 SSE 透传 handler（不缓冲、断链清理、超时预算） — 验证：mock 后端流式 200 chunk 无聚合
- [ ] 3.5 PWA：manifest + SW（shell 缓存 + 离线页；API/SSE 永不缓存） — 验证：断网打开首页外壳
- [ ] 3.6 后端配合项：仅接受 Header 凭据（拒 Cookie 凭据）+ `x-bff-client` 校验开关 — 验证：带 Cookie 无 Header 请求 401

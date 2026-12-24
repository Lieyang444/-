# Proposal: revise-stack-nextjs（技术栈基座修订：Next.js SSR + Spring AI 平台契约）

## Why

用户 2026-12-24 指定项目技术栈（即 `MVP模块规格说明.md` 第 5 行）：
**Next.js（前端，SSR + PWA）+ Spring Boot（API）+ MySQL（存储）+ Spring AI（RAG 问答）**。

这与已批准的 `docs/architecture.md`（Vite SPA 静态托管）直接冲突，且不是"换个脚手架"的小事：
SSR 意味着前端进程有自己的服务端运行时，token 存放、CSRF 模型、跨域矩阵、SSE 链路、
部署形态全部随之改变——这些都是后续四个 P0 模块 spec 的**继承约定**，必须先把基座契约改对。

## What Changes（本文档批准后生效的契约修订）

1. **前端形态**：Vite SPA → **Next.js（App Router）SSR + ISR + PWA**，本机端口 **3002**。
   理由兑现：攻略/场景卡/首页是公开内容型页面，SEO 与移动端 LCP ≤ 2.5s 需要服务端渲染。
2. **通信拓扑**：浏览器**只与 Next 同源通信**。Next 承担两个角色：
   - RSC/SSR 服务端取数（内网直连后端，公开内容走 ISR 缓存）；
   - **BFF route handler**（`/api/bff/*`）：登录凭据交换、写操作转发、SSE 流式透传。
3. **凭据模型**（连带修订 CSRF 结论）：accessToken/refreshToken 由 BFF 写入 **HttpOnly Cookie**，
   浏览器 JS 全程接触不到 token；BFF 以 `Authorization: Bearer` 转发后端。
   **后端只接受 Header 凭据、永不接受浏览器 Cookie 凭据 → CSRF 面归零**，仍不引入 CSRF token。
   代价：后端必须部署为**仅内网可达**（公网只暴露 Next）。
4. **跨域矩阵**：三环境全部**零 CORS**（dev 也是浏览器→Next 同源）。原 CORS 白名单仅保留为
   后端自测/curl 联调的可选 dev-profile 开关。
5. **SSE 链路**：AI 问答流 `浏览器 → Next route handler（不缓冲透传）→ :8090`，
   响应头约束（`text/event-stream`、`no-cache`、`X-Accel-Buffering: no`）入契约。
6. **向量存储**：按 MVP 决议采 **MySQL 8.4 原生 VECTOR + Spring AI VectorStore**，不引新中间件；
   风险与验证任务登记（维度、适配器可用性在 add-ai-assistant 实施首日验证）。
7. **部署形态**：nginx → Next 容器（唯一公网入口）；Spring 容器仅内网。发布顺序不变（后端先发）。

## 影响面

- `docs/architecture.md`：§0/§2/§3.4/§4/§5/§6 修订（本 change 内完成）。
- `openspec/project.md` 技术栈行、`harness/env.md`、`.env.example`：端口/变量回填。
- 已交付的 Vite SPA 前端包（现为根级 `frontend/`）被本决议**取代**；迁移任务在 tasks.md §3 登记，
  **须另行批准后才动代码**——本文档只改契约，不写实现。
- 待起草的模块 spec（account/guides/ai-assistant/home）全部继承本修订后的 §4 鉴权与 §3 接口契约。

## 非目标

- 不写任何实现代码（Vite→Next 迁移、BFF 落地是 tasks.md §3 的实施项）。
- AI 问答的业务规则（RAG 阈值、兜底、审核分段策略）→ `add-ai-assistant` spec。
- `add-todo-list` 模块与本 MVP 的关系待用户裁决（保留/搁置），本 change 不处置。

## 批准

- [x] 用户已确认（2026-12-24 会话：在 Spec 范围确认中选定"技术栈基座 Spec"并指定 Next.js 栈）

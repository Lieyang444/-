# Proposal: add-project-scaffold

## Why（为什么现在做）

`docs/architecture.md`（已批准）定义了前后端分离方案，但 `src/` 目前只是占位。
没有可运行的两包骨架，后续 `add-todo-list` 的 TDD 任务（1.1 之后）无法执行——
先有能起进程、能报错、能代理的可运行壳，业务测试才有落点。

## What Changes（改什么）

- `src/backend/`：Spring Boot 4.2.1（Java 21）最小应用——`GET /api/v1/health`、统一错误体（`ApiException` + `@RestControllerAdvice` + `traceId`）、Security 链（dev CORS 白名单、health 放行、其余需认证）、`application.yml`（端口 8090、env 变量契约）
- `src/frontend/`：Vite + React 19 + TS 最小应用——dev proxy `/api → :8090`、`api/client.ts`（fetch 封装 + `ApiError`，实现 §3.4 管线骨架）、A1 字典 `copy/{en,zh}.ts`、A5 `track/`、PWA `manifest.webmanifest`
- `scripts/dev.sh`（双进程同起同停）、`scripts/check.sh` 渐进纳入两包检查、`harness/env.md` 端口回填

## 非目标（明确不做什么）

- ❌ 任何业务表/端点（`add-todo-list` 的事）
- ❌ 注册/登录/refresh 实装（auth 随 todo change 的 1.2 落地，本 change 只留 Security 链位置）
- ❌ `deploy/` 目录与镜像（架构 §2 标注随部署 change 落地）
- ❌ service worker 离线策略（PWA 先有 manifest，缓存策略属具体模块 change）

## 影响面

- 受影响 specs/capability：无新增 Requirement（纯工程骨架；错误体形状引用 `docs/architecture.md` §3.4，不新造契约）
- 受影响代码/系统：新增 `src/backend`、`src/frontend` 两包；`scripts/`、`harness/env.md` 更新
- 风险与回滚：全新增文件，无存量风险；回滚 = 删除两包并还原 check.sh/env.md

## 批准

- [x] 用户已确认前后端分离方案并指示搭建（2026-12-24，会话指令）

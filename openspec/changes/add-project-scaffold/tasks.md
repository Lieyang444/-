# Tasks: add-project-scaffold

> 纯骨架类任务多数标 [no-test]（无业务行为；错误体行为由后续 todo change 的接口测试覆盖）。

## 1. 后端（src/backend）

- [ ] 1.1 [no-test] pom.xml（Boot 4.2.1、Java 21、web+security）+ `BackendApplication` + `application.yml`（8090、`SERVER_PORT`/`CORS_ALLOWED_ORIGIN` 契约） — 验证：`mvn -q compile`
- [ ] 1.2 [no-test] `HealthController`（GET /api/v1/health）+ `common/ApiException` + `GlobalExceptionHandler`（5xx 固定文案 + traceId） — 验证：编译 + 起服务 curl 200/401
- [ ] 1.3 [no-test] `SecurityConfig`：stateless、csrf off、dev CORS 白名单、`/api/v1/health`+OPTIONS+`/error` 放行、其余认证、401 JSON — 验证：curl 未带令牌访问受保护路径得 401 `{code:"AUTH_REQUIRED"}`

## 2. 前端（src/frontend）

- [ ] 2.1 [no-test] 工程四件套：package.json（dev/build/typecheck/test）、vite.config.ts（proxy）、tsconfig、index.html — 验证：`npm install` + `npm run build`
- [ ] 2.2 壳层：`main.tsx` + `routes/App.tsx`（health 探活按钮，演示 proxy+错误管线） — 验证：typecheck + build
- [ ] 2.3 [no-test] 契约层骨架：`api/client.ts`（ApiError 结构化）、`copy/{en,zh}.ts`、`lib/copy.ts`、`track/index.ts`（白名单） — 验证：typecheck
- [ ] 2.4 测试基建：`vitest` + `tests/copy.test.ts` 冒烟测试 — 验证：`npm test` 1 passed
- [ ] 2.5 [no-test] `public/manifest.webmanifest` + `index.html` 挂载（A2 最小集，SW 缓后） — 验证：build 产物含 manifest

## 3. 外壳与验证

- [ ] 3.1 [no-test] `scripts/dev.sh`（trap 同停）+ `check.sh` 渐进纳入（pom→mvn compile；node_modules→typecheck+test） — 验证：check.sh 全绿
- [ ] 3.2 [no-test] `harness/env.md` 端口/变量回填 — 验证：文档与 application.yml/vite.config 一致
- [ ] 3.3 冒烟：起后端 curl health=200、未授权=401；`scripts/check.sh` 全绿；git 提交

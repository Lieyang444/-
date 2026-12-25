# Spec Delta: auth（add-auth-pages）

## ADDED Requirements

### Requirement: R10 Auth 页面路由与会话重定向
系统 SHALL 在前端提供两个可深链的同源页面：`GET /login` 与 `GET /register`；两页 SHALL 以 RSC 壳渲染，**首屏 HTML 即含邮箱与密码输入节点**（不得依赖客户端 JS 挂载后才出现表单）。表单提交 SHALL 走既有 `/api/bff/auth/login|register` 通路，凭据一律落在 `at`/`rt` HttpOnly Cookie（BFF 归属不变，见 `specs/bff-credentials`），页面代码 SHALL NOT 读取或存储任何 token 字段。

页面 SHALL 支持 `?next=<path>` 回跳目标，且 SHALL 只接受**同源根相对路径**：值必须以 `/` 开头、第二个字符既非 `/` 也非 `\`，且不含协议方案；不合此形的值（含 `//host`、`/\host`、`https://…`、`javascript:…`、数组多值取首个后仍非法者）SHALL 一律视为无 next 并回落 `/`。查询串内部的 `//`（如 `/foo?x=//evil.com`）不属危险形态，SHALL 原样保留。

会话与页面的相互裁决 SHALL 在服务端（RSC）完成，不依赖客户端二次跳转：已登录访问 `/login` 或 `/register` → 重定向到合法 `next` 或 `/`；未登录访问 `/profile` → 重定向到 `/login?next=/profile`。

浮层形态（`AuthModal`，挂在 hero/ask 等即时转化位）SHALL 与页面**共用同一表单实现**（同一提交、错误码文案与埋点逻辑），系统 SHALL NOT 存在两套并行的 auth 提交实现。

#### Scenario: S10.1 匿名可深链且首屏有表单
- **WHEN** 匿名浏览器 `GET /login?next=/profile`
- **THEN** 返回 200，且未执行任何 JS 前的 HTML 源码中即可找到邮箱输入框与密码输入框（服务端渲染，非客户端挂载产物）；页面文案取 A1 字典（服务端主语言 en，zh 客户端水合）

#### Scenario: S10.2 已登录访问认证页直接跳回
- **WHEN** 持有效会话（`at` 或可刷新的 `rt`）的请求 `GET /login?next=/ask` 或 `GET /register`
- **THEN** 服务端返回重定向到 `/ask`（合法 next）或 `/`（无 next），不渲染表单，不产生新的 token 签发

#### Scenario: S10.3 未登录访问受限页带回跳上下文
- **WHEN** 匿名请求 `GET /profile`
- **THEN** 服务端返回重定向到 `/login?next=/profile`；用户完成登录后 SHALL 落在 `/profile`
- **AND** 该重定向由服务端判定，`/profile` 不再对匿名请求返回 200 空壳

#### Scenario: S10.4 open redirect 拒绝
- **WHEN** `next` 取 `//evil.com`、`/\evil.com`、`https://evil.com/x`、`javascript:alert(1)` 任一
- **THEN** 登录/注册成功或已登录访问时 SHALL 回落 `/`；重定向目标 SHALL 恒为同源以单个 `/` 开头的路径，响应的 `Location` SHALL NOT 出现任何外部主机名或协议方案

#### Scenario: S10.5 表单失败仅按错误码出文案
- **WHEN** 页面提交命中后端 4xx（`INVALID_CREDENTIALS` / `EMAIL_TAKEN` / `VALIDATION_FAILED` / `RATE_LIMITED` 等）
- **THEN** 页面按 `auth.err.<code>` 字典键展示文案，未登记 code 回落 `auth.err.generic`，SHALL NOT 解析或展示后端 `message` 原文；停留在原页且 URL 上的 `next` 保持不变（登录上下文不丢）

#### Scenario: S10.6 浮层与页面单一实现
- **WHEN** 同一用户在 hero 浮层与 `/login` 页面分别完成登录
- **THEN** 两条路径产生的埋点事件名与 Cookie 结果完全一致（`auth_login_success`；`at`/`rt` 属性同 `specs/auth` API 契约要点登记值），且代码中提交逻辑只有一处定义

#### Scenario: S10.7 auth 主链路浏览器回归（不入自动门禁）
- **WHEN** 运行 `frontend/tests/e2e/auth.spec.ts`：以随机邮箱注册 → `/profile` 显示该邮箱 → 登出 → 经 `/login?next=/profile` 深链重新登录 → 跳回 `/profile` → 再登出回落匿名
- **THEN** 全链路各步断言成立；上游不可达时用例按运行时状态 skip 而非假断言
- **裁决：** 该 E2E SHALL NOT 纳入 `scripts/check.sh`（项目纪律：浏览器/E2E 验证不入自动门禁，交用户执行）

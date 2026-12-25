# Spec Delta: auth（add-auth-pages）

## ADDED Requirements

### Requirement: R10 Auth 页面路由与会话重定向
系统 SHALL 在前端提供两个可深链的同源页面：`GET /login` 与 `GET /register`；两页 SHALL 以 RSC 壳渲染，**首屏 HTML 即含邮箱与密码输入节点**（不得依赖客户端 JS 挂载后才出现表单）。表单提交 SHALL 走既有 `/api/bff/auth/login|register` 通路，凭据一律落在 `at`/`rt` HttpOnly Cookie（BFF 归属不变，见 `specs/bff-credentials`），页面代码 SHALL NOT 读取或存储任何 token 字段。

页面 SHALL 支持 `?next=<path>` 回跳目标，且 SHALL 只接受**同源根相对路径**：值必须以 `/` 开头、第二个字符既非 `/` 也非 `\`，且不含协议方案；不合此形的值（含 `//host`、`/\host`、`https://…`、`javascript:…`、数组多值取首个后仍非法者）SHALL 一律视为无 next 并回落 `/`。查询串内部的 `//`（如 `/foo?x=//evil.com`）不属危险形态，SHALL 原样保留。

会话与页面的相互裁决 SHALL 由客户端经 `/api/bff/auth/me` 结算后完成：已登录访问 `/login` 或 `/register` → 跳转到合法 `next` 或 `/`；未登录访问 `/profile` → 跳转到 `/login?next=/profile`。

**裁决落点为客户端，是 Cookie 作用域决定的事实而非选择**：`at` 的 `Path=/api/bff`、`rt` 的 `Path=/api/bff/auth`（`specs/bff-credentials`），浏览器对页面路由不送任何凭据 Cookie，故 RSC 服务端**看不到会话**，任何服务端判定都只会恒得"匿名"。放宽 `Path` 属安全契约变更，须另立 change 改 `specs/bff-credentials`。两条硬约束记录在 `changes/add-auth-pages/design.md`：其一，服务端看不到凭据；其二，即便看得到也不得在 RSC 内用 `rt` 刷新——RSC 不能写 Set-Cookie，刷新出的新 `rt` 无法落盘，旧 `rt` 再到达即命中 S3.2 家族吊销。

因此：会话判定与凭据轮换 SHALL 走同一条 BFF 通路（`fetchMe()`），SHALL NOT 存在第二条判定路径；`next` 的白名单收敛 SHALL 仍在服务端完成（早于任何跳转），客户端只接收已收敛过的值。

浮层形态（`AuthModal`，挂在 hero/ask 等即时转化位）SHALL 与页面**共用同一表单实现**（同一提交、错误码文案与埋点逻辑），系统 SHALL NOT 存在两套并行的 auth 提交实现。

#### Scenario: S10.1 匿名可深链且首屏有表单
- **WHEN** 匿名浏览器 `GET /login?next=/profile`
- **THEN** 返回 200，且未执行任何 JS 前的 HTML 源码中即可找到邮箱输入框与密码输入框（服务端渲染，非客户端挂载产物）；页面文案取 A1 字典（服务端主语言 en，zh 客户端水合）

#### Scenario: S10.2 已登录访问认证页被跳回
- **WHEN** 持有效会话（`at`，或 `at` 已死但 `rt` 可刷新）的浏览器打开 `/login?next=/ask` 或 `/register`
- **THEN** 页面挂载后经 `/api/bff/auth/me` 结算，命中会话即跳转到 `/ask`（合法 next）或 `/`（无 next），不停留在认证页
- **AND** 该结算 SHALL 复用 BFF `/api/bff/auth/me` 的单飞刷新通路（`at` 死则刷新并落双 Cookie），SHALL NOT 在服务端另行消费 `rt`；跳转过程不产生额外的 token 签发
- **AND** 允许观察到"表单先出帧、随后被跳走"（凭据不到达页面路由，服务端无从提前判定，见本 Requirement 裁决落点段）

#### Scenario: S10.3 未登录访问受限页带回跳上下文
- **WHEN** 匿名浏览器打开 `/profile`
- **THEN** 页面挂载后经 `/api/bff/auth/me` 结算为未登录，跳转到 `/login?next=/profile`；用户完成登录后 SHALL 落在 `/profile`
- **AND** 该跳转 SHALL 由客户端发起（`/profile` 对匿名请求仍返回 200，凭据不到达页面路由，服务端无从判定）；档案数据本身 SHALL NOT 因页面可匿名加载而泄露任何用户内容

#### Scenario: S10.4 open redirect 拒绝
- **WHEN** `next` 取 `//evil.com`、`/\evil.com`、`https://evil.com/x`、`javascript:alert(1)` 任一
- **THEN** 该值 SHALL 判为无 next，登录/注册成功或已登录结算后的跳转目标 SHALL 回落 `/`；任何跳转（`router.replace`）的目标 SHALL 恒为同源、以单个 `/` 开头的路径
- **AND** 收敛 SHALL 发生在 `next` 进入任何跳转之前（`lib/next.ts` 纯函数 + 页面唯一入口），代码 SHALL NOT 存在绕过 `safeNext` 直接使用 `searchParams.next` 的跳转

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

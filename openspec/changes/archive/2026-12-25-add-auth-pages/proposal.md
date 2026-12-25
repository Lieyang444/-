# Proposal: add-auth-pages

## Why（为什么现在做）

后端 auth 与前端 BFF 的联通**已达成并有实测证据**（2026-12-25 活体冒烟 10 项全绿，见 `specs/auth/spec.md` API 契约要点末行）：register/login/refresh/logout/me + trip-profile 全链路走 `:3000/api/bff/*`，Cookie 归属、401→单飞刷新→重放、错误封套回传均按 `specs/auth` + `specs/bff-credentials` 生效。

难受的是**入口形态**：登录/注册目前只是挂在 `AccountWidget` 里的浮层（`components/AuthModal.tsx`），没有任何 URL。由此产生四类实际故障面：

1. **无法深链**：邮件/分享/外部回流/浏览器后退都指不到"登录"这件事；用户被 401 打断后，刷新页面浮层就消失，登录上下文丢失。
2. **首屏不渲染表单**：`AuthModal` 是 `"use client"` + `useState` 挂载，SSR 输出里没有表单节点（`AccountWidget` 在 `loaded` 前直接 `return null`），慢网下用户看到的是空白而不是登录框。
3. **`/profile` 没有服务端会话语义**：未登录访问 `/profile` 时，页面壳照样 200 返回，再由客户端 `fetchMe()` 拿到 401 才显示登录浮层——浏览器历史里留下一个"看起来已授权"的记录。
4. **auth 主链路零浏览器回归**：`frontend/tests/e2e/` 只有 `homepage-hero.spec.ts`；注册→登录→会话恢复→登出 这条最核心的路径完全靠手工。

## What Changes（改什么）

- 新增 `app/login/page.tsx` 与 `app/register/page.tsx`：**RSC 壳**（服务端读会话）+ 客户端表单；首屏 HTML 即含表单节点。
- 表单实现**单一化**：把 `AuthModal` 的字段/提交/错误码文案/埋点抽成 `components/AuthForm.tsx`，浮层与页面都渲染它——不允许出现两套 auth 提交逻辑（浮层保留，见「非目标」）。
- **redirect-back**：`/login?next=/profile` 登录后回原页。`next` 只接受同源根相对路径（必须以单个 `/` 开头，拒绝 `//host`、`/\host`、绝对 URL 与空值），非法即回落 `/`。
- **会话-页面相互裁决**（实现期更正，2026-12-25）：**由客户端经 BFF 结算后跳转**，不在 RSC 里判定——
  - 已登录访问 `/login`、`/register` → 表单挂载即 `fetchMe()`，命中会话则 `replace(next 合法值 ?? "/")`；
  - 未登录访问 `/profile` → `replace("/login?next=/profile")`。
  - **为什么不在服务端判**：`at` 的 `Path=/api/bff`、`rt` 的 `Path=/api/bff/auth`（`specs/bff-credentials`
    已归档契约），浏览器对 `/login`·`/profile` 这类页面路由**不送任何 Cookie**——实测：同一 jar
    打 `/api/bff/auth/me` 送出 `rt`+`at`，打 `/profile` 时请求里连 `Cookie:` 头都没有。
    RSC 因此**看不到会话**。要做到真·服务端 307，必须先放宽 Cookie `Path`，那是安全相关的契约变更，
    须另立 change 改 `specs/bff-credentials`，不在本次范围内夹带。裁决记录见 `design.md`。
- 入口改指 URL：`AccountWidget` 未登录态由"两个按钮挂浮层"改为 `<Link href="/login">` / `<Link href="/register?next=…">`；`HeroCta`、`AskPanel` 的即时转化浮层**保留**（同一 `AuthForm`）。
- 新增 `frontend/tests/e2e/auth.spec.ts`：注册（随机邮箱）→ 登出 → 重新登录 → `/profile` 显示该邮箱 → 登出回落匿名 → `/profile` 未登录跳 `/login?next=/profile`。**按项目纪律不入 `scripts/check.sh`**，交用户手动跑。

## 非目标（明确不做什么）

- **不做**改密、邮箱验证、找回密码、第三方登录 —— 属 `add-account-security`（已同日提案，两份不合并）。
- **不删** `AuthModal` 浮层：Hero/Ask 的即时转化场景要它；本次只把表单实现收敛成一份。
- 不新增 `CSRF` token 体系（现有防线是 `SameSite=Lax` + 写门 `x-bff-client`，见 `specs/bff-credentials`），不引入 middleware 全局鉴权。
- 不改后端任何端点/状态码/响应体；不改 BFF 转发内核（`server/bff.ts` 零改动）。
- 不做 i18n 新语言，仅按 A1 键集锁同步 `copy/en.ts` 与 `copy/zh.ts`（新增键两边必须同名同数）。

## 影响面

- 受影响 specs/capability：`specs/auth`（ADDED 一条 Requirement：Auth 页面路由与重定向）。**号位预留**：本 change 占 **R10**，把 R11/R12 让给 `add-account-security`（改密 / 邮箱验证），避免两份提案归档时撞号。
- 受影响代码：新增 `frontend/src/app/login/page.tsx`、`app/register/page.tsx`、`components/AuthForm.tsx`、`frontend/tests/e2e/auth.spec.ts`；改动 `components/AuthModal.tsx`（变薄壳）、`components/AccountWidget.tsx`、`app/profile/page.tsx`、`lib/copy/{en,zh}.ts`。**后端零改动**；`lib/api.ts`、`lib/session.ts`、`server/bff.ts` 零改动。
- 推进顺序：按 `changes/README.md`「一次只推进一个 change」，本 change 先批先做，`add-account-security` 待其归档后进入 apply。
- 风险与回滚：
  - **open redirect**（最高风险）→ `next` 白名单校验写成纯函数 `safeNext()` 并单测覆盖 `//evil.com`、`/\evil.com`、`https://evil.com`、`/foo?x=//evil` 四类；回滚 = 去掉页面路由，浮层路径未断，用户无感退回。
  - `/profile` 改服务端跳转后，若有测试依赖"未登录 200 空壳"会转红 → 先 grep 定位再一并改。
  - E2E 依赖活体后端 + 可注册邮箱 → 用例内随机邮箱 + 上游不可达时 `testInfo.skip`，不做假断言（沿用 `homepage-hero.spec.ts` 已登记的取数现实）。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

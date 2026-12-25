# Tasks: add-auth-pages

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。

## 1. 表单收敛（先不改行为，只去重）

- [ ] 1.1 抽 `frontend/src/components/AuthForm.tsx`：把 `AuthModal.tsx:28-50` 的 submit/错误码/埋点整体搬入，props 收 `{mode, onDone?}` — 验证：`npm run typecheck` 0 错、`npm test` 仍 74/74（浮层渲染断言不破）
- [ ] 1.2 `AuthModal.tsx` 改为薄壳（遮罩 + 标题 + `<AuthForm>`），`HeroCta.tsx:31`、`AskPanel.tsx:231`、`AccountWidget.tsx:56` 三个挂载点不改调用签名 — 验证：`grep -rn "AuthModal" frontend/src` 三处引用零编译错误 + typecheck
- [ ] 1.3 `AuthForm` 新增 `defaultMode` 切换链接由 `<button>` 改 `<Link>`（页面态需真实 URL；浮层态保留按钮切换） — 验证：vitest 新增一条"页面态渲染两个链接、浮层态渲染切换按钮"

## 2. safeNext（安全前置，必须先绿）

- [ ] 2.1 新增 `frontend/src/lib/next.ts` 纯函数 `safeNext(raw: string | string[] | undefined): string | null` — 验证：新建 `frontend/tests/next.test.ts` 先写红，覆盖 `/profile`→`/profile`、`//evil.com`→null、`/\evil.com`→null、`https://evil.com`→null、`javascript:alert(1)`→null、`/foo?x=//evil.com`→`/foo?x=//evil.com`（query 内不判危险）、数组取首个
- [ ] 2.2 `safeNext` 只允许 `/` 开头且第二字符非 `/` 且非 `\` — 验证：2.1 全部转绿

## 3. 页面路由与服务端会话裁决

- [ ] 3.1 `app/login/page.tsx`：`searchParams.next` → `safeNext`；服务端 `fetchMe()`（RSC 直读 BFF 上游 Cookie 路径）已登录 → `redirect(safe ?? "/")` — 验证：`curl -i :3000/login` 匿名 200 且 HTML 内含 `id="auth-email"`；带 `at` Cookie 时 307 → `/`
- [ ] 3.2 `app/register/page.tsx` 同上，已登录 307；页面标题/说明文案走 A1 字典 — 验证：同上 + `copy` 键集锁测试绿
- [ ] 3.3 `app/profile/page.tsx` 加服务端 `fetchMe()` 空判定 → `redirect("/login?next=/profile")`；保留 `force-dynamic` — 验证：匿名 `curl -i :3000/profile` 出现 `location: /login?next=/profile`，不再 200 空壳
- [ ] 3.4 页面态提交成功后 `router.replace(safe ?? "/")` + 触发 `AccountWidget` 会话刷新（沿用现有 `reload` 通路，不新增全局状态） — 验证：typecheck + vitest
- [ ] 3.5 `AccountWidget` 未登录态两个按钮改 `<Link href="/login">` / `<Link href="/register">`，`auth.signIn/auth.signUp` 字典键复用 — 验证：vitest 首页渲染断言 + 手点

## 4. 字典与埋点

- [ ] 4.1 `copy/en.ts`、`copy/zh.ts` 同步新增页面所需键（标题/副标题/互相跳转文案/改密入口占位不做） — 验证：`frontend/tests/copy.test.ts` 键集锁绿（两边键集必须完全一致）
- [ ] 4.2 埋点沿用 `auth_login_success` / `auth_login_fail` / `auth_register` / `auth_logout` 既有 5 事件（A5 登记），**不新增事件名** — 验证：`lib/track.ts` 事件白名单零改动 + specs/auth A5 行无需修改 [no-test：本轮有意不加事件，无新行为可断言]

## 9. 收尾

- [ ] 9.1 新增 `frontend/tests/e2e/auth.spec.ts`（Playwright，桌面 viewport）：随机邮箱注册 → `/profile` 见邮箱 → 登出 → `/login?next=/profile` 深链重登 → 跳回 `/profile` → 登出回落匿名 — 验证：`npx playwright test --list` 可列出；**本项不入 `scripts/check.sh`（项目纪律：浏览器/E2E 验证不入自动门禁，交用户执行）**
- [ ] 9.2 `scripts/check.sh` 全绿（结构合规 + `mvn -q -B test` + `tsc --noEmit` + `vitest`；后端段需本机 MySQL :3306 在跑）
- [ ] 9.3 三方对照：`specs/auth` R10 ↔ `app/{login,register,profile}/page.tsx` ↔ `lib/next.ts` 逐条核对 Requirement/Scenario 可指到实现
- [ ] 9.4 按 `skills/requesting-code-review/` 自检 diff
- [ ] 9.5 归档：delta 合入 `openspec/specs/auth/spec.md`（ADDED 追加为 R10），目录移入 `changes/archive/YYYY-MM-DD-add-auth-pages/`，同步 `changes/README.md` 与 `specs/README.md` 索引

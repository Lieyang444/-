# Tasks: add-auth-pages

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。

## 1. 表单收敛（先不改行为，只去重）

- [x] 1.1 抽 `frontend/src/components/AuthForm.tsx`：把 `AuthModal.tsx:28-50` 的 submit/错误码/埋点整体搬入，props 收 `{mode, onDone?}` — 验证 2026-12-25：`npm run typecheck` 0 错、`vitest` 79/79（浮层渲染断言不破）。实际 props 为 `{initialMode, onDone?, redirectTo, resumeTo, links, nextForSwitch}`——多出的四项是 3.x 页面态所需，一次定形避免二次改签名
- [x] 1.2 `AuthModal.tsx` 改为薄壳（遮罩 + 标题 + `<AuthForm>`），`HeroCta.tsx:31`、`AskPanel.tsx:231`、`AccountWidget.tsx:56` 三个挂载点不改调用签名 — 验证 2026-12-25：`export type { AuthMode }` 保持三个挂载点签名不变，typecheck 0 错；`AccountWidget` 因 3.5 改为链接（唯一签名消费方，`AuthModal` 引用已移除），`HeroCta`/`AskPanel` 两处零改动
- [x] 1.3 `AuthForm` 新增 `defaultMode` 切换链接由 `<button>` 改 `<Link>`（页面态需真实 URL；浮层态保留按钮切换） — 验证 2026-12-25：`links` 为真走 `<Link>`、为假（浮层默认）走 `<button>`；**偏差登记**：本项原写"vitest 新增一条渲染断言"未做——vitest 门禁只收 `tests/**/*.test.ts` 且 tsconfig `jsx: preserve`，加 React 渲染用例需先改共享 vitest 配置与 JSX 转换，超出"表单去重"范围。改由活体 curl（`/register?next=/ask` 首屏含 `href="/login?next=%2Fask"`）+ E2E WT-AUTH-01/07 覆盖；浮层态是纯客户端渲染，本就不在 vitest 覆盖面内

## 2. safeNext（安全前置，必须先绿）

- [x] 2.1 新增 `frontend/src/lib/next.ts` 纯函数 `safeNext(raw: string | string[] | undefined): string | null` — 验证 2026-12-25：`tests/next.test.ts` 5 例先红后绿，覆盖 `/profile`、`/foo?x=//evil.com`（query 内不判危险）、`//evil.com`/`/\evil.com`/`https://evil.com/x`/`javascript:alert(1)`/`evil.com/profile` 全部拒绝、`/%5Cevil.com` 放行、数组取首个
- [x] 2.2 `safeNext` 只允许 `/` 开头且第二字符非 `/` 且非 `\` — 验证：2.1 全绿；另加长度 ≤2048 与控制字符（CR/LF/NUL）整段拒绝，理由记 `design.md`「`safeNext` 的边界」

## 3. 页面路由与会话裁决（实现期更正：裁决在客户端结算）

> 更正记录（2026-12-25）：本组原写"服务端 `fetchMe()` 判定 + `redirect()`"。curl 取证推翻 ——
> `at` `Path=/api/bff`、`rt` `Path=/api/bff/auth`，浏览器访问 `/login`、`/profile` 时**连 `Cookie:` 头都不发**，
> RSC 恒得"匿名"，服务端判定不可能成立（详见 `design.md` 首节）。以下 3.1/3.3 已按事实改写；
> 实现期一度落地的 `src/server/session.ts` 与其 7 例单测已删除，代码里不留第二条假判定路径。

- [x] 3.1 `app/login/page.tsx`：`await searchParams` → `safeNext` 收敛出 `target`（非法即 `/`）；页面**不做会话判定**，把 `target` 同时交给表单的 `redirectTo` 与 `resumeTo` — 验证 2026-12-25（活体 :3000）：匿名 `/login?next=/profile` → `200`、无 `location:`、HTML 内含 `id="auth-email"` 与 `id="auth-password"`、响应体零命中 `accessToken|refreshToken`
- [x] 3.2 `app/register/page.tsx` 同 3.1（页面不判会话，`resumeTo` 恒为收敛后的 `target`）；页面标题/说明文案走 A1 字典 — 验证 2026-12-25：匿名 `/register?next=/ask` → `200` 且互跳链接为 `href="/login?next=%2Fask"`；四种非法 `next`（`//evil`、`/\evil`、`https://evil/x`、`javascript:`）均 `200` 无 `location:`，而 DOM 里的互跳链接 `next` 恒为 `%2F`（收敛在服务端完成）
- [x] 3.3 `components/ProfileForm.tsx`：挂载时 `fetchMe()` 返回 `null` → `router.replace("/login?next=/profile")`；非 401 的取数失败不跳转（保留 `profile.needAuth` 文案过渡） — 验证 2026-12-25：`/profile` 对匿名请求仍 `200`（凭据不到达页面路由，服务端无法判定）；浏览器实测跳转与登录后落回 `/profile` 属 WT-AUTH-02/09，交用户执行
- [x] 3.4 页面态提交成功后 `router.replace(safe ?? "/")` + 触发 `AccountWidget` 会话刷新（沿用现有 `reload` 通路，不新增全局状态） — 验证 2026-12-25：typecheck 0 错 + vitest 79/79；`AccountWidget` 的 me 现查通路未改（挂件自身 `useEffect` 首屏即查，页面跳转后重挂载自然重查）
- [x] 3.5 `AccountWidget` 未登录态两个按钮改 `<Link href="/login">` / `<Link href="/register">`，`auth.signIn/auth.signUp` 字典键复用 — 验证 2026-12-25：`tests/account.test.ts` 7 例绿 + typecheck；真实点击属 WT-AUTH-08（断言登出后可见 `link "Sign in"`）

## 4. 字典与埋点

- [x] 4.1 `copy/en.ts`、`copy/zh.ts` 同步新增页面所需键（标题/副标题/互相跳转文案/改密入口占位不做） — 验证 2026-12-25：新增 `auth.loginSubtitle`、`auth.registerSubtitle` 两键（各语言一条），`tests/copy.test.ts` 键集锁 3 例绿（两边键集完全一致）
- [x] 4.2 埋点沿用 `auth_login_success` / `auth_login_fail` / `auth_register` / `auth_logout` 既有 5 事件（A5 登记），**不新增事件名** — 验证：`lib/track.ts` 事件白名单零改动 + specs/auth A5 行无需修改 [no-test：本轮有意不加事件，无新行为可断言]

## 9. 收尾

- [x] 9.1 新增 `frontend/tests/e2e/auth.spec.ts`（Playwright，桌面 viewport）：随机邮箱注册 → `/profile` 见邮箱 → 登出 → `/login?next=/profile` 深链重登 → 跳回 `/profile` → 登出回落匿名 — 验证 2026-12-25：`npx playwright test --list` → `Total: 46 tests in 2 files`（本文件 9 例 WT-AUTH-01…09 × desktop/mobile）。实现期随裁决更正改了 3 处断言：WT-AUTH-02 改为等 URL 变化（跳转在客户端）、WT-AUTH-06 允许"表单先出帧"、WT-AUTH-07 重写为"已登录时非法 next 落 `/` + 匿名时 DOM 内可见 `next` 参数恒为 `/`"（原始 query 会被 RSC payload 回显，故不断言整页 HTML）。**实际浏览器运行不入 `scripts/check.sh`（项目纪律：浏览器/E2E 验证不入自动门禁），交用户执行**：需 `scripts/dev.sh` + 本机 MySQL
  - 实际浏览器运行（2026-12-25）：`npx playwright test tests/e2e/auth.spec.ts` → **18/18 绿**（9 例 × desktop/mobile）。真实点击顺带抓到三个只有浏览器才暴露的前端缺陷，均已修：
    ① **假登出** — `apiFetch` 按"有没有 body"挂 `x-bff-client`，而无 body 的 POST `logout` 因此被 BFF 写门 403 挡下且不清 Cookie，挂件 `finally` 却照样把 UI 切成未登录（改：按**方法**挂头 + 登出失败回读会话，口径见 `specs/bff-credentials/spec.md` 写门场景与 `frontend/tests/api.test.ts`）；
    ② **刊名吞点击** — `.wordmark`（147px 展示字 + `line-height: .92`）的行内文本盒向上溢出约 40px，盖住 `.mastRow` 下半部：宽屏上点"退出登录"的真实鼠标 target 是那个 `<h1>`，POST 根本不发出（窄屏字号小、不重叠，故只有 desktop 项目红）。改：`.wordmark` 补 `pointer-events: none`，与 `.watermark` 同一条装饰纪律；
    ③ **浮层被装饰压住** — `AuthModal` 的 `zIndex: 50` 被祖先 `.coverInner{position:relative;z-index:1}` 关进层叠上下文，首页跑马灯 `.ticker`（同 z-index，DOM 在后）整片盖在 dialog 上并接管 Close 的命中测试（`WT-HOME-08` 点击超时）。改：dialog 走 `createPortal(…, document.body)`，脱离祖先层叠上下文。
    测试侧教训（写进 `auth.spec.ts` 文件头，别再改回去）：`fullyParallel` 会把同文件用例拆到不同 worker，自建 context 只在 worker 内可见 → 整文件 `mode: "serial"` + 邮箱带 `workerIndex`；交互前必须过水合门；dev 下 Next 调试徽标自带 `role="alert"`，错误断言要限定 `form [role="alert"]`。
- [x] 9.2 `scripts/check.sh` 全绿（结构合规 + `mvn -q -B test` + `tsc --noEmit` + `vitest`；后端段需本机 MySQL :3306 在跑） — 验证 2026-12-25：`RESULT: PASS`（backend mvn test／frontend tsc／frontend vitest 全 [ok]，62s）；随后收尾小改（AuthModal 关闭按钮去多余 `preventDefault`、design.md 措辞）后复跑 `typecheck` 0 错 + `vitest` 79/79；浏览器运行抓到 ①②③ 后的更正复跑：`sh scripts/check.sh` → `RESULT: PASS`（backend `mvn test`／`tsc --noEmit`／`vitest` 85/85 全 [ok]，62s）
- [x] 9.3 三方对照：`specs/auth` R10 ↔ `app/{login,register,profile}` ↔ `lib/next.ts` — 逐条可指到实现：R10 首段（深链 + SSR 表单 + token 不入页面）→ `app/login/page.tsx`·`app/register/page.tsx`·`AuthPageShell.tsx` + WT-AUTH-01；`next` 白名单 → `lib/next.ts`（唯一入口，两页各一次调用）+ `tests/next.test.ts`；客户端裁决 → `AuthForm` 的 `resumeTo` effect·`ProfileForm` 的 `fetchMe()` 分支 + WT-AUTH-02/06；单一实现 → `AuthModal` 薄壳渲染 `AuthForm` + WT-AUTH-01/07；S10.5 → `errCopyKey` 且失败不跳转（URL 上 `next` 不变）+ WT-AUTH-03
- [x] 9.4 按 `skills/requesting-code-review/` 自检 diff — 范围（仅 auth 页面/表单/字典/E2E，后端与迁移零改动）、安全（无新密钥面、open redirect 收敛在服务端、`token` 不进页面）、命名（沿用仓库既有 auth 术语与 `AuthModal`/`AuthForm` 词根）均过；**遗留（不阻塞归档）**：3.3/3.1 的客户端跳转无 vitest 覆盖（需 React 渲染 harness，见 1.3 偏差登记），由 E2E 承担；Cookie `Path` 放宽与否属后续 change
- [x] 9.5 归档：delta 合入 `openspec/specs/auth/spec.md`（ADDED 追加为 R10），目录移入 `changes/archive/YYYY-MM-DD-add-auth-pages/`，同步 `changes/README.md` 与 `specs/README.md` 索引 — 验证 2026-12-25：R10（S10.1–S10.7）落 `specs/auth/spec.md:216` 起（置于 R9 之后、"数据结构与契约"之前），正文内 design.md 引用改指归档路径；`changes/README.md` 进行中摘除本项并重排 apply 顺序（`add-account-security` → `add-todo-list`）+ 登记"Cookie `Path` 是否放宽"为后续项；`specs/README.md` auth 行改 `2026-12-25`、草案对照行改 `R1–R10`

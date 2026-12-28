# Tasks: polish-profile-page-ux

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 验证一律走轻量手段（`harness/guardrails.md`：不自动跑浏览器 E2E）。

## 1. 词典与纯函数（可测层）

- [x] 1.1 `copy/{en,zh}.ts` 增 5 键：`form.retry`、`form.err.required`、`profile.unavailable`、
      `profile.noClearHint`、`profile.entryDateHint` — 验证：`npx vitest run tests/copy.test.ts`（zh/en 键集全等）✅
- [x] 1.2 `lib/userModule.ts` 增 `publicProfileFieldErrors(patch) → {field: CopyKey}`（昵称 1–40、简介 ≤300、
      头像 URL 空或 `https://` 且 ≤500、标签 ≤10，复用既有 `isValid*`）— 验证：`tests/user-module.test.ts`
      先写失败用例（全空/超长/坏 URL/满 10 个标签四种输入）再实现 ✅
- [x] 1.3 `lib/userModule.ts` 增 `fieldErrorCopyKey(code?) → CopyKey`（`CITY_UNKNOWN` 用专用键，
      其余 `form.err.field`）— 验证：`tests/user-module.test.ts` 用例覆盖三种输入 ✅

## 2. 状态与文案（表单层）

- [x] 2.1 `ProfileForm`：locale 首帧改 `FALLBACK`、挂载后 `detectLocale()` 升级；`fetchMe`/GET 按
      401＝未登录（登录链接）／其余＝不可用（`profile.unavailable` + `form.retry` 重试）分支 —
      验证：`npm run typecheck` ✅
- [x] 2.2 `PublicProfileForm`：同一套三态分支，用回 `profilePublic.unavailable` + `form.retry`（消除死键）—
      验证：`npm run typecheck` ✅
- [x] 2.3 两表单字段级错误：本地校验走 1.2 的映射、后端 `fieldErrors` 走 1.3 的映射，渲染字段下方文案 +
      `aria-invalid` + `aria-describedby`；顶层 `auth.err.VALIDATION_FAILED` 仅在确有字段被标出时出现 —
      验证：`npm run typecheck` ✅（`grep -c aria-invalid` → `ProfileForm.tsx` 4 处、`PublicProfileForm.tsx` 3 处）
- [x] 2.4 `PublicProfileForm` 输入加 `maxLength`（`MAX_NICKNAME`/`MAX_BIO`/`MAX_AVATAR_URL`）—
      验证：`npm run typecheck` ✅

## 3. 假清空与样式统一

- [x] 3.1 `ProfileForm`：`hasValue` 时把占位 `—` 置 `disabled`（不隐藏，选项数恒定），表单内常驻
      `profile.noClearHint`；`entryDate` 加常驻 `profile.entryDateHint`（`aria-describedby`，
      不用原生 `min/max` 以免校验气泡绕过 A1）— 验证：`npm run typecheck` ✅
- [x] 3.2 [no-test：纯样式] `ProfileForm` 弃内联 `style`，改用 `UserModule.module.css`
      （`section`/`title`/`subtitle`/`grid`/`row`/`label`/`input`/`select`/`button`/`alert`/`status`/`muted`/`hint`）；
      `page.tsx` 提供页面级 `<main className={styles.page}>` 包住两个 `<section aria-labelledby>` —
      验证：`npm run typecheck` + `sh scripts/check.sh` ✅
- [x] 3.3 [no-test：纯样式] 新增 `.page`（含 `.page > .section` 收敛首卡上边距）与 `.hint`/`.select`；
      `.page` 用 class 选择器压过 `globals.css` 的 `main{max-width:40rem}` — 验证：`sh scripts/check.sh` ✅

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿（`RESULT: PASS`：`mvn test`、`tsc --noEmit`、`vitest`；另跑 `npm run build` 确认 `/profile` 编译）
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff（`next build` 顺带改写的 `frontend/next-env.d.ts` 不属本 change，已 `git restore`）
- [x] 9.3 归档（2026-12-28 用户「apply」）：delta 的 MODIFIED R4 整块替换合入 `specs/users/spec.md`
      （`git diff` 为 10 增 0 删：三段新条款 + S4.3，S4.1/S4.2 逐字未动），目录移入
      `archive/2026-12-28-polish-profile-page-ux/`；`openspec/changes/README.md` 与
      `openspec/specs/README.md` 的 users 行同轮登记

# Proposal: polish-profile-page-ux

## Why（为什么现在做）

`/profile`（个人中心 = 行程档案 + 个人资料）代码走查查出 5 项已成事实的缺陷，其中第 1 项是自家红线回归：

1. **水合失配**：`ProfileForm.tsx` 用 `useState(detectLocale)`，服务端首帧恒 `en`、中文浏览器客户端首帧 `zh`
   → 文案对不上，React 重建子树，`copy.ts:6-11` 记着这正是当年"zh 浏览器登录按钮点不动"的成因，
   `specs/users` R4 也明文要求"locale 首帧恒 `FALLBACK`、挂载后再升级"。同页 `PublicProfileForm` 写法正确，
   说明这是漏改而非口径。
2. **不可用被说成未登录**：`profilePublic.empty` / `profilePublic.unavailable` 是死键（全仓零引用）；
   上游 5xx 或网络抖动时两个表单都落到"登录后查看个人资料 / 登录后即可编辑行程档案"，
   已登录用户被告知去登录，且没有重试出口——与 R4"后端不可用或空态时显示词典提示"的语义相悖。
3. **"请检查标出的字段"却什么都没标**：`auth.err.VALIDATION_FAILED` 承诺"标出的字段"，但表单只做整体提示，
   无字段级文案、无 `aria-invalid`；`ProfileForm` 的 `FIELD_CODE_KEYS` 只映射 `CITY_UNKNOWN`，
   `entryDate`/`docType`/`paymentSetupStatus` 的 `fieldErrors` 全部落到那句空话。
4. **`—` 是假清空**：`auth` S6.3 定死"显式 null 不触碰该列"（MVP 无清空产品语义，后端不动），
   但下拉仍把 `—` 当可选项摆着——用户选 `—` 保存后旧值原样复活，且界面无任何说明。
5. **一页两套设计系统**：行程档案裸用全局 `main`（40rem、原生控件、内联 `style`），个人资料是 68rem 卡片
   （`UserModule.module.css`）→ 宽度/底色/字体/标题层级/按钮圆角全对不齐，且 `<main>` 只包住前半页，
   跳主区只能跳到半页。

## What Changes（改什么）

- 中文浏览器进 `/profile`：标签不再闪英文、表单不再丢事件（首帧 `FALLBACK`，挂载后升级）。
- 上游故障时页面说"暂时无法加载行程档案 / 个人资料"并给**重试**按钮；只有真未登录才提示登录，并给登录链接。
- 校验错误落到**具体字段**：字段下方出词典文案、控件带 `aria-invalid`；昵称/简介/头像 URL 直接带
  `maxLength`（40/300/500，与后端同口径），入境日期常驻显示可填窗口提示。
- 行程档案里**已有值的下拉不再提供可选的 `—`**（不可选而非隐藏，保持选项数量稳定），并在表单内常驻说明
  "已填过的项暂不支持清空"。
- 两个表单共用一套样式（`UserModule.module.css`），页面级 `<main>` 包住两个 `<section aria-labelledby>`。

## 非目标（明确不做什么）

- **不动后端**：`trip_profiles` 四列的"显式 null 不触碰"是 `auth` S6.3 已生效契约，本次只在 UI 上取消假清空承诺。
- 不加 `/profile` 页面 `metadata` 标题与"个人中心"总标题文案（需先定标题口径与账户挂件入口文字，另案）。
- 不动兴趣标签的 `fieldset/legend` 分组语义、头像预览逐字符发请求、`.eyebrow` 对比度、`updatedAt` 展示、
  `track` 埋点补齐——同批走查发现项，待本 change 落地后逐条另立。
- 不改 `users` R1–R3 契约、BFF 路由、通知/私信两页。

## 影响面

- 受影响 specs/capability：`specs/users`（仅 R4 前端呈现条款 MODIFIED + 新增 Scenario S4.3；R1–R3 不动）。
- 受影响代码/系统：`frontend/src/app/profile/page.tsx`、`frontend/src/components/ProfileForm.tsx`、
  `frontend/src/components/PublicProfileForm.tsx`、`frontend/src/components/UserModule.module.css`、
  `frontend/src/lib/userModule.ts`（新增两个纯函数）、`frontend/src/lib/copy/{en,zh}.ts`（新增 5 键）；
  后端 / 数据库 / BFF 零改动。
- 风险与回滚：纯前端展示层，风险集中在水合与状态分支——用 `typecheck` + `vitest`（纯函数单测）+ `check.sh`
  守门，浏览器 E2E 按 `harness/guardrails.md` 不自动跑；回滚即 revert 本 change 的前端提交，词典新增键为
  纯增量（无键删除，回滚不产生缺键）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-28 用户指令"按照你的建议进行修复"，
      范围＝走查报告结论段所列 5 项硬伤）

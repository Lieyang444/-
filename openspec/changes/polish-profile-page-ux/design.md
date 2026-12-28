# Design: polish-profile-page-ux

## 方案概述

只改前端展示层：①`ProfileForm` 回到全站 A1 水合纪律（首帧 `FALLBACK` → 挂载后升级）；②两表单的状态机从
"布尔 `signedIn` 一栏扛三种事实"改为 `loading | anonymous | unavailable | ready` 四态，把"未登录"和"加载不出来"
分词 Saying；③校验从"顶层一句 `VALIDATION_FAILED`"改为字段级：本地校验与后端 `fieldErrors` 都归一到
`{field: CopyKey}` 映射，由同一渲染路径出字段下方文案 + `aria-invalid`；④假清空用"占位项 disabled"取消；
⑤两表单统一到 `UserModule.module.css`，页面级 `<main>` 由 `page.tsx` 提供。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| 假清空＝占位 `—` 置 `disabled` | 隐藏 `—` / 改后端支持清空 | 隐藏会让"已有值"和"未填"两种状态下拉宽度与选项数跳变；改后端违背 `auth` S6.3 已生效契约（显式 null 不触碰），需另立后端 change。`disabled` 保留视觉恒定的同时移除可操作假象，配合 `profile.noClearHint` 把边界说清 |
| 日期窗口用常驻提示文案，不加 `min`/`max` | `<input type="date" min max>` | `min/max` 会触发浏览器原生约束校验气泡，那是**浏览器词典**的文案，绕过 A1"文案由 `copy/{en,zh}.ts` 单源"，且会静默挡掉提交、让后端 `fieldErrors` 永不可达。提示常驻 + 后端字段错映射到 `form.err.field`，口径单一 |
| 校验归一成 `publicProfileFieldErrors` / `fieldErrorCopyKey` 纯函数放 `lib/userModule.ts` | 在组件里各写一段 | 本仓无组件渲染测试设施（无 `@testing-library/react`），纯函数是唯一能被 `vitest` 守住的分叉点；`lib/userModule.ts` 本就是"个人中心前端 DTO/纯函数/BFF 路径单源" |
| 页面级 `<main>` 放 `page.tsx`，两个表单降为 `<section aria-labelledby>` | 保持 `ProfileForm` 自带 `<main>` | 现状 `<main>` 只包住半页（个人资料 section 在外面），跳主区读屏会漏掉半页；`main` 归页面所有是更稳的归属，且顺手修掉半页丢地标 |
| `.page` 用 class 压过 `globals.css` 的 `main{max-width:40rem}` | 改 `globals.css` | 改全局会波及所有未用卡片样式的页面（`main` 元素选择器全站共用）；class 选择器特异性天然更高，影响面锁在本页 |
| 顶层 `auth.err.VALIDATION_FAILED`（"请检查标出的字段。"）保留但只在有字段被标出时说 | 换成 `form.err.field` | 有字段级标注后这句才第一次变成真话；不动词典既有键，避免连带影响 `todo` 等复用同键的模块 |

## 状态与形状

```ts
// 两表单共用同一状态机（键名各自保留）
type Phase = "loading" | "anonymous" | "unavailable" | "ready";
// fetchMe() 语义（lib/session.ts:14）：401 全家 → null；其余错误上抛
//   null  → anonymous（ProfileForm 保留 router.replace("/login?next=/profile")）
//   throw → unavailable（不再冒充未登录，给 form.retry 重跑加载）
// GET 401 → anonymous；GET 其余失败 → unavailable

// 字段级错误：单一渲染路径
type FieldKeys = Partial<Record<"cityCode" | "entryDate" | "docType" | "paymentSetupStatus", CopyKey>>;
type PublicFieldKeys = Partial<Record<"nickname" | "avatarUrl" | "bio" | "interestTags", CopyKey>>;
// 后端 → copy：fieldErrorCopyKey("CITY_UNKNOWN"|其他) →
//   form.err.CITY_UNKNOWN / form.err.field（TAG_UNKNOWN 等未登记 code 走后者，不新增键）
```

## 边界与失败模式

- 加载重试按钮只在 `unavailable` 出现；重试期间回到 `loading`，失败仍留 `unavailable`（不闪回"未登录"）。
- 提交期 401：仍按 `anonymous` 处理（会话确实没了），与 GET 期口径一致。
- 本地校验失败：不发请求、不进 `busy`；错误清 NEW 于每次提交首行，字段被改动后由下一次提交重算（不做 keystroke 抖动式提示）。
- `saved` 提示与字段错误互斥：提交开始即双双清零，避免"已保存"与"请检查该字段"同屏。
- `maxLength` 只挡输入长度，不改变 PATCH 形状；后端仍是最终闸（超长仍回 400 + `fieldErrors`）。

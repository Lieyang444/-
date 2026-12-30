# Design: add-summary-and-inline-writing-hints

## 方案概述

摘要作为 assist 的第四 kind 接进现有流水线（`AssistService.assist` 的六步次序一字不改，只在
`systemPrompt`/产出守卫/`suggestionText` 三处加分支），因此"审核 fail-closed、零落库、专属桶、
产出侧守卫"四条既有硬门自动继承，不新写第二条通路。写作过程提示层与作者开关都落在前端：
提示由一个纯函数按 `{title, content, tags}` 算出提示项数组，**永不进网络**；开关是 `assist-form.ts`
里的一个持久化布尔，只决定建议区/提示层渲不渲染，不参与提交门判定。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| 实时提示零模型调用（纯前端本地启发式） | ① 打字即调模型＋前端强防抖；② 新实时端点并从全局写桶豁免 | 每次 assist 都吃 `auth-write-per-min` 一格（`B/config/RateLimitConfig.java:79`），①会把作者自己的发帖额度挤掉，与"不影响正常发帖流程"相抵；②要改 `JwtAuthFilter` 的全局计桶口径，影响面远超本 change。②另开 change 才考虑 |
| 摘要=第四 kind，只进建议区 | ① 前端本地截断首段；② 给 `articles` 加 `summary` 列并进写体白名单 | ①不是"生成"，同一段正文永远剪出同一句话，也拿不到审核保障；②是数据面扩张（新迁移 + R1 MODIFIED + 读面形状变 + 列表回显），按"最小改动、一次一个 change"不夹带。摘要无落点 ⇒ 展示＋可复制即其全部职责 |
| 开关只做作者侧前端 | ① 服务端 env 总闸；② 两层都做 | 作者开关是需求原话（"可随时开启或关闭"）；env 总闸要定"关闭时端点返什么"并往 `specs/error-codes.md` 加新码，且关停成本已由凭据缺失降级（502）承担。等真要运营级关停再另开 change |
| 摘要上限 200 码点（常量，超限 502） | 320 码点；或按正文长度比例；或截断回传 | 200 是仓里已有的两个同值判例：`AssistService.TITLE_MAX_CODEPOINTS=200`（S9.1）与 `search` S3.4 的 200 码点摘要截断口径。**不截断回传**——`titlesData` 的判例写明"截断回传会产出半句话"（`B/qa/AssistService.java:224`），摘要半句更糟 |
| 提示项判定做成纯函数 + copy 字典键 | 直接在组件里写 if/else 与硬编码文案 | 前端 vitest 是 node 环境、无 jsdom（`docs/spec-coverage-audit.md` 头部"无 DOM 单测"口径）⇒ 只有纯函数可测；文案进 copy 字典才不会把中文写死在组件里（既有 `aiAssist.*` 键同形） |

## 接口形状

摘要请求/响应（同端点、同白名单 `{kind, title, content}`，鉴权与限流不变）：

```jsonc
// 请求
{ "kind": "summary", "title": "Fixing Alipay card binding", "content": "<≤8000 码点正文>" }
// 200 —— 键集恰为 {kind, summary}，无 id/createdAt 等暗示落库的键
{ "code": 0, "message": "ok", "data": { "kind": "summary", "summary": "Four checks fix most Alipay card-binding failures..." } }
// 生成物 >200 码点或一条不剩 ⇒ 502 LLM_UNAVAILABLE，响应体不出现任何生成片段（S9.4 同形）
```

非法 kind 的反例从 `summarize` 换为 `tone`（S9.3 钉的是"未登记值必拒"，不是那个字符串）；
`fieldErrors[].field=="kind"` 与 400 `VALIDATION_FAILED` 不变。

提示层纯函数形状（`F/lib/writing-hints.ts`）：

```ts
export type HintCode = "noTitle" | "shortBody" | "tooManyTags" | "longBlock" | "placeholder" | "empty";
export interface Hint { code: HintCode; level: "warn" | "info" }
export function writingHints(input: { title: string; content: string; tags: string[] }): Hint[];
```

阈值（写进实现常量，测试逐条钉）：正文 <120 码点 ⇒ `shortBody`；单个 Markdown 块 >800 码点 ⇒ `longBlock`；
标签 >5 个 ⇒ `tooManyTags`（与 assist 的 `MAX_TAGS` 同源）；正文含 `TODO`/`TBD`/`XXX`/`[待补]` ⇒ `placeholder`。
提示条数上限 4，按 `warn` 先于 `info` 排序——提示的作用不是把编辑器变成红灯堆。

## 新增依赖

无。复用 `ToolChatClient`、`ModerationService`、`SlidingWindowRateLimiter`、`F/lib/api.ts` 的
`apiFetch`/`parseResponse`、copy 字典。

## 边界与失败模式

- **正文为空/纯空白/超上限**：第四 kind 与前三种同判——400 `VALIDATION_FAILED`，零生成调用（S9.3 已钉，
  摘要腿不得开后门）。
- **摘要全超限**：502 `LLM_UNAVAILABLE`，不回传超限文本（S9.4 值域扩到四 kind）。
- **输入审被拒/审核端点不可用**：400 `MODERATION_REJECTED` / 503 `MODERATION_UNAVAILABLE`；
  生成物送审同样四态（S9.5），摘要文本 MUST 进 `suggestionText` 的取样面，否则等于给摘要发免审通行证。
- **凭据未配置（本机/CI 恒如此）**：第五步生成抛 502 `LLM_UNAVAILABLE`，前端错误进与提交共用的
  `role="alert"` 面（现状同形）；**提示层与开关不受影响**——它们不依赖凭据，这正是"零模型调用"换到的性质。
- **开关关闭时**：不渲染建议区与提示层、不发 assist 请求；`title`/`content`/`coverImage`/`tags` 的
  state 不因切换而改变；提交按钮禁用条件与开启态逐次相等（S10.3）。
- **提示层退化风险**：`writing-hints.ts` import 任何 fetch/apiFetch ⇒ 源码断言直接红（S10.1）。
- **提示与发帖解耦**：提示存在与否 SHALL NOT 阻止提交（提示是建议不是校验门），与 S9.9"提交按钮禁用
  条件保持 R1 现状"同一条硬门。

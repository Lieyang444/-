# Spec Delta: articles（`add-summary-and-inline-writing-hints`）

> 归档合入时（`openspec/AGENTS.md` 步骤 3a）：MODIFIED 块整块替换 `specs/articles/spec.md:304-351` 同名
> Requirement；ADDED 的 R10 追加到 Requirements 末尾。**另需人工同步两处非 Requirement 文本**（delta
> 机制不覆盖，见 tasks 4.2）：① `spec.md:39` 的 In Scope 第⑥项措辞（"三 kind"→"四 kind"，并补提示层与
> 开关）；② `spec.md:40-41` 的 Out of Scope「前端任何渲染与 BFF 登记（后端 only…）」——R10 收的是
> **前端行为口径**（纯函数可判定的部分），仍不覆盖组件实现细节，该句需改写为这一限定形态。
> MODIFIED 块标题**刻意保持 R9 原名**（`openspec/AGENTS.md` 自检项"MODIFIED 块与原 Requirement 同名"）；
> 四 kind 的扩张全部写在正文与 Scenario 里，不靠改标题表达。

## MODIFIED Requirements

### Requirement: R9 发帖 AI 写作辅助（生成标题 / 推荐标签 / 润色），建议不落库、人必须在环

系统 SHALL 提供 `POST /api/v1/ai/assist` 为文章写作提供四类建议，`kind ∈ {title, tags, polish, summary}`，
请求体字段白名单为 `{kind, title, content}`（未登记字段 ⇒ 400 `UNKNOWN_FIELD`，判定先于业务校验）。
该端点 SHALL 要求 access 认证（未登录 ⇒ 401 `AUTH_REQUIRED`），SHALL NOT 出现在任何匿名放行清单内。
该端点 SHALL 是**纯无状态**的：SHALL NOT 写任何业务表、SHALL NOT 创建或修改 `articles` 行、
SHALL NOT 写 `ai_query_log`（该表是问答能力的观测面，复用即污染其配额与观测口径，design D8），
调用审计 SHALL 走应用日志。
系统 SHALL 使用**专属限流桶** `ai-assist-per-min`（默认 20/分，键为登录态 `u:<sub>`），
SHALL NOT 复用 `article-read` / `article-comment` / `article-engagement` 任一桶。
生成物在离开服务端之前 SHALL 全部通过审核（R7 同源 `ModerationService` 语义，fail-closed），
SHALL NOT 把被裁或未能送审的文本回给客户端。
四类建议 SHALL 共用上述全部前置（认证、白名单、限流、输入审、输出审、零落库）；
`summary` SHALL NOT 获得任何一条前置的豁免，也 SHALL NOT 引入新桶、新配置键或新表。

#### Scenario: S9.1 生成标题（条数与单条长度守卫在产出侧）
- **WHEN** 已登录用户 POST `{kind:"title", content:"<8000 码点内的正文>"}`，供应商返回 4 条候选（其中 1 条 240 码点）
- **THEN** 返回 200 且响应键集恰为 `{kind,titles}`；`titles` 长度 ≤3 且**每条 ≤200 码点**（与 R1 的 title 上限同值）；超限那条被丢弃而非原样回传（不得出现"采纳后被自家表单拒收"）

#### Scenario: S9.2 四种 kind 的响应形状各自固定
- **WHEN** 依次请求 `kind=title` / `kind=tags` / `kind=polish` / `kind=summary`（均合法）
- **THEN** 四者响应键集分别恰为 `{kind,titles}` / `{kind,tags}` / `{kind,content}` / `{kind,summary}`；SHALL NOT 出现按 kind 混合的键集（`summary` 请求不得同时回 `content`），也不得携带 `id`/`createdAt` 等暗示落库的键

#### Scenario: S9.3 校验失败零生成调用
- **WHEN** 分别提交：body 含未登记键 `model`；`kind:"tone"`；`content` 为纯空白；`content` 长 8001 码点
- **THEN** 依次 400 `UNKNOWN_FIELD` / `VALIDATION_FAILED`（`fieldErrors[].field=="kind"`，其 `message` 逐一点名四个合法取值含 `summary`）/ `VALIDATION_FAILED`（field=`content`）/ `VALIDATION_FAILED`（field=`content`）；四种情形对供应商的调用次数增量 SHALL 为 0；`kind` 缺失或为 `null` 与 `kind:"tone"` 同判

#### Scenario: S9.4 生成物全部超限按不可用处理，不回传超限文本
- **WHEN** 供应商对 `kind=title` 返回的 3 条候选全部 >200 码点；或对 `kind=polish` 返回 >（输入上限 +200）码点的正文；或对 `kind=summary` 返回 >200 码点的摘要
- **THEN** 502 `LLM_UNAVAILABLE`（生成物不可用），响应体 SHALL NOT 出现任何生成内容片段；SHALL NOT 返回 200 带超限建议；SHALL NOT 以"截断到上限"代替 502（截断回传等于把半句话当成品交给作者）

#### Scenario: S9.5 审核 fail-closed 四态，均未审文本零回显
- **WHEN** ①输入送审被拒；②输入审核端点不可用；③输入通过但**生成物**送审被拒；④生成物送审时端点不可用
- **THEN** ①400 `MODERATION_REJECTED` 且供应商调用次数增量为 0；②503 `MODERATION_UNAVAILABLE`；③400 `MODERATION_REJECTED` 且响应不回显被裁生成内容；④503 `MODERATION_UNAVAILABLE` 且 `titles`/`tags`/`content`/`summary` 四个建议键任一 SHALL NOT 出现在响应体中（四种 kind 各自验一遍，`summary` 不得因"只是摘要"而绕过输出审）

#### Scenario: S9.6 专属桶与写面预算互不挤占（并如实暴露全局耦合）
- **WHEN** 同一用户 1 分钟内第 21 次调用 assist；随后 `POST /api/v1/articles` 发一篇合法文章；另一场景先把全局已认证写预算（`auth-write-per-min`）打满再调 assist
- **THEN** 第 21 次 assist ⇒ 429 `RATE_LIMITED` + `Retry-After`；随后的发文章仍 201（专属桶不外溢到文章面）；而全局写预算打满时 assist 也 429——assist 是 POST，与所有写面共享全局桶是既有 filter 层结构（同 `ask`），本能力 SHALL 如实呈现该耦合而非声称预算完全隔离

#### Scenario: S9.7 零落库（可证伪）
- **WHEN** 连续成功调用四种 kind 各一次，随后逐表统计行数
- **THEN** `articles`、`ai_query_log`、`index_outbox` 三表行数与调用前逐表相等；`GET /api/v1/articles` 列表不因这些调用而变化

#### Scenario: S9.8 推荐标签取值域限定在标签字典内，越界项丢弃而非报错
- **WHEN** 供应商对 `kind=tags` 返回 3 个候选，其中 1 个不在 `tags` 表内；另一场景返回的候选全部不在字典内；再一场景向 `tags` 表新增一个标签后重复提问
- **THEN** 第一种返回 200 且 `tags` 恰含字典内 2 项（长度 ≤5）；第二种返回 200 `{kind:"tags",tags:[]}`（空数组，不发 null、不 5xx、SHALL NOT 由服务端自造标签补位）；第三种该新标签 SHALL 可被推荐（证明取值域来自字典数据而非硬编码清单）

#### Scenario: S9.9 采纳由用户决定，AI 永不代用户发布
- **WHEN** 用户在 `/articles/create` 点击"生成标题/推荐标签/润色"，前端收到建议
- **THEN** 建议 SHALL 呈现在建议区且 `content`/`title`/`tags` 的表单 state SHALL NOT 因"生成"这一动作而改变；只有用户显式点采纳才写入 state；系统 SHALL NOT 自动提交表单、SHALL NOT 自动把 `status` 置为 `published`；提交按钮的禁用条件保持 R1 现状不因 AI 辅助而放宽

#### Scenario: S9.10 摘要无表单落点：只进建议区，采纳也不改任何表单字段
- **WHEN** 用户请求 `kind=summary` 并拿到 `{kind:"summary",summary:"…"}`；随后点该建议的"采纳"、再切换语言或改写正文后重新请求
- **THEN** 摘要 SHALL 只呈现在建议区（可选中复制，供作者自行贴到站外摘要位）；`title`/`content`/`coverImage`/`tags` 四项 state SHALL NOT 因该次请求或该次采纳而改变（`articles` 无摘要列、R1 写体白名单不含 `summary`，写进任一字段都必然被自家 400 `UNKNOWN_FIELD` 拒收）；重新请求 SHALL 以新正文为准重新生成，SHALL NOT 复用上一次结果

## ADDED Requirements

### Requirement: R10 写作过程提示层与作者侧开关：零模型调用、零配额、不参与发帖门

系统 SHALL 在 `/articles/create` 编辑面提供**写作过程提示层**：由当前 `title`/`content`/`tags` 计算的
本地启发式提示，随输入即时更新。该层 SHALL NOT 发起任何网络请求（SHALL NOT import 任何 fetch 门面），
SHALL NOT 消耗 `ai-assist-per-min` 或 `auth-write-per-min` 任一配额；判定 SHALL 落在可单测的纯函数
（`F/lib/writing-hints.ts`）内，提示文案 SHALL 走 copy 字典键（中英同源），SHALL NOT 在组件里硬编码。
系统 SHALL 提供**作者侧开关**持久化记住"用/不用 AI 辅助"；关闭态 SHALL NOT 渲染建议区与提示层、
SHALL NOT 发起 assist 请求。
提示与开关 SHALL NOT 改变发帖流程：提交按钮的禁用条件 SHALL 与 R1/S9.9 完全一致，
提示存在与否 SHALL NOT 阻止提交，切换开关 SHALL NOT 改变任何表单字段 state。
本 Requirement 只规范**可判定的行为口径**（纯函数输入输出 + 源码断言 + 状态迁移），
SHALL NOT 约束组件内部实现与视觉样式。

#### Scenario: S10.1 提示层零网络、零配额（可证伪）
- **WHEN** 在编辑页连续输入 20 次正文（每次触发提示重算），全程不点任何"生成"按钮；同时机械检查 `F/lib/writing-hints.ts` 的 import 清单
- **THEN** 对 `/api/bff/ai/assist` 的请求次数增量为 **0**，`ai-assist-per-min` 与 `auth-write-per-min` 计数零变化；该文件 SHALL NOT 出现 `apiFetch`/`fetch(`/`XMLHttpRequest` 任一引用；关闭开关后同样为零请求

#### Scenario: S10.2 提示项值域、阈值与条数上限固定
- **WHEN** 依次构造：无标题且正文 80 码点；正文含一个 900 码点的单一 Markdown 块；`tags` 填 6 项；正文含 `TODO`；以及一篇标题齐、正文 600 码点、标签 3 项、无占位符的稿子
- **THEN** 前四种分别命中 `noTitle`＋`shortBody`（正文 <120 码点）、`longBlock`（单块 >800 码点）、`tooManyTags`（>5，与 assist 的 `MAX_TAGS` 同源）、`placeholder`；第五种返回**空数组**（无问题不发提示，不硬凑一条）；任何输入下返回条数 SHALL ≤4 且 `warn` 排在 `info` 之前；同一输入两次调用返回逐项相等（纯函数，无随机、无时间依赖）

#### Scenario: S10.3 开关只关建议面，不动发帖门（双向钉）
- **WHEN** 同一份合法草稿，在开关**开启**与**关闭**两态下各判一次提交门；随后在关闭态下填写表单再切回开启态
- **THEN** 两态的提交门判定逐次相等（提交按钮禁用条件不因开关而放宽或收紧）；切换 SHALL NOT 改变 `title`/`content`/`coverImage`/`tags` 任一 state；关闭态下建议区与提示层 SHALL NOT 渲染，且已展示的旧建议 SHALL 一并撤下（不留"看不见但仍生效"的残留）；开关选择 SHALL 在重新进入编辑页后仍成立（持久化）

#### Scenario: S10.4 提示只提示，不代作者改一个字
- **WHEN** 提示层给出 4 条提示（含 `shortBody`、`placeholder`）
- **THEN** 所有表单字段 state 与提示出现前逐字段相等；SHALL NOT 因提示而自动调用任何 kind 的生成、自动裁剪正文、自动删除标签或自动提交；每条提示 SHALL 是文案键（渲染走 copy 字典），SHALL NOT 内嵌作者正文片段

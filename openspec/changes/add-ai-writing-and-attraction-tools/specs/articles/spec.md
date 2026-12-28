# Spec Delta: articles（add-ai-writing-and-attraction-tools）

> ADDED **R9**（发帖 AI 写作辅助）。既有 R1–R8 零改动；`POST/PUT/DELETE /api/v1/articles` 的校验口径
> （R1）、评论与参与面（R2–R7）、三把限流桶（R8）一律不动。
> 新端点 `POST /api/v1/ai/assist` 在安全面上不新增匿名清单（既不在 `PERMIT_ALL` 也不在
> `PERMIT_ALL_GET`，由 `anyRequest().authenticated()` 兜底），因此 R8 的放行清单零改动。
> **零迁移、零新表、零新列**：AI 建议不落库是本能力的硬门（S9.7），不是优化。

## ADDED Requirements

### Requirement: R9 发帖 AI 写作辅助（生成标题 / 推荐标签 / 润色），建议不落库、人必须在环

系统 SHALL 提供 `POST /api/v1/ai/assist` 为文章写作提供三类建议，`kind ∈ {title, tags, polish}`，
请求体字段白名单为 `{kind, title, content}`（未登记字段 ⇒ 400 `UNKNOWN_FIELD`，判定先于业务校验）。
该端点 SHALL 要求 access 认证（未登录 ⇒ 401 `AUTH_REQUIRED`），SHALL NOT 出现在任何匿名放行清单内。
该端点 SHALL 是**纯无状态**的：SHALL NOT 写任何业务表、SHALL NOT 创建或修改 `articles` 行、
SHALL NOT 写 `ai_query_log`（该表是问答能力的观测面，复用即污染其配额与观测口径），
调用审计 SHALL 走应用日志。
系统 SHALL 使用**专属限流桶** `ai-assist-per-min`（默认 20/分，键为登录态 `u:<sub>`），
SHALL NOT 复用 `article-read` / `article-comment` / `article-engagement` 任一桶。
生成物在离开服务端之前 SHALL 全部通过审核（R7 同源 `ModerationService` 语义，fail-closed），
SHALL NOT 把被裁或未能送审的文本回给客户端。

#### Scenario: S9.1 生成标题（条数与单条长度守卫在产出侧）
- **WHEN** 已登录用户 POST `{kind:"title", content:"<8000 码点内的正文>"}`，供应商返回 4 条候选（其中 1 条 240 码点）
- **THEN** 返回 200 且响应键集恰为 `{kind,titles}`；`titles` 长度 ≤3 且**每条 ≤200 码点**（与 R1 的 title 上限同值）；超限那条被丢弃而非原样回传（不得出现"采纳后被自家表单拒收"）

#### Scenario: S9.2 三种 kind 的响应形状各自固定
- **WHEN** 依次请求 `kind=title` / `kind=tags` / `kind=polish`（均合法）
- **THEN** 三者响应键集分别恰为 `{kind,titles}` / `{kind,tags}` / `{kind,content}`；SHALL NOT 出现按 kind 混合的键集，也不得携带 `id`/`createdAt` 等暗示落库的键

#### Scenario: S9.3 校验失败零生成调用
- **WHEN** 分别提交：body 含未登记键 `model`；`kind:"summarize"`；`content` 为纯空白；`content` 长 8001 码点
- **THEN** 依次 400 `UNKNOWN_FIELD` / `VALIDATION_FAILED`（`fieldErrors[].field=="kind"`）/ `VALIDATION_FAILED`（field=`content`）/ `VALIDATION_FAILED`（field=`content`）；四种情形对供应商的调用次数增量 SHALL 为 0

#### Scenario: S9.4 生成物全部超限按不可用处理，不回传超限文本
- **WHEN** 供应商对 `kind=title` 返回的 3 条候选全部 >200 码点；或对 `kind=polish` 返回 >（输入上限 +200）码点的正文
- **THEN** 502 `LLM_UNAVAILABLE`（生成物不可用），响应体 SHALL NOT 出现任何生成内容片段；SHALL NOT 返回 200 带超限建议

#### Scenario: S9.5 审核 fail-closed 四态，均未审文本零回显
- **WHEN** ①输入送审被拒；②输入审核端点不可用；③输入通过但**生成物**送审被拒；④生成物送审时端点不可用
- **THEN** ①400 `MODERATION_REJECTED` 且供应商调用次数增量为 0；②503 `MODERATION_UNAVAILABLE`；③400 `MODERATION_REJECTED` 且响应不回显被裁生成内容；④503 `MODERATION_UNAVAILABLE` 且 `titles`/`tags`/`content` 任一建议键 SHALL NOT 出现在响应体中

#### Scenario: S9.6 专属桶与写面预算互不挤占（并如实暴露全局耦合）
- **WHEN** 同一用户 1 分钟内第 21 次调用 assist；随后 `POST /api/v1/articles` 发一篇合法文章；另一场景先把全局已认证写预算（`auth-write-per-min`）打满再调 assist
- **THEN** 第 21 次 assist ⇒ 429 `RATE_LIMITED` + `Retry-After`；随后的发文章仍 201（专属桶不外溢到文章面）；而全局写预算打满时 assist 也 429——assist 是 POST，与所有写面共享全局桶是既有 filter 层结构（同 `ask`），本能力 SHALL 如实呈现该耦合而非声称预算完全隔离

#### Scenario: S9.7 零落库（可证伪）
- **WHEN** 连续成功调用三种 kind 各一次，随后逐表统计行数
- **THEN** `articles`、`ai_query_log`、`index_outbox` 三表行数与调用前逐表相等；`GET /api/v1/articles` 列表不因这些调用而变化

#### Scenario: S9.8 推荐标签取值域限定在标签字典内，越界项丢弃而非报错
- **WHEN** 供应商对 `kind=tags` 返回 3 个候选，其中 1 个不在 `tags` 表内；另一场景返回的候选全部不在字典内；再一场景向 `tags` 表新增一个标签后重复提问
- **THEN** 第一种返回 200 且 `tags` 恰含字典内 2 项（长度 ≤5）；第二种返回 200 `{kind:"tags",tags:[]}`（空数组，不发 null、不 5xx、SHALL NOT 由服务端自造标签补位）；第三种该新标签 SHALL 可被推荐（证明取值域来自字典数据而非硬编码清单）

#### Scenario: S9.9 采纳由用户决定，AI 永不代用户发布
- **WHEN** 用户在 `/articles/create` 点击"生成标题/推荐标签/润色"，前端收到建议
- **THEN** 建议 SHALL 呈现在建议区且 `content`/`title`/`tags` 的表单 state SHALL NOT 因"生成"这一动作而改变；只有用户显式点采纳才写入 state；系统 SHALL NOT 自动提交表单、SHALL NOT 自动把 `status` 置为 `published`；提交按钮的禁用条件保持 R1 现状不因 AI 辅助而放宽

# Spec: Todo 待办清单模块

> change-id: `add-todo-list` ｜ 状态：待批准
> 归档时本文件第 2 节各 Requirement 合入 `openspec/specs/todo/spec.md`。
>
> 全局约定（本模块所有场景共享）：
> - 单用户私有：每个 Todo 归属当前登录用户（`userId` 只从 JWT 派生，**任何请求体/查询参数都不接受 userId**）。用户之间互相不可见、不可探测。
> - 命名：请求/响应 JSON 字段与数据库列**统一驼峰**（camelCase）。
> - 时间：ISO 8601 UTC，形如 `2026-12-24T08:30:00Z`。
> - 错误响应体统一 `{code, message, fieldErrors?}`，`code` 为 UPPER_SNAKE 机器码。
> - 鉴权：所有端点需 `Authorization: Bearer <accessToken>`；未携带/无效/过期 → `401 {code: "AUTH_REQUIRED"}`（下文不再逐条重复）。

---

## 1. 模块边界

### 包含（In Scope）

| # | 功能 | 说明 |
|---|---|---|
| B1 | 创建待办 | 标题必填，备注可选 |
| B2 | 列表查询 | 按状态过滤（all/active/done），游标分页，按 `createdAt` 倒序 |
| B3 | 编辑待办 | 修改标题/备注/完成状态，支持任意组合的部分更新 |
| B4 | 删除待办 | 硬删除，物理移除 |
| B5 | 冲突检测 | 乐观锁（`version`），检测到并发覆盖时拒绝写入 |
| B6 | 数据隔离 | 任何端点访问非本人 Todo 一律等同"不存在" |

### 不包含（Out of Scope / 非目标）

- ❌ 多人协作：共享、指派、评论、可见性设置——本模块永远是单用户私有
- ❌ 提醒/截止日期/重复规则
- ❌ 子任务、标签、分组、置顶、手动拖拽排序
- ❌ 附件、富文本、全文搜索（只允许按状态过滤）
- ❌ 批量操作（批量删除/完成）——单条 CRUD 足够 MVP
- ❌ 软删除与回收站
- ❌ 多端离线同步与冲突合并（乐观锁只**拒绝**冲突，不自动合并）
- ❌ 管理端后台接口

---

## 2. 核心场景

### Requirement: 创建待办（B1）
系统 SHALL 允许已登录用户创建只属于自己的待办，标题去除首尾空白后长度 1–200。

#### Scenario: 正常创建
- **WHEN** 已登录用户 POST `/api/todos`，body `{"title":"买牛奶"}`
- **THEN** 返回 `201`，响应含完整 Todo 对象，`done=false`、`version=0`、`createdAt==updatedAt`
- **AND** 数据库新增一行，`userId` 等于令牌中的用户 id（不是请求里的任何字段）

#### Scenario: 标题合法但含首尾空白
- **WHEN** 提交 `{"title":"  买牛奶  "}`
- **THEN** 返回 `201`，存储与返回的 `title` 均为 `"买牛奶"`（trim 后）

#### Scenario: 标题缺失/纯空白/超长（异常）
- **WHEN** 提交 body 缺 `title`、或 `title` 为 `""`/`"   "`、或 trim 后长度 > 200
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `{field:"title", message:...}`
- **AND** 不产生任何数据写入

#### Scenario: 备注超长（异常）
- **WHEN** 提交 `notes` 字符串长度 > 2000
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `field:"notes"`

#### Scenario: 未知字段（异常）
- **WHEN** body 出现 `title`/`notes` 之外的字段（如 `userId`、`done`、`status`）
- **THEN** 返回 `400 {code:"UNKNOWN_FIELD", message}` 指明非法字段名
- **AND** 不产生任何数据写入（严禁借创建指定归属或初始状态）

#### Scenario: JSON 无法解析（异常）
- **WHEN** body 不是合法 JSON
- **THEN** 返回 `400 {code:"MALFORMED_REQUEST"}`

### Requirement: 列表查询（B2）
系统 SHALL 返回当前用户的待办分页列表，绝不混入他人数据。

#### Scenario: 正常查询
- **WHEN** 用户 GET `/api/todos`（无参数）
- **THEN** 返回 `200 {items, nextCursor}`，`items` ≤ 20 条，按 `createdAt` 倒序（同刻按 `id` 倒序）
- **AND** 仅包含该用户自己的 Todo；无任何待办时 `items=[]`、`nextCursor=null`

#### Scenario: 按状态过滤
- **WHEN** GET `/api/todos?status=active`（或 `done`）
- **THEN** 返回 `200`，`items` 中 `done` 全部为 `false`（`done` 过滤则全部为 `true`）

#### Scenario: 游标翻页
- **WHEN** 用户携带上一页返回的 `nextCursor` 再次 GET
- **THEN** 返回下一页且与上一页无重复项；到底后 `nextCursor=null`

#### Scenario: status 非法（异常）
- **WHEN** GET `/api/todos?status=ARCHIVED`
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"status",...}]}`

#### Scenario: limit 越界（异常）
- **WHEN** GET `/api/todos?limit=0` 或 `limit=101` 或 `limit=abc`
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"limit",...}]}`（约束：整数 1–100，默认 20）

#### Scenario: cursor 非法（异常）
- **WHEN** GET `/api/todos?cursor=@@@`（无法解码/被篡改）
- **THEN** 返回 `400 {code:"INVALID_CURSOR"}`，不回退成"返回第一页"

#### Scenario: 数据隔离（异常/安全）
- **WHEN** 用户 A 查询列表，而库中存在用户 B 的待办
- **THEN** 响应 `items` 不包含 B 的任何数据，也不包含任何 B 的计数信息

### Requirement: 编辑待办（B3）
系统 SHALL 支持部分更新 title/notes/done 的任意组合，并以 `version` 乐观锁防并发覆盖。

#### Scenario: 正常部分更新
- **WHEN** 用户 PATCH `/api/todos/{id}`，body `{"done":true,"version":0}`（`version` 为客户端持有的当前值）
- **THEN** 返回 `200`，Todo 的 `done=true`、`version=1`、`updatedAt` 变新
- **AND** 未提交的 `title`/`notes` 保持原值不变

#### Scenario: 清空备注
- **WHEN** PATCH body 为 `{"notes":null,"version":v}`
- **THEN** 返回 `200`，`notes` 变为 `null`（`null` 是显式清除语义，缺省则不修改）

#### Scenario: 版本冲突（异常）
- **WHEN** PATCH 携带的 `version` 落后于服务端当前值（如服务端已是 1，请求仍传 0）
- **THEN** 返回 `409 {code:"VERSION_CONFLICT"}`
- **AND** 响应体附 `current`（服务端当前 Todo 快照），数据不被覆盖

#### Scenario: 无有效更新（异常）
- **WHEN** PATCH body 为 `{}`，或只有 `version`，或仅提交与当前值完全相同且无其他字段的更新
- **THEN** 返回 `400 {code:"NO_UPDATES"}`，`version` 不递增

#### Scenario: 更新后标题非法（异常）
- **WHEN** PATCH 将 `title` 改为空串/纯空白/trim 后 > 200，或将 `notes` 改为 > 2000
- **THEN** 返回 `400 VALIDATION_FAILED` 并带对应 `fieldErrors`，`version` 不递增

#### Scenario: 修改不可变字段（异常）
- **WHEN** PATCH body 包含 `id`、`createdAt`、`userId` 任一
- **THEN** 返回 `400 {code:"IMMUTABLE_FIELD"}` 指明字段名

#### Scenario: 目标不存在 / 非本人（异常）
- **WHEN** PATCH 的 `id` 不存在，或存在但属于其他用户
- **THEN** 两种情况**均**返回 `404 {code:"TODO_NOT_FOUND"}`（响应完全一致，不可据此探测他人 id 是否存在）

#### Scenario: id 格式非法（异常）
- **WHEN** 路径 `id` 不是合法 UUID v4（如 `123`、`<script>`）
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### Requirement: 删除待办（B4）
系统 SHALL 支持硬删除本人待办；对不存在与非本人条目行为一致。

#### Scenario: 正常删除
- **WHEN** DELETE `/api/todos/{id}` 指向本人待办
- **THEN** 返回 `204`（无响应体）
- **AND** 该行被物理删除，随后 GET 该 id 返回 `404 TODO_NOT_FOUND`

#### Scenario: 重复删除（异常）
- **WHEN** 对同一 id 第二次 DELETE
- **THEN** 返回 `404 {code:"TODO_NOT_FOUND"}`（不返回"已删除"之类的差异信息）

#### Scenario: 删除非本人 / 不存在（异常）
- **WHEN** DELETE 指向他人 id 或任意不存在的合法 UUID
- **THEN** 均返回 `404 {code:"TODO_NOT_FOUND"}`，他人数据不受影响

#### Scenario: id 格式非法（异常）
- **WHEN** 路径 `id` 非法 UUID
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### Requirement: 归属隔离与系统失败面（B5/B6 + 兜底）
系统 SHALL 保证跨用户读写等价于 404，且依赖故障时返回可识别错误而非半成品响应。

#### Scenario: 请求体伪造归属被忽略（异常）
- **WHEN** 任何写请求 body 中夹带 `userId` 字段
- **THEN** 按"未知字段/不可变字段"规则返回 `400`，归属永远只从令牌取

#### Scenario: 数据库不可用（异常）
- **WHEN** 任一端点执行时数据库连接失败
- **THEN** 返回 `500 {code:"INTERNAL"}`，日志记录 traceId；不得返回部分成功或 2xx

#### Scenario: 令牌过期（异常）
- **WHEN** accessToken 过期后调用任意端点
- **THEN** 返回 `401 {code:"AUTH_REQUIRED"}`，由前端走 refresh 流程重试

---

## 3. 数据结构

### 3.1 Todo 对象（所有响应中的实体，字段名前后端/DB 一致驼峰）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | string | UUID v4 小写，服务端生成，不可变 | 主键 |
| `title` | string | 必填；trim 后 1–200 字符 | 标题 |
| `notes` | string \| null | 可选；≤ 2000 字符；默认 `null` | 备注；`null` 表示无/已清空 |
| `done` | boolean | 必填；创建时恒为 `false` | 完成状态 |
| `version` | integer | ≥ 0，每次成功更新 +1 | 乐观锁版本号 |
| `createdAt` | string | ISO 8601 UTC，服务端生成，不可变 | 创建时间 |
| `updatedAt` | string | ISO 8601 UTC，服务端生成 | 最后修改时间 |

> `userId` 是服务端归属信息（DB 列 `userId`），**从不出现在任何响应/请求中**。
> 数据库表 `todo`：列 `id/notes/done/version/createdAt/updatedAt/userId`，`KEY idx_user_created (userId, createdAt)`；MySQL 列名不区分大小写，驼峰可安全使用，且满足"前后端统一驼峰"。

### 3.2 POST /api/todos — 创建

请求：

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `title` | string | 是 | trim 后 1–200 |
| `notes` | string \| null | 否 | ≤ 2000 |

响应：`201` = Todo 对象；错误：`400 VALIDATION_FAILED / UNKNOWN_FIELD / MALFORMED_REQUEST`，`401`，`500 INTERNAL`。

### 3.3 GET /api/todos — 列表

查询参数：

| 参数 | 类型 | 默认 | 约束 |
|---|---|---|---|
| `status` | string | `all` | 枚举 `all` \| `active` \| `done` |
| `limit` | integer | 20 | 1–100 |
| `cursor` | string | 无 | 不透明游标（服务端签名），仅能与上次响应配对使用 |

响应：`200`

```json
{ "items": [ /* Todo[]，createdAt 倒序 */ ], "nextCursor": "e30i…" | null }
```

错误：`400 VALIDATION_FAILED / INVALID_CURSOR`，`401`，`500`。

### 3.4 PATCH /api/todos/{id} — 更新

请求（至少一个可更新字段 + `version`）：

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `title` | string | 否 | 出现则 trim 后 1–200 |
| `notes` | string \| null | 否 | 出现则 ≤ 2000；`null`=清空 |
| `done` | boolean | 否 | |
| `version` | integer | 是 | 客户端持有的当前版本号 |

响应：`200` = 更新后的 Todo；错误：`400 VALIDATION_FAILED / NO_UPDATES / IMMUTABLE_FIELD / INVALID_TODO_ID / MALFORMED_REQUEST`，`404 TODO_NOT_FOUND`，`409 VERSION_CONFLICT`（响应体附 `current: Todo`），`401`，`500`。

### 3.5 DELETE /api/todos/{id} — 删除

响应：`204`（空体）；错误：`400 INVALID_TODO_ID`，`404 TODO_NOT_FOUND`，`401`，`500`。

### 3.6 统一错误体

```json
{ "code": "VALIDATION_FAILED", "message": "人类可读说明",
  "fieldErrors": [ { "field": "title", "message": "标题不能为空" } ] }
```

`fieldErrors` 仅 `VALIDATION_FAILED` 时出现；全部端点共用此形状。

---

## 4. 验收标准

### 边界与命名
- [ ] 实现不含第 1 节"不包含"列表中的任何功能；代码评审确认无协作/提醒/子任务/批量残留
- [ ] 所有 JSON 字段、数据库列均为驼峰，前后端类型定义（如 TS interface）与 3.1 完全一致
- [ ] 任何请求/响应/日志中不向前端暴露他人数据或 `userId`

### 功能路径（对照第 2 节场景逐条自动化）
- [ ] 创建：正常/trim/缺标题/纯空白/超长/未知字段/坏 JSON 共 6 条测试全绿
- [ ] 列表：默认分页、三种 status 过滤、游标翻页无重无漏、非法 status/limit/cursor 全绿
- [ ] 编辑：部分更新不串改他字段、`notes:null` 清空、`version` 正确递增
- [ ] 删除：204 + 物理删除可证实、重复删除与删他人均 404
- [ ] 404 语义：对他人 id 的 GET/PATCH/DELETE 响应与不存在**逐字节一致**（含响应头无差异线索）

### 异常路径（用户要求"必须覆盖"的核对单）
- [ ] 401：未带/无效/过期令牌，任意端点
- [ ] 400：`VALIDATION_FAILED`（含 `fieldErrors`）、`UNKNOWN_FIELD`、`MALFORMED_REQUEST`、`INVALID_CURSOR`、`NO_UPDATES`、`IMMUTABLE_FIELD`、`INVALID_TODO_ID` 各有测试
- [ ] 404：`TODO_NOT_FOUND`（不存在/非本人/重复删除三来源）
- [ ] 409：`VERSION_CONFLICT` 且返回 `current` 快照、原数据未被覆盖（双客户端并发脚本验证）
- [ ] 500：`INTERNAL`（注入 DB 故障的测试），响应含可关联日志的 traceId

### 质量门槛
- [ ] 单测覆盖上述全部场景，无 skip
- [ ] `scripts/check.sh` 全绿
- [ ] 列表接口在 1 万条自有数据下 P95 < 200 ms（本地量级即可，禁止全表扫描：走 `idx_user_created`）

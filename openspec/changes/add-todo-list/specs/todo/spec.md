# Spec: Todo 待办清单模块

> change-id: `add-todo-list` ｜ 状态：待批准（v2，已并入 2026-12-24 评审修订）
> 归档时本文件第 2 节各 Requirement 合入 `openspec/specs/todo/spec.md`。
>
> 全局约定（本模块所有场景共享）：
> - 单用户私有：每个 Todo 归属当前登录用户（`userId` 只从 JWT 派生，**任何请求体/查询参数都不接受 userId**）。用户之间互相不可见、不可探测。
> - 命名：请求/响应 JSON 字段与数据库列**统一驼峰**（camelCase）。
> - 时间：ISO 8601 UTC 含毫秒，形如 `2026-12-24T08:30:00.000Z`；DB 以 UTC 写入 `DATETIME(3)`。
> - 字符长度口径：一律按 **Unicode 码点数**计（前端 `[...s].length`；DB 用 utf8mb4 `VARCHAR(n)`，口径天然一致）。
> - 存储与转义：`title`/`notes` trim 首尾空白（含换行，内部换行保留）后**原样存储**——仅剔除 `\u0000–\u001F` 中除 `\n`、`\t` 外的控制字符；禁止入库前或响应前做 HTML 转义，渲染时的 HTML 转义是**前端职责**。
> - 鉴权：所有端点需 `Authorization: Bearer <accessToken>`；未携带/无效/过期 → `401 {code:"AUTH_REQUIRED"}`（下文不再逐条重复）。全局约定 A3：邮箱+密码注册登录（Spring Security + JWT）；游客可浏览公开内容，但 Todo 全部私有，**游客访问任何 Todo 端点 → 401**。
> - i18n（全局约定 A1）：接口不做 i18n 框架——`code` 是唯一稳定契约，`message`/`fieldErrors[].message` 仅英文 fallback；UI 以英文为主、zh 辅助文案由前端字典按 `code` 映射。
> - 限流：每认证用户写操作（POST/PATCH/DELETE）≤ 30 次/分钟，读（GET）≤ 120 次/分钟；超限 → `429 {code:"RATE_LIMITED"}` + `Retry-After` 头（秒）。
> - 请求体大小：≤ 64KB；超限 → `413 {code:"PAYLOAD_TOO_LARGE"}`。
> - 错误响应体统一 `{code, message, fieldErrors?, traceId?}`，见 3.8。

---

## 1. 模块边界

### 包含（In Scope）

| # | 功能 | 说明 |
|---|---|---|
| B1 | 创建待办 | 标题必填，备注可选 |
| B2 | 列表查询 | 按状态过滤（all/active/done），游标分页，按 `createdAt` 倒序 |
| B3 | 编辑待办 | 修改标题/备注/完成状态，支持任意组合的部分更新；幂等无操作返回 200 |
| B4 | 删除待办 | 硬删除，物理移除 |
| B5 | 冲突检测 | 乐观锁（`version`），值不符（不论大小）拒绝写入 |
| B6 | 数据隔离 | 任何端点访问非本人 Todo 一律等同"不存在" |
| B7 | 单条查询 | GET /api/todos/{id}，404 语义与写端点同构 |
| B8 | 限额防线 | 写限流 429、单用户 5000 条配额 409、请求体 64KB 413 |

### 不包含（Out of Scope / 非目标）

- ❌ 多人协作：共享、指派、评论、可见性设置——本模块永远是单用户私有
- ❌ 提醒/截止日期/重复规则
- ❌ 子任务、标签、分组、置顶、手动拖拽排序
- ❌ 附件、富文本、全文搜索（只允许按状态过滤）
- ❌ 批量操作（批量删除/完成）——单条 CRUD 足够 MVP
- ❌ 软删除与回收站
- ❌ 多端离线同步与冲突合并（乐观锁只**拒绝**冲突，不自动合并）
- ❌ 服务端创建去重 / `Idempotency-Key`——连发双击防重是**前端职责**（提交即禁用按钮 + in-flight 合并）
- ❌ 分页跨页快照一致性（keyset 只保证排序稳定，见 B2 契约）
- ❌ Todo 文本内容审核——全局约定 A4 的审核范围是公开 UGC（帖子/评论）与 AI 输出；Todo 仅创建者本人可见、无公开展示面，本期不接（范围声明见 proposal；若未来出现共享途径须另开 change 补审核）
- ❌ 地图/坐标相关功能（本模块无位置属性，全局约定 A6 不适用）
- ❌ 管理端后台接口

---

## 2. 核心场景

### Requirement: 创建待办（B1）
系统 SHALL 允许已登录用户创建只属于自己的待办，标题 trim 后按码点数 1–200。

#### Scenario: 正常创建
- **WHEN** 已登录用户 POST `/api/todos`，body `{"title":"买牛奶"}`
- **THEN** 返回 `201`，响应含完整 Todo 对象，`done=false`、`version=0`、`createdAt==updatedAt`
- **AND** 数据库新增一行，`userId` 等于令牌中的用户 id（不是请求里的任何字段）

#### Scenario: 标题合法但含首尾空白
- **WHEN** 提交 `{"title":"  买牛奶  "}`
- **THEN** 返回 `201`，存储与返回的 `title` 均为 `"买牛奶"`（trim 后）

#### Scenario: 标题缺失/纯空白/超长（异常）
- **WHEN** 提交 body 缺 `title`、或 `title` 为 `""`/`"   "`、或 trim 后码点数 > 200
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `{field:"title", message:...}`
- **AND** 不产生任何数据写入

#### Scenario: 字段类型不符（异常）
- **WHEN** 任一字段类型不符：`title:null`、`title:123`、`notes:123`、`done:"yes"`、`notes:["a"]` 等（非声明类型，含显式 `null` 于非 nullable 字段）
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 列出每个不合规字段
- **AND** 不产生任何数据写入

#### Scenario: 备注超长（异常）
- **WHEN** 提交 `notes` trim 后码点数 > 2000
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `field:"notes"`

#### Scenario: 未知字段（异常）
- **WHEN** body 出现 `title`/`notes` 之外的字段（如 `userId`、`done`、`status`）
- **THEN** 返回 `400 {code:"UNKNOWN_FIELD", message}` 指明非法字段名
- **AND** 不产生任何数据写入（严禁借创建指定归属或初始状态）

#### Scenario: JSON 无法解析（异常）
- **WHEN** body 不是合法 JSON
- **THEN** 返回 `400 {code:"MALFORMED_REQUEST"}`

#### Scenario: 用户配额已满（异常，B8）
- **WHEN** 用户已有 5000 条待办时再 POST
- **THEN** 返回 `409 {code:"QUOTA_EXCEEDED"}`
- **AND** 不产生任何数据写入

### Requirement: 列表查询（B2）
系统 SHALL 返回当前用户的待办分页列表，绝不混入他人数据。
分页契约：keyset 分页**不承诺跨页快照**——翻页期间发生增删改可能导致条目偏移；cursor 有效期 15 分钟以限制窗口。

#### Scenario: 正常查询
- **WHEN** 用户 GET `/api/todos`（无参数）
- **THEN** 返回 `200 {items, nextCursor}`，`items` ≤ 20 条，按 `createdAt` 倒序（同刻按 `id` 倒序）
- **AND** 仅包含该用户自己的 Todo；无任何待办时 `items=[]`、`nextCursor=null`

#### Scenario: 按状态过滤
- **WHEN** GET `/api/todos?status=active`（或 `done`）
- **THEN** 返回 `200`，`items` 中 `done` 全部为 `false`（`done` 过滤则全部为 `true`）

#### Scenario: 游标翻页（静态数据集）
- **WHEN** 翻页期间数据无增删改，用户携带上一页返回的 `nextCursor` 再次 GET
- **THEN** 返回下一页且与上一页无重复项、全集无遗漏；到底后 `nextCursor=null`

#### Scenario: status 非法（异常）
- **WHEN** GET `/api/todos?status=ARCHIVED`
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"status",...}]}`

#### Scenario: limit 越界（异常）
- **WHEN** GET `/api/todos?limit=0` 或 `limit=101` 或 `limit=abc`
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"limit",...}]}`（约束：整数 1–100，默认 20）

#### Scenario: cursor 无效（异常）
- **WHEN** `cursor` 无法解码/签名不符/载荷 `userId` 与当前用户不符（跨用户重放）/已过期（>15 分钟）
- **THEN** 返回 `400 {code:"INVALID_CURSOR"}`，四种来源响应一致，不回退成"返回第一页"

#### Scenario: 数据隔离（异常/安全）
- **WHEN** 用户 A 查询列表，而库中存在用户 B 的待办
- **THEN** 响应 `items` 不包含 B 的任何数据，也不包含任何 B 的计数信息

### Requirement: 单条查询（B7）
系统 SHALL 提供单条查询端点，且其 404 语义与写端点逐字节同构（不可用于探测他人条目）。

#### Scenario: 正常查询
- **WHEN** GET `/api/todos/{id}` 指向本人待办
- **THEN** 返回 `200` = Todo 对象

#### Scenario: 不存在 / 非本人（异常）
- **WHEN** `id` 为合法 UUID 但不存在，或属于其他用户
- **THEN** 均返回 `404 {code:"TODO_NOT_FOUND"}`，响应体与 PATCH/DELETE 对同一 id 的 404 逐字节一致

#### Scenario: id 格式非法（异常）
- **WHEN** `id` 不是合法 UUID v4
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### Requirement: 编辑待办（B3）
系统 SHALL 支持部分更新 title/notes/done 的任意组合；`version` 必须等于服务端当前值（**不论大小**）否则拒绝；提交字段但值全同为幂等成功。
多错误时判定顺序（自上而下，先命中先返回）：`429 RATE_LIMITED → 400 MALFORMED_REQUEST → 400 INVALID_TODO_ID → 404 TODO_NOT_FOUND → 400 UNKNOWN/IMMUTABLE_FIELD → 400 VALIDATION_FAILED → 409 VERSION_CONFLICT → 400 NO_UPDATES`。

#### Scenario: 正常部分更新
- **WHEN** 用户 PATCH `/api/todos/{id}`，body `{"done":true,"version":0}`（`version` 为客户端持有的当前值）
- **THEN** 返回 `200`，Todo 的 `done=true`、`version=1`、`updatedAt` 变新
- **AND** 未提交的 `title`/`notes` 保持原值不变

#### Scenario: 幂等无操作（双击完成走此路径）
- **WHEN** PATCH 提交的字段值与当前值**完全相同**，且 `version` 等于服务端当前值
- **THEN** 返回 `200` = 当前 Todo（`version`、`updatedAt` 均不变），不视为错误

#### Scenario: 清空备注
- **WHEN** PATCH body 为 `{"notes":null,"version":v}`
- **THEN** 返回 `200`，`notes` 变为 `null`（`null` 是显式清除语义，缺省则不修改）

#### Scenario: 版本冲突（异常）
- **WHEN** PATCH 携带的 `version` ≠ 服务端当前值（落后如服务端 1 传 0；**或超前如服务端 1 传 999**）
- **THEN** 返回 `409 {code:"VERSION_CONFLICT"}`
- **AND** 响应体附 `current`（服务端当前 Todo 快照），数据不被覆盖

#### Scenario: 同版本并发（异常）
- **WHEN** 两个客户端携带**相同** `version` 同时 PATCH 同一待办
- **THEN** 恰好一个 `200`（version +1），另一个 `409 VERSION_CONFLICT`

#### Scenario: 空更新（异常）
- **WHEN** PATCH body 为 `{}`，或只有 `version` 一个字段
- **THEN** 返回 `400 {code:"NO_UPDATES"}`，数据与 `version` 均不变

#### Scenario: version 缺失或非整数（异常）
- **WHEN** PATCH body 不含 `version`，或 `version` 为字符串/小数/负数
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `field:"version"`

#### Scenario: 更新后标题非法（异常）
- **WHEN** PATCH 将 `title` 改为空串/纯空白/trim 后码点 > 200，或将 `notes` 改为 > 2000
- **THEN** 返回 `400 VALIDATION_FAILED` 并带对应 `fieldErrors`，`version` 不递增

#### Scenario: 修改不可变字段（异常）
- **WHEN** PATCH body 包含 `id`、`createdAt`、`userId` 任一
- **THEN** 返回 `400 {code:"IMMUTABLE_FIELD"}` 指明字段名
- **AND** 出现白名单（title/notes/done/version）之外的其他字段 → `400 UNKNOWN_FIELD`

#### Scenario: 目标不存在 / 非本人（异常）
- **WHEN** PATCH 的 `id` 不存在，或存在但属于其他用户
- **THEN** 两种情况**均**返回 `404 {code:"TODO_NOT_FOUND"}`（响应完全一致，不可据此探测他人 id 是否存在）

#### Scenario: id 格式非法（异常）
- **WHEN** 路径 `id` 不是合法 UUID v4（如 `123`、`<script>`）
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### Requirement: 删除待办（B4）
系统 SHALL 支持硬删除本人待办；对不存在与非本人条目行为一致。
前端契约：DELETE 收到 `404` 视同"已删除"，静默刷新列表，不向用户报错（双击删除第二次即此路径）。

#### Scenario: 正常删除
- **WHEN** DELETE `/api/todos/{id}` 指向本人待办
- **THEN** 返回 `204`（无响应体）
- **AND** 该行被物理删除，随后 GET /api/todos/{id} 返回 `404 TODO_NOT_FOUND`

#### Scenario: 重复删除（异常）
- **WHEN** 对同一 id 第二次 DELETE
- **THEN** 返回 `404 {code:"TODO_NOT_FOUND"}`（不返回"已删除"之类的差异信息）

#### Scenario: 删除非本人 / 不存在（异常）
- **WHEN** DELETE 指向他人 id 或任意不存在的合法 UUID
- **THEN** 均返回 `404 {code:"TODO_NOT_FOUND"}`，他人数据不受影响

#### Scenario: id 格式非法（异常）
- **WHEN** 路径 `id` 非法 UUID
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### Requirement: 全局防线与失败面（B6/B8 + 兜底）
系统 SHALL 保证跨用户读写等价于 404，超额请求被限流/配额拦截，依赖故障时返回可识别且不含内部细节的错误。

#### Scenario: 请求体伪造归属被拒（异常）
- **WHEN** 任何写请求 body 中夹带 `userId` 字段
- **THEN** 按"未知字段/不可变字段"规则返回 `400`，归属永远只从令牌取

#### Scenario: 写限流触发（异常，B8）
- **WHEN** 同一用户 1 分钟内发出第 31 次写请求
- **THEN** 返回 `429 {code:"RATE_LIMITED"}`，含 `Retry-After` 头（秒）
- **AND** 窗口滑过后恢复正常响应

#### Scenario: 请求体超限（异常，B8）
- **WHEN** 请求体字节数 > 64KB（如 64KB+1 的 notes）
- **THEN** 返回 `413 {code:"PAYLOAD_TOO_LARGE"}`，不进入 JSON 解析

#### Scenario: 数据库不可用（异常）
- **WHEN** 任一端点执行时数据库连接失败
- **THEN** 返回 `500 {code:"INTERNAL", message:<固定文案>, traceId}`
- **AND** `message` 为固定文案，响应**不得**包含异常类名、SQL 语句、文件路径、连接信息；traceId 记入服务端日志供关联

#### Scenario: 令牌过期（异常）
- **WHEN** accessToken 过期后调用任意端点
- **THEN** 返回 `401 {code:"AUTH_REQUIRED"}`，由前端走 refresh 流程重试

---

## 3. 数据结构

### 3.1 Todo 对象（所有响应中的实体，字段名前后端/DB 一致驼峰）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | string | UUID v4 小写，服务端生成，不可变 | 主键 |
| `title` | string | 必填；trim 后 1–200 **码点** | 标题 |
| `notes` | string \| null | 可选；trim 后 ≤ 2000 **码点**；默认 `null` | 备注；`null` 表示无/已清空 |
| `done` | boolean | 必填；创建时恒为 `false` | 完成状态 |
| `version` | integer | ≥ 0，每次**成功的变更** +1（幂等无操作不变） | 乐观锁版本号 |
| `createdAt` | string | ISO 8601 UTC 含毫秒，不可变 | 创建时间 |
| `updatedAt` | string | ISO 8601 UTC 含毫秒 | 最后变更时间 |

> `userId` 是服务端归属信息，**从不出现在任何请求/响应中**。

### 3.2 持久化映射（表 `todo`，`CHARACTER SET utf8mb4`）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | `CHAR(36) PRIMARY KEY` | UUID v4 小写（随机主键页碎片为 MVP 可接受项） |
| `userId` | 与 users 主键同型，`NOT NULL` | 归属列，仅在服务端 |
| `title` | `VARCHAR(200) NOT NULL` | utf8mb4 下 VARCHAR 按字符计，与 API 码点口径一致 |
| `notes` | `VARCHAR(2000) NULL` | 同上 |
| `done` | `TINYINT(1) NOT NULL DEFAULT 0` | |
| `version` | `INT UNSIGNED NOT NULL DEFAULT 0` | |
| `createdAt` | `DATETIME(3) NOT NULL` | UTC 写入；**毫秒精度**保障 keyset 排序稳定 |
| `updatedAt` | `DATETIME(3) NOT NULL` | |

索引：`KEY idx_user_done_created (userId, done, createdAt, id)`——覆盖三种 status 过滤 + 排序 + tiebreaker；`status=all` 走前缀 `(userId)`。

### 3.3 POST /api/todos — 创建

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `title` | string | 是 | trim 后 1–200 码点 |
| `notes` | string \| null | 否 | trim 后 ≤ 2000 码点 |

响应：`201` = Todo 对象；错误：`400 VALIDATION_FAILED / UNKNOWN_FIELD / MALFORMED_REQUEST`，`409 QUOTA_EXCEEDED`，`413`，`429`，`401`，`500 INTERNAL`。

### 3.4 GET /api/todos — 列表

查询参数：

| 参数 | 类型 | 默认 | 约束 |
|---|---|---|---|
| `status` | string | `all` | 枚举 `all` \| `active` \| `done` |
| `limit` | integer | 20 | 1–100 |
| `cursor` | string | 无 | 见下方定义 |

cursor 定义：`base64url(JSON {userId, createdAt, id, exp})` + HMAC-SHA256（服务端密钥）。签发后 **15 分钟过期**；解码失败/验签失败/`userId` 与当前用户不符/过期 → 一律 `INVALID_CURSOR`。

响应：`200`

```json
{ "items": [ /* Todo[]，createdAt 倒序 */ ], "nextCursor": "eyJ1…" | null }
```

错误：`400 VALIDATION_FAILED / INVALID_CURSOR`，`429`，`401`，`500`。

### 3.5 GET /api/todos/{id} — 单条查询

响应：`200` = Todo 对象；错误：`400 INVALID_TODO_ID`，`404 TODO_NOT_FOUND`（与 PATCH/DELETE 的 404 逐字节同构），`429`，`401`，`500`。

### 3.6 PATCH /api/todos/{id} — 更新

请求（至少一个可更新字段 + `version`；多错误判定顺序见第 2 节 B3）：

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `title` | string | 否 | 出现则 trim 后 1–200 码点 |
| `notes` | string \| null | 否 | 出现则 trim 后 ≤ 2000 码点；`null`=清空 |
| `done` | boolean | 否 | |
| `version` | integer | 是 | **必须等于服务端当前值**；不符（不论大小）→ 409 |

响应：`200` = 更新后（或幂等无操作时当前）的 Todo；错误：`400 VALIDATION_FAILED / NO_UPDATES / UNKNOWN_FIELD / IMMUTABLE_FIELD / INVALID_TODO_ID / MALFORMED_REQUEST`，`404 TODO_NOT_FOUND`，`409 VERSION_CONFLICT`（附 `current: Todo`），`429`，`401`，`500`。

### 3.7 DELETE /api/todos/{id} — 删除

响应：`204`（空体）；错误：`400 INVALID_TODO_ID`，`404 TODO_NOT_FOUND`，`429`，`401`，`500`。

### 3.8 统一错误体

```json
{ "code": "VALIDATION_FAILED", "message": "title must not be empty",
  "fieldErrors": [ { "field": "title", "message": "title must not be empty" } ],
  "traceId": "0af7651916cd43dd" }
```

- `message` 与 `fieldErrors[].message` 均为**英文 fallback 文案**（全局约定 A1：接口不做 i18n）。客户端 UI 一律按 `code`（校验类错误再叠加 `field`）查前端字典渲染英文主文案 + 中文辅助，**禁止直接把 `message` 当 UI 文案**。

- `fieldErrors` 仅 `VALIDATION_FAILED` 时出现。
- `traceId` 仅 `5xx` 时出现（同时记入服务端日志）。
- `message`：4xx 为可展示文案；**5xx 为固定文案**，禁止包含异常栈、SQL、路径等内部细节。
- `429` 额外携带 `Retry-After` 响应头。全部端点共用此形状。

---

## 4. 验收标准

### 边界与命名
- [ ] grep/路由表清单核查：路由、DTO、表列中不出现 `batch`、`remind`、`tag`、`parentId`、`share`、`idempotencyKey` 等第 1 节"不包含"项
- [ ] 所有 JSON 字段、数据库列均为驼峰，前后端类型定义（如 TS interface）与 3.1/3.2 完全一致（含列类型映射）
- [ ] 任何请求/响应/日志中不向前端暴露他人数据或 `userId`

### 功能路径（对照第 2 节场景逐条自动化）
- [ ] 创建：与"创建"Requirement 的 8 个 Scenario 一一对应全绿（缺失/纯空白/超 200 各自独立断言；含类型错配、备注超长、配额已满）
- [ ] 列表：默认分页、三种 status 过滤、**静态数据集**翻页无重无漏、非法 status/limit、cursor 篡改/跨用户重放/过期全绿
- [ ] 单查：200 / 400 / 404 三路，且 404 响应体与 PATCH、DELETE 对同一 id 逐字节一致
- [ ] 编辑：部分更新不串改他字段、`notes:null` 清空、成功变更后 `version` +1、幂等无操作 200 且 `version`/`updatedAt` 不变、`NO_UPDATES` 仅 `{}`/仅 version 触发
- [ ] 删除：204 + 物理删除可证实、重复删除与删他人均 404；前端按契约将 DELETE 404 静默处理（前端测试或走查记录）

### 异常路径
- [ ] 401：未带/无效/过期令牌 × 全部 5 个端点
- [ ] 400：`VALIDATION_FAILED`（含各字段类型错配）、`UNKNOWN_FIELD`、`IMMUTABLE_FIELD`、`MALFORMED_REQUEST`、`INVALID_CURSOR`、`NO_UPDATES`、`INVALID_TODO_ID` 各有测试
- [ ] 404：`TODO_NOT_FOUND`（不存在/非本人/重复删除三来源）响应体逐字节一致；响应头除白名单（`Date`、`X-Trace-Id`）外一致
- [ ] 409：`VERSION_CONFLICT` 覆盖落后/超前/同版本并发三种（并发断言**成功数==1**），返回 `current` 快照且原数据未被覆盖
- [ ] 409：`QUOTA_EXCEEDED`——第 5001 条创建被拒且无写入
- [ ] 429：1 分钟第 31 次写请求返回 429 + `Retry-After`，窗口滑过后恢复；第 121 次读请求同理
- [ ] 413：64KB+1 请求体返回 413 且未进入 JSON 解析
- [ ] 500：注入 DB 故障 → `INTERNAL` 仅含固定文案与 `traceId`；断言响应不含堆栈/SQL/路径字符串

### 质量门槛
- [ ] 单测覆盖第 2 节全部 Scenario，无 skip
- [ ] `scripts/check.sh` 全绿
- [ ] 性能：1 万条自有数据、**单并发、预热 100 次后采样 1000 次**，列表 P95 < 200 ms；`EXPLAIN` 证明走 `idx_user_done_created`；压测脚本与输出存档进 change 目录

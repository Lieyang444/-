# Capability: todo — 个人待办清单（已生效行为）

> 合流自 archive/2026-12-26-add-todo-list（V15 + R1–R6，spec v2 全量并入）。
> 测试锚点：backend `todo/TodoCreateTest`（11）、`todo/TodoListTest`（10）、`todo/TodoSingleTest`（4）、
> `todo/TodoPatchTest`（19，含判定顺序钉与双线程并发）、`todo/TodoDeleteTest`（5）、`todo/TodoGuardTest`（4，
> 限流/413/401 全局面）、`contract/ResponseShapeWhitelistTest`（TodoView 恰七键 + 分页容器恰两键 +
> 409 `data.current` 键集）、`SchemaMigrationTest`（V15 逐列）+ `contract.snapshot.json`；
> frontend `tests/todos.test.ts`（17）、`tests/todos-bff.test.ts`（8）、`tests/copy.test.ts`（en/zh 键集相等）。
> 性能取证：`changes/archive/2026-12-26-add-todo-list/perf/`（1 万条种子、单并发、预热 100 + 采样 1000，
> P95 双态达标 + EXPLAIN 索引证据 + 数据自清）。
> 契约背景：全局约定 A1–A6；`specs/auth`（JWT Bearer，`AuthContext.require().sub()` 是唯一归属来源）；
> `specs/error-codes.md`（本能力新增 `TODO_NOT_FOUND`/`INVALID_TODO_ID`/`VERSION_CONFLICT`/`NO_UPDATES`/
> `IMMUTABLE_FIELD`/`QUOTA_EXCEEDED` 六码并轨 `PAYLOAD_TOO_LARGE`）；游标单源 `common/CursorService`
> （specs/community R12 裁决）；`specs/bff-credentials`（写请求 `x-bff-client: 1`）。
> 落点裁决（批准期 design.md D1–D16，归档时并入正文，事实源不留两套话）：
> ① 路径恒 `/api/v1/todos*`（D1：spec v2 原词 `/api/todos` 会同时逃逸 SecurityConfig、CredentialPolicyFilter
> 写门、OpenApiConfig 三道按 `/api/v1` 结构搭建的门）；
> ② 游标复用 `common/CursorService` HMAC 五段载荷（D2：`bindA = userId`、`bindB = "todo"`、15min TTL；
> spec v2 的 base64url(JSON) 载荷变体不另立）；
> ③ `id` 服务端生成恒 **UUIDv7**（`Uuid7.next()`，小写，时间有序免 InnoDB 页裂），形状校验为**通用小写
> 36-hex** 正则（D3：v4 严格位校验会把自家 v7 id 挡在门外；字母集取小写闭集，大写混排按形状不符归 400）。

## 1. 模块边界

**In Scope：** 单用户私有 Todo 的 CRUD——B1 创建（标题必填、备注可选）、B2 列表（`all/active/done`
过滤 + keyset 游标分页 + `createdAt` 倒序）、B3 部分更新（title/notes/done 任意组合 + 乐观锁）、
B4 硬删除、B5 冲突检测（`version` 不符即拒，不自动合并）、B6 数据隔离（非本人一律等同"不存在"）、
B7 单条查询（404 语义与写端点同构）、B8 限额防线（写 30/min + 读 120/min 限流 429、单用户 5000 条
配额 409、请求体 64KB 413）；前端 `/todos` 页 + BFF 五条 1:1 登记 + 埋点三枚。

**Out of Scope（非目标）：** 多人协作（共享/指派/评论/可见性——本能力永远是单用户私有）；提醒、
截止日期、重复规则；子任务/标签/分组/置顶/手动排序；附件、富文本、全文搜索；批量操作；软删除与
回收站；多端离线同步与冲突合并（乐观锁只拒绝不合并）；服务端创建去重 / `Idempotency-Key`（连发
防重是前端职责：提交即禁用按钮 + in-flight 合并）；分页跨页快照一致性（keyset 只保证排序稳定）；
Todo 内容审核（仅创建者本人可见、无公开展示面，A4 审核范围是公开 UGC 与 AI 输出；若未来出现共享
途径须另开 change 补审核）；地图/坐标功能；管理端后台接口。

## 2. 核心场景

全局约定（R1–R6 共享）：归属只从 JWT 派生，**任何请求体/查询参数都不接受 `userId`**；请求/响应
JSON 与 DB 列恒驼峰；时间为 ISO 8601 UTC 含毫秒固定 formatter（`yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`，
不用 `Instant.toString()`——它会甩掉 `.000Z` 尾零）；长度一律按 **Unicode 码点数**；`title`/`notes`
trim 首尾空白（含换行，内部换行保留）后原样存储——仅剥除 `\u0000–\u001F` 中除 `\n`、`\t` 外的控制
字符，入库/响应前禁 HTML 转义（渲染转义是前端职责）；全部端点需 `Authorization: Bearer`，游客访问
任何 todo 端点 → `401 {code:"AUTH_REQUIRED"}`（下文不再逐条重复）；`code` 是唯一稳定契约，
`message` 仅英文 fallback（A1，UI 按 `code` 查前端字典）。

### R1 创建待办 `POST /api/v1/todos`
系统 SHALL 允许已登录用户创建只属于自己的待办，标题 trim 后按码点数 1–200。

#### Scenario: 正常创建
- **WHEN** 已登录用户 POST `/api/v1/todos`，body `{"title":"买牛奶"}`
- **THEN** 返回 `201`，`data` 为完整 Todo（恰七键），`done=false`、`version=0`、`createdAt==updatedAt`
- **AND** 数据库新增一行，`userId` 等于令牌中的用户 id（不是请求里的任何字段）

#### Scenario: 标题合法但含首尾空白
- **WHEN** 提交 `{"title":"  买牛奶  "}`
- **THEN** 返回 `201`，存储与返回的 `title` 均为 `"买牛奶"`（trim 后）

#### Scenario: 标题缺失/纯空白/超长（异常）
- **WHEN** body 缺 `title`、或 `title` 为 `""`/`"   "`、或 trim 后码点数 > 200
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `{field:"title"}`
- **AND** 不产生任何数据写入

#### Scenario: 字段类型不符（异常）
- **WHEN** 任一字段类型不符：`title:null`、`title:123`、`notes:123`、`notes:["a"]` 等（非声明类型，
  含显式 `null` 于非 nullable 字段）
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 列出每个不合规字段，且不产生写入

#### Scenario: 备注超长（异常）
- **WHEN** 提交 `notes` trim 后码点数 > 2000
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `field:"notes"`

#### Scenario: 未知字段（异常）
- **WHEN** body 出现 `title`/`notes` 之外的字段（如 `userId`、`done`、`status`）
- **THEN** 返回 `400 {code:"UNKNOWN_FIELD"}` 指明非法字段名，不产生写入（严禁借创建指定归属/初始状态）

#### Scenario: JSON 无法解析（异常）
- **WHEN** body 不是合法 JSON
- **THEN** 返回 `400 {code:"MALFORMED_REQUEST"}`

#### Scenario: 用户配额已满（异常，B8）
- **WHEN** 用户已有 5000 条待办时再 POST
- **THEN** 返回 `409 {code:"QUOTA_EXCEEDED"}`，不产生任何数据写入
- **AND** 判定在校验通过后、INSERT 前（count-then-insert 竞窗为 MVP 接受项，超卖上界=并发写数）

### R2 列表查询 `GET /api/v1/todos`
系统 SHALL 返回当前用户的待办分页列表，绝不混入他人数据。分页契约：keyset 分页**不承诺跨页快照**
——翻页期间增删改可能导致条目偏移；cursor 有效期 15 分钟以限制窗口。排序恒 `createdAt DESC, id DESC`
（DATETIME(3) 毫秒 + id 破平 = 全序）。

#### Scenario: 正常查询
- **WHEN** 用户 GET `/api/v1/todos`（无参数）
- **THEN** 返回 `200`，`data` 恰两键 `{items, nextCursor}`，`items` ≤ 20 条（默认 `limit=20`），
  按 `createdAt` 倒序（同刻按 `id` 倒序）；仅含本人 Todo；无待办时 `items=[]`、`nextCursor=null`

#### Scenario: 按状态过滤
- **WHEN** GET `/api/v1/todos?status=active`（或 `done`）
- **THEN** 返回 `200`，`items` 中 `done` 全部为 `false`（`done` 过滤则全部为 `true`）

#### Scenario: 游标翻页（静态数据集）
- **WHEN** 翻页期间数据无增删改，用户携带上一页返回的 `nextCursor` 再次 GET
- **THEN** 返回下一页且与上一页无重复项、全集无遗漏；到底后 `nextCursor=null`
- **AND** `nextCursor` 的签发判据是"取 `limit+1` 行探到还有一行"，容器无总数字段

#### Scenario: status 非法（异常）
- **WHEN** GET `/api/v1/todos?status=ARCHIVED`（枚举恒小写 `all|active|done`，默认 `all`）
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"status"}]}`

#### Scenario: limit 越界（异常）
- **WHEN** `limit=0` 或 `limit=101` 或 `limit=abc`
- **THEN** 返回 `400 {code:"VALIDATION_FAILED", fieldErrors:[{field:"limit"}]}`（约束：整数 1–100）

#### Scenario: cursor 无效（异常）
- **WHEN** `cursor` 解码失败/验签失败/绑定不符（跨用户重放）/已过期（>15 分钟）
- **THEN** 返回 `400 {code:"INVALID_CURSOR"}`，四种成因响应**逐字节一致**（经 `CursorService` 单源判词），
  不回退成"返回第一页"
- **AND** cursor 是不透明 HMAC 载荷（五段 `\u0001` 分隔 + `bindA=userId`、`bindB="todo"`），
  客户端不得解读或构造

#### Scenario: 数据隔离（异常/安全）
- **WHEN** 用户 A 查询列表，而库中存在用户 B 的待办
- **THEN** 响应 `items` 不含 B 的任何数据，也不含任何 B 的计数信息

### R3 单条查询 `GET /api/v1/todos/{id}`
系统 SHALL 提供单条查询端点，且其 404 语义与写端点逐字节同构（不可用于探测他人条目）。

#### Scenario: 正常查询
- **WHEN** GET `/api/v1/todos/{id}` 指向本人待办
- **THEN** 返回 `200` = Todo 对象（恰七键）

#### Scenario: 不存在 / 非本人（异常）
- **WHEN** `id` 为合形状 UUID 但不存在，或属于其他用户
- **THEN** 均返回 `404 {code:"TODO_NOT_FOUND"}`，固定判词不回显 id，响应体与 PATCH/DELETE
  对同一 id 的 404 逐字节一致（三面共享同一判词单源）

#### Scenario: id 形状非法（异常）
- **WHEN** `id` 不合小写 36-hex 形状（如 `123`、`<script>`、大写混排）
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`——形状闸先于查库，形状错不复用 404 防探测面

### R4 编辑待办 `PATCH /api/v1/todos/{id}`
系统 SHALL 支持部分更新 title/notes/done 的任意组合；`version` 必须等于服务端当前值（**不论大小**）
否则拒绝；提交字段但值全同为幂等成功（`version`/`updatedAt` 均不变）。
多错误判定顺序（自上而下，先命中先返回）：`429 RATE_LIMITED → 413 PAYLOAD_TOO_LARGE →
400 MALFORMED_REQUEST → 400 INVALID_TODO_ID → 404 TODO_NOT_FOUND → 400 IMMUTABLE_FIELD →
400 UNKNOWN_FIELD → 400 VALIDATION_FAILED（类型+长度一次列全 fieldErrors）→ 409 VERSION_CONFLICT
（附 current）→ 400 NO_UPDATES`。
NO_UPDATES 在 409 之后（D10 顺序钉）：`{}`/只带合法 `version` 时才是 NO_UPDATES——
坏 `version` + 空更新时 409 赢。变更恒走一条带 `WHERE version=?` 的乐观 UPDATE；
affected=0 时重读裁决：行没了 → 404，version 变了 → 409+current。

#### Scenario: 正常部分更新
- **WHEN** PATCH，body `{"done":true,"version":0}`（`version` 为客户端持有的当前值）
- **THEN** 返回 `200`，`done=true`、`version=1`、`updatedAt` 变新；未提交的 `title`/`notes` 原值不变

#### Scenario: 幂等无操作（双击完成走此路径）
- **WHEN** PATCH 提交的字段值与当前值**完全相同**（含 `notes:null` 对 `null`），且 `version` 等于当前值
- **THEN** 返回 `200` = 当前 Todo（`version`、`updatedAt` 均不变），不视为错误、不涨版本号

#### Scenario: 清空备注
- **WHEN** body 为 `{"notes":null,"version":v}`
- **THEN** 返回 `200`，`notes` 变为 `null`（`null` 是显式清除语义，缺省则不修改）

#### Scenario: 版本冲突（异常）
- **WHEN** 携带的 `version` ≠ 服务端当前值（落后如服务端 1 传 0；**或超前如服务端 1 传 999**）
- **THEN** 返回 `409 {code:"VERSION_CONFLICT"}`，响应体附 `data.current`（服务端当前 Todo 快照，
  恰七键无 userId），数据不被覆盖

#### Scenario: 同版本并发（异常）
- **WHEN** 两个客户端携带**相同** `version` 同时 PATCH 同一待办
- **THEN** 恰好一个 `200`（version +1），另一个 `409 VERSION_CONFLICT`（成功数==1）

#### Scenario: 空更新（异常）
- **WHEN** body 为 `{}`，或只有 `version` 一个字段（且 `version` 合法）
- **THEN** 返回 `400 {code:"NO_UPDATES"}`，数据与 `version` 均不变

#### Scenario: version 缺失或非整数（异常）
- **WHEN** body 不含 `version` 且**至少带了一个可更新字段**（如 `{"title":"x"}`），或 `version`
  为字符串/小数/负数
- **THEN** 返回 `400 {code:"VALIDATION_FAILED"}`，`fieldErrors` 含 `field:"version"`
- **AND** `{"version":0}`（version 合法但无更新）走 NO_UPDATES；`{"version":999}`（version 非法值
  且与当前不符）走 409——409 优先于 NO_UPDATES

#### Scenario: 更新后标题非法（异常）
- **WHEN** PATCH 将 `title` 改为空串/纯空白/trim 后码点 > 200，或将 `notes` 改为 > 2000
- **THEN** 返回 `400 VALIDATION_FAILED` 并带对应 `fieldErrors`，`version` 不递增

#### Scenario: 修改不可变字段（异常）
- **WHEN** body 包含 `id`、`createdAt`、`userId` 任一
- **THEN** 返回 `400 {code:"IMMUTABLE_FIELD"}` 指明字段名（判定在 UNKNOWN_FIELD 之前）
- **AND** 出现白名单（title/notes/done/version）之外的其他字段 → `400 UNKNOWN_FIELD`

#### Scenario: 目标不存在 / 非本人（异常）
- **WHEN** 的 `id` 不存在，或存在但属于其他用户
- **THEN** 两种情况**均**返回 `404 {code:"TODO_NOT_FOUND"}`（响应完全一致，不可据此探测他人 id）

#### Scenario: id 形状非法（异常）
- **WHEN** 路径 `id` 不合小写 36-hex 形状
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### R5 删除待办 `DELETE /api/v1/todos/{id}`
系统 SHALL 支持硬删除本人待办；对不存在与非本人条目行为一致。
前端契约：DELETE 收到 `404 TODO_NOT_FOUND` 视同"已删除"，静默移除条目，不向用户报错
（双击删除第二次即此路径）。

#### Scenario: 正常删除
- **WHEN** DELETE 指向本人待办
- **THEN** 返回 `204`（无响应体）；该行被物理删除，随后 GET 该 id 返回 `404 TODO_NOT_FOUND`

#### Scenario: 重复删除（异常）
- **WHEN** 对同一 id 第二次 DELETE
- **THEN** 返回 `404 {code:"TODO_NOT_FOUND"}`（不返回"已删除"之类的差异信息）

#### Scenario: 删除非本人 / 不存在（异常）
- **WHEN** DELETE 指向他人 id 或任意形状合法的不存在 UUID
- **THEN** 均返回 `404 {code:"TODO_NOT_FOUND"}`，他人数据不受影响

#### Scenario: id 形状非法（异常）
- **WHEN** 路径 `id` 不合小写 36-hex 形状
- **THEN** 返回 `400 {code:"INVALID_TODO_ID"}`

### R6 全局防线与失败面（B6/B8 + 兜底）
系统 SHALL 保证跨用户读写等价于 404，超额请求被限流/配额拦截，依赖故障时返回可识别且不含内部细节的错误。

#### Scenario: 请求体伪造归属被拒（异常）
- **WHEN** 任何写请求 body 中夹带 `userId` 字段
- **THEN** 按"未知字段/不可变字段"规则返回 `400`，归属永远只从令牌取

#### Scenario: 限流触发（异常，B8）
- **WHEN** 同一用户 1 分钟内第 31 次**写**请求（POST/PATCH/DELETE 共用 `todoWriteLimiter` 30/min），
  或第 121 次**读**请求（`todoReadLimiter` 120/min）；桶键 `"u:" + userId`
- **THEN** 返回 `429 {code:"RATE_LIMITED"}`，含 `Retry-After` 头（秒）；窗口滑过后恢复正常
- **AND** 限流判定在 JSON 解析之前（todo 专属双桶，与 auth 面预算隔离，design D6）；同时每个认证
  请求还各占用 R7 全局读写桶（`JwtAuthFilter`，`specs/auth` 面，同为 30/120 每用户每分钟）——
  记账互相隔离、闸门串行叠加，有效预算取两桶交集（perf 存档口径注）

#### Scenario: 请求体超限（异常，B8）
- **WHEN** 请求体字节数 > 64KB（如 64KB+1 的 notes）
- **THEN** 返回 `413 {code:"PAYLOAD_TOO_LARGE"}`，**不进入 JSON 解析**
- **AND** 控制器级字节闸按已到达体的 UTF-8 字节数计（D4：不依赖 Content-Length，分块上传同样兜住）

#### Scenario: 数据库不可用（异常）
- **WHEN** 任一端点执行时数据库连接失败
- **THEN** 返回 `500 {code:"INTERNAL", message:<固定文案>, traceId}`
- **AND** 响应**不得**包含异常类名、SQL 语句、文件路径、连接信息（`GlobalExceptionHandler` 单源，
  todo 侧断言经 handler 出口的响应无栈/SQL/路径）；traceId 记入服务端日志供关联

#### Scenario: 令牌过期（异常）
- **WHEN** accessToken 过期后调用任意端点
- **THEN** 返回 `401 {code:"AUTH_REQUIRED"}`，由前端走 refresh 流程重试

## 3. 数据结构

### 3.1 Todo 对象（响应投影 `TodoView`，恰七键，前后端/DB 一致驼峰）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | string | 小写 UUID（服务端生成恒 v7），不可变 | 主键 |
| `title` | string | 必填；trim 后 1–200 **码点** | 标题 |
| `notes` | string \| null | 可选；trim 后 ≤ 2000 **码点**；默认 `null` | 备注；`null` 表示无/已清空 |
| `done` | boolean | 必填；创建时恒为 `false` | 完成状态 |
| `version` | integer | ≥ 0，每次**成功的变更** +1（幂等无操作不变） | 乐观锁版本号 |
| `createdAt` | string | ISO 8601 UTC 含毫秒（固定 formatter），不可变 | 创建时间 |
| `updatedAt` | string | ISO 8601 UTC 含毫秒 | 最后变更时间 |

> `userId` 是服务端归属信息，**从不出现在任何请求/响应中**（响应形状白名单测试钉死）。
> 成功响应统一走封套 `{code:"OK", message, data}`；列表 `data` 恰两键 `{items, nextCursor}`；
> 409 `VERSION_CONFLICT` 附 `data.current`；`traceId` 仅 5xx；`fieldErrors` 仅 `VALIDATION_FAILED`；
> `429` 额外携带 `Retry-After` 头。全部端点共用 `specs/error-codes.md` 的统一错误体。

### 3.2 持久化映射（Flyway `V15__todo.sql`，表 `todo`，utf8mb4）

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | `CHAR(36) PRIMARY KEY` | UUIDv7 小写（时间有序，InnoDB 免页裂，D3） |
| `userId` | `CHAR(36) NOT NULL`，FK → `users(id)` | 归属列，仅在服务端 |
| `title` | `VARCHAR(200) NOT NULL` | utf8mb4 下 VARCHAR 按字符计，与 API 码点口径一致 |
| `notes` | `VARCHAR(2000) NULL` | 同上 |
| `done` | `TINYINT(1) NOT NULL DEFAULT 0` | |
| `version` | `INT UNSIGNED NOT NULL DEFAULT 0` | |
| `createdAt` | `DATETIME(3) NOT NULL` | UTC 写入（连接层 `connectionTimeZone=UTC` 钉）；毫秒精度保障 keyset 排序稳定 |
| `updatedAt` | `DATETIME(3) NOT NULL` | |

索引：`KEY idx_user_done_created (userId, done, createdAt, id)`——覆盖三种 status 过滤 + 排序 +
tiebreaker；`status=all` 走其 `(userId,…)` 前缀（EXPLAIN 证据见 perf 存档）。

### 3.3 端点与错误面速览（路径恒 `/api/v1/todos*`，D1）

| 端点 | 成功 | 错误面（除全局 401/429/500 外） |
|---|---|---|
| `POST /api/v1/todos` | `201` = Todo | `400 VALIDATION_FAILED / UNKNOWN_FIELD / MALFORMED_REQUEST`，`409 QUOTA_EXCEEDED`，`413` |
| `GET /api/v1/todos` | `200 {items, nextCursor}` | `400 VALIDATION_FAILED / INVALID_CURSOR` |
| `GET /api/v1/todos/{id}` | `200` = Todo | `400 INVALID_TODO_ID`，`404 TODO_NOT_FOUND` |
| `PATCH /api/v1/todos/{id}` | `200` = Todo（更新后或幂等现值） | `400 VALIDATION_FAILED / NO_UPDATES / UNKNOWN_FIELD / IMMUTABLE_FIELD / INVALID_TODO_ID / MALFORMED_REQUEST`，`404 TODO_NOT_FOUND`，`409 VERSION_CONFLICT`（附 `data.current`），`413` |
| `DELETE /api/v1/todos/{id}` | `204`（空体） | `400 INVALID_TODO_ID`，`404 TODO_NOT_FOUND` |

PATCH 请求白名单：`title`（出现则 trim 后 1–200 码点）、`notes`（出现则 ≤ 2000 码点，`null`=清空）、
`done`（boolean）、`version`（整数 ≥ 0，必须等于服务端当前值，不符不论大小 → 409）。

### 3.4 前端落点（D15）

- `frontend/src/lib/todos.ts`：类型 + 查询拼串（默认值省略、`status→limit→cursor` 确定性顺序、
  cursor 逐字节透传）+ fetch 四操作 + `todoDeleteIsGone`（404+`TODO_NOT_FOUND` 静默判定）+
  `todoErrKey`（错误码→文案键，未登记码回退 `todo.err.generic`）。
- BFF 五条 1:1 登记（`/api/bff/todos*`，`auth:true`，写侧 `write:true`，零业务逻辑；游客 401 零上游调用）。
- 页面 `/todos`（客户端岛）：先 `fetchMe`，游客 → 引导登录不发列表请求；列表/all·active·done 过滤/
  加载更多/新建/toggle/删除；toggle 不做乐观更新，`VERSION_CONFLICT` → 重取该行呈现服务端现值；
  删除 404 静默移除。埋点 `todo_create`/`todo_toggle`/`todo_delete` 仅在服务端确认后上报
  （`docs/tracking-events.md` 已登记；服务端零新事件，A5）。
- 双语文案键 `todo.*` 与 `todo.err.*`（`copy/{en,zh}.ts`，键集相等由 `copy.test.ts` 钉）。

## 验收（归档时全绿）

- 路由/DTO/表列 grep 核查：无 `batch`/`remind`/`tag`/`parentId`/`share`/`idempotencyKey` 越界词；
  JSON 字段、DB 列、TS 类型与 3.1/3.2 一致；任何请求/响应/日志不暴露他人数据或 `userId`
  （`ResponseShapeWhitelistTest` 逐键钉）。
- 第 2 节全部 Scenario 一对一自动化（第 0 节测试锚点 53 + 25），无 skip；404 三面逐字节一致、
  409 覆盖落后/超前/同版本并发（成功数==1）、`QUOTA_EXCEEDED` 第 5001 条拒且无写入、
  429 读写双桶 + `Retry-After`、413 未进 JSON 解析、500 无栈/SQL/路径。
- 前端：`todos.test.ts`/`todos-bff.test.ts`/`copy.test.ts` 绿；`tsc --noEmit` 零错。
- 性能：1 万条自有数据、单并发、预热 100 + 采样 1000，列表 P95 < 200ms（all/active 双态）；
  `EXPLAIN` 证走 `idx_user_done_created` 与 `(userId,…)` 前缀；脚本与输出存档
  `changes/archive/2026-12-26-add-todo-list/perf/`，压测数据用后清净。
- `scripts/check.sh` 全绿。

# Design: add-todo-list（批准期对齐，2026-12-26）

> 本 change 的 proposal/spec v2 写于 2026-12-24（骨架期），批准时仓内已长出全套横切机制
> （auth/JWT、统一封套、限流桶、CursorService、BFF 登记制、契约门）。本节逐条裁决
> "spec 原词 ↔ 现行基建"的差异；**语义全部保持 spec 原样，落点一律换成现行单源**。
> 归档时这些更正写进 `openspec/specs/todo/spec.md` 正文，事实源不留两套话。

## D1 路径前缀：`/api/v1/todos`（spec 原词 `/api/todos`）
三道门全部按 `/api/v1` 结构搭建：SecurityConfig 的 permit 名单与 catch-all authenticate、
CredentialPolicyFilter 写门（`/api/v1/**` 非安全方法要 `x-bff-client`）、OpenApiConfig
写头文档（只挂 `/api/v1/**`）。孤立 `/api/todos` 会同时逃逸这三道门——实现期更正为
`/api/v1/todos`，BFF 侧对应 `/api/bff/todos*`。

## D2 游标：复用 `common/CursorService`（spec 原词 base64url(JSON) 载荷）
R12 已把 HMAC 游标收敛为全站单源（五段 `\u0001` 载荷 + 15min TTL + 两个不透明绑定槽）。
todo 取 `bindA = userId`、`bindB = "todo"`：解码失败/验签失败/跨用户重放/过期 四成因
同一 `INVALID_CURSOR` 同一判词，与 spec 要求逐条对得上。再写一份 JSON 载荷变体就是
R12 立碑要杀的"两份逐字重复"。

## D3 id：UUIDv7 生成 + 通用 UUID 形状校验（spec 原词 UUID v4）
database-conventions（V1/V13 注释钉死）主键恒 `CHAR(36)` UUIDv7（时间有序，InnoDB 免页裂），
生成用 `Uuid7.next()`。形状校验用 `PostAccessGate.UUID_SHAPE` 同款通用 36-hex 正则：
形状不符 → `400 INVALID_TODO_ID`，形状合但不存在/非本人 → `404`（探测面为零，v4 严格位
校验反而会把自家 v7 id 挡在门外）。spec 场景里的反例（`123`、`<script>`）行为不变。
一处收紧：todo 的字母集取**小写闭集**（PostAccessGate 原式含 `A-F`）——spec §3.1 钉死
"id 恒小写"，而 `Uuid7.next()` 产出的就是小写，收紧不会误伤自家 id；大写混排因此
按"形状不符"归 400 而不是白打一次查库（tasks 2.4 的大写混排钉即此口径）。

## D4 64KB 闸门：控制器级字节闸（容器 maxPostSize 只作用于 form，不适用）
写端点顺序恒为 `限流 → 64KB 字节闸 → JSON 解析`：`raw.getBytes(UTF_8) > 65536` 即
`413 PAYLOAD_TOO_LARGE`，不进入解析（spec"不进入 JSON 解析"由此成立；Content-Length
缺失的分块上传也被字节闸兜住，因为它读的是已到达的体本身）。

## D5 配额：第 5001 条 409 QUOTA_EXCEEDED
POST 校验通过后、INSERT 前 `SELECT COUNT(*) WHERE userId=? ≥ 5000` 拒。count-then-insert
的竞窗为 MVP 可接受项（超卖上界=并发写数，无正确性后果）；不做表级锁。

## D6 限流：两把 todo 专属桶，键 `u:` + userId
`app.rate-limit.todo-write-per-min: 30` / `todo-read-per-min: 120`，bean
`todoWriteLimiter` / `todoReadLimiter`，写法照 `RateLimitGate`（解析体之前先 acquire）。
不借用 R7 全局 auth 两桶——todo 的预算必须与 auth 面隔离，互相挤占是误伤源。

## D7 响应封装：`{code:"OK",message,data}` + @Schema 钉名（R12 springdoc 简名坑）
成功经既有 advice 封套。实体投影 `TodoView`（恰七键 id/title/notes/done/version/
createdAt/updatedAt），列表容器 `TodoListPage`（恰两键 items/nextCursor）。两个 record
都挂 `@Schema(name=…)`，防 springdoc 按简名合并的同名毒。`userId` 永不出现在任何响应。

## D8 `BodyFields` 提升到 `common`
community 的 package-private `BodyFields`（UNKNOWN/MALFORMED 区分语义与 todo 完全一致）
提为 `common.BodyFields`，community 各控制器只改 import、行为与测试一字不动。todo 的
PATCH 在其上叠加 IMMUTABLE 前置（id/createdAt/userId → `IMMUTABLE_FIELD`）与类型校验。

## D9 错误码
新增：`TODO_NOT_FOUND`（404，单查/PATCH/DELETE 三面逐字节同构，固定判词不回显 id）、
`INVALID_TODO_ID`（400）、`VERSION_CONFLICT`（409，体附 `data.current` 服务端快照）、
`NO_UPDATES`（400）、`IMMUTABLE_FIELD`（400，fieldErrors 指明字段）、
`QUOTA_EXCEEDED`（409）、`PAYLOAD_TOO_LARGE`（413）。
复用：`VALIDATION_FAILED` / `UNKNOWN_FIELD` / `MALFORMED_REQUEST` / `INVALID_CURSOR` /
`RATE_LIMITED`(+Retry-After) / `AUTH_REQUIRED` / `INTERNAL`(+traceId)。全部登记
`openspec/specs/error-codes.md`。

## D10 PATCH 判定顺序（spec 明文自上而下）
`429 → 413 → MALFORMED → INVALID_TODO_ID → 404 → IMMUTABLE/UNKNOWN → VALIDATION_FAILED
（类型+长度，一次列全 fieldErrors）→ 409 VERSION_CONFLICT（附 current）→ NO_UPDATES`。
NO_UPDATES 在 409 之后：`{}`/只带 version 且 version 合法时才是 NO_UPDATES——spec 顺序
如此，测试按顺序钉（坏 version + 空更新 → 409 赢）。之后：白名单字段全等当前值（含
`notes:null` 对 `null`）→ 幂等 200 现值；否则乐观 UPDATE 一条。

## D11 时间与码点
`createdAt/updatedAt` DB `DATETIME(3)` UTC；响应恒 `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`
（`Instant.toString()` 会甩掉 `.000Z` 尾零，不用它）。长度口径 `String.codePointCount`；
trim 全端（含换行），剥除 `\u0000–\u001F` 中除 `\n`/`\t` 外的控制字符，其余原样存储。

## D12 乐观锁并发
变更走 `UPDATE todo SET …, version=version+1, updatedAt=? WHERE id=? AND userId=? AND version=?`；
affected=0 时重读：行没了 → 404，version 变了 → 409+current。同版本并发脚本双线程断言
成功数==1。version 语义：仅成功变更 +1；幂等无操作不动 version/updatedAt。

## D13 列表 keyset
排序恒 `createdAt DESC, id DESC`（DATETIME(3) 毫秒 + id 破平 = 全序）；游标谓词
`(createdAt < ? OR (createdAt = ? AND id < ?))`，`status=all` 走 `(userId,…)` 前缀、
过滤态走 `idx_user_done_created`。取 size+1 判 `nextCursor`，无总数字段（spec 容器两键）。
不承诺跨页快照（spec 明文）。

## D14 500 防线取证方式
`INTERNAL`+traceId 的封套由 `GlobalExceptionHandler` 单源保证（既有测试已钉 5xx 脱敏）；
"真拔库"故障注入会炸穿测试上下文（共享池），不为此建基建——todo 侧断言经 handler 出口
的响应不含栈/SQL/路径即可，故障演练留给活体取证阶段的观察项。

## D15 前端落点
`lib/todos.ts`（类型 + 查询拼串 + fetch 四操作 + `todoDeleteIsGone` 404 静默判定 + 错误码
→文案键映射）；BFF 五条 1:1 登记（auth:true，写侧 write:true，零业务）；页面 `/todos`
客户端组件（列表/all·active·done 过滤/加载更多/新建/toggle/删除，401 → 引导登录）；
埋点 `todo_create` / `todo_toggle` / `todo_delete` 登记入 `docs/tracking-events.md`。
服务端零新事件（A5）。页面即 spec 的全部前端职责——spec 无 UI 场景，样式从简。

## D16 迁移可重复性
Flyway 版本 **V15**；`AbstractIntegrationTest.resetDatabase()` 清表清单加 `todo`
（FK→users，跟现有 FK_CHECKS=0 段）；`SchemaMigrationTest` 逐列比对纳入新表。

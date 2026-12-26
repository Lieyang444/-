# Tasks: add-todo-list（批准期重写，2026-12-26）

> v1 任务书（12-24 骨架期）的 1.x 地基四项已被先行 change 全部落成：
> 技术栈定稿（revise-stack-nextjs）、最小登录+JWT（add-account-profile，含 401 三路）、
> 统一错误体（architecture §3.3 + GlobalExceptionHandler，5xx 脱敏+traceId 已钉）、
> 滑动窗口限流（SlidingWindowRateLimiter + 各面桶）——**复用未重建**，本任务书从
> "todo 模块自身"起步。落点与偏离裁决一律见 `design.md`（D1–D16）。
> 每项隐含 TDD（先写失败测试）；路径恒 `/api/v1/todos*`（D1）。

## 1. 地基

- [x] 1.1 `V15__todo.sql`：spec §3.2 列型逐格落（CHAR(36) PK、utf8mb4_0900_ai_ci、
      `VARCHAR(200)/VARCHAR(2000)`、`TINYINT(1)`、`INT UNSIGNED`、DATETIME(3)×2、
      `idx_user_done_created (userId, done, createdAt, id)`、FK userId→users）
      — 验证：`SchemaMigrationTest` 逐列纳入 + dev/test 库 `information_schema` 无 spec 外列
- [x] 1.2 机制复用接线：`BodyFields` 提 `common`（community 各 import 改道，测试一字不改
      全绿，D8）；`todoWriteLimiter(30)/todoReadLimiter(120)` 桶 bean +
      `app.rate-limit.todo-*` 键（D6）；`AbstractIntegrationTest` 清表清单加 `todo`
      — 验证：全量后端测试绿

## 2. 端点（对照 spec 第 2 节 Scenario 逐条先红）

- [x] 2.1 `POST /api/v1/todos`：正常/trim/标题三态校验/类型错配**列全** fieldErrors/
      备注超长/UNKNOWN_FIELD（含 `userId` 借道拒收）/MALFORMED/配额第 5001 条 409；
      201 恰七键 + `done=false,version=0,createdAt==updatedAt` + userId 只从 JWT 来
      — 验证：TodoCreateTest 全绿
- [x] 2.2 `GET /api/v1/todos`：默认序 `createdAt DESC,id DESC`（DATETIME(3) 撞值钉）、
      三过滤、limit 1–100 缺省 20（0/101/abc → VALIDATION_FAILED field=limit）、
      status 枚举、静态集翻页无重无漏到底 `nextCursor=null`、容器恰两键
      `{items,nextCursor}`、数据隔离 — 验证：TodoListTest 全绿
- [x] 2.3 游标四成因（篡改/跨用户/过期/不可解码）同 `INVALID_CURSOR` 同判词、回退第一页
      即红；过期游标经包内 exp 注入口造（同 PostsFeedTest 判例）
      — 验证：TodoListTest 游标组
- [x] 2.4 `GET /api/v1/todos/{id}`：200 = Todo；不存在/非本人 → 404 与 PATCH/DELETE
      **逐字节同构**；形状非法 → 400 `INVALID_TODO_ID`（`123`/`<script>`/大写混排各钉）
      — 验证：TodoSingleTest
- [x] 2.5 `PATCH /api/v1/todos/{id}`：部分更新不串字段、幂等无操作 200 且
      version/updatedAt 不动、`notes:null` 清空、409 落后/超前均拒且附 `data.current`
      原数据不覆、同版本双线程并发**成功数==1**、判定顺序链（429→413→MALFORMED→
      INVALID_ID→404→IMMUTABLE/UNKNOWN→VALIDATION→409→NO_UPDATES 各取一对钉）、
      version 缺失/字符串/小数/负数 → VALIDATION_FAILED field=version、更新后超长不递增
      — 验证：TodoPatchTest
- [x] 2.6 `DELETE /api/v1/todos/{id}`：204 空体 + 物理删可证、重复删/删他人 404 同构
      — 验证：TodoDeleteTest
- [x] 2.7 防线：写 31 次/读 121 次 429+`Retry-After`+窗口滑过恢复（限流测试判例）、
      64KB+1 → 413 且未进解析、游客五端点恒 401 `AUTH_REQUIRED`（链上真 HTTP）
      — 验证：TodoGuardTest

## 3. 契约

- [x] 3.1 快照重生成：`paths +2 / operations +5`、`TodoView`/`TodoListPage` schema 出现、
      写侧自动挂 required `x-bff-client` — 验证：人工核对差集纯增量
- [x] 3.2 `ResponseShapeWhitelistTest` 加 TodoView 恰七键 / 列表容器恰两键 /
      409 的 `data.current` 同七键 — 验证：契约套件绿
- [x] 3.3 全量后端 `mvn test` 绿 — 验证：0 failures

## 4. 前端

- [x] 4.1 `lib/todos.ts`：TodoView 类型、`todosListQuery`（缺省项不发）、四操作 fetch、
      `todoDeleteIsGone`（404 静默契约纯函数 + 注释钉）、错误码→文案键 — 验证：
      `tests/todos.test.ts` 红→绿
- [x] 4.2 BFF 五条 1:1 登记（`todos` GET/POST + `todos/[id]` GET/PATCH/DELETE，
      auth:true 写侧 write:true）+ 透传钉（查询串含游标字符原样、429 retry-after 穿透、
      缺 x-bff-client 的写被 BFF 门挡） — 验证：`tests/todos-bff.test.ts` 绿
- [x] 4.3 页面 `/todos`（列表/三过滤/加载更多/新建/toggle/删除，401 引导登录）+
      埋点 `todo_create/todo_toggle/todo_delete` 接 `track()` + `docs/tracking-events.md`
      登记 — 验证：tsc 干净 + vitest 全绿 + 埋点表三行在

## 5. 性能（v1 tasks 3.1 原样继承）

- [x] 5.1 单用户 1 万条种子、单并发、预热 100 采样 1000，列表 P95 < 200ms；
      `EXPLAIN` 证走 `idx_user_done_created`（过滤态）与 `(userId,…)` 前缀（all）；
      脚本与输出存档本目录 `perf/` — 验证：存档文件存在 + 达标；压测数据用后清净

## 9. 收尾

- [x] 9.1 `error-codes.md` 登记 D9 七新码（todo 为事实源）
- [x] 9.2 `sh scripts/check.sh` PASS（后端全量 + tsc + vitest）
- [x] 9.3 活体取证（**先经用户同意**，2026-12-26 用户批准"执行活体取证"后起 :8090+
      :3000 双服务）。15/15 全绿：游客 GET `/api/bff/todos` → 401 `AUTH_REQUIRED`（零上游）；
      register 201 会话 cookie 落地；创建 A/B/C 均 201 恰七键；toggle B → 200 `done=true
      version=1`；all=3 / active=A,C / done=B；`limit=2` 翻页 2+1 无重无漏、到底
      `nextCursor=null`；改 A 标题 200 `version=1`；stale version PATCH → 409
      `VERSION_CONFLICT` 附 `data.current.version=1`；DELETE B → 204，随后 GET 404 与
      再 DELETE 404 字节一致（`TODO_NOT_FOUND`）；SQL 种子至 5000 后真写面 POST 第
      5001 条 → 409 `QUOTA_EXCEEDED`；连打 PATCH 第 22 次写（全链已耗 8 格写桶）→ 429
      `RATE_LIMITED` + `Retry-After: 59`；取证数据 residue=0，双服务用后停服
- [x] 9.4 归档：第 2 节各 Requirement 合入新建 `openspec/specs/todo/spec.md`
      （R1–R6 编号，D1/D2/D3 偏离更正写进正文）；两 README 索引同步；目录移入
      `changes/archive/<date>-add-todo-list/` — 验证：check.sh 复跑绿 + 无残留旧路径。
      复跑 `RESULT: PASS`（30 [ok]，exit 0，"无进行中 change"）；全库 grep
      `changes/add-todo-list`（除归档路径与合流自标注外）零命中
- [x] 9.5 提交（实现与文档归档分两笔）：实现笔 `7d51c32`（V15+五端点+前端+perf，
      tasks 1.x–5.1）；文档笔随后（specs/todo 合流、error-codes 六新增+三并轨、
      双 README 索引、本目录归档移动与 9.x 勾选）

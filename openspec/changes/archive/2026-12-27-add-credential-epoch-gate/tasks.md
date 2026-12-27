# Tasks: add-credential-epoch-gate

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 后端单测命令：`cd backend && mvn -o -B test -Dtest=<类名>`（多类用逗号分隔，`+` 会报错）。

## 0. 前置：既有测试偶发缺陷（提案期发现，非本 change 引入）

- [x] 0.1 `SchemaMigrationTest.articleEngagementTablesSchemaInPlace`（`support/SchemaMigrationTest.java:725`）
      的自清理写成单趟 `DELETE FROM article_comments WHERE articleId = ?`，而同用例把顶层评论与其回复
      以**同一个 `createdAt`** 插入 → 同一语句内两行的删除次序由索引同刻决胜位决定，回复未先走时
      `fk_ac_parent`（自引用 RESTRICT）就咬 → **整条 `mvn test` 随机红**。
      实测取证：同一 commit、代码零改动，连跑两次 `mvn -o -B test -Dtest=SchemaMigrationTest`
      → run 1 `17/17 绿`、run 2 报
      `articleEngagementTablesSchemaInPlace:725 ? DataIntegrityViolation … fk_ac_parent`；
      `mvn -B test` 全量 likewise 随机红 ⇒ `scripts/check.sh` 的 `RESULT:` 不稳定。
      修复：把测试清理改成与生产路径**同形**的两趟删（`PostService.java:172-173` 正是先
      `parentCommentId IS NOT NULL` 再顶层——产品里从来没错，错的是这条断言的收尾），
      即在第 725 行前补一趟 `DELETE … WHERE articleId = ? AND parentCommentId IS NOT NULL`。
      这同时让该用例**更值钱**：它顺手演示了 D9 真正要说的话（明细的删除次序是应用层的责任）。
      范围：仅测试文件一行，零产品代码、零 SQL 迁移、零契约影响。
      — 验证：`for i in 1 2 3; do mvn -o -B test -Dtest=SchemaMigrationTest; done` 三次全绿

## 1. 数据层（V21）

- [x] 1.1 `backend/src/test/java/com/myfirstproject/backend/support/SchemaMigrationTest.java` 新增
      `credentialEpochColumnInPlace`：①`information_schema` 钉 `users` 的 `passwordChangedAt` 为
      `datetime`/`IS_NULLABLE=YES` 且 `ORDINAL_POSITION = passwordHash + 1`；②走**真实注册路径**
      （`POST /api/v1/auth/register` 或 `AuthService`）后该列 SHALL 为 NULL；③走改密路径后该列
      SHALL 非空。— 验证：`mvn -o -B test -Dtest=SchemaMigrationTest` **红**（列不存在），红态原文贴本节末
- [x] 1.2 新建 `backend/src/main/resources/db/migration/V21__credential_epoch.sql`：
      单条 `ALTER TABLE users ADD COLUMN passwordChangedAt DATETIME(3) NULL COMMENT … AFTER passwordHash;`，
      **零回填**（design D2），文件头注释写清"为什么注册不写这列"与"为什么号位取 21"。
      — 验证：1.1 的①②转绿；`migrationsAppliedFromEmptyDatabase` 号位清单追加 `"21"` 后同绿
- [x] 1.3 `SchemaMigrationTest.migrationsAppliedFromEmptyDatabase` 的 `containsExactly(...)` 补 `"21"`。
      — 验证：`containsExactly` 失败信息里 pending 为空、applied 尾项为 21

## 2. 代次闸门（读面）

- [x] 2.1 `backend/src/test/java/com/myfirstproject/backend/auth/PasswordChangeTest.java` 新增
      `s13_1_oldAccessDiesImmediately`：注册拿 access A → 改密 204 → 用 A 打 `GET /api/v1/auth/me`
      SHALL 401 且响应体逐字节等于 `{"code":"TOKEN_INVALID","message":"Session is no longer valid. Please sign in again."}`；
      同用例内断 `POST /api/v1/auth/logout` 用同一个 A 仍 204（S13.5）。
      — 验证：**红**（实测当前是 200，即 2026-12-26 功能测试取证的那条事实），红态原文留档
- [x] 2.2 `AuthStatusGate`：新增 `record Gate(UserStatus status, Instant passwordChangedAt)` 与
      `gateOf(String)`（一条 SQL 取 `status, passwordChangedAt`；空行 → `Gate(DELETED, null)`）；
      `statusOf` 改为委托 `gateOf(...).status()`。`rejectionFor`/`assertActive` 签名与语义零变化。
      — 验证：既有 `AuthStatusStateMachineTest` / `PasswordChangeTest` 全绿（纯重构不改行为）
- [x] 2.3 `JwtAuthFilter`：状态裁决处取 `gate`，在既有 `rejectionFor` 判定**之后**追加代次判定
      （`passwordChangedAt != null && claims.iat() <= epochSecond` → 写 401 `TOKEN_INVALID` 封套），
      与状态裁决同一 `if` 块内故 `logout` 豁免自动继承。新增私有 `rejectTokenInvalid(...)`。
      — 验证：2.1 转绿
- [x] 2.4 `PasswordChangeTest` 补 `s13_2_newAccessSurvivesAfterChange`（改密后用新密码 login 拿 B →
      `GET /auth/me` 200，且 B 连打两次仍 200）与 `s13_3_neverChangedAccountUnaffected`
      （`passwordChangedAt IS NULL` 的账户，其注册 access 在受保护端点照常 200）。
      — 验证：两条转绿；顺带证 D2「注册不写该列」不是笔误而是设计
- [x] 2.5 `AuthStatusGateQueryReuseTest`（新，纯单测、不起 Spring）：用计数 `JdbcTemplate` 子类
      驱动 `gateOf`，断一次 `gateOf` 恰发一条 SQL，且 `statusOf` 与 `gateOf` 返回同源两值。
      — 验证：新类绿；`mvn -o -B test -Dtest=AuthStatusGateQueryReuseTest`
- [x] 2.6 `AuthService.changePassword`（`:231-233`）的 UPDATE 加 `passwordChangedAt = ?`，
      与 `updatedAt` 复用同一个 `now`。— 验证：1.1 的③转绿；`PasswordChangeTest` 全绿

## 3. 契约与全量

- [x] 3.1 `cd backend && mvn -o -B test` 全量绿。**预期 `OpenApiContractSnapshotTest` 与
      `ResponseShapeWhitelistTest` 零改动即绿**——本 change 不新增端点、不改任何响应形状；
      这两道门若变红，按 design 越界处理（先回退改动再判断），不得靠重生成快照消红。
      — 验证：surefire 聚合 0 败 0 错
- [x] 3.2 `openspec/specs/error-codes.md:14` 的 `TOKEN_INVALID` 行"产生方"列补记
      `后端 access 代次闸门`，S 号引 R13 新场景。— 验证：该文件行数不变（零增删行）、零新增顶层码 [no-test：纯登记，码集未变]

## 4. 活体复验（不入自动门禁，交用户执行/见证）

- [x] 4.1 dev 起服务（`scripts/dev.sh` 或 `cd backend && mvn -o -B spring-boot:run` + `cd frontend && npm run dev`），
      走 BFF 与后端两层：注册 → 改密 → **旧 access 打 `/api/v1/auth/me` 应为 401**（这正是本轮修复的
      验收点，功能测试当时实测 200）→ 新密码重登 → 200；BFF 层改密后 `at`/`rt` Cookie 清空且
      下一次受保护请求不出现刷新循环。测毕按外键逐表复原测试数据。
      — 验证：`users` 表该测试行删除后计数回到测前值；`:8090`/`:3000` 停服

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿并记跑量（类数/跑数/败/错/跳过，从 surefire 报告聚合而非 stdout）
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff（重点：判定顺序未挤掉 R9 状态码、
      豁免面未扩大、`error-codes.md` 零新增码、快照零变化）
- [x] 9.3 归档：`specs/auth/spec.md` 合流（ADDED R13 追加至 R12 之后 + MODIFIED R11 整块替换）；
      同笔更新 `specs/auth` 数据结构段 `users` 增 `passwordChangedAt` 行、模块边界"明确不做"补
      access 黑名单/秘密轮换的指认、测试锚点补新类；`changes/README.md` 进行中→已归档长条目、
      `specs/README.md` auth 行更新至本日；目录 `mv` 入 `changes/archive/2026-12-26-add-credential-epoch-gate/`
      （见 openspec/AGENTS.md）
- [x] 9.4 两笔提交：实现（`feat: 凭据代次闸门…tasks 1.x–3.x`）与文档归档（`docs(openspec): …`），
      正文用 here-doc `git commit -q -F - <<'EOF'` 防超限

---

### 红态证据（实现期回填）

- 1.1：`mvn -o -B test -Dtest=SchemaMigrationTest` → `Tests run: 18, Failures: 0, Errors: 1`，
  唯一红项即新用例（V21 未落库前 information_schema 查不到该行，正是"列不存在"的正确红态）：

  ```
  com.myfirstproject.backend.support.SchemaMigrationTest.credentialEpochColumnInPlace <<< ERROR!
  org.springframework.dao.EmptyResultDataAccessException: Incorrect result size: expected 1, actual 0
      at ...SchemaMigrationTest.credentialEpochColumnInPlace(SchemaMigrationTest.java:746)
  ```

  实现期更正（偏离登记）：1.1 原文要求 ①②③ 三条断言都落在 `SchemaMigrationTest`，实际落地为
  ①（DDL 形状 + 漏列即 NULL）与②（`insertUser` 桩不含该列，等价注册路径）留在本类，
  ③"改密路径写入该列"移到 `PasswordChangeTest.s13_1`（那里有真实的改密链路，
  在纯 schema 类里手工 `UPDATE` 反而测不到 `AuthService` 是否真写了这列）。覆盖未减，只是归位。
- 2.1：`mvn -o -B test -Dtest=PasswordChangeTest` → `Tests run: 11, Failures: 2, Errors: 1`
  （s13_1/s13_2/s13_4 三条命中预期红；s13_3「从未改密不可影响」与 s13_5「状态闸门优先」
  在代次闸缺席时本应绿，符合预期）：

  ```
  s13_1_oldAccessDiesImmediately:254 [改密成功即推进代次] Expecting actual not to be null
  s13_4_epochBoundaryIsInclusiveNotExclusive:316 [<= 的取舍方向：宁可误杀一次重登，也不让同秒签发的旧票
      活到 exp（那是整整 15 分钟）] expected: 401  but was: 200
  s13_2_newAccessSurvivesAfterChange:276 NullPointer Cannot invoke
      "java.time.Instant.getEpochSecond()" because "epoch" is null
  ```

  `s13_4` 的 `but was: 200` 就是 2026-12-26 功能测试取证的那条事实本身（改密后旧 access 仍可用）。
- 3.1：`mvn -o -B test` → `Tests run: 449, Failures: 0, Errors: 0, Skipped: 5`（5 跳过为 `QaEvalTest` 4 +
  `QaRealProviderSmokeTest` 1，历来不入 CI）。两道契约门零改动即绿：
  `OpenApiContractSnapshotTest` 2/2、`ResponseShapeWhitelistTest` 13/13；
  `git status` 里 `contract.snapshot.json` 未出现在改动清单，即本 change 未触响应形状。
- 9.1：`sh scripts/check.sh` → `RESULT: PASS`（111s）。跑量按本任务口径从 surefire `.txt` 聚合，
  得 `73 类 / 452 跑 / 0 败 / 0 错 / 5 skip`；其中 `community.PagingTest.txt` 是
  `ba91447`（D6 `community/Paging` → `common/Paging`）删类后留在 `target/` 的陈旧报告（3 例，
  mtime 落后其余 981 分钟），剔除后为 **72 类 / 449 跑 / 0 败 / 0 错 / 5 skip**，
  与 `mvn -o -B test` 的 stdout 聚合 449 对齐。5 skip 恒为 `QaEvalTest` 4 + `QaRealProviderSmokeTest` 1。

### 活体复验证据（tasks 4.1，2026-12-27，dev 库 `wanderchina`，:8090 + :3000 双服务）

后端层（脚本 11 项断言全过，测后已删脚本）：

| 环节 | 结果 |
|---|---|
| register | 201；`users` 落行，`passwordChangedAt = NULL`（D2「注册不写」在活体上成立） |
| 旧 access 打 `/auth/me`（改密前） | 200 |
| `POST /auth/password/change` | 204；`passwordChangedAt = 2026-12-27 02:05:58.424`（毫秒位保真） |
| **旧 access 打 `/auth/me`（改密后）** | **401 `TOKEN_INVALID`**，体逐字节 `{"code":"TOKEN_INVALID","message":"Session is no longer valid. Please sign in again."}` —— 本轮修复的验收点，功能测试当时实测 200 |
| 同一个旧 access 打 `/auth/logout` | 204（S13.5 豁免未被吞） |
| 新密码 login → `/auth/me` | 200，连打两次仍 200 |
| 旧密码 login | 401 `INVALID_CREDENTIALS` |

**D3 的误杀侧在活体上真出现了一次**：改密后在同一秒内重登，新 access 首次打 `/auth/me` 即 401
`TOKEN_INVALID`；跨过秒边界后重登即 200。BFF 层复现了自愈路径——浏览器持改密前的 `at` 时，
`GET /api/bff/auth/me` → 上游 401 → BFF 静默刷新一次 → 该族 rt 已随改密全族吊销，得
`REFRESH_REUSED` → BFF 两条 `Set-Cookie` 清 `at`/`rt` 并回 401，**单次请求 0.02s 返回、无刷新循环**。
即"最多一次额外静默往返"，不是"用户必须再登一次"（rt 未失效时刷新即换回当代次票）。

BFF 层（另 10 项断言全过）：BFF register 201 落 `at`/`rt` 两枚 HttpOnly Cookie → 带 Cookie
`/api/bff/auth/me` 200 → 走 BFF 改密 204 且响应带 **2 条 `Max-Age=0` 清除指令**（`at`+`rt`）→
Cookie 清空后 `/api/bff/auth/me` 401 `AUTH_REQUIRED`（不刷新、不循环）。

数据复原：本轮三个测试账户（`epoch-live-*` / `epoch-bff-*`）按外键序清 `refresh_tokens` →
`email_verifications` → `users`，`users` 计数回到测前 **35**、孤儿 `refresh_tokens` 为 **0**；
:8090/:3000 已停服。

### 自检（tasks 9.2）

`git diff -- backend/src/main/java` 生产面仅三文件：`AuthService`（UPDATE 加一列，两列同一个 `now`）、
`AuthStatusGate`（`Gate` + `gateOf`，`statusOf` 委托）、`JwtAuthFilter`（代次判定 + `rejectTokenInvalid`）。
逐项核过：判定序仍 `429 → 状态 → 代次`，`locked`/`email_unverified`/`deleted` 各自的码未被抢；
豁免面只有 `logout`（外层 `if` 继承），`email-verification/send` 的 `EMAIL_UNVERIFIED` 例外未外溢；
`error-codes.md` 零增删行、零新增顶层码；`contract.snapshot.json` 与 `ResponseShapeWhitelistTest`
不在改动清单内即绿。SQL 全参数化、无硬编码密钥、迁移只加一列不动无关表。
**未扩大范围的旁证**：`refresh` 侧 `assertActive` 一字未改——改密已全族吊销 rt，
refresh 天然走 `REFRESH_REUSED`/`TOKEN_INVALID`（活体已证），给 refresh 再加代次判定是多余的。


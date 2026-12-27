# Proposal: add-credential-epoch-gate

## Why（为什么现在做）

2026-12-26 的全面功能测试（注册/登录/点赞/评论/改密五项活体取证，后端 :8090 + BFF :3000 双层）
查出一个**中**危问题：改密成功（204、`passwordHash` 已连盐一起换新、该用户全族 refresh 已吊销）
之后，**改密前签发的 access token 仍然可用**——实测拿旧 access 打 `GET /api/v1/auth/me` 返回 200。
原因是 access 是无状态 HS256 JWT（`JwtService.java:31` `ACCESS_TTL_SECONDS = 900`），服务端没有
任何"这张票属于哪一代凭据"的概念，只能等它自己过期。

这件事本来可以当作"无状态 JWT 的既定取舍"接受，但有两点让它必须动手：

1. `openspec/specs/auth/spec.md:265`（R11）现在写的是「……使所有已登录会话在下一次受保护请求时失效」。
   这句话按字面读是错的——失效的只有 refresh 与浏览器 Cookie，access 最长还能活 15 分钟。
   测试侧 `PasswordChangeTest.java:82` 的注释承认了真实语义，也就是说**代码与测试是一套事实、
   spec 是另一套说法**。spec 是事实源，这种偏差留着，下一次"照 spec 改代码"就会改错方向。
2. 泄露单个 access 的可用窗口目前无人负责：Cookie 被 BFF 清了，但凭据本身（那串 JWT）一旦落到别处
   （日志、代理、被 XSS 读走的内存态），改密并不能吊销它。而"改密"的定义性收益恰恰是**凭据泄露后的
   止血动作**——止血止不住的那一半就是这里。

## What Changes（改什么）

- 新增 **R13 凭据代次闸门**：`users` 增列 `passwordChangedAt DATETIME(3) NULL`（**V21**，纯加列、
  零回填）。**只有改密成功时写它**（UTC 当前时刻）；注册 SHALL NOT 写（NULL 即"该账户只有一个
  凭据代次，没有历史票需要吊销"）。
- 受保护请求上，access 的 `iat` 与该列比较：列非空且 `iat <= passwordChangedAt` → 401
  `TOKEN_INVALID`，响应体与既有失效凭据字节同形（**零新增顶层错误码**）。判定复用 R9 状态闸门
  每请求已经发起的那一次 `users` 查询，不新增第二次 DB 往返。
- 改密的成功语义从「吊销全部 refresh」升级为「吊销全部 refresh **并推进该用户的凭据代次**」；
  R11 那句过强的「使所有已登录会话在下一次受保护请求时失效」随之收紧为可判定的两条通道。
- 登记秒级边界的取舍（见 design D3）：`iat` 只有秒精度，`<=` 在"改密与重登落在同一秒"时会误杀
  当代次的新 access，方向保守、代价最多一次额外重登。

## 非目标（明确不做什么）

- **不给 access 加毫秒级自定义 claim**（如 `iatMs`）。`openspec/specs/auth/spec.md:368` 逐字段登记了
  access 的 claim 集，为一个 1 秒边界去改 JWT 契约不值；代价用方向选择吸收（D3）。
- **不做 access 黑名单 / 服务端会话表**。那等于放弃无状态 access，把每请求成本从"一次已有的
  users 查询"变成"一次写读混合的会话存储"，与 R9 现读 DB 的既有成本预算不对等。
- **不做 `JWT_SECRET` 轮换（双密钥验证）**——`specs/auth` 模块边界既有非目标，本 change 不重开。
- **不改 BFF**。改密成功清双 Cookie 已兑现（R11 既有），旧 access 转 401 后走 BFF 既有管线
  （401 → 单次 refresh → rt 已死 → `refreshDenied` 清 Cookie → 登录页），`bff.ts:179-191` 的
  重试恰一次、不循环。本 change 只把这条链列为活体验证项。
- **不动 auth 成功体形状、不动 OpenAPI 状态码申报**。那是同轮测试查出的问题②③，属 api-contract
  能力，按「一次一个 change」另立 change（仓库纪律：`AGENTS.md:19`、`harness/guardrails.md:48`）。
- **不做 admin 强制下线**。闸门的生产者只有改密一条路径。

## 影响面

- 受影响 specs/capability：`specs/auth`（ADDED R13 + MODIFIED R11）；`openspec/specs/error-codes.md`
  只改 `TOKEN_INVALID` 那一行的"产生方"描述（既有码，零增删行）。
- 受影响代码：
  - `backend/src/main/resources/db/migration/V21__credential_epoch.sql`（新建）
  - `backend/.../auth/AuthStatusGate.java`（新增 `gateOf` 返回状态 + 代次；`statusOf` 委托之）
  - `backend/.../auth/JwtAuthFilter.java`（状态裁决处追加代次判定）
  - `backend/.../auth/AuthService.java:232`（`changePassword` 的 UPDATE 多写一列）
  - 测试：`support/SchemaMigrationTest`、`auth/PasswordChangeTest`（新增 S13.x 用例）
- 不受影响（且须证明不受影响）：`contract.snapshot.json` 与 `ResponseShapeWhitelistTest` 应零改动即绿
  ——本 change 不新增端点、不改任何响应形状；若这两道门变红，说明改动越界了。
- **附带一笔测试稳定性修复（tasks 0，提案期实跑发现，非本 change 引入）**：
  `SchemaMigrationTest.articleEngagementTablesSchemaInPlace:725` 的用例自清理写成单趟
  `DELETE FROM article_comments WHERE articleId = ?`，而顶层与其回复共用同一 `createdAt` →
  同语句内两行删除次序不定，`fk_ac_parent` 随机咬 → **整条 `mvn test`（因而 `check.sh`）随机红**。
  同一 commit 代码零改动连跑两次即一绿一红，已取证。产品路径 `PostService.java:172-173` 一直是
  两趟删（先回复后顶层），**产品无缺陷，缺的是这条断言的收尾**；修复即照抄产品同形写法。
  不修它，本 change 的 9.1 与后续任何 change 的绿都不可信——故并入本 change 前置，只动测试文件一行。
- 风险与回滚：
  - **误杀**：改密与重登同秒时新 access 被判废 → 一次额外重登；BFF 重试一次即收敛，不构成循环。
  - **时钟**：列值由应用侧 `Instant.now()` 写、由应用侧读回比较，同源，不存在 DB/app 时钟偏差面。
  - **存量行**：列可空且零回填 → 存量账户行为逐字节不变（S13.3）。
  - **回滚**：撤代码即可（旧代码不读该列，列可空、无索引、无 FK）；要连形状一起退就
    `ALTER TABLE users DROP COLUMN passwordChangedAt` 并删 V21 文件 + 回退 Flyway 历史行。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-26 裁决「批准，按四件套实现（含 tasks 0
      测试修复）」；同项备选「tasks 0 单独一笔提交」未选，故 tasks 0 与实现同在第一笔提交内）

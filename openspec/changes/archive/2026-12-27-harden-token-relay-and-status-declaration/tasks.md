# Tasks: harden-token-relay-and-status-declaration

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 两部分（前端 BFF / 后端申报）互不依赖，但 **0.x 取证未过不得动代码**。

## 0. 取证前置（提案里的判据须在当前依赖上重验，不凭记忆）

- [x] 0.1 [no-test] 验证 springdoc 采信 `@ResponseStatus`：给 `TodoController` 的 delete 端点临时加 `@ResponseStatus(HttpStatus.NO_CONTENT)`，起后端读 `/v3/api-docs`，确认该 operation 的 `responses` 键从 `200` 变 `204`；确认后**撤掉临时改动**（`git diff` 应为空）。理由：这是 2.x 全部工作的成立条件，提案里的依据来自 `javap`，须以运行时实证为准 — 验证：`responses` 键集含 `204`、不含 `200`
      **实测（2026-12-27，dev :8090）**：加注解后 `/v3/api-docs` 的 `paths["/api/v1/todos/{id}"].delete.responses` = `['204','401','403','429']`（200 消失），同期未加注解的 `/api/v1/articles` post 仍为 `['200',…]`、`/api/v1/auth/logout` 仍为 `['200','403','429']` ⇒ **springdoc 采信 handler 上的 `@ResponseStatus`，成立**。临时注解已撤，`git diff` 该文件为空。
      **顺带兑现 2.7 的判据**：204 申报体实测为 `{"description": "No Content"}`——**不含 `content` 键**（对照：既有 `logout` 的 200 申报也是 `{"description": "OK"}`，`ResponseEntity<Void>` 本来就不出 content）。⇒ 2.7 预期为"实测无 content，无需 `OpenApiConfig` 校正"。
- [x] 0.2 [no-test] 复核 26 处落点 handler 的返回类型全部是 `ResponseEntity`（`ResponseEntity.status(` 20 处 = 13 controller + 7 `GlobalExceptionHandler`，controller 侧 13 处逐条核对到方法签名）。存在裸对象返回 ⇒ 该处加 `@ResponseStatus` **会改运行时**，须改走 `@ApiResponse` 申报并从清单剔除 — 验证：清单 26 条逐条给出方法签名
      **实测 26/26 全为 `ResponseEntity`**（脚本按"最近的前置方法签名"扫 12 个 controller，`noContent()` 13 处 + `HttpStatus.CREATED` 13 处，计数与 design 清单一致）：`AuthController` register `ResponseEntity<Map<String,Object>>` / logout·changePassword·sendEmailVerification·verifyEmail 均 `ResponseEntity<Void>`；`ChatController` uploadImage `ResponseEntity<Map>` / feedback `Void`；`CommentController` create `ResponseEntity<CommentResponse.Single>` / delete `Void`；`VoteController.withdraw` `Void`；`FavoriteController` favorite `ResponseEntity<EngagementResponse.Favorite>` / unfavorite `Void`；`WaitlistController.join` `ResponseEntity<WaitlistResponse>`；`AdminContentController` 四处 create* 全 `ResponseEntity<Map<String,Object>>`；`PostController` create `ResponseEntity<PostResponse>` / delete `Void`；`ArticleCommentController` create `ResponseEntity<ArticleCommentResponse.Single>` / delete `Void`；`ArticleVoteController.withdraw` `Void`；`ArticleFavoriteController` favorite `ResponseEntity<ArticleEngagementResponse.Favorite>` / unfavorite `Void`；`TodoController` create `ResponseEntity<TodoResponse.Single>` / delete `Void`。⇒ **加 `@ResponseStatus` 对运行时影响为零**（`ResponseEntity` 显式状态优先），清单无需剔除任何条目。
      注意：脚本会把跨行的方法签名错配给上一条（`AuthController:145` 曾被标成 `login`），已逐条人工复核为 `logout`。
- [x] 0.3 [no-test] 抓活体基线：`EMAIL_VERIFICATION_REQUIRED=false` 下 login / register 的 2xx 响应体与 `set-cookie` 条数存档（本 change 的 1.x 要求今天的扁平形状**逐字节不变**，无基线无法证明） — 验证：基线片段写入本文件 1.8 的验证栏
      **基线（2026-12-27 实测，`EMAIL_VERIFICATION_REQUIRED` 取默认 false）**
      ① 直连 `POST :8090/api/v1/auth/register` → **201**、零 `Set-Cookie`、体键序恒 `["user","accessToken","refreshToken"]`，`user` 键序 `["id","email","createdAt"]`（体形 `{"user":{"id":"<uuidv7>","email":"…","createdAt":"<ISO 毫秒 Z>"},"accessToken":"<jwt typ=access>","refreshToken":"<jwt typ=refresh>"}`）。
      ② 直连 `POST :8090/api/v1/auth/login` → **200**、零 `Set-Cookie`、体键序同上三项完全一致。
      ③ 经 BFF `POST :3000/api/bff/auth/register` → **201**、`Set-Cookie` **恰 2 条**（`at=`、`rt=`），体只剩 `{"user":{"id":…,"email":…,"createdAt":…}}`。
      ④ 经 BFF `POST :3000/api/bff/auth/login` → **200**、`Set-Cookie` **恰 2 条**、体同 ③。
      ⇒ 1.8 的判据：改后 ①②体逐字节不变（本 change 不碰后端），③④的状态码、`Set-Cookie` 条数与**剩余体的键序**逐项不变。取证用的两个账户（`baseline-1798204800@`、`bffbase-1798204800@`）已按外键序 `refresh_tokens`→`email_verifications`→`users` 清干净：`users` 回 35、孤儿 `refresh_tokens` 0。
- [x] 0.4 [no-test] 复核 `contract.snapshot.json` 的当前状态码分布（提案陈述为 `200×79 · 400×26 · 401×61 · 403×47 · 429×78`，201/204 各 0），作为 2.9 差集审阅的对照基线 — 验证：统计命令与输出行数一致
      **实测与提案逐字一致**：`paths` 58、operations 79；分布 `{'200': 79, '400': 26, '401': 61, '403': 47, '429': 78}`（201/204/404/405/409/413/423/500 均 0）；`register.post.responses` = `['200','400','403','429']`（409 缺席）、`/api/v1/todos/{id}` delete 与 `/api/v1/articles` post 均含 `200`。2.9 重生成后以此行为对照基线。

## 1. BFF 令牌边界改成 fail-closed（`frontend/src/server/bff.ts`）

- [x] 1.1 红：在 `frontend/tests/bff.test.ts` 加用例「上游对 login 返回 200 且双令牌嵌在 `data` 下」，断言透出的体在任何深度都无 `accessToken`/`refreshToken` 且落了双 Cookie。现实现（`bff.ts:227-238` 只删顶层两键）必红 — 验证：`npx vitest run tests/bff.test.ts` 该例 FAIL，失败原因必须是"令牌出现在透出体里"而不是断言写错
      **红态原文（2026-12-27 实现前）**：`AssertionError: expected '{"code":0,"message":"ok","data":{"use…' not to contain 'AT1'` / `Received: "{"code":0,"message":"ok","data":{"user":{"id":"u1"},"accessToken":"AT1","refreshToken":"RT1"}}"` —— 缺陷本身：令牌整包原样透给了浏览器，且双 Cookie 一条没落。
- [x] 1.2 实现单源 `extractTokens(parsed): { at?: string; rt?: string; cleaned: unknown }`：按**任意深度**定位并删除这两个精确键名，深度上限 8 层，只认字符串值（非字符串值同样删除但不得当成令牌）；`tokenIssue` 与 `refreshOnce` 共用它，SHALL NOT 留两份实现 — 验证：1.1 转绿
      实际签名落为 `extractTokens(parsed): { at?, rt?, over }`——就地删除 `parsed`（`cleaned` 与入参同一对象，无需再复制一份），`over` 表示深度越限导致搜索不完整（不可当作"没有令牌"）。实现拆两层：`scrubTokens(node, depth, bag)` 递归 + `extractTokens` 收口；`tokenIssue` 与 `refreshOnce` 均只调 `extractTokens`，全仓无第二份提取。
- [x] 1.3 红→绿：`tokenIssue` 的 2xx 三分支。两枚都在（任意深度）→ 落双 Cookie + 透出 `cleaned`；两枚都没有 → 原样透出不落 Cookie；只有一枚 → 502 `UPSTREAM_SHAPE_MISMATCH`、不透体、不落 Cookie 且清双 Cookie — 验证：三条用例绿，且今天的扁平 login/register 用例与 0.3 基线逐字节一致
      **红态原文**：「只有一枚」`AssertionError: expected 200 to be 502`（半个会话被当成功签发）；「4xx 但令牌塞在下一层」`expected '{"code":"EMAIL_TAKEN",…,"data":{"accessToken":"AT_SEED"}}' not to contain 'AT_SEED'`。转绿后另加一条 4xx 剥离用例（design 三态表最后一行）：**"不外泄令牌"是无条件不变量**，非 2xx 也先剥离再透传；非 2xx 且体不是可解析 JSON 对象时原样透传（不吞错误语义）。
- [x] 1.4 红→绿：2xx 但体不可解析为 JSON 对象（如上游回 `text/html` 或非 JSON）→ 502 `UPSTREAM_SHAPE_MISMATCH`。现实现 `bff.ts:228` 的 `JSON.parse` 抛异常会变成 Next 500 — 验证：新用例断言 502 + code，且不再出现未捕获异常
      **红态原文**：`SyntaxError: Unexpected token '<', "<html>bad "... is not valid JSON ❯ forward src/server/bff.ts:228:23` —— 异常逃出 `forward`，真实链路上就是 Next 500 且无 `code` 可判。改后由 `parseJson` 收口，2xx 出 502 `UPSTREAM_SHAPE_MISMATCH`。
- [x] 1.5 红→绿：`refreshOnce`（`bff.ts:73-79`）分两类——上游按 4xx/5xx 拒绝 ⇒ 维持透码（既有 `REFRESH_REUSED` 用例不改仍绿）；上游 2xx 却未同时摘到两枚 ⇒ 502 `UPSTREAM_SHAPE_MISMATCH`，**不再**伪造 401 `TOKEN_INVALID` — 验证：新增用例断言 502 与 code，既有 `refresh 被后端判重放` 用例一字不改仍绿
      **红态原文**：`AssertionError: expected 401 to be 502`（`refreshOnce:78` 伪造的 401）。**取证顺带纠正了本条用例自己的前提**：把"嵌套双令牌"当错位是错的——任意深度提取本就应把它读出来并正常续期，故错位用例改为「只回一枚」，另补一条绿例「刷新侧与签发侧共用同一份提取：上游把双令牌挪层也照常轮换 + 重放」（断言重放用的确实是新 `at`）。既有 `refresh 被后端判重放`（401 `REFRESH_REUSED` 透传 + 清 Cookie）一字未改仍绿。
- [x] 1.6 绿：`envelope`（`bff.ts:43-48`）清 Cookie 的条件从"仅 `status === 401`"扩为"401 或契约错位（502 `UPSTREAM_SHAPE_MISMATCH`）"。其余状态码 SHALL NOT 因此开始清 Cookie — 验证：新用例 + 既有 429/403/400 透传用例（不得多出 `set-cookie`）同时绿
      清 Cookie 规则只在 `envelope` 一处判定，两条 502 路径（`tokenIssue`、`refreshDenied`）都走它。既有「429 透传」「locked 423」「email_unverified 403」「verify 400」四条透传用例一字未改仍绿（它们各自断言 Cookie 不变）。
- [x] 1.7 绿（误伤防线，最高危分支）：`EMAIL_VERIFICATION_REQUIRED=true` 形态下上游 register 回 201 且两个 token 键整个缺席 ⇒ 201 与体原样透出、零 `Set-Cookie`、SHALL NOT 502（`specs/auth` S12.7） — 验证：新用例绿；若把它做成 502，本条必红
      该用例在实现前即绿（今天的代码"没令牌就不落 Cookie"恰好走对这一格），它的价值是**防线**：任何把 fail-closed 做成"没令牌就 502"的改法都会立刻咬它。原样透出走 `new Response(buf, …)`（透原始字节，不做 `JSON.stringify` 往返）——避免重排键序这种凭空造出的形状变化。
- [x] 1.8 绿（回归面）：`frontend/tests/bff.test.ts` 既有全部用例一字不改全绿；`npm run build`（或 `npx tsc --noEmit`）无新错 — 验证：`npx vitest run` 全绿，透出体与 0.3 基线逐字节一致
      `npx vitest run` **248 例全绿**（`tests/bff.test.ts` 30 例 = 既有 23 + 新增 7；其余 20 个测试文件零改动）；`npm run typecheck` 无输出（干净）。
      **活体复验（dev :3000，与 0.3 基线对照）**：register → 201 + `Set-Cookie` 恰 2 条（`at`/`rt`）+ 体顶键只剩 `["user"]`、`user` 键序 `["id","email","createdAt"]`；login → 200 + 同形。透出体**原始字节**核对（`od -c`）为 `{"user":{"id":"…","email":"…","cr…` 无空白缩进，与基线③④同形。复验账户已清（`users` 回 35、孤儿 rt 0）。
      注：实现过程中新增用例共 **7 条**（1.1 / 1.3×2 / 1.4 / 1.5×2 / 1.7），proposal §影响面 已同步为 7 例。

## 2. 状态码申报如实（后端 26 处注解，零逻辑行改动）

- [x] 2.1 [no-test] 按 design §申报落点清单复核 26 条（13×204 / 10×201 / 3×条件），路径与行号以本轮实测为准；发现清单与实际不符 ⇒ 先改 design 再动代码 — 验证：清单条数 13/10/3 且 `grep -rn "ResponseEntity.noContent()"` 与 `grep -rn "HttpStatus.CREATED"` 计数吻合
      **实测吻合**：`grep -rn "ResponseEntity.noContent()"` = 13 行、`grep -rn "HttpStatus.CREATED"` = 13 行（其中 3 行是 `status(cond ? OK : CREATED)` 条件式：`community/FavoriteController:40`、`post/ArticleFavoriteController:38`、`community/WaitlistController:50`）⇒ 13 / 10 / 3，与 design 清单逐条对得上，无需改 design。
- [x] 2.2 红：`backend/.../contract/OpenApiContractTest` 加「申报 ↔ 实况」对照例——至少覆盖 1 个 `noContent()` 端点（如 `POST /api/v1/auth/logout`）与 1 个 `CREATED` 端点（如 `POST /api/v1/articles`）：实际响应状态码 SHALL 出现在该 operation 申报的 `responses` 键集里。当前必红（文档写 200、实况 204/201） — 验证：`mvn -q -B test -Dtest=OpenApiContractTest` FAIL 且报文点出该端点
      **已做，红态原文（实现前）**：两条独立用例各红一边——`[POST /api/v1/auth/logout 运行时返回 204，文档申报 [200, 403, 429] 里没有它]`、`[POST /api/v1/articles 运行时返回 201，文档申报 [200, 400, 401, 403, 429] 里没有它]`（`Tests run: 11, Failures: 2`）。实况状态码由真实调用取得，不写死"应该是几"。
      拆成两条（而非一条内两个断言）是取证决定的：合成一条时第二个断言永远被第一个遮住，201 半边无法被报文点出。
- [x] 2.3 绿：13 处 204 落点加 `@ResponseStatus(HttpStatus.NO_CONTENT)`（`auth/AuthController:145,171,189,210`、`qa/ChatController:68`、`community/{Comment:66,Vote:52,Favorite:49}`、`post/{Post:86,ArticleComment:82,ArticleVote:53,ArticleFavorite:47}`、`todo/TodoController:83`） — 验证：2.2 的 204 半边转绿
      13/13 加注完毕（注解加在 handler 方法上，紧邻 `@XxxMapping`）。**坑（记入仓库经验）**：`@ResponseStatus` 的 FQN 是 `org.springframework.web.bind.annotation.ResponseStatus`，不是 `org.springframework.http.ResponseStatus`；写错时 `mvn -q compile` 仍可能退出 0（IDE 的 Eclipse 编译器把带错的 class 写进 `target/classes`，maven 增量判定看时间戳就跳过重编），运行时才炸 `java.lang.Error: Unresolved compilation problem: ResponseStatus cannot be resolved to a type` → 经 `GlobalExceptionHandler` 变 500 `INTERNAL`。定位手段：`GlobalExceptionHandler` 日志里的 `traceId` 与完整异常 message；排除手段：`mvn -B clean test`（本轮实测 `clean` 后立刻正常）。
- [x] 2.4 绿：10 处无条件 201 落点加 `@ResponseStatus(HttpStatus.CREATED)`（`auth/AuthController:86`、`community/CommentController:52`、`guides/AdminContentController:63,114,141,178`、`post/PostController:72`、`post/ArticleCommentController:64`、`qa/ChatController:42`、`todo/TodoController:50`） — 验证：2.2 的 201 半边转绿
      10/10 加注完毕，`s5_1_createdEndpointsDeclare201` 转绿。
- [x] 2.5 绿：3 处条件端点（`community/FavoriteController:40`、`post/ArticleFavoriteController:38`、`community/WaitlistController:50`）用 `@ApiResponses` 双申报 `200` 与 `201`，**不加** `@ResponseStatus`（单边申报等于继续失真） — 验证：新增对照断言两个键都在
      **实测纠正了本条的写法假设**：原以为只需补报 `201`、让 springdoc 继续自动导出 `200`。实测只报 `201` 时该 operation 的 responses 变成 `[201,400,403,429]`——**任何显式 `@ApiResponse` 都会把自动导出的成功码一起抹掉**，单边申报反而把 200 弄丢。故三条端点都改成 `200` 与 `201` 各一条显式申报，且各自带 `content = @Content(schema = @Schema(implementation = …))`（否则会连带丢掉 `$ref` schema）；`@ResponseStatus` 一处未加。`s5_2_conditionalCreatedEndpointsDeclareBoth200And201` 绿（200/201 两个键都由首发+重放两次真实调用取得）。
- [x] 2.6 绿（运行时零影响证明）：**既有** 204 / 201 断言一字不改全绿；`git diff` 确认后端测试文件里没有任何因"状态码变了"而写的改动 — 验证：`mvn -q -B test` 全绿 + `git diff --stat -- backend/src/test` 只出现 `OpenApiContractTest`（2.2/2.5 新增）与 `contract.snapshot.json`
      `mvn -q -B test` 全量 **exit 0（全绿）**；`git diff --numstat -- .../OpenApiContractTest.java` = **119 插入 / 0 删除**（既有断言一字未动），`backend/src/test` 下改动仅此文件 + `openapi/contract.snapshot.json` 两项。
      **顺序偏离登记**：实际执行序为 2.9（重生成快照）→ 2.6（跑全量）。原因：状态码申报本身会触发快照门先红，先重生成才能拿到有意义的全量绿。
- [x] 2.7 [no-test] 校正 204 的 `content`：检查重生成前后 204 声明是否带 `content`（204 无响应体）。若 springdoc 给 `ResponseEntity<Void>` 附了 content，则在 `config/OpenApiConfig.java` 内按既有风格剥掉并加断言；若没有，则记录"实测无"并跳过 — 验证：快照里每个 204 声明不含 `content` 键
      **实测无 content，跳过 `OpenApiConfig` 改动**：重生成后的快照里 13 处 204 声明**全部不含** `content` 键（脚本逐条核过）；与 0.1 的 `/v3/api-docs` 实测一致（204 体为 `{"description":"No Content"}`）。断言已在 `s5_1_noContentEndpointsDeclare204` 里钉住（`responses.204.content` 必须是 missing node），不是只记一句话。
- [x] 2.8 绿：`auth/AuthController` register 加 `@ApiResponse(responseCode = "409", description = …)`；验证 `content` 经 `OpenApiConfig.forceEnvelopeOnErrors`（`:329-335`）改写为 `$ref: ApiError`，且 `putError`（`:337-342`）保留其描述 — 验证：快照 `paths["/api/v1/auth/register"].post.responses` 含 `409` 且其 schema 为 `$ref: ApiError`
      注解只写 `responseCode` + `description`（不带 content），实测快照给出 `409 → #/components/schemas/ApiError`——`forceEnvelopeOnErrors` 确实统一改写了 controller 自报的错误响应。`s5_3_registerDeclaresTheReachable409` 同时钉住"201 不得因显式申报 409 而消失"（2.5 那条坑的护栏）。
- [x] 2.9 绿：`mvn -q -B test -Dopenapi.snapshot.update=true` 重生成快照，按**结构化差集**人工审阅后提交。允许的差集**仅限**状态码键位移：13 条 `200→204`、10 条 `200→201`、3 条新增 `201` 且保留 `200`、1 条 register 新增 `409`（+ 2.7 可能产生的 204 content 移除）。**paths 新增/删除与方法新增/删除必须为 0**；差集行数超 `MAX_DIFF_LINES=60` 时先拆分审阅而不是调大阈值 — 验证：差集逐条可指认到 2.3–2.8 的某一处注解
      **结构化差集（旧快照 vs 新快照逐 operation 对比，非文本 diff）**：`paths` 58→58、operations 79→79、**新增/删除路径与方法均为 0**；response 键集变化 **26 处**，逐条可指认——13 处 `200→204`（2.3 的 13 处 `noContent()`）、9 处 `200→201` + register 一行内同时 `200→201` 且新增 `409`（合起来 10 处 201 + 1 处 409，2.4/2.8）、3 处新增 `201` 且保留 `200`（2.5 三端点）。**同键集内的 content/schema 变化 0 处**（未顺手改动任何响应形状）。新分布 `200×56 / 201×13 / 204×13 / 400×26 / 401×61 / 403×47 / 409×1 / 429×78`（2xx 合计 82 = 79 operations + 3 处双申报）。文件文本量 `+91/−69`，未触碰 `MAX_DIFF_LINES`。

## 3. 文档与登记

- [x] 3.1 [no-test] `openspec/specs/error-codes.md` +1 行 `UPSTREAM_SHAPE_MISMATCH`（HTTP 502，产生方 BFF，语义＝上游 2xx 但令牌形状不符契约）。按该表既有列格式与排序插入，不新增分节 — 验证：新增码在本 change 的 spec delta 与代码里各有出处
      插在 `UPSTREAM_UNREACHABLE`（同为 502/BFF）之后，沿用五列格式、未加分节。三处出处齐备：spec delta `specs/bff-credentials`（判定条款）、`frontend/src/server/bff.ts`（`SHAPE_MISMATCH` 常量与两条 502 路径）、`OpenApiContractTest` 不涉及（BFF 面由 `bff.test.ts` 7 例守）。
- [x] 3.2 [no-test] `openspec/changes/README.md`：① 进行中登记本 change；② **作废**原登记里「auth 成功体与全站 `{code,message,data}` 封套不统一」那句（保留可追溯的更正说明，不静默删字）；③ 新增量化后续项——4xx 欠账清单（`error-codes.md` 实测 404×10 / 409×6（除 register 已兑现者）/ 405×1 / 413×2 / 423×1 运行时可达而快照未申报），并写明"4xx 由 `GlobalExceptionHandler` 产生、springdoc 看不见 advice，属另一套设计" — 验证：三处改动就位
      三处就位：①「进行中」条目已改为**已批准并完成实现（2026-12-27），待归档**；②【更正】段保留 2026-12-26 原文并逐条推翻（本轮未动）；③4xx 欠账量化后续项就位，并把 register 那枚标为**已于 2026-12-27 兑现**，另把 2.5 撞到的 springdoc 实测事实（任意一条 `@ApiResponse` 会抹掉自动导出的成功码、不带 `@Content` 会连 `$ref` 一起丢）写给那个后续 change——它逐个补 4xx 时必撞。R 号位段同步为 R5·R6 **已实现，快照实测 `201×13 / 204×13 / 409×1`**。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（第 3 节须列出本 change 的 `proposal.md` + `tasks.md`；第 4 节须 `RESULT: PASS`，依赖 mysqld 在跑）
      2026-12-27 实跑 **exit 0 / `RESULT: PASS`**（86s）：第 3 节列出本 change 的 `proposal.md` + `tasks.md`；第 4 节 `backend: mvn test` / `frontend: tsc --noEmit` / `frontend: vitest` 三项 `[ok]`。
- [x] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff：重点自查三处——后端是否混入逻辑行改动（应仅注解）、`bff.ts` 是否残留第二份令牌提取实现、是否有 spec delta 未兑现的条款
      **① 后端零逻辑行改动（可复核口径）**：`git diff -U0 -- backend/src/main` 的新增行逐条过滤后只剩 `@ResponseStatus` / `@ApiResponses` / `@ApiResponse` / `content = @Content(...)` / `import` / 注释 / 三行 `})` 收尾；**删除行 0 行**。工作区改动面就是本 change 的 18 个文件 + 未跟踪的 change 目录，无顺手重构、无 `console.log`/`TODO`/`System.out` 残留（按正则扫全 diff 新增行为空）。
      **② 提取单源**：`bff.ts` 里 `extractTokens` 定义 1 处（`:89`）、调用 2 处（`refreshOnce :148`、`tokenIssue :302`），键名扫描 `["accessToken","refreshToken"]` 全仓仅此一处；无第二份实现。
      **③ 未兑现条款 1 条，已改文档而非留假条款**：delta 里 Scenario「刷新成功体形状错位出 502 而非会话过期」原把「双令牌嵌在下一层（如 `data.accessToken`）」列为错位触发条件——这与 1.5 的实测结论直接矛盾（两枚都摘得到就是正常续期，实现照此，用例也照此）。已把该 WHEN 收窄为「只摘到一枚 / 体不可解析 / 递归越限」，并**新增一条 Scenario**「刷新侧同样按任意深度提取（挪层不是错位）」把"两处各写一份就会一边能用一边失效"钉成条款。
      顺带把 `api-contract` R5 的申报机制措辞从 `@Operation(responses=…)` 改为实际使用的 `@ApiResponses`/`@ApiResponse`，并写入 2.5 实测到的机制（显式 `@ApiResponse` 会抹掉自动导出的成功码；不带 `@Content` 连 `$ref` 一起丢）——原措辞是提案期推测，未实测。
      其余逐条对照结果：R5 四条判据（204 无 content / 无条件 201 / 条件双申报 / register 409 引 `$ref: ApiError`）全部兑现且各有测试或快照证据；R6「不存在全站成功封套」为禁止性条款，本 change 后端响应体形状零改动即为兑现；bff-credentials 其余条款（任意深度剥离、非 2xx 也剥离、三分支、清 Cookie 条件扩围、不重放）均有对应用例。
- [x] 9.3 活体取证（不可用单测替代）：① 正常登录→ 双 Cookie 落位、体无令牌、与 0.3 基线逐字节一致；② **人为**把后端 login 成功体套一层 `{code,message,data}` → BFF 仍不透出令牌且照常落双 Cookie、后续请求可用；③ 取证后**回退②的临时改动**并复验；④ `EMAIL_VERIFICATION_REQUIRED=true` 下 register 201 无令牌仍正常放行 — 验证：四条观察点各附响应摘要
      环境：mysqld:3306 + backend:8090（`mvn -q spring-boot:run`）+ frontend:3000（`npm run dev`），curl 走 `http://localhost:3000/api/bff/*`。**取证用的写请求必须带 `-H 'x-bff-client: 1'`**——漏带时 BFF 自身回 403 `BFF_CLIENT_REQUIRED`（首轮就踩了，那不是后端行为）。每轮重启后端前跑 `mvn -B -q clean compile`（`target/classes` 可能被 IDE 的 ECJ 写入带错误的 class，见 2.x 登记）。
      **① 正常登录**：直连 register → **201**、**零 Set-Cookie**、体首字节 `{"user":{"id":"01a2b6b9-…`；经 BFF login → **200**、`Set-Cookie` **恰 2 条**（`at=…; Path=/api/bff; Max-Age=900; SameSite=Lax; HttpOnly` 与 `rt=…; Path=/api/bff/auth; Max-Age=2592000; SameSite=Lax; HttpOnly`）、体 `{"user":{"id":"…","email":"live1798204800@x.com","createdAt":"2026-12-27T08:58:39.122Z"}}`，`accessToken|refreshToken` 命中 **0**；`od -c` 显示无空白缩进，与 0.3 基线同形。
      **② 套层不改口径**：把 `AuthController.login` 成功体临时改为 `{code:"OK",message:"success",data:sessionJson(...)}`，直连 login 实况即带信封；经 BFF login → 仍 **200** + **恰 2 条** 同规格双 Cookie，体 `{"code":"OK","message":"success","data":{"user":{…}}}`（信封原样透出、`data` 里两枚令牌被就地删除），全文 `accessToken|refreshToken|eyJ` 命中 **0**；拿落下的 Cookie 续调 `GET /api/bff/auth/me` → **200** 回该用户档案。→ 「挪层不是错位」在活体上成立，BFF 不外泄令牌是构造保证而非位置约定。
      **③ 回退复验**：删掉临时块（`login` 恢复 `return sessionJson(session);`）、`clean compile` exit 0、重启后直连 login 回到扁平体；经 BFF login **200** + `set-cookie` 计数 **2** + 体 `{"user":{…}}` 且令牌命中 **0**；`/api/bff/auth/me` 仍 **200**。
      **④ 无会话的合法成功**：以 `EMAIL_VERIFICATION_REQUIRED=true` 重启后端，直连 register → 201 且体里**只有** `user`（无两个令牌键）；经 BFF register → 状态 **201 Created** 原样透出、**零 Set-Cookie**、体 `{"user":{"id":"01a2b6d6-2db0-…"}}`（命中 0），随后 login → **403 `EMAIL_UNVERIFIED`**（证明该 env 真的生效、账户确实未验证）。之后按默认 env 重启复验：register 重新同时出现 `"accessToken"` 与 `"refreshToken"`，环境已恢复。
      数据复原：5 个 `live*@x.com` 取证账户按 `refresh_tokens`→`email_verifications`→`users` 顺序删除，收口实测 `users_total=35`（回基线）、孤儿 rt/ev 均 **0**、残留取证账户 **0**。
- [x] 9.4 归档：deltas 合入 `openspec/specs/`（`bff-credentials` 两条整块替换、`api-contract` 追加 R5/R6），目录 `mv` 至 `openspec/changes/archive/2026-12-27-harden-token-relay-and-status-declaration/`，更新 `changes/README.md` 归档区，并复跑 `check.sh`（第 3 节应打印"(无进行中 change)"）
      合流按同名整块替换执行：`specs/bff-credentials/spec.md` 两条 Requirement 换成 delta 全文（Scenario 由 2+2 扩为 5+4，该能力 Requirement 数仍为 10、无重复标题），`specs/api-contract/spec.md` 追加 R5/R6（追加前断言两处标题均不存在，防重复插入）。两个文件头部的 provenance/测试锚点同步为本 change（bff 30 例含新增 7 例；contract 四类 31 例含 `OpenApiContractTest` 13 例、快照 58 paths / 79 operations——原记 18 例 / 34 paths / 41 operations 是 `add-openapi-contract` 期口径，已按实测更正）。`proposal.md` §批准栏回写为已批准（含 2026-12-27 三项裁决与「按 tasks.md 顺序实现」）。目录已 `mv` 入 `changes/archive/2026-12-27-harden-token-relay-and-status-declaration/`（proposal/design/tasks + 两块 delta 随本笔首次入库）。
      `changes/README.md`：「进行中」改为 `(无进行中 change)`，原条目正文并入已归档长条目，而**两条后续项（4xx 欠账、springdoc 实测事实）留在原位不动**——它们是给下一个 change 的，不随归档消失；R 号位段改为「`api-contract` 的 R5·R6 已随该 change 归档占用」；`specs/README.md` 两行索引同步。
      归档后复跑 `sh scripts/check.sh` → **exit 0 / `RESULT: PASS`**（95s），第 3 节打印 **`(无进行中 change)`**，第 4 节 backend `mvn test` / frontend tsc / vitest 三项 `[ok]`——文档合流零行为变更。
- [x] 9.5 分两笔提交：实现一笔、文档归档一笔（here-doc 写提交信息，不 amend、不 `--no-verify`）
      **第一笔（实现）**：16 个文件＝12 个 controller（仅注解/import/注释）+ `OpenApiContractTest`（+119 行、既有断言 0 删除）+ `contract.snapshot.json` + `frontend/src/server/bff.ts` + `frontend/tests/bff.test.ts`，共 `+513/−86`。
      **第二笔（文档与归档）**：`specs/bff-credentials/spec.md`（两条整块替换）+ `specs/api-contract/spec.md`（R5/R6）+ `specs/error-codes.md`（`UPSTREAM_SHAPE_MISMATCH` 一行）+ `specs/README.md` 两行索引 + `changes/README.md`（进行中→无 + 已归档长条目）+ 本 change 目录首次入库。
      分线口径与 `add-credential-epoch-gate` 一致：错误码登记随文档笔走、change 目录随归档笔走。两笔均以 here-doc 写信息，未 `--no-verify`、未 amend；提交后 `git status` 干净（dev 双服务与取证临时文件不入仓，`backend/target/*` 已被 gitignore）。

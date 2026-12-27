# Proposal: harden-token-relay-and-status-declaration

> 本 change 是 2026-12-26 五项功能活体测试查出的三项问题里剩下的两项低危（问题②③），
> 队列上登记名为 `unify-auth-envelope`；提案期取证推翻了该名的立论前提（见下「更正一处登记在案的假陈述」），
> 2026-12-27 用户裁决改为窄修，故按实际范围改名。问题①（改密后旧 access 仍可用）已随
> `archive/2026-12-27-add-credential-epoch-gate` 完成。

## Why（为什么现在做）

两件事，数字全部为 2026-12-27 实测（命令可复现），不是估算。

**一、BFF 的令牌剥离是 fail-open 的，而且没有任何门能咬到。**
`frontend/src/server/bff.ts:227-238` 只在响应体**顶层**读并删 `accessToken`/`refreshToken`。今天后端
恰好把两键放在顶层（`auth/AuthController.java:270-284` 的 `sessionJson`、`:117-120` 的 refresh 体），
所以线上是对的——对得很脆：只要成功体往任何方向挪一层（例如日后收进 `{code,message,data}`），
这段代码会**同时** (a) 不落 `at`/`rt` Cookie、(b) 把带双令牌的整包**原样透给浏览器**，
`tokenIssue` 的语义（`bff.ts:19-20` 与 `specs/bff-credentials`「浏览器 JS 全程不可见 token」）当场失效。
没有任何东西会红：`ResponseShapeWhitelistTest` 直连后端、不经 BFF，`frontend/tests/bff.test.ts:33`
用 `vi.stubGlobal("fetch")` 自造上游——**两侧各写一份形状知识，谁都不校验对方**。
同一处 `JSON.parse`（`:228`）还假设 `tokenIssue` 路由的 2xx 必为 JSON，非 JSON 时抛异常直接变 Next 500。
`refreshOnce:77-79` 是同一个洞的另一半：上游 2xx 却读不到双令牌时（那是**契约错位**，BFF 自身的缺陷），
它伪造一个 401 `TOKEN_INVALID` 并清 Cookie，把代码 bug 伪装成用户会话过期——排障时会先查网络与登录，
而不是查那个刚改了响应体的 commit。

**二、文档申报的 2xx 与运行时不一致，而且是系统性的。**
快照 `backend/src/test/resources/openapi/contract.snapshot.json`（5563 行 / 58 paths / 79 operations）
的状态码分布实测为 `200×79 · 400×26 · 401×61 · 403×47 · 429×78`——**201 与 204 各出现 0 次**，
即 79 个 operation 的成功申报无一例外写着 200。运行时实况：`ResponseEntity.noContent()` **13 处**、
`ResponseEntity.status(HttpStatus.CREATED)` **13 行**（10 处无条件 + 3 处 `? OK : CREATED`），
全仓 `@ResponseStatus` **0 处**。照文档写客户端的人会认为 `POST /api/v1/auth/logout` 返回 200 带体、
`POST /api/v1/articles` 返回 200；而 register 的 409 `EMAIL_TAKEN`（`auth/AuthService.java:72`/`:82`
由 `:281-284 emailTaken()` 抛出，快照 `:3807-3829` 只申报 `200/400/403/429`）**从未申报**——
文档不会告诉他注册要处理 409。这类失真不属于"文档少写了一个可选字段"，属于"按文档调用会写错分支"。

## 更正一处登记在案的假陈述（本 change 的立论前提）

`changes/README.md` 的原登记把问题②写成「auth 成功体仍是扁平 `{user,accessToken,…}`，与**全站**
`{code,message,data}` 封套不统一」。实测无据，该句作废：

- `{code,message,data}` 只是 `post`/`community`/`todo` 三个包里 **18 个 `extends BaseResponse` DTO**
  的**族内约定**，规范来源仅在 `specs/community`（`:56`、`:365`）、`specs/articles`（`:18`）、
  `specs/todo`（`:267`）三条能力条款里；
- `docs/architecture.md` §3.3/§3.4 只规定**错误体**全站唯一形状，对成功体形状**无一字**；
- 另有 **78 个 handler 直接返回 `Map<String,Object>`**（guides/admin/home/qa/articles 读面、auth 全部
  有体端点、`users/me/trip-profile`、`posts` 列表全在其中）。

把 auth 四个端点单独"封套化"得不到"统一"，只会得到"4 个端点换成另一种少数派形状"+ 46 个测试类
/ 74 处 `"accessToken"` 字面量解析点的改写，而 `contract.snapshot.json` 因 `specs/api-contract` R3 S3.3
（handler 返 `Map`，springdoc 推不出字段 schema）**对此完全无感**——这道契约门不会为它背书。
真正会咬人的不是"扁平"，是上面第一条那个 fail-open。故本 change 按 2026-12-27 用户裁决改为：
**不改后端形状**，改为把 BFF 的令牌边界做成 fail-closed，并把"成功封套不是全站规范"这条事实
写成条款（api-contract R6），防止下一个人照那句假陈述再改一遍。

## What Changes（改什么）

- **BFF 令牌边界 fail-closed**（`specs/bff-credentials` MODIFIED 两条 Requirement）：
  - 令牌"提取 + 剥离"收成**单源函数**，按**任意深度**定位并删除 `accessToken`/`refreshToken`；
    对 `tokenIssue` 路由，BFF 透出的体在任何深度都不含这两个键——这是**不变量**，不再是对后端当前位置的约定。
  - 三种"2xx 且令牌不在顶层"的现实分支各有确定行为：两枚都在（任意深度）→ 落 Cookie + 剥离后透出
    （**今天的扁平形状逐字节不变**）；两枚都没有 → 原样透出不落 Cookie（`EMAIL_VERIFICATION_REQUIRED=true`
    时 register 本就按 `specs/auth` S12.7 回 201 无令牌，**不得误伤**）；只有一枚 / 体非 JSON / 体解析不出对象
    → 502 `UPSTREAM_SHAPE_MISMATCH`，不透体、不落 Cookie、清双 Cookie。
  - `refreshOnce` 区分「上游按 4xx 拒绝」（原样透码，行为不变）与「上游 2xx 却读不到双令牌」
    （502 同上），不再用 401 `TOKEN_INVALID` 伪装后者。
- **状态码申报如实**（`specs/api-contract` ADDED R5）：13 处 `@ResponseStatus(NO_CONTENT)`
  + 10 处 `@ResponseStatus(CREATED)` + 3 处条件端点显式 `@ApiResponses(200, 201)` + register
  `@ApiResponse("409")`。申报走 **handler 注解**：`config/OpenApiConfig.java:337-342 putError` 已实现
  「controller 自声明则保留其描述」，`:329-335 forceEnvelopeOnErrors` 会把 409 的 content 统一改写为
  `$ref ApiError`，文档配置侧**零新增代码**。落点清单（13 + 10 + 3，逐条已核对到路径）见 design §申报落点清单。
- **新增一道会咬人的门**：`contract/OpenApiContractTest` 加「申报 ↔ 实况」抽样对照例（复用既有会话与建资源
  helper），把"文档写 200、运行时回 204"从人工审阅降级为测试失败。
- **`specs/api-contract` ADDED R6**：成功体形状按能力各自成文，**不存在全站成功封套**；把本次误判的
  根源钉成条款。
- `specs/error-codes.md` +1 行 `UPSTREAM_SHAPE_MISMATCH`（502，产生方 BFF）；`changes/README.md` 作废
  前述假陈述并新增一条**量化**后续项（2xx 之外的 4xx 欠账申报）。

## 非目标（明确不做什么）

- **不改任何后端响应体形状**，不引入全站成功封套，不改 `specs/auth` R1/R2/R3/R5 里 S1.1/S2.1/S5.1
  的形状陈述（那三条是事实陈述，不是缺陷）。前端 `lib/session.ts:16` 的 `fetchMe` 单漏斗同样零改动。
- **不补 2xx 之外的欠账申报**。实测快照只出现过 `200/400/401/403/429` 五个码，而 `specs/error-codes.md`
  已生效码里 **404 族 10 个、409 族 7 个、405 族 1 个、413 族 2 个、423 族 1 个**都在代码里可达
  （404/405/413/423/500 由 `common/GlobalExceptionHandler.java:51-99` 产生，springdoc 看不见 `@ControllerAdvice`）。
  本 change 只兑现审计点名的 register 409，其余按量化清单登记为后续项——一次一个 change。
- **不动运行时状态码**：26 处 handler 全部返回 `ResponseEntity`（已逐条核对），其显式状态优先于
  `@ResponseStatus`，注解只改申报。证明方式是**既有 204/201 断言一字不改全绿**（tasks 2.6）。
- **不给 `UPSTREAM_SHAPE_MISMATCH` 加前端文案键**：A1 规定未登记 code 回落 `auth.err.generic`
  （`frontend/src/lib/session.ts:24-27` 已实现该回落），加键等于让前端认识一个只可能来自部署事故的码。
- 不改 `OpenApiConfig` 现有的 400/401/403/429 程序化挂法，不引入 springdoc 的 advice 响应自动导出。
- 不做 BFF 与后端之间的契约测试框架（类型生成仍是 `changes/README.md` 既登记的另一条后续项）。

## 影响面

- 受影响 specs/capability：`specs/bff-credentials`（MODIFIED「浏览器 JS 全程不可见 token」、
  「at 失效静默刷新（单飞）」）；`specs/api-contract`（ADDED R5·R6）；`specs/error-codes.md`（+1 行）；
  `openspec/changes/README.md`（作废假陈述 + 新增量化后续项）。
- 受影响代码：
  - `frontend/src/server/bff.ts`——`refreshOnce:64-84`、`tokenIssue` 块 `:227-238`、`envelope:43-48`
    （清 Cookie 的条件从"仅 401"扩到"401 或契约错位"）；新增一个内部 `extractTokens`。
  - 后端 **26 处注解、零逻辑行改动**：`auth/AuthController.java`（4×204 + register 201/409）、
    `community/CommentController`（201 + 204）、`community/VoteController`（204）、
    `community/FavoriteController`（201cond + 204）、`community/WaitlistController`（201cond）、
    `guides/AdminContentController`（4×201）、`post/PostController`（201 + 204）、
    `post/ArticleCommentController`（201 + 204）、`post/ArticleVoteController`（204）、
    `post/ArticleFavoriteController`（201cond + 204）、`qa/ChatController`（201 + 204）、
    `todo/TodoController`（201 + 204）。
  - `backend/src/test/resources/openapi/contract.snapshot.json`——显式开关重生成。
- 受影响测试：`frontend/tests/bff.test.ts`（新增 7 例红→绿＝tasks 1.1 / 1.3×2 / 1.4 / 1.5×2 / 1.7；既有 23 例 / 23 处 `await forward(`
  一字不改，实测 `grep -c` 于 2026-12-27）；
  `backend/.../contract/OpenApiContractTest`（新增申报↔实况对照例）；快照门
  `OpenApiContractSnapshotTest`（重生成后按结构化差集审阅，**只允许状态码键位移**，
  paths 与方法删除必须为 0）。
- 风险与回滚：
  - **误伤邮箱验证流**（最高危的一条）：`EMAIL_VERIFICATION_REQUIRED=true` 下 register 201 无令牌是
    `specs/auth` S12.7 规定的正常成功 → 单列"两枚都没有＝原样透出"分支，并用 bff 用例把它钉住。
  - **springdoc 升级后不再采信 `@ResponseStatus`** → 申报退回 200，快照差集会红；
    成因由 R5 的申报↔实况对照测试指认（不是靠人记得 javap 过）。取证依据已落档：
    springdoc 3.3.1 的 `GenericResponseService.evaluateResponseStatus(Method, Class, boolean)` 读 handler 上的
    `@ResponseStatus`（`javap -p -c` 命中 `org/springframework/web/bind/annotation/ResponseStatus.code()`）。
  - **204 申报带 body schema**：springdoc 给 `ResponseEntity<Void>` 生成申报时是否附 content 未实测；
    若附，则是新的一处失真，按 R5 场景 S5.2 用 `OpenApiConfig` 校正（tasks 2.7 以此为判）。
  - **回滚**：两部分互不依赖——前端（1 文件 + 测试）与后端（26 处注解 + 快照 1 文件）各自可单独 revert，
    零迁移、零配置、零依赖变更。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-27 经选项裁决「批准，按 tasks.md 顺序实现（推荐）」；
      同轮已就三项设计点裁决：范围＝窄修（BFF fail-closed + 不改后端形状）；
      申报路线＝handler 注解（`@ResponseStatus` + register `@ApiResponse("409")`）；
      条件端点＝双申报 200 + 201）

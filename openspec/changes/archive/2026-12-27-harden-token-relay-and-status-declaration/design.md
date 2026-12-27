# Design: harden-token-relay-and-status-declaration

## 方案概述

两笔互不相干的契约修复，放在同一个 change 里是因为同一轮活体测试同时查出、且都只碰"契约面"
（一个碰 BFF 与浏览器之间的边界，一个碰文档与运行时之间的边界），后端业务逻辑与 DB 零改动。

1. **BFF 令牌边界**：把「令牌键在哪」从**知识**降级为**搜索**。`tokenIssue` 与 `refreshOnce` 共用
   一个 `extractTokens(value)`：深度遍历解析后的 JSON，摘出并就地删除任何深度的
   `accessToken`/`refreshToken`。透出的体里这两个键**按构造不存在**，于是"不透令牌"从约定变成不变量。
   两枚都摘到 → 落 Cookie；一枚都没有 → 视为"这次成功本来就不签发会话"（注册待验证的合法形状）；
   只有一枚 / 体不是 JSON 对象 → 契约错位，502 `UPSTREAM_SHAPE_MISMATCH`，不透体、清 Cookie。
2. **状态码申报**：26 处 handler 加注解（23 处 `@ResponseStatus` + 3 处 `@ApiResponses` 双申报）
   + register 加 `@ApiResponse("409")`，快照用显式开关重生成，按**结构化差集**审阅——只允许状态码键位移。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| **D1** 令牌提取＝任意深度搜索 + 就地删除 | ① 只认顶层键，形状不符即 502；② 后端封套化时同步改 BFF（原登记方案） | ①把"后端换层"变成一次线上登录中断（今天恰好不会，纯属巧合）；②要改 46 个测试类 / 74 处解析点，而契约快照对字段级形状无感（R3 S3.3），改完没有门背书。递归提取让**今天的扁平字节形状逐字节不变**（零行为变更），同时让未来任何换层自动安全——一次"后端顺手改了 body"的 PR 不再能造成令牌外泄。代价：一次有界深度遍历（响应体 ≤ 注册/登录量级，可忽略）。 |
| **D2** "两枚都没有" → 原样透出、不落 Cookie、不报错 | 一律 502；或"没找到就当失败" | `specs/auth` S12.7 规定 `EMAIL_VERIFICATION_REQUIRED=true` 时 register 返回 **201 且两个 token 键整个缺席**（不能回 `null`，否则 BFF 把 `"null"` 落进 Cookie）。这是**正常成功**。把 fail-closed 做成"没令牌就 502"会直接打断邮箱验证流——那是本 change 最容易自伤的地方，故必须由用例单独钉住。 |
| **D3** 申报落点＝handler 注解 | `OpenApiConfig` 按 path 程序化特判（`:218` 有先例） | `putError:338-340` 早已实现「controller 自声明则保留其描述」、`forceEnvelopeOnErrors:329-335` 会把任何 4xx 的 content 统一改写为 `$ref ApiError`——**注解有现成承接通道，文档配置零新增代码**。更重要的是归属：状态码是 handler 决定的，申报写在同一个方法头上，改状态的人一眼看见申报；写成 path 清单等于把一份知识搬到别人不会同步的第二个文件里（`:218` 那条特判正是这种债）。 |
| **D4** 三个条件端点双申报 200 + 201 | 只申报 200（承认欠账）；只申报 201 | 用户裁决。运行时两个码都真的出现（首次 201 / 幂等重复 200），且都已写进条款：`specs/community`（favorite 幂等 201/200）、`specs/articles`、waitlist 首次 201 重复 200。只报一个就是换一个方向的失真，本 change 治的正是这个。 |
| **D5** 新增 BFF 码 `UPSTREAM_SHAPE_MISMATCH`（502） | 复用 `UPSTREAM_UNREACHABLE`；复用 `INTERNAL` | 502 的两个成因指向完全不同的排查方向：不可达 → 查网络/进程；形状错位 → 查刚合的那个 commit。混用等于把代码 bug 报成基础设施故障。`error-codes.md:8-9` 已有两个 BFF 专属码（`BFF_CLIENT_REQUIRED`/`UPSTREAM_UNREACHABLE`），BFF 侧登记新码有先例、不污染后端码族。 |
| **D6** refresh 侧错位也走 502 + 清双 Cookie | 维持现状（伪造 401 `TOKEN_INVALID`）；502 但不清 Cookie | 后端在 2xx refresh 时**已经把 rt 轮换掉了**，浏览器继续带旧 Cookie 就是带尸体：下一次请求 401 → 再拿已死的 rt 刷新 → `REFRESH_REUSED`，白烧一轮。清 Cookie 是对的；但**状态码不能是 401**——401 会被前端 `lib/api.ts`/`fetchMe` 当成"未登录"的正常语义吞掉（`lib/session.ts:18` 直接把 401 折成 `null`），BFF 自己的缺陷就此永远不出现在监控里。 |
| **D7** 「不存在全站成功封套」写成 api-contract R6 | 只在 `changes/README.md` 登记一句 | 本 change 的起因就是 `changes/README.md` 里一句没有规范来源的"与全站封套不统一"。README 是待办清单，会被归档冲掉；条款才是下一个人改之前会读的东西。R6 不新增行为，它把三条既有事实（community/articles/todo 各自成文 + architecture 只管错误体）合并登记，并显式列出扁平读面为**实况**而非欠账。 |
| **D8** 4xx 欠账量化后列为后续项 | 本 change 一并把 404/405/409/413/423 全补上 | 一次一个 change（`AGENTS.md:19`）。且这批**不能靠 handler 注解解决**：它们由 `common/GlobalExceptionHandler.java:51-99` 产生，springdoc 不导出 `@ControllerAdvice` 的响应，得先在 `OpenApiConfig` 里设计"哪些端点挂哪些 4xx"的按能力清单——那是另一套设计，塞进本 change 就是范围蔓延。清单已量化：快照实测申报集只有 `200/400/401/403/429`，而 `error-codes.md` 已生效码里 404×10、409×7、405×1、413×2、423×1 在代码里可达。 |

## 申报落点清单（实测 26 处，逐条核对到路径）

**13 处 → `@ResponseStatus(HttpStatus.NO_CONTENT)`**

| Method | Path | 位置 |
|---|---|---|
| POST | `/api/v1/auth/logout` | `auth/AuthController.java:145` |
| POST | `/api/v1/auth/password/change` | `auth/AuthController.java:171` |
| POST | `/api/v1/auth/email-verification/send` | `auth/AuthController.java:189` |
| POST | `/api/v1/auth/email-verification/verify` | `auth/AuthController.java:210` |
| POST | `/api/v1/chat/messages/{id}/feedback` | `qa/ChatController.java:68` |
| DELETE | `/api/v1/comments/{id}` | `community/CommentController.java:66` |
| DELETE | `/api/v1/posts/{id}/vote` | `community/VoteController.java:52` |
| DELETE | `/api/v1/posts/{id}/favorite` | `community/FavoriteController.java:49` |
| DELETE | `/api/v1/articles/{id}` | `post/PostController.java:86` |
| DELETE | `/api/v1/article-comments/{id}` | `post/ArticleCommentController.java:82` |
| DELETE | `/api/v1/articles/{id}/vote` | `post/ArticleVoteController.java:53` |
| DELETE | `/api/v1/articles/{id}/favorite` | `post/ArticleFavoriteController.java:47` |
| DELETE | `/api/v1/todos/{id}` | `todo/TodoController.java:83` |

**10 处 → `@ResponseStatus(HttpStatus.CREATED)`**

| Method | Path | 位置 |
|---|---|---|
| POST | `/api/v1/auth/register` | `auth/AuthController.java:86` |
| POST | `/api/v1/posts/{id}/comments` | `community/CommentController.java:52` |
| POST | `/api/v1/admin/attractions` | `guides/AdminContentController.java:63` |
| POST | `/api/v1/admin/guides` | `guides/AdminContentController.java:114` |
| POST | `/api/v1/admin/scene-cards` | `guides/AdminContentController.java:141` |
| POST | `/api/v1/admin/tags` | `guides/AdminContentController.java:178` |
| POST | `/api/v1/articles` | `post/PostController.java:72` |
| POST | `/api/v1/articles/{id}/comments` | `post/ArticleCommentController.java:64` |
| POST | `/api/v1/chat/images` | `qa/ChatController.java:42` |
| POST | `/api/v1/todos` | `todo/TodoController.java:50` |

**3 处条件端点 → 显式 `@ApiResponses({200, 201})`（不加 `@ResponseStatus`，它只能表达一个码）**

| Method | Path | 运行时 | 位置 |
|---|---|---|---|
| POST | `/api/v1/posts/{id}/favorite` | 首投 201 / 已收藏重复 200 | `community/FavoriteController.java:40` |
| POST | `/api/v1/articles/{id}/favorite` | 同上 | `post/ArticleFavoriteController.java:38` |
| POST | `/api/v1/community/waitlist` | 首提 201 / 重复 200（`data.alreadyOnList`） | `community/WaitlistController.java:50` |

**1 处 4xx → register 加 `@ApiResponse(responseCode = "409", …)`**：`auth/AuthController.java:77`，
成因 `auth/AuthService.java:72`/`:82`（`emailTaken()` 在 `:281-284`）抛 `EMAIL_TAKEN`；
content 由 `forceEnvelopeOnErrors` 自动改写为 `$ref ApiError`，描述保留注解里写的那句。

## 形状：`extractTokens` 的三态判定

```ts
// 返回体在**任何深度**都不含 accessToken/refreshToken（不变量）；found 是摘到的令牌。
// 实现落地为两层：scrubTokens(node, depth, bag) 递归 + 下面这个收口函数。
extractTokens(parsed): { at?: string; rt?: string; over: boolean }
```

`over = true` 表示深度越限、搜索结果不完整——它 SHALL NOT 被当成"这次响应里没有令牌"，
无论 2xx 还是非 2xx 都判错位：手里那个体没能证明干净，就不透出去。
（`cleaned` 未做成返回值：删除是就地做的，`parsed` 本身已是剥离后的体，再复制一份只是多一个出错点。）

`tokenIssue` 路由（当前仅 `login`/`register` 两条 route.ts 登记）：

| 上游 | 摘到 | BFF 行为 | 理由 |
|---|---|---|---|
| 2xx | at + rt（任意深度） | 落双 Cookie，透出去除令牌键后的体 | 今天的扁平形状即此分支，**逐字节不变** |
| 2xx | 两枚都无 | 原样透出，零 Cookie | S12.7 注册待验证＝合法成功（D2） |
| 2xx | 只有一枚 | 502 `UPSTREAM_SHAPE_MISMATCH`，不透体、清双 Cookie | 半个会话不是会话；这是契约错位 |
| 2xx | 体非 JSON / 非对象 | 同上 502 | 今天这里 `JSON.parse` 抛异常 → Next 500 无码可判 |
| 4xx/5xx | — | 原样透传（现状不变），透传前同样跑一遍剥离 | 错误体本来就没有令牌，跑一遍只是让"不透令牌"成为无条件不变量 |

`refreshOnce`（内部自动刷新与 `/api/bff/auth/refresh` 共用，`bff.ts:64-84`）：非 2xx → 维持现状
（读错误封套的 `code` 透传，423/403 原样出）；2xx 且摘到双枚 → 现状不变；2xx 其它情形 →
`{ok:false, status:502, code:"UPSTREAM_SHAPE_MISMATCH"}`，经 `refreshDenied` 出 502 并清双 Cookie
（`envelope:43-48` 的清 Cookie 条件从 `status === 401` 扩到"401 或本码"）。

## 预期快照差集（结构化差集，非字节比对）

重生成命令：`cd backend && mvn -o -B test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true`
（`harness/commands.md:15`）。审阅口径：paths 删除 **0**、method-operation 删除 **0**、
`components.schemas` 除 204 content 外无位移。**允许且仅允许**：

- 13 条「`200` 消失 / `204` 新增」——上表 13 个端点各一条；
- 10 条「`200` 消失 / `201` 新增」——上表 10 个端点各一条；
- 3 条「`201` 新增」且 `200` 保留——三个条件端点（D4）；
- 1 条「`409` 新增」——`POST /api/v1/auth/register`，content `$ref: ApiError`；
- **待判**：13 个 204 operation 的 `content` 是否随之出现/消失。若 springdoc 给 `ResponseEntity<Void>`
  的 204 申报挂上 `application/json` schema，那是**新的一处失真**（运行时 204 无体），
  须在 `OpenApiConfig` 里按"204 不带 content"校正（tasks 2.7），不得把假陈述写进基线。

任何"端点消失""参数消失""凭据/写门声明变化"都属越界信号，按 `harness/guardrails.md` 回退重做。

## 边界与失败模式

- **上游 2xx 但 Content-Type 不是 JSON**：`extractTokens` 不运行，直接判 502 错位（不再抛未捕获异常）。
- **深层同名键**：只认 `accessToken`/`refreshToken` 两个精确键名，且必须是字符串才当令牌摘；
  非字符串值（对象/数组/数字）**删除但不计入 found**——一个业务字段恰好叫 `accessToken` 且值不是字符串，
  不可能被误当凭据；被删除的代价是 BFF 路由的透传面里少一个键，而 `tokenIssue` 路由只有 login/register 两条，
  这两条的响应体白名单已钉死（`ResponseShapeWhitelistTest:97-105`）不含此类字段。
- **深度与体积**：递归遍历解析后的对象，深度上限按 8 层截断（远超 login/register 的两层形状），
  超限即判错位 502——防止上游异常时递归爆栈。
- **`sessionEndOnSuccess`（改密）路由**不受影响：它在 `:203-209` 就 `cancel()` 掉整个体并返回 204，
  根本不进 `tokenIssue` 块。
- **SSE 路由**（`opts.sse`，`:212-219`）不进 JSON 分支，零影响。
- **申报改动对运行时的影响＝零**：26 处 handler 均返回 `ResponseEntity`（已逐条核对），
  `@ResponseStatus` 只在 handler 返回非 `ResponseEntity`（如 `void`/`Map`）时才影响状态；
  全仓不存在这种"返回裸类型 + 自选状态"的组合（`ResponseEntity.status(` 20 处 = 13 controller + 7 advice）。
- **前端不可见**：`UPSTREAM_SHAPE_MISMATCH` 经 `lib/api.ts` 抛 `ApiError`，`errCopyKey` 回落
  `auth.err.generic`（A1），无需新增文案键。

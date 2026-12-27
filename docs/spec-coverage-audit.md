# Spec ↔ Code 全量覆盖审计（2026-12-27）

> 对照 `openspec/specs/*/spec.md` 逐条核对 `backend/`、`frontend/` 实现，路径均相对项目根。
> 统计：**666 条规格项（显式 WHEN/THEN 538 + 散文式 S/要点 128）/ ✅ 666 / ❌ 0**；
> 逐条清单另含 12 条实现补充行（todo 的 10 条 `AND`、guides 的 2 条拆分），故清单共 678 行（✅ 678 / ❌ 0）。
> 说明：`api-contract`、`bff-credentials`、`auth`、`articles`、`community`、`todo`、`spots` 为显式 `- **WHEN**`/`- **THEN**` 行；`guides`、`home`、`qa` 采用 `- **Sx.y**：…` 散文式条目，按每个 S 条目核对并注明。
> 判定：✅ = 代码实现存在且满足该条（可附测试锚点）；❌ = 实现缺失或与规格冲突、仅文档声称。实现存在但无专门自动化测试仍计 ✅，备注「无单测」。

## 原 5 条 ❌ 的闭合记录（`close-spec-coverage-gaps`）

| # | Capability | 条目 | 修复与证据 |
|---|---|---|---|
| 1 | `api-contract` | R6 S6.2 WHEN | `openspec/changes/templates/proposal.md` 加封套化必填提示；`scripts/check.sh:23-40` 第 3 节可执行闸门 + 合成正反提案验证，`specs/api-contract` R6 S6.2 登记门禁 |
| 2 | `api-contract` | R6 S6.2 THEN | 同上：提案未列 `specs/<capability>` + Scenario 编号并含对应整块 delta 时 `[FAIL]` 驳回 |
| 3 | `articles` | R3 S3.4 THEN | `B/post/ArticleCommentService.java:80-86` 加父评论存在性/形状门 → 404 `COMMENT_NOT_FOUND`；`BT/post/ArticleCommentTest.java:288-296` 红→绿，软删父体回复仍 200 |
| 4 | `qa` | R5 S5.2 | `B/qa/ChatImageService.java:109-122` 过期孤儿整行删除、被引用过期行清空 `body`+`visionDescription`；`BT/qa/ChatImageTest.java:278-300` 红→绿；`specs/qa` R5 S5.2 同口径修订 |
| 5 | `spots` | R8 S8.3 THEN | `B/spotengagement/AttractionEngagementService.java:133-148` 校验 `parentId` 所属景点 → 跨景点/不存在/非法形状 404 `COMMENT_NOT_FOUND`；`BT/spotengagement/AttractionCommentTest.java:127-152` 红→绿 |

---

## 1. `api-contract`（32 条：✅ 32 / ❌ 0）

路径缩写：`B=` `backend/src/main/java/com/myfirstproject/backend/`，`BT=` `backend/src/test/java/com/myfirstproject/backend/`，`F=` `frontend/src/`，`FT=` `frontend/tests/`。

### R1 以 OpenAPI 3 暴露接口面
- ✅ R1 S1.1 WHEN 无凭据 GET `/v3/api-docs` | `B/config/SecurityConfig.java:61-62,137`；`B/config/OpenApiConfig.java:83-123`
- ✅ R1 S1.1 THEN 200 JSON，`paths` 覆盖全部 `@RestController` 端点（64 paths / 87 ops）| `B/config/OpenApiConfig.java:102-123`；`BT/contract/OpenApiContractTest.java:39-78`
- ✅ R1 S1.2 WHEN 新增 controller 端点不改文档配置 | `B/config/OpenApiConfig.java:34-36,102-123`
- ✅ R1 S1.2 THEN `/v3/api-docs` 自动出现该端点，无第二份登记 | `B/config/OpenApiConfig.java:102-123`；`BT/contract/OpenApiContractSnapshotTest.java:135-151`

### R2 如实描述凭据、写门与流式形状
- ✅ R2 S2.1 WHEN 按文档带声明头 POST `/api/v1/auth/login` | `B/config/OpenApiConfig.java:234-246`；`B/config/CredentialPolicyFilter.java:50-54`
- ✅ R2 S2.1 THEN 过写门进入业务，不因缺 `x-bff-client` 得 403（仅在 `REQUIRE_BFF_CLIENT=true` 时去头 403，已如实声明）| `BT/contract/OpenApiContractTest.java:105-123`；`B/config/OpenApiConfig.java:243-244`
- ✅ R2 S2.2 WHEN 检查 `components.securitySchemes` | `B/config/OpenApiConfig.java:60,92-97`
- ✅ R2 S2.2 THEN 仅 bearer，无 cookie/apiKey；Cookie 无 Authorization → 401 | `BT/contract/OpenApiContractTest.java:82-97`；`B/config/CredentialPolicyFilter.java:45-49`
- ✅ R2 S2.3 WHEN 查看 `/api/v1/ask` 的 responses | `B/qa/AskController.java:30-35`；`B/config/OpenApiConfig.java:254-265`
- ✅ R2 S2.3 THEN 200 含 `text/event-stream` 指向 `specs/qa`，错误分支挂统一封套 | `BT/contract/OpenApiContractTest.java:127-161`

### R3 快照测试守住整体漂移
- ✅ R3 S3.1 WHEN 增删端点/方法/状态码或改凭据、写门、封套引用未更新快照 | `BT/contract/OpenApiContractSnapshotTest.java:49-75,135-151`
- ✅ R3 S3.1 THEN 契约测试报差集失败，`scripts/check.sh` 后端段 FAIL | `scripts/check.sh:49-55`
- ✅ R3 S3.2 WHEN 不同端口/不同 `info.version` 运行契约测试 | `BT/contract/OpenApiContractSnapshotTest.java:79-104`
- ✅ R3 S3.2 THEN 规范化排除 `servers` 与版本字段仍绿 | `BT/contract/OpenApiContractSnapshotTest.java:79-86`
- ✅ R3 S3.3 WHEN 响应多放一个字段未更新键集断言 | `BT/contract/ResponseShapeWhitelistTest.java:98-113,124-131`
- ✅ R3 S3.3 THEN `containsExactly` 精确键集测试失败（快照不报红，Map 导出自由对象；无专门反证单测）| `B/config/OpenApiConfig.java:297-300,325-327`

### R4 一键关闭且不透露存在
- ✅ R4 S4.1 WHEN `SPRINGDOC_ENABLED=false` 请求三条文档路径 | `B/resources/application.yml:53-61`；`BT/contract/OpenApiDisabledTest.java:22-39`
- ✅ R4 S4.1 THEN 三者 404，health 200、受保护 401 不受影响 | `BT/contract/OpenApiDisabledTest.java:29-39`
- ✅ R4 S4.2 WHEN `SPRINGDOC_ENABLED=false` 按 R2 调用 login | `BT/contract/OpenApiDisabledTest.java:22,43-52`
- ✅ R4 S4.2 THEN 带 `x-bff-client: 1` 正常进业务，不带 403 `BFF_CLIENT_REQUIRED` | `B/config/CredentialPolicyFilter.java:50-54`

### R5 状态码申报与运行时一致
- ✅ R5 S5.1 WHEN 校验带 `@ResponseStatus`/`@ApiResponse` 的 operation | `B/auth/AuthController.java:79-81,131-132`；`B/config/OpenApiConfig.java:211-213`
- ✅ R5 S5.1 THEN 申报 2xx 覆盖运行时全部 2xx；204 无 content；201×15、204×15 | `BT/contract/OpenApiContractTest.java:168-197`
- ✅ R5 S5.2 WHEN 查看条件 201 端点（收藏 toggle 与 waitlist）| `B/community/FavoriteController.java:42-47`；`B/spotengagement/AttractionEngagementController.java:65-71`
- ✅ R5 S5.2 THEN responses 同时含 200 与 201 | `BT/contract/OpenApiContractTest.java:204-240`
- ✅ R5 S5.3 WHEN 查看 `POST /api/v1/auth/register` 的 responses | `B/auth/AuthController.java:79`；`B/config/OpenApiConfig.java:330-348`
- ✅ R5 S5.3 THEN 含 409 且引用 `ApiError` | `BT/contract/OpenApiContractTest.java:247-260`
- ✅ R5 S5.4 WHEN 加 `@ResponseStatus(NO_CONTENT/CREATED)` | `B/auth/AuthController.java:81,90,132,150`
- ✅ R5 S5.4 THEN 实际状态码与响应体不变 | `BT/contract/OpenApiContractTest.java:168-197`（无逐字节前后对比单测）

### R6 成功体按能力各自成文
- ✅ R6 S6.1 WHEN 以 login 成功体为例核对契约 | `B/auth/AuthController.java:278-292`
- ✅ R6 S6.1 THEN 与 `specs/auth` S2.1 一致即合规，无全站封套判红 | `BT/contract/ResponseShapeWhitelistTest.java:98-113`；`openspec/changes/README.md:16-19`
- ✅ R6 S6.2 WHEN 有人提出把某能力或全站成功体包成统一封套 | `scripts/check.sh:23-40` 第 3 节检测进行中 change 的封套化提案；`openspec/changes/templates/proposal.md:20-23`
- ✅ R6 S6.2 THEN proposal 先列受影响 spec 及 Scenario 编号并整块修订，否则评审驳回 | `scripts/check.sh:25-38` 缺 `specs/<capability>` / `S\d` 引用或整块 delta 即 `[FAIL]`；合成正反提案验证通过

## 2. `bff-credentials`（38 条：✅ 38 / ❌ 0）

> spec 无 R#/S# 编号，下文序号按 Requirement/Scenario 出现顺序（与审计编号一致）。

- ✅ R1 S1 WHEN 登录成功（上游返回双 token）| `F/server/bff.ts:38-42,300-314`
- ✅ R1 S1 THEN 响应体无双 token，Set-Cookie 恰两条且属性逐项匹配 | `F/server/bff.ts:61-93,310-313`；`F/lib/cookies.ts:11-21`；`FT/bff.test.ts:44-71`
- ✅ R1 S2 WHEN 上游 401 `INVALID_CREDENTIALS` | `F/server/bff.ts:322-327`
- ✅ R1 S2 THEN 封套原样透传且零 Set-Cookie | `F/server/bff.ts:107-115,322-327`；`FT/bff.test.ts:73-82`
- ✅ R1 S3 WHEN 双令牌嵌在下一层而 BFF 未同步改动 | `F/server/bff.ts:61-93,300-314`
- ✅ R1 S3 THEN 双 Cookie 照常落位，透出体任意深度不含双令牌键 | `FT/bff.test.ts:467-485`
- ✅ R1 S4 WHEN 2xx 只摘一枚令牌或体非 JSON 对象/递归越限 | `F/server/bff.ts:49-50,300-320`
- ✅ R1 S4 THEN 502 `UPSTREAM_SHAPE_MISMATCH`、不透体、清双 Cookie | `FT/bff.test.ts:487-501,514-522`
- ✅ R1 S5 WHEN `EMAIL_VERIFICATION_REQUIRED=true`，register 201 且双 token 缺席 | `F/server/bff.ts:315-318`
- ✅ R1 S5 THEN 201 原样透传、零 Set-Cookie、不返回 502 | `FT/bff.test.ts:503-512`
- ✅ R2 S1 WHEN BFF 转发携带 Cookie 的登录请求 | `F/server/bff.ts:219-239`
- ✅ R2 S1 THEN 上游含 `x-bff-client: 1` 且无 `cookie` 头 | `FT/bff.test.ts:45-56`
- ✅ R3 S1 WHEN 上游对 at 返回 401 且持有 rt | `F/server/bff.ts:130-157,252-264`
- ✅ R3 S1 THEN refresh 1 次 + 重放 1 次，客户端得结果与新双 Cookie | `FT/bff.test.ts:133-157`
- ✅ R3 S2 WHEN 上游对 refresh 返回 401 `REFRESH_REUSED` | `F/server/bff.ts:141-144,257-258`
- ✅ R3 S2 THEN 透传 `REFRESH_REUSED` 且双 Cookie 清空 | `FT/bff.test.ts:159-174`
- ✅ R3 S3 WHEN 上游 refresh 返回 200 但只摘一枚/非 JSON/递归越限 | `F/server/bff.ts:49-52,145-152`
- ✅ R3 S3 THEN 502 `UPSTREAM_SHAPE_MISMATCH` 非 401、清 Cookie、文案不引导重登 | `F/server/bff.ts:107-115,145-152`；`F/lib/session.ts:24-26`；`FT/bff.test.ts:524-543`（文案回落无单测）
- ✅ R3 S4 WHEN 上游 refresh 双令牌齐全但嵌在下一层 | `F/server/bff.ts:89-93,148-151`
- ✅ R3 S4 THEN 不算错位，轮换双 Cookie 并重放 | `FT/bff.test.ts:545-563`
- ✅ R4 S1 WHEN `POST /api/bff/auth/login` 未带 `x-bff-client` | `F/server/bff.ts:172-177`
- ✅ R4 S1 THEN 403 `BFF_CLIENT_REQUIRED`，上游零调用 | `FT/bff.test.ts:86-95`
- ✅ R4 S2 WHEN 前端发起无 body 的 POST（logout）| `F/lib/api.ts:46-49`；`F/components/AccountWidget.tsx:55-57`
- ✅ R4 S2 THEN `apiFetch` 仍带 `x-bff-client: 1`，过门清 Cookie；失败回读会话 | `F/lib/api.ts:53-61`；`FT/api.test.ts:37-42`（回读分支无单测）
- ✅ R5 S1 WHEN 上游 429 带 `Retry-After: 30` | `F/server/bff.ts:159-168,295-328`
- ✅ R5 S1 THEN 客户端收到 429 + `Retry-After` + 原封套 | `FT/bff.test.ts:105-121`
- ✅ R6 S1 WHEN 上游按 chunk 发 meta 与 delta 帧 | `F/server/bff.ts:210-217,284-292`
- ✅ R6 S1 THEN 同源同序两帧，头含 `no-transform` 与 `x-accel-buffering: no` | `FT/bff.test.ts:195-220`
- ✅ R7 S1 WHEN 死 at + 活 rt 调 logout | `F/server/bff.ts:252-255`
- ✅ R7 S1 THEN 上游收 `Bearer rt`，客户端 204 与双清 Cookie | `B/auth/AuthController.java:131-151`（`FT/bff.test.ts:222-232` 仅覆盖正常登出，无单测）
- ✅ R8 S1 WHEN `GET /api/v1/health` 携带任意 Cookie 头 | `B/config/CredentialPolicyFilter.java:37-56`；`B/config/SecurityConfig.java:153-160`
- ✅ R8 S1 THEN 401 `AUTH_REQUIRED` 封套 | `BT/config/CredentialPolicyFilterTest.java:20-25,34-39`
- ✅ R9 S1 WHEN `REQUIRE_BFF_CLIENT=true` 且 POST 无该头 | `B/config/CredentialPolicyFilter.java:50-54`
- ✅ R9 S1 THEN 403 `BFF_CLIENT_REQUIRED` | `BT/config/CredentialPolicyWriteGateTest.java:14-18`
- ✅ R9 S2 WHEN 开关开启且写请求经 BFF 转发 | `F/server/bff.ts:223`
- ✅ R9 S2 THEN 带头过门并正常认证 | `BT/config/CredentialPolicyWriteGateTest.java:21-26`
- ✅ R10 S1 WHEN 未设 `CORS_ALLOWED_ORIGIN` 发起跨源预检 | `B/config/SecurityConfig.java:111-127`；`B/resources/application.yml:65`
- ✅ R10 S1 THEN 响应不含 `Access-Control-Allow-*` | `B/config/SecurityConfig.java:119-127`（无跨源预检头单测）

## 3. `auth`（126 条：✅ 126 / ❌ 0）

### R1 注册 `POST /api/v1/auth/register`
- ✅ R1 S1.1 WHEN 提交未注册 email + 合规 password | `B/auth/AuthService.java:67-96`；`B/auth/EmailNormalizer.java:20-27`；`BT/auth/AuthRegisterTest.java:20`
- ✅ R1 S1.1 THEN 201 `{user:{id,email,createdAt},accessToken,refreshToken}`，无 passwordHash | `B/auth/AuthController.java:88-90,278-292`
- ✅ R1 S1.2 WHEN 规范化后 email 已存在（大小写/首尾空白差异）| `B/auth/EmailNormalizer.java:20-23`；`BT/auth/AuthRegisterTest.java:42`
- ✅ R1 S1.2 THEN 409 `EMAIL_TAKEN` + `fieldErrors[{field:"email"}]` | `B/auth/AuthService.java:281-284`
- ✅ R1 S1.3 WHEN 格式不匹配正则或长度 >254 | `B/auth/EmailNormalizer.java:14,26-28`；`BT/auth/AuthRegisterTest.java:53`
- ✅ R1 S1.3 THEN 400 `VALIDATION_FAILED`（field=email）| `B/auth/AuthService.java:254-263,276-279`
- ✅ R1 S1.4 WHEN 长度 <8 或 >72 Unicode 码点 | `B/auth/AuthService.java:266-274`；`BT/auth/AuthRegisterTest.java:67`
- ✅ R1 S1.4 THEN 400（field=password），不强制复杂度，明文永不入日志 | `B/auth/AuthService.java:268,276-279`；`B/auth/PasswordHasher.java:11`
- ✅ R1 S1.5 WHEN body 含 `userId`/`role` 等未登记字段 | `B/auth/AuthController.java:42,251-255`；`BT/auth/AuthRegisterTest.java:81`
- ✅ R1 S1.5 THEN 400 `UNKNOWN_FIELD` | `B/auth/AuthController.java:253`
- ✅ R1 S1.6 WHEN 同 IP 注册 >10 次/小时 | `B/auth/AuthController.java:83-86,299-305`；`BT/auth/AuthRegisterTest.java:97`
- ✅ R1 S1.6 THEN 429 `RATE_LIMITED` + `Retry-After`（垃圾体同 429）| `B/auth/AuthController.java:83-87`；`B/common/GlobalExceptionHandler.java:54-59`

### R2 登录 `POST /api/v1/auth/login`
- ✅ R2 S2.1 THEN 200 `{user,accessToken,refreshToken}` | `B/auth/AuthController.java:93-99,278-292`；`BT/auth/AuthLoginTest.java:26`
- ✅ R2 S2.2 WHEN email 不存在 / password 错误 | `B/auth/AuthService.java:114-123`；`BT/auth/AuthLoginTest.java:44`
- ✅ R2 S2.2 THEN 两个 401 `INVALID_CREDENTIALS` 字节一致 | `B/auth/AuthService.java:117,122,286-289`
- ✅ R2 S2.3 WHEN `Alice@X.com` 以注册时 `alice@x.com` 的密码登录 | `BT/auth/AuthLoginTest.java:57`
- ✅ R2 S2.3 THEN 登录成功 | `B/auth/EmailNormalizer.java:20-23`；`B/auth/AuthService.java:103,109`
- ✅ R2 S2.4 WHEN 同 email 累计 5 次失败/15min | `B/auth/AuthService.java:104-107,116,121,130`；`BT/auth/AuthLoginTest.java:66`
- ✅ R2 S2.4 THEN 其后一律 429 + `Retry-After`；成功登录清零计数 | `B/auth/AuthService.java:104-107,130`
- ✅ R2 S2.5 THEN 限流判定先于凭据校验 | `B/auth/AuthService.java:104-107 vs 120-123`；`BT/auth/AuthLoginTest.java:89`
- ✅ R2 S2.6 WHEN 已持有效会话再次登录成功 | `BT/auth/AuthLoginTest.java:101`
- ✅ R2 S2.6 THEN 产生新 refresh 族，旧族不受影响 | `B/auth/AuthService.java:242-252`

### R3 刷新 `POST /api/v1/auth/refresh`
- ✅ R3 S3.1 THEN 200 新双 token；旧 jti 立即 revoked，新 refresh 同 familyId | `B/auth/AuthController.java:106-125`；`B/auth/AuthService.java:144-159`；`BT/auth/AuthRefreshTest.java:35`
- ✅ R3 S3.2 WHEN 携带已使用/已吊销 jti | `B/auth/AuthService.java:145-152`；`BT/auth/AuthRefreshTest.java:53`
- ✅ R3 S3.2 THEN 401 `REFRESH_REUSED`，该 family 全部未过期 refresh 吊销 | `B/auth/AuthService.java:147-152`
- ✅ R3 S3.3 WHEN accessToken 打 refresh | `B/auth/AuthController.java:114`；`BT/auth/AuthRefreshTest.java:68`
- ✅ R3 S3.3 THEN 401 `TOKEN_INVALID` | `B/auth/JwtService.java:109-111`；`B/auth/AuthController.java:115-117`
- ✅ R3 S3.4 WHEN 30d 自然到期 | `B/auth/JwtService.java:32,113-115`；`BT/auth/AuthRefreshTest.java:85`
- ✅ R3 S3.4 THEN 401 `TOKEN_INVALID`；客户端清态跳登录 | `B/auth/AuthController.java:115-117`；`F/server/bff.ts:111-113`
- ✅ R3 S3.5 WHEN 同一 rt 并发双发 | `BT/auth/AuthRefreshTest.java:101`
- ✅ R3 S3.5 THEN 恰一个 200、另一个走 S3.2 | `B/auth/AuthService.java:145-152`

### R4 登出 / R5 当前用户
- ✅ R4 S4.1 THEN 204，该用户全部 refresh 族吊销 | `B/auth/AuthController.java:131-151`；`B/auth/AuthService.java:162-164`；`BT/auth/AuthLogoutMeTest.java:38`
- ✅ R4 S4.2 WHEN 无凭据/失效凭据 | `BT/auth/AuthLogoutMeTest.java:55`
- ✅ R4 S4.2 THEN 仍 204（no-op）| `B/auth/AuthController.java:150`
- ✅ R5 S5.1 THEN 200 `{id,email,createdAt}` | `B/auth/AuthController.java:154-162`；`BT/auth/AuthLogoutMeTest.java:65`
- ✅ R5 S5.2 WHEN 缺失/过期/typ=refresh | `B/auth/JwtAuthFilter.java:48,91-93`；`BT/auth/AuthLogoutMeTest.java:80`
- ✅ R5 S5.2 THEN 401 `AUTH_REQUIRED`（触发 BFF 静默刷新）| `B/config/SecurityConfig.java:141-145`；`F/server/bff.ts:196-203`

### R6 Trip 档案
- ✅ R6 S6.1 THEN 200 `{exists:false,...null}` | `B/profile/TripProfileService.java:48-61`；`BT/profile/TripProfileTest.java:34`
- ✅ R6 S6.2 WHEN 合法字段 upsert 建档 | `B/profile/TripProfileController.java:42-65`；`BT/profile/TripProfileTest.java:51`
- ✅ R6 S6.2 THEN 200 全字段 + `updatedAt`；PUT → 405 | `B/profile/TripProfileService.java:94-107`；`B/common/GlobalExceptionHandler.java:69-73`
- ✅ R6 S6.3 WHEN PATCH 仅部分字段 | `B/profile/TripProfileController.java:67-77`；`BT/profile/TripProfileTest.java:73`
- ✅ R6 S6.3 THEN 其余保留原值 | `B/profile/TripProfileService.java:88-92`
- ✅ R6 S6.4 WHEN cityCode 不在 cities 表 | `B/profile/TripProfileService.java:112-119`；`BT/profile/TripProfileTest.java:92`
- ✅ R6 S6.4 THEN 400 `VALIDATION_FAILED` + `CITY_UNKNOWN` | `B/profile/TripProfileService.java:117,150-154`
- ✅ R6 S6.5 WHEN 非 `YYYY-MM-DD` 或早于今日−90d/晚于今日+365d | `B/profile/TripProfileController.java:80-93`；`BT/profile/TripProfileTest.java:107`
- ✅ R6 S6.5 THEN 400（field=entryDate）| `B/profile/TripProfileService.java:123,150-154`
- ✅ R6 S6.6 WHEN docType/paymentSetupStatus 非枚举值 | `B/profile/TripProfileService.java:37-38,126-131`；`BT/profile/TripProfileTest.java:124`
- ✅ R6 S6.6 THEN 400（各归其字段）| `B/profile/TripProfileService.java:127,130,150-154`
- ✅ R6 S6.7 WHEN body 出现 userId | `B/profile/TripProfileController.java:54-59`；`BT/profile/TripProfileTest.java:139`
- ✅ R6 S6.7 THEN 400 `UNKNOWN_FIELD` | `B/profile/TripProfileController.java:56`

### R7 全局防线 / R8 响应安全边界
- ✅ R7 读写桶 WHEN 超桶 | `B/auth/JwtAuthFilter.java:53-59`；`BT/auth/R7AuthRateLimitTest.java:28,41`
- ✅ R7 读写桶 THEN 429 + `Retry-After` | `B/auth/JwtAuthFilter.java:105-110`
- ✅ R7 Cookie 凭据 WHEN 无 Authorization 仅 Cookie | `B/config/CredentialPolicyFilter.java:45-49`
- ✅ R7 Cookie 凭据 THEN 401 | `B/config/CredentialPolicyFilter.java:47,66-70`
- ✅ R8 S8.1 WHEN register 201 / login / refresh 200 | `BT/auth/AuthResponseBoundaryTest.java:68`
- ✅ R8 S8.1 THEN 仅含已登记键，递归零命中禁用集合 | `B/auth/AuthController.java:278-292,121-124`
- ✅ R8 S8.2 WHEN 4xx/5xx 错误封套 | `B/common/GlobalExceptionHandler.java:30-100`；`BT/auth/AuthResponseBoundaryTest.java:83-101`
- ✅ R8 S8.2 THEN 递归零命中；5xx 仅 `{code:"INTERNAL",固定文案,traceId}` | `B/common/GlobalExceptionHandler.java:90-100`
- ✅ R8 S8.3 WHEN 内部对象/调试结构进入序列化路径 | `B/auth/AuthController.java:278-292`；`B/profile/TripProfileService.java:48-72`
- ✅ R8 S8.3 THEN 白名单先于 Jackson 反射，禁用名变体与 `$argon2id$` 不出现 | `BT/auth/AuthResponseBoundaryTest.java:36-65`
- ✅ R8 S8.4 WHEN 认证失败/DB 异常/限流触发日志 | `B/common/LogRedactor.java:17-22`
- ✅ R8 S8.4 THEN 日志/栈不出现禁用字段与明文密码/哈希/盐值/验证码 | `B/common/GlobalExceptionHandler.java:95-96`；`BT/auth/AuthResponseBoundaryTest.java:117`

### R9 用户状态机
- ✅ R9 S9.1 WHEN active 正确登录/有效 access 调 me | `B/auth/AuthStatusGate.java:60-68`；`BT/auth/AuthStatusStateMachineTest.java:38`
- ✅ R9 S9.1 THEN 200，不引入额外字段或延迟语义 | `B/auth/AuthController.java:154-162,278-292`
- ✅ R9 S9.2 WHEN locked 登录或持有效 token 访问 | `B/auth/AuthService.java:125-129`；`BT/auth/AuthStatusStateMachineTest.java:50`
- ✅ R9 S9.2 THEN 423 `ACCOUNT_LOCKED`，不签发新 token | `B/auth/AuthStatusGate.java:63-64`
- ✅ R9 S9.3 WHEN deleted 正确密码登录/token 访问 | `B/auth/AuthStatusGate.java:67`；`BT/auth/AuthStatusStateMachineTest.java:74`
- ✅ R9 S9.3 THEN 一律 401；login 与 S2.2 字节一致 | `B/auth/AuthService.java:125-129,286-289`
- ✅ R9 S9.4 WHEN email_unverified 登录/refresh/me/受保护端点 | `B/auth/AuthStatusGate.java:65-66`；`BT/auth/AuthStatusStateMachineTest.java:97`
- ✅ R9 S9.4 THEN 403 `EMAIL_UNVERIFIED`，BFF 不对 403 刷新 | `F/server/bff.ts:111-113,252`
- ✅ R9 S9.5 WHEN 非 active 提交错密码或已触发 429/400 | `BT/auth/AuthStatusStateMachineTest.java:116`
- ✅ R9 S9.5 THEN 429 先于状态；入口 400 与凭据校验先于状态；错密码恒 401 | `B/auth/AuthService.java:104-107,120-129`
- ✅ R9 S9.6 WHEN 签发 token 后状态迁移 | `B/auth/AuthStatusGate.java:49-58`；`BT/auth/AuthStatusStateMachineTest.java:143`
- ✅ R9 S9.6 THEN 到期前按数据库最新状态返回 423/401/403 | `B/auth/AuthStatusGate.java:51-57,60-68`
- ✅ R9 S9.7 WHEN 写入或迁移 `users.status` | `B/resources/db/migration/V8__auth_status.sql:4-7`；`BT/auth/AuthStatusStateMachineTest.java:161`
- ✅ R9 S9.7 THEN 仅四态 ENUM，非法/空值拒绝；注册默认 active（DB 为 ENUM 非 CHECK，等价拒绝；无通用迁移守卫）| `B/auth/UserStatus.java:21-28`；`B/auth/AuthService.java:77`

### R10 Auth 页面路由与会话重定向
- ✅ R10 S10.1 WHEN 匿名 GET `/login?next=/profile` | `F/app/login/page.tsx:12-20`；`FT/e2e/auth.spec.ts:123`
- ✅ R10 S10.1 THEN 200 首屏含邮箱/密码框，首帧恒 en | `F/components/AuthForm.tsx:46-47,99-105`；`F/lib/copy.ts:11-17`
- ✅ R10 S10.2 WHEN 有效会话打开 `/login?next=/ask` 或 `/register` | `F/components/AuthForm.tsx:57-68`；`FT/e2e/auth.spec.ts:177`
- ✅ R10 S10.2 THEN 挂载后经 `/api/bff/auth/me` 结算并跳转 | `F/lib/session.ts:14-21`
- ✅ R10 S10.3 WHEN 匿名打开 `/profile` | `F/app/profile/page.tsx:6-8`；`FT/e2e/auth.spec.ts:136`
- ✅ R10 S10.3 THEN 结算未登录 → `/login?next=/profile`；登录后落 `/profile` | `F/components/ProfileForm.tsx:43-53`
- ✅ R10 S10.4 WHEN next 为 `//evil.com`、`/\evil.com`、`https://evil.com/x`、`javascript:` | `F/lib/next.ts:11-20`；`FT/next.test.ts:20-40`
- ✅ R10 S10.4 THEN 回落 `/`，跳转恒同源单 `/` 路径 | `F/app/login/page.tsx:19`；`F/app/register/page.tsx:12`
- ✅ R10 S10.5 WHEN 提交命中后端 4xx | `F/components/AuthForm.tsx:76-93`；`FT/e2e/auth.spec.ts:146`
- ✅ R10 S10.5 THEN 按 `auth.err.<code>` 展示，不展示 message，停原页且 next 不变 | `F/lib/session.ts:24-27`；`F/lib/copy/en.ts:25-34`
- ✅ R10 S10.6 WHEN 浮层与 `/login` 页分别登录 | `F/components/AuthModal.tsx:29-42`；`FT/e2e/auth.spec.ts:160,206`
- ✅ R10 S10.6 THEN 事件名与 Cookie 一致（`auth_login_success`），提交逻辑一处 | `F/components/AuthForm.tsx:80`；`F/server/bff.ts:38-42`
- ✅ R10 S10.7 WHEN 运行 `frontend/tests/e2e/auth.spec.ts` 全链路 | `FT/e2e/auth.spec.ts:34-223`（E2E 未纳入 check.sh）
- ✅ R10 S10.7 THEN 各步断言成立；上游不可达 skip 而非假断言 | `FT/e2e/auth.spec.ts:37-39,124-222`

### R11 修改密码
- ✅ R11 S11.1 WHEN active 有效 access 提交正确旧密码与合规新密码 | `B/auth/AuthController.java:170-178`；`BT/auth/PasswordChangeTest.java:66`
- ✅ R11 S11.1 THEN 204、全族吊销、写 `passwordChangedAt`、旧 access 401、新密码 login 200 | `B/auth/AuthService.java:235-237`；`B/auth/JwtAuthFilter.java:85-89`
- ✅ R11 S11.2 WHEN currentPassword 不符 | `B/auth/AuthService.java:218-226`；`BT/auth/PasswordChangeTest.java:98`
- ✅ R11 S11.2 THEN 401 与登录 401 同形；不泄露状态；哈希/代次不变 | `B/auth/AuthService.java:223-226,286-289`
- ✅ R11 S11.3 WHEN 新密码 7/73/缺失/与旧相同 | `B/auth/AuthService.java:227-230,266-274`；`BT/auth/PasswordChangeTest.java:121`
- ✅ R11 S11.3 THEN 400 `VALIDATION_FAILED` field=password，会话不变 | `B/auth/AuthService.java:276-279`
- ✅ R11 S11.4 WHEN body 含第三字段或 JSON 不可解析 | `B/auth/AuthController.java:45,175,241-258`；`BT/auth/PasswordChangeTest.java:142`
- ✅ R11 S11.4 THEN 400 `UNKNOWN_FIELD` / `MALFORMED_REQUEST` 先于旧密码校验 | `B/auth/AuthController.java:175-176,246,249`
- ✅ R11 S11.5 WHEN 连续改密触发 login 桶阈值 | `B/auth/AuthService.java:192-201`；`BT/auth/PasswordChangeTest.java:165`
- ✅ R11 S11.5 THEN 429 `RATE_LIMITED`，先于凭据与状态 | `B/auth/AuthService.java:197-200`
- ✅ R11 S11.6 WHEN 缺 access/过期/状态非 active | `B/auth/JwtAuthFilter.java:48,62-77,91-93`；`BT/auth/PasswordChangeTest.java:185`
- ✅ R11 S11.6 THEN 401 `AUTH_REQUIRED`/`TOKEN_INVALID` 或 R9 状态映射，不写密码 | `B/config/SecurityConfig.java:141-145`

### R12 邮箱验证
- ✅ R12 S12.1 WHEN active 且 emailVerifiedAt 非空调 send | `B/auth/EmailVerificationService.java:73-83`；`BT/auth/EmailVerificationTest.java:77`
- ✅ R12 S12.1 THEN 204，不新增行、不触发发送 | `B/auth/EmailVerificationService.java:81-83`
- ✅ R12 S12.2 WHEN 未过期未消费 token 存在时再 send | `B/auth/EmailVerificationService.java:84-89`；`BT/auth/EmailVerificationTest.java:90`
- ✅ R12 S12.2 THEN 204，行数不增、不重发、不延长 expiresAt | `B/auth/EmailVerificationService.java:87-89`
- ✅ R12 S12.3 WHEN 有效 token 调 verify | `B/auth/AuthController.java:204-219`；`BT/auth/EmailVerificationTest.java:117`
- ✅ R12 S12.3 THEN 状态迁 active、`emailVerifiedAt` 写 UTC、token 消费，随后 login 200 | `B/auth/EmailVerificationService.java:128-137`
- ✅ R12 S12.4 WHEN token 过期/已消费/不存在 | `B/auth/EmailVerificationService.java:124-132`；`BT/auth/EmailVerificationTest.java:147`
- ✅ R12 S12.4 THEN 一律 400 `VERIFICATION_INVALID` 封套一致，状态不变 | `B/auth/EmailVerificationService.java:125,131,151-153`
- ✅ R12 S12.5 WHEN email_unverified 调 login/refresh/me/受保护端点 | `B/auth/AuthStatusGate.java:65-66`；`BT/auth/EmailVerificationTest.java:171`
- ✅ R12 S12.5 THEN 403 `EMAIL_UNVERIFIED`，BFF 不刷新 403 | `F/server/bff.ts:111-113,252`
- ✅ R12 S12.6 WHEN `EMAIL_VERIFICATION_REQUIRED=false` 注册 | `B/resources/application.yml:94`；`BT/auth/AuthRegisterTest.java:20`
- ✅ R12 S12.6 THEN 与 S1.1 逐字节一致，可立即访问受保护端点 | `B/auth/AuthService.java:77,84-86`
- ✅ R12 S12.7 WHEN `EMAIL_VERIFICATION_REQUIRED=true` 注册后再次注册 | `BT/auth/EmailVerificationRequiredRegisterTest.java:63,89`
- ✅ R12 S12.7 THEN 首次 201 无 token、email_unverified、触发一次发送；二次 409 `EMAIL_TAKEN` | `B/auth/AuthService.java:77,84-95`；`F/server/bff.ts:315-319`

### R13 凭据代次闸门
- ✅ R13 S13.1 WHEN 持 access A 改密后访问 `/auth/me` | `BT/auth/PasswordChangeTest.java:245`
- ✅ R13 S13.1 THEN 401 `TOKEN_INVALID` 固定响应体 | `B/auth/JwtAuthFilter.java:120-125`；`BT/auth/PasswordChangeTest.java:222-223`
- ✅ R13 S13.2 WHEN 改密后新密码 login 取 access B | `BT/auth/PasswordChangeTest.java:267`
- ✅ R13 S13.2 THEN `/auth/me` 200 且 exp 前持续 200 | `B/auth/JwtAuthFilter.java:85-89`
- ✅ R13 S13.3 WHEN `passwordChangedAt IS NULL` 账户访问受保护端点 | `BT/auth/PasswordChangeTest.java:290`
- ✅ R13 S13.3 THEN 闸门不加严，照常裁决 | `B/auth/JwtAuthFilter.java:86`
- ✅ R13 S13.4 WHEN 携带 access 的受保护请求过闸门 | `BT/auth/AuthStatusGateQueryReuseTest.java:54`
- ✅ R13 S13.4 THEN 对 `users` 查询恰一次 | `B/auth/AuthStatusGate.java:51`
- ✅ R13 S13.5 WHEN 用已废旧 access 调 logout | `BT/auth/PasswordChangeTest.java:262-263`
- ✅ R13 S13.5 THEN 仍 204（幂等）| `B/auth/AuthController.java:150`

## 4. `articles`（84 条：✅ 84 / ❌ 0；清单 84 行）

### R1 文章 CRUD
- ✅ R1 S1.1 WHEN 1 published + 1 draft，游客 GET `/api/v1/articles` | `B/post/PostService.java:53-75`；`BT/post/PostCrudTest.java:57`
- ✅ R1 S1.1 THEN 200 `total=1`，列表项 12 键不含 draft | `B/post/PostReadDTO.java:12-14`
- ✅ R1 S1.2 WHEN GET draft/不存在/`abc` | `B/post/ArticleAccessGate.java:51-53`；`BT/post/PostCrudTest.java:104`
- ✅ R1 S1.2 THEN 三者字节一致 404 `ARTICLE_NOT_FOUND` | `B/post/PostService.java:79-83`
- ✅ R1 S1.3 WHEN 已登录 POST `{title,content}` | `B/post/PostController.java:69-76`；`BT/post/PostCrudTest.java:140`
- ✅ R1 S1.3 THEN 201 `authorId`=sub、`status=draft`、回显 9 键 | `B/post/PostService.java:100-112,177-181`
- ✅ R1 S1.4 WHEN body 含 `authorId` 或非法 JSON 对象 | `B/post/PostController.java:93-110`；`BT/post/PostCrudTest.java:160`
- ✅ R1 S1.4 THEN 400 `UNKNOWN_FIELD` / `MALFORMED_REQUEST` | `B/post/PostController.java:98,101,105-106`
- ✅ R1 S1.5 WHEN 他人 PUT/DELETE 文章 | `B/post/PostService.java:133-135,167-169`；`BT/post/PostCrudTest.java:222`
- ✅ R1 S1.5 THEN 403 `FORBIDDEN`，数据零变化 | `B/post/PostService.java:287-289`
- ✅ R1 S1.6 WHEN `size=999`/`page=0`/`page=abc` | `B/post/PostService.java:53-60,183-198`；`BT/post/PostCrudTest.java:286`
- ✅ R1 S1.6 THEN 钳为 50、400 `VALIDATION_FAILED`（field=page）×2，容器 4 键 | `B/post/PostListResponse.java:7-17`
- ✅ R1 S1.7 WHEN 作者 DELETE 带评论/回复/投票/收藏的文章 | `B/post/PostService.java:162-175`；`BT/post/PostCrudTest.java:245`
- ✅ R1 S1.7 THEN 204，四表相关行全 0，再 GET 404 | `B/post/PostService.java:170-175`

### R2 文章评论发布与回复
- ✅ R2 S2.1 WHEN POST `{content}` | `B/post/ArticleCommentController.java:60-68`；`BT/post/ArticleCommentTest.java:86`
- ✅ R2 S2.1 THEN 201，`parentCommentId` NULL、userId=sub、verified=0 | `B/post/ArticleCommentService.java:56-62,107-111`
- ✅ R2 S2.2 WHEN POST 带 `parentCommentId` | `B/post/ArticleCommentService.java:135-150`；`BT/post/ArticleCommentTest.java:105`
- ✅ R2 S2.2 THEN 201，落库 `parentCommentId` 等于该 id | `B/post/ArticleCommentService.java:52,61`
- ✅ R2 S2.3 WHEN parentCommentId 不存在/软删/属于另一篇 | `B/post/ArticleCommentService.java:135-150`；`BT/post/ArticleCommentTest.java:181`
- ✅ R2 S2.3 THEN 400 `VALIDATION_FAILED` field=parentCommentId，不入库 | `B/post/ArticleCommentService.java:145-148`
- ✅ R2 S2.4 WHEN content 缺失/空/全空白/>2000 码点/非字符串 | `B/post/ArticleCommentService.java:113-129`；`BT/post/ArticleCommentTest.java:119`
- ✅ R2 S2.4 THEN 400 `VALIDATION_FAILED` field=content | `B/post/ArticleCommentService.java:115-127`
- ✅ R2 S2.5 WHEN `{id}` 为 draft/不存在/非法形状 | `B/post/ArticleAccessGate.java:39-48`；`BT/post/ArticleCommentTest.java:154`
- ✅ R2 S2.5 THEN 三者字节一致 404 `ARTICLE_NOT_FOUND` | `B/post/ArticleAccessGate.java:51-53`
- ✅ R2 S2.6 WHEN 无 Bearer/白名单外字段/非 JSON 对象 | `B/post/ArticleCommentController.java:35,64-67`；`BT/post/ArticleCommentTest.java:119`
- ✅ R2 S2.6 THEN 401 `AUTH_REQUIRED`、400 `UNKNOWN_FIELD`、400 `MALFORMED_REQUEST` | `B/common/BodyFields.java:24-32,40-50`

### R3 文章评论查询
- ✅ R3 S3.1 WHEN 2 顶层（1 软删）+3 回复，GET 顶层列表 | `B/post/ArticleCommentService.java:67-73`；`BT/post/ArticleCommentTest.java:205`
- ✅ R3 S3.1 THEN 200 `list` 长度 1、`total=1`，无回复项 | `B/post/ArticleCommentRepository.java:23-24`
- ✅ R3 S3.2 WHEN 顶层 X 已软删、2 未删回复，GET replies | `B/post/ArticleCommentService.java:80-85`；`BT/post/ArticleCommentTest.java:269`
- ✅ R3 S3.2 THEN 200 `list` 长度 2、`total=2` | `B/post/ArticleCommentRepository.java:26-27`
- ✅ R3 S3.3 WHEN 游客 GET 两条读面 | `B/config/SecurityConfig.java:84,101-108`；`BT/post/ArticleRateLimitTest.java:176`
- ✅ R3 S3.3 THEN 均 200 而非 401 | `B/config/SecurityConfig.java:84`
- ✅ R3 S3.4 WHEN 顶层列表 `{id}` 为 draft/不存在/非法形状；或回复面 `{id}` 不存在 | `B/post/ArticleAccessGate.java:51-53`；`B/post/ArticleCommentService.java:68,80-86`
- ✅ R3 S3.4 THEN 前者三态 404 `ARTICLE_NOT_FOUND`；后者 404 `COMMENT_NOT_FOUND` | `B/post/ArticleAccessGate.java:51-53`；`B/post/ArticleCommentService.java:81-84`（父体存在性门，软删父体仍可读回复）；`BT/post/ArticleCommentTest.java:288-296`
- ✅ R3 S3.5 WHEN `size=0` / `size=999` / `page=abc` | `B/post/ArticleCommentService.java:69,82`；`BT/post/ArticleCommentTest.java:232,248`
- ✅ R3 S3.5 THEN `size=0` 与 `page=abc` 400 `VALIDATION_FAILED`（field=参数名）、`size=999` 钳制为 50 且容器四键 | `B/common/Paging.java:25,38-53`；`BT/post/ArticleCommentTest.java:248-254`

### R4 文章评论软删除
- ✅ R4 S4.1 WHEN 作者 DELETE 自己评论 | `B/post/ArticleCommentService.java:89-99`；`BT/post/ArticleCommentTest.java:293`
- ✅ R4 S4.1 THEN 204，行保留且 `deletedAt` 非空，列表与 `commentCount` 排除 | `B/post/PostRepository.java:32-35`
- ✅ R4 S4.2 WHEN 另一登录用户 DELETE | `B/post/ArticleCommentService.java:95-97`；`BT/post/ArticleCommentTest.java:318`
- ✅ R4 S4.2 THEN 403 `FORBIDDEN`，`deletedAt` 仍 NULL | `B/post/ArticleCommentService.java:96`
- ✅ R4 S4.3 WHEN DELETE 不存在/非法形状/已软删 | `B/post/ArticleCommentService.java:90-94`；`BT/post/ArticleCommentTest.java:318`
- ✅ R4 S4.3 THEN 三者字节一致 404 `COMMENT_NOT_FOUND` | `B/post/ArticleCommentService.java:90-94`
- ✅ R4 S4.4 WHEN 无 Bearer DELETE | `B/config/SecurityConfig.java:140-145`；`BT/post/ArticleCommentTest.java:347-349`
- ✅ R4 S4.4 THEN 401 `AUTH_REQUIRED`，数据零变化 | `B/config/SecurityConfig.java:144`

### R5 文章投票 / R6 收藏与我的状态
- ✅ R5 S5.1 WHEN PUT `{"value":"up"}` | `B/post/ArticleVoteService.java:35-40`；`BT/post/ArticleEngagementTest.java:100`
- ✅ R5 S5.1 THEN 200 `{value:"up"}`，表内恰一行 | `B/post/ArticleVoteRepository.java:19-25`
- ✅ R5 S5.2 WHEN 同用户再 PUT `{"value":"down"}` | `BT/post/ArticleEngagementTest.java:117-124`
- ✅ R5 S5.2 THEN 200 `{value:"down"}`，仍一行且值覆盖 | `B/post/ArticleVoteRepository.java:25`
- ✅ R5 S5.3 WHEN DELETE 投票再 DELETE | `B/post/ArticleVoteController.java:50-57`；`BT/post/ArticleEngagementTest.java:136`
- ✅ R5 S5.3 THEN 两次 204，明细行消失 | `B/post/ArticleVoteService.java:44-47`
- ✅ R5 S5.4 WHEN value 缺失/`maybe`/无 Bearer/带额外字段 | `B/post/ArticleVoteService.java:59-71`；`BT/post/ArticleEngagementTest.java:157`
- ✅ R5 S5.4 THEN 400 `VALIDATION_FAILED` field=value、401 `AUTH_REQUIRED`、400 `UNKNOWN_FIELD` | `B/common/BodyFields.java:28`
- ✅ R6 S6.1 WHEN 连续两次 POST 收藏 | `B/post/ArticleFavoriteService.java:31-38`；`BT/post/ArticleEngagementTest.java:194`
- ✅ R6 S6.1 THEN 201 `{alreadyFavorited:false}` 与 200 `{alreadyFavorited:true}`，表内 1 行 | `B/post/ArticleFavoriteController.java:46-53`
- ✅ R6 S6.2 WHEN DELETE 收藏再 DELETE | `BT/post/ArticleEngagementTest.java:221`
- ✅ R6 S6.2 THEN 两次 204，`favoriteCount` 减少 | `B/post/ArticleFavoriteService.java:42-45`
- ✅ R6 S6.3 WHEN 甲投票收藏，乙 GET `/engagement` | `B/post/ArticleEngagementService.java:28-33`；`BT/post/ArticleEngagementTest.java:241`
- ✅ R6 S6.3 THEN 乙 `{myVote:null,favorited:false}`，甲 `{myVote:"up",favorited:true}` | `B/post/ArticleEngagementResponse.java:28`
- ✅ R6 S6.4 WHEN 游客 GET `/engagement` | `B/post/ArticleEngagementController.java:30-35`；`BT/post/ArticleEngagementTest.java:280`
- ✅ R6 S6.4 THEN 401 `AUTH_REQUIRED` | `B/config/SecurityConfig.java:144`
- ✅ R6 S6.5 WHEN 三面任一 `{id}` 为 draft/不存在/非法形状 | `B/post/ArticleAccessGate.java:39-48`；`BT/post/ArticleEngagementTest.java:297`
- ✅ R6 S6.5 THEN 三者字节一致 404 `ARTICLE_NOT_FOUND` | `B/post/ArticleAccessGate.java:51-53`

### R7 列表与详情三个实时计数
- ✅ R7 S7.1 WHEN 2 顶层（1 软删）+3 回复、3 up+2 down、4 收藏，GET 详情 | `B/post/PostRepository.java:32-44`；`BT/post/ArticleEngagementCountsTest.java:111`
- ✅ R7 S7.1 THEN `commentCount=1`、`upCount=3`、`favoriteCount=4` | `B/post/PostRepository.java:32-44`
- ✅ R7 S7.2 WHEN GET 无任何参与数据的文章 | `BT/post/ArticleEngagementCountsTest.java:140-145`
- ✅ R7 S7.2 THEN 200，12 键齐全且三计数 0 | `B/post/ArticleCount.java:34`
- ✅ R7 S7.3 WHEN 列表含 5 篇逐篇 GET 详情 | `BT/post/ArticleEngagementCountsTest.java:149`
- ✅ R7 S7.3 THEN 列表项与详情三个数两两相等 | `B/post/PostRepository.java:50-60`
- ✅ R7 S7.4 WHEN GET `page=999` | `BT/post/ArticleEngagementCountsTest.java:182`
- ✅ R7 S7.4 THEN 200 `list=[]`、容器 4 键不变 | `B/post/PostRepository.java:50-60`
- ✅ R7 S7.5 WHEN 对有 5 条评论的文章 PUT 改标题 | `BT/post/ArticleEngagementCountsTest.java:199`
- ✅ R7 S7.5 THEN 200 回显 9 键，详情 `commentCount=5` | `B/post/PostDTO.java:9-10`

### R8 匿名放行与三把独立限流桶
- ✅ R8 S8.1 WHEN 游客 GET 评论列表与回复列表 | `B/config/SecurityConfig.java:84,139`；`BT/post/ArticleRateLimitTest.java:176`
- ✅ R8 S8.1 THEN 均 200 | `B/config/SecurityConfig.java:84`
- ✅ R8 S8.2 WHEN 同用户 1 分钟内发第 11 条评论 | `B/config/RateLimitConfig.java:137-141`；`BT/post/ArticleRateLimitTest.java:127`
- ✅ R8 S8.2 THEN 429 `RATE_LIMITED` + `Retry-After`，第 10 条仍 201，桶独立 | `B/post/ArticleRateLimitGate.java:28-30`
- ✅ R8 S8.3 WHEN 同用户 1 分钟第 61 次落在投票/收藏/engagement | `B/config/RateLimitConfig.java:143-147`；`BT/post/ArticleRateLimitTest.java:154`
- ✅ R8 S8.3 THEN 429，同时发评论仍 201 | `B/post/ArticleRateLimitGate.java:28-30`
- ✅ R8 S8.4 WHEN 同键 1 分钟第 121 次落四条公开读任一面 | `BT/post/ArticleRateLimitTest.java:176,205`
- ✅ R8 S8.4 THEN 429，其余三条同键同窗亦 429 | `B/post/ArticleRateLimitGate.java:32-35`
- ✅ R8 S8.5 WHEN 先打满 posts 评论桶再发文章评论 | `B/config/RateLimitConfig.java:100-104,137-141`；`BT/post/ArticleRateLimitTest.java:240`
- ✅ R8 S8.5 THEN 文章评论仍 201 | `B/post/ArticleCommentController.java:65`
- ✅ R8 S8.6 WHEN 游客 A/B 不同 XFF、登录用户 U 各自打读桶 | `BT/post/ArticleRateLimitTest.java:176,205`
- ✅ R8 S8.6 THEN A 打满不影响 B，游客打满不影响 U | `B/post/ArticleRateLimitGate.java:32-35,43-49`

## 5. `community`（134 条：✅ 134 / ❌ 0）

### R1 社区占位页 / R2 waitlist
- ✅ R1 S1.1 WHEN 匿名 GET `/community` | `F/app/community/page.tsx:12-28`；`FT/community.test.ts:48`
- ✅ R1 S1.1 THEN 200，含 Coming soon/邮箱框/提交控件，不请求私有数据 | `F/components/WaitlistForm.tsx:58-70`
- ✅ R2 S2.1 WHEN 未登录 POST `/api/v1/community/waitlist` 合法邮箱 | `B/community/WaitlistController.java:54-64`；`BT/community/WaitlistTest.java:21`
- ✅ R2 S2.1 THEN 201，`data={alreadyOnList:false}`，入库规范 email + UTC createdAt | `B/community/WaitlistService.java:36-49`；`B/community/WaitlistResponse.java:15-24`
- ✅ R2 S2.2 WHEN 重复提交同一邮箱 | `BT/community/WaitlistTest.java:37`
- ✅ R2 S2.2 THEN 200 幂等 `{alreadyOnList:true}`，行数不增，无 500 | `B/community/WaitlistService.java:41-52`
- ✅ R2 S2.3 WHEN `{"email":"not-an-email"}` | `B/community/WaitlistService.java:36-40`；`BT/community/WaitlistTest.java:61`
- ✅ R2 S2.3 THEN 400 `VALIDATION_FAILED` field=email，不入库 | `B/common/GlobalExceptionHandler.java:30-52`
- ✅ R2 S2.4 WHEN `{}` 缺 email | `B/community/WaitlistService.java:31-35`；`BT/community/WaitlistTest.java:49`
- ✅ R2 S2.4 THEN 400 `VALIDATION_FAILED` field=email | `B/community/WaitlistService.java:32-35`
- ✅ R2 S2.5 WHEN 白名单外字段或非 JSON 对象 | `B/community/WaitlistController.java:67-84`；`BT/community/WaitlistTest.java:73,82`
- ✅ R2 S2.5 THEN 400 `UNKNOWN_FIELD` / `MALFORMED_REQUEST` | `B/community/WaitlistController.java:69-82`
- ✅ R2 S2.6 WHEN 同 IP 1 分钟提交超 `waitlist-per-min`(10) | `B/community/WaitlistController.java:56-59,86-92`；`BT/community/WaitlistRateLimitTest.java:23`
- ✅ R2 S2.6 THEN 429 `RATE_LIMITED` + `Retry-After`，不落库 | `B/common/GlobalExceptionHandler.java:54-59`

### R3 种子帖只读详情复用 home / R4 结构预建 / R5 CTA 置灰
- ✅ R3 S3.1 WHEN 读 `hotPosts.items` 并访问 `/posts/{seedId}` | `B/home/HomeService.java:145-159`；`BT/home/HomeFeedTest.java:345`
- ✅ R3 S3.1 THEN ≥10 条 V6 种子五键；详情页 200 渲染 title/bodyMd | `F/app/posts/[id]/page.tsx:30-56`
- ✅ R3 S3.2 WHEN 详情页含三计数与三参与面组件 | `F/app/posts/[id]/page.tsx:57-60`
- ✅ R3 S3.2 THEN 对 `/api/v1/posts/{id}` 仅 1 次请求，无编辑/删除入口 | `F/components/PostEngagement.tsx:71-84`（前端渲染次数无单测）
- ✅ R4 S4.1 WHEN 执行 V13+V14 后读 `information_schema` | `B/resources/db/migration/V13__community.sql:9-41`；`B/resources/db/migration/V14__community_engagement.sql:9-39`
- ✅ R4 S4.1 THEN `comments`/`post_tags` 逐列与索引断言通过 | `BT/support/SchemaMigrationTest.java:305,373`
- ✅ R5 S5.1 WHEN 问答结果触发社区 CTA | `F/components/AskPanel.tsx:108-112,278-288`
- ✅ R5 S5.1 THEN disabled 按钮含 Coming soon 指向 `/community`，无写请求 | `F/lib/copy/en.ts:219-221`（无单测）

### R6 评论发布与回复
- ✅ R6 S6.1 WHEN 已登录 POST 顶层评论 | `B/community/CommentController.java:48-56`；`BT/community/CommentTest.java:57`
- ✅ R6 S6.1 THEN 201，parentCommentId NULL、userId=sub、verified=0 | `B/community/CommentService.java:48-63`
- ✅ R6 S6.2 WHEN POST 带 `parentCommentId` | `BT/community/CommentTest.java:82`
- ✅ R6 S6.2 THEN 201，落库 parentCommentId 等于该 id，postId 由路径裁定 | `B/community/CommentController.java:30`
- ✅ R6 S6.3 WHEN parentCommentId 不存在/软删/跨帖 | `B/community/CommentService.java:140-155`；`BT/community/CommentTest.java:98`
- ✅ R6 S6.3 THEN 400 `VALIDATION_FAILED` field=parentCommentId，不入库 | `B/community/CommentService.java:150-154`
- ✅ R6 S6.4 WHEN content 缺失/空/空白/>2000 码点/非字符串 | `B/community/CommentService.java:118-134`；`BT/community/CommentTest.java:248`
- ✅ R6 S6.4 THEN 400 `VALIDATION_FAILED` field=content | `B/community/CommentService.java:50-55`
- ✅ R6 S6.5 WHEN `{id}` 为 offline/不存在/非法形状 | `B/community/PostAccessGate.java:29-47`；`BT/community/CommentTest.java:273`
- ✅ R6 S6.5 THEN 三态字节一致 404 `POST_NOT_FOUND` | `B/community/PostAccessGate.java:35-47`
- ✅ R6 S6.6 WHEN 无 Bearer/白名单外字段/非 JSON 对象 | `B/community/CommentController.java:30,55`；`BT/community/CommentTest.java:299`
- ✅ R6 S6.6 THEN 401、400 `UNKNOWN_FIELD`、400 `MALFORMED_REQUEST` | `B/common/BodyFields.java:26-31,40-50`

### R7 评论查询 / R8 软删除
- ✅ R7 S7.1 WHEN 2 顶层（1 软删）+3 回复，GET 顶层列表 | `B/community/CommentService.java:67-74`；`BT/community/CommentTest.java:125`
- ✅ R7 S7.1 THEN 200 `list` 长度 1、`total=1`，无回复项 | `B/community/CommentRepository.java:24-25`
- ✅ R7 S7.2 WHEN GET `/api/v1/comments/{id}/replies?page=1&size=20` | `B/community/CommentController.java:58-63`；`BT/community/CommentTest.java:125`
- ✅ R7 S7.2 THEN 200 未删回复按 `createdAt ASC`，`total` 为回复总数 | `B/community/CommentService.java:81-87`
- ✅ R7 S7.3 WHEN `size=0`/`size=999`/`page=abc` | `B/community/CommentService.java:69,82`；`BT/common/PagingTest.java:20,30,38`
- ✅ R7 S7.3 THEN 400 `VALIDATION_FAILED` 或钳制为 50，容器 4 键 | `B/common/Paging.java:46-71`
- ✅ R8 S8.1 WHEN 作者 DELETE 自己评论 | `B/community/CommentController.java:65-70`；`BT/community/CommentTest.java:189`
- ✅ R8 S8.1 THEN 204，行保留 `deletedAt` 非空，列表不可见 | `B/community/CommentService.java:90-100`
- ✅ R8 S8.2 WHEN 非作者 DELETE | `BT/community/CommentTest.java:218`
- ✅ R8 S8.2 THEN 403 `FORBIDDEN`，`deletedAt` 仍 NULL | `B/community/CommentService.java:96-98`
- ✅ R8 S8.3 WHEN DELETE 不存在/非法/已软删 id | `BT/community/CommentTest.java:218`
- ✅ R8 S8.3 THEN 404 `COMMENT_NOT_FOUND` 三态字节一致 | `B/community/CommentService.java:91-95`
- ✅ R8 S8.4 WHEN 顶层软删后 GET 其 replies | `BT/community/CommentTest.java:189`
- ✅ R8 S8.4 THEN 200 与未删回复 | `B/community/CommentService.java:76-87`

### R9 投票 / R10 收藏与我的状态
- ✅ R9 S9.1 WHEN PUT `{"value":"up"}` | `B/community/VoteController.java:41-47`；`BT/community/VoteTest.java:44`
- ✅ R9 S9.1 THEN 200 `{value:"up"}`，一行 `value=up` | `B/community/VoteRepository.java:24-29`
- ✅ R9 S9.2 WHEN 同用户再 PUT `{"value":"down"}` | `BT/community/VoteTest.java:61`
- ✅ R9 S9.2 THEN 200 `{value:"down"}`，仍一行且值覆盖 | `B/community/VoteRepository.java:25-29`
- ✅ R9 S9.3 WHEN DELETE 投票再 DELETE | `B/community/VoteController.java:49-56`；`BT/community/VoteTest.java:85`
- ✅ R9 S9.3 THEN 两次 204，明细消失 | `B/community/VoteService.java:40-44`
- ✅ R9 S9.4 WHEN value 缺失/非 up|down 或无 Bearer | `B/community/VoteService.java:76-88`；`BT/community/VoteTest.java:120,152`
- ✅ R9 S9.4 THEN 400 `VALIDATION_FAILED` field=value、401；帖子三态同 S6.5 | `B/community/PostAccessGate.java:35-47`
- ✅ R9 S9.5 WHEN 3 up + 1 down 后 GET `/api/v1/posts/{id}` | `BT/community/EngagementTest.java:52`
- ✅ R9 S9.5 THEN `upCount=3`、`downCount=1`，与明细一致且与 replyCount 无关 | `B/home/PostsController.java:81-84`
- ✅ R10 S10.1 WHEN 连续两次 POST 收藏 | `B/community/FavoriteController.java:48-55`；`BT/community/FavoriteTest.java:53`
- ✅ R10 S10.1 THEN 201 `{alreadyFavorited:false}` 与 200 `{alreadyFavorited:true}`，1 行 | `B/community/FavoriteService.java:45-53`
- ✅ R10 S10.2 WHEN DELETE 收藏再 DELETE | `BT/community/FavoriteTest.java:74`
- ✅ R10 S10.2 THEN 两次 204 | `B/community/FavoriteService.java:56-60`
- ✅ R10 S10.3 WHEN 收藏 3 帖（1 offline）GET 我的收藏 | `B/community/FavoriteController.java:67-73`；`BT/community/FavoriteTest.java:91`
- ✅ R10 S10.3 THEN `list` 长度 2、`total=2`，含 `favoritedAt` | `B/community/FavoriteService.java:27,66-72`
- ✅ R10 S10.4 WHEN 已登录 GET `/api/v1/posts/{id}/engagement` | `B/community/EngagementController.java:22-25`；`BT/community/EngagementTest.java:66,104`
- ✅ R10 S10.4 THEN 200 `{myVote,favorited}`；无 Bearer 401 | `B/community/EngagementService.java:26-28`

### R11 详情页参与面交互
- ✅ R11 S11.1 WHEN 已登录在 `upCount=3/downCount=1` 详情页点 👍 | `F/components/VoteButtons.tsx:41-55`；`FT/engagement.test.ts:61,119`
- ✅ R11 S11.1 THEN 同帧 `upCount=4` + `aria-pressed="true"`，PUT 后落库恰一行 | `F/lib/engagement.ts:93-116`；`B/community/VoteRepository.java:25-29`
- ✅ R11 S11.2 WHEN 已投 up 再点 👎 | `F/components/VoteButtons.tsx:41-55`；`FT/engagement.test.ts:71,112`
- ✅ R11 S11.2 THEN 即时 up−1/down+1，高亮迁移，表内仍一行 value=down | `F/lib/engagement.ts:83-85,109-114`
- ✅ R11 S11.3 WHEN 已投 up 再点 👍 | `F/components/VoteButtons.tsx:41-60`；`FT/engagement.test.ts:78`
- ✅ R11 S11.3 THEN 即时 up−1，DELETE 204，无投票行 | `F/lib/engagement.ts:97-102,246-248`
- ✅ R11 S11.4 WHEN 点击后请求失败（不可达/5xx/4xx）| `F/components/VoteButtons.tsx:61-66`；`FT/engagement.test.ts:85,106`
- ✅ R11 S11.4 THEN 计数与高亮回到点击前快照，展示 code 文案，不为负 | `F/lib/engagement.ts:125-127,184-207`
- ✅ R11 S11.5 WHEN 游客点写入口 | `F/components/PostEngagement.tsx:60-62`；`FT/engagement.test.ts:243`
- ✅ R11 S11.5 THEN 跳 `/login?next=/posts/{id}`，零写请求、计数不变 | `F/lib/engagement.ts:223-224`；`F/lib/next.ts:11-20`
- ✅ R11 S11.6 WHEN 用户点收藏后立刻再点 | `F/components/BookmarkButton.tsx:45-72`；`FT/engagement.test.ts:130-146`
- ✅ R11 S11.6 THEN 图标切换；重复 POST 200 `alreadyFavorited:true` 亦成功；再点 DELETE 204 | `F/lib/engagement.ts:130-150,250-260`
- ✅ R11 S11.7 WHEN 25 条顶层评论点「加载更多」| `F/components/CommentSection.tsx:61-89,237-241`；`FT/engagement.test.ts:153-174`
- ✅ R11 S11.7 THEN 首屏 20 条，点击后 page=2 追加 5 条，到底入口消失 | `F/lib/engagement.ts:160-172,262-264`
- ✅ R11 S11.8 WHEN 顶层显示「查看回复」未点 | `F/components/CommentSection.tsx:120-139,190-196`
- ✅ R11 S11.8 THEN 点击前不发回复请求；点击后 `page=1&size=20` 就地展开（未展开标签为通用「回复」，不显示条数）| `F/components/CommentSection.tsx:203-226`
- ✅ R11 S11.9 WHEN 提交顶层评论或带 parentCommentId 的回复 | `F/components/CommentForm.tsx:42-77`；`FT/engagement.test.ts:325`
- ✅ R11 S11.9 THEN 以服务端回包单条追加、输入框清空，不自造 id/createdAt | `F/lib/engagement.ts:271-279`；`B/community/CommentResponse.java:19-22`
- ✅ R11 S11.10 WHEN `authorId == me.id` 显示删除入口 | `F/components/CommentSection.tsx:197-201`；`FT/engagement.test.ts:180,186,197`
- ✅ R11 S11.10 THEN DELETE 204 移除条目；403 则给文案且不移除 | `F/components/CommentSection.tsx:110-117,141-161`
- ✅ R11 S11.11 WHEN 写请求命中 429 `RATE_LIMITED` | `B/config/RateLimitConfig.java:100-110`；`FT/engagement.test.ts:197,341`
- ✅ R11 S11.11 THEN UI 回滚并显示慢一点文案，不显示倒计时秒数 | `F/lib/engagement.ts:184-188`；`F/lib/api.ts:19-33`
- ✅ R11 S11.12 WHEN 运行 `scripts/check.sh` | `scripts/check.sh:49-70`
- ✅ R11 S11.12 THEN 三测试文件全绿、typecheck 通过；三组件 DOM 渲染不属自动门禁 | `FT/engagement.test.ts`、`FT/engagement-bff.test.ts`、`FT/copy.test.ts`

### R12 帖子列表读面：游标/offset 双分页 + 三实时计数
- ✅ R12 S12.1 WHEN 匿名 GET `/api/v1/posts` | `B/config/SecurityConfig.java:70`；`BT/community/PostsFeedTest.java:104`
- ✅ R12 S12.1 THEN 200 五键 `{list,total,page,size,nextCursor}`，项 7 键，excerpt 160 码点 | `B/community/PostsFeedResponse.java:34-43`
- ✅ R12 S12.2 WHEN 3 顶层（1 软删、1 挂 2 回复）、2 up、1 down、4 收藏读列表 | `BT/community/PostsFeedTest.java:145`
- ✅ R12 S12.2 THEN `commentCount=2`、`upCount=2`、`favoriteCount=4`，与详情同口径 | `B/community/PostsFeedService.java:184-200`
- ✅ R12 S12.3 WHEN 5 帖中 1 转 offline 读任意页 | `BT/community/PostsFeedTest.java:178`
- ✅ R12 S12.3 THEN list 不含该帖且 `total=4` | `B/community/PostsFeedService.java:131,166,176`
- ✅ R12 S12.4 WHEN 先 `?size=5` 取 cursor，再 `?cursor={c}&size=5` 对比 `?page=2&size=5` | `BT/community/PostsFeedTest.java:191`
- ✅ R12 S12.4 THEN 游标页与 page=2 逐项同序且与首页无交集 | `B/community/PostsFeedService.java:129-156`
- ✅ R12 S12.5 WHEN 游标末尾或空页 | `BT/community/PostsFeedTest.java:235`
- ✅ R12 S12.5 THEN 200 `list=[]`、`nextCursor=null`、`total` 真实，不 404 | `B/community/PostsFeedService.java:147-155,184-200`
- ✅ R12 S12.6 WHEN cursor 签名不符/非规范编码/过期/跨面复用 | `B/common/CursorService.java:62-97`；`BT/community/PostsFeedTest.java:253`
- ✅ R12 S12.6 THEN 一律 400 `INVALID_CURSOR` 同文案，不 500/不回退第一页 | `B/common/CursorService.java:42,62-96,123-125`
- ✅ R12 S12.7 WHEN `?cursor={c}&page=3&size=5` | `BT/community/PostsFeedTest.java:291`
- ✅ R12 S12.7 THEN 按游标取页且 `page=null`，total 真实 | `B/community/PostsFeedService.java:117,133-155`
- ✅ R12 S12.8 WHEN `size=500`/`size=0`/`size=abc`/`page=0` | `BT/community/PostsFeedTest.java:307`
- ✅ R12 S12.8 THEN 钳为 100；后三者 400 `VALIDATION_FAILED` 各归字段；三分页读面仍 50 上限 | `B/common/Paging.java:46-71`
- ✅ R12 S12.9 WHEN 一页返回 100 条 | `BT/community/FeedAggregateTest.java:69-166`
- ✅ R12 S12.9 THEN 三计数按本页 postId `WHERE IN + GROUP BY` 各一条聚合且无票补 0 | `B/community/PostsFeedService.java:184-200`
- ✅ R12 S12.10 WHEN 同 IP 1 分钟打满 `contentReadLimiter`(120/min) | `B/config/RateLimitConfig.java:48-52`；`FT/posts-feed-bff.test.ts:175`
- ✅ R12 S12.10 THEN 429 `RATE_LIMITED`+`Retry-After`；正常带 `Cache-Control: public, max-age=0, s-maxage=60` | `B/community/PostsFeedController.java:50-54`
- ✅ R12 S12.11 WHEN 游标机制提到 `common/CursorService` | `B/common/CursorService.java:17-30,50-97`
- ✅ R12 S12.11 THEN 同绑定下新游标与旧实现逐字节相同，guides/qa 既有测试全绿 | `BT/common/CursorServiceTest.java:85`
- ✅ R12 S12.12 WHEN 执行 `scripts/check.sh` | `scripts/check.sh:49-70`
- ✅ R12 S12.12 THEN `PostsFeedTest`/`CursorServiceTest`/`ResponseShapeWhitelistTest`/`posts-feed-bff.test.ts` 全绿 | `BT/community/PostsFeedTest.java:104-440`

### R13 帖子列表可选排序
- ✅ R13 S13.1 WHEN 不带 sort 或 `sort=publishedAt` | `B/community/PostsFeedService.java:72-89,113-125`
- ✅ R13 S13.1 THEN 与 R12 逐字段一致，旧用例一字不改全绿 | `BT/community/PostsFeedTest.java:104-328`
- ✅ R13 S13.2 WHEN 构造 A(2 up)/B(1 up 较新)/C(0 up 最新)/D(1 up) 请求 `sort=upCount` | `BT/community/PostsFeedTest.java:328`
- ✅ R13 S13.2 THEN 序 A、B、D、C；展示值即排序基数 | `B/community/PostsFeedService.java:55-58,64,186-197`
- ✅ R13 S13.3 WHEN 3 顶层（1 软删、1 挂 2 回复）对 1 顶层，请求 `sort=commentCount` | `BT/community/PostsFeedTest.java:351`
- ✅ R13 S13.3 THEN 前者按 2 排在前，排序与展示引用同一谓词常量 | `B/community/PostsFeedService.java:59-62,65,186`
- ✅ R13 S13.4 WHEN 含 1 offline 帖以三种 sort 读 | `BT/community/PostsFeedTest.java:370`
- ✅ R13 S13.4 THEN 三者 list 均不含且 total 相同 | `B/community/PostsFeedService.java:42,131,166,176`
- ✅ R13 S13.5 WHEN `sort=upCount&cursor={c}` | `B/community/PostsFeedService.java:117-122`；`BT/community/PostsFeedTest.java:385`
- ✅ R13 S13.5 THEN 400 `INVALID_CURSOR` 同文案，不降级 offset；缺省 sort 旧游标仍可用 | `B/common/CursorService.java:119-125`
- ✅ R13 S13.6 WHEN `sort=commentCount&page=1&size=5` | `BT/community/PostsFeedTest.java:411`
- ✅ R13 S13.6 THEN 200 `nextCursor=null`，page/total 保留 | `B/community/PostsFeedService.java:164-172`
- ✅ R13 S13.7 WHEN `sort=views`/`sort=`/`sort=upCount desc` | `BT/community/PostsFeedTest.java:426`
- ✅ R13 S13.7 THEN 400 `VALIDATION_FAILED` field=sort，不回落默认 | `B/community/PostsFeedService.java:83-88`
- ✅ R13 S13.8 WHEN 页间某帖被投一票 | `B/community/PostsFeedService.java:164-172`
- ✅ R13 S13.8 THEN MAY 出现在第 1 页（不承诺跨页快照），Cache-Control 同口径 | `B/community/PostsFeedController.java:54`
- ✅ R13 S13.9 WHEN 重生成快照并跑 contract.* | `BT/resources/openapi/contract.snapshot.json`
- ✅ R13 S13.9 THEN 差集仅 `/api/v1/posts` 增 `sort` 参数，形状零漂移 | `BT/contract/ResponseShapeWhitelistTest.java:302`
- ✅ R13 S13.10 WHEN 执行 `scripts/check.sh` | `scripts/check.sh:49-70`
- ✅ R13 S13.10 THEN 后端三排序与前端 `postsFeedQuery`/BFF 透传测试全绿 | `FT/posts.test.ts:169,216`；`FT/posts-feed-bff.test.ts:125`

## 6. `todo`（76 条：✅ 76 / ❌ 0；清单 86 行，含 10 条 `AND` 补充）

### R1 创建待办
- ✅ R1 正常创建 WHEN POST `/api/v1/todos` `{"title":"买牛奶"}` | `B/todo/TodoController.java:46-54`；`BT/todo/TodoCreateTest.java:72`
- ✅ R1 正常创建 THEN 201 七键 `done=false`、`version=0`、`createdAt==updatedAt` | `B/todo/TodoService.java:94-100`；`B/todo/TodoView.java:15-17`
- ✅ R1 正常创建 AND 新增一行 userId=JWT sub | `B/todo/TodoService.java:96-98`
- ✅ R1 标题含空白 WHEN `{"title":"  买牛奶  "}` | `B/todo/TodoService.java:71`；`BT/todo/TodoCreateTest.java:100`
- ✅ R1 标题含空白 THEN 201 且 title 为 trim 后 | `B/todo/TodoService.java:160-171`
- ✅ R1 标题非法 WHEN 缺 title/空/纯空白/trim 后 >200 码点 | `B/todo/TodoService.java:68-75`；`BT/todo/TodoCreateTest.java:119,134`
- ✅ R1 标题非法 THEN 400 `VALIDATION_FAILED` field=title | `B/todo/TodoService.java:69,73,86-88`
- ✅ R1 标题非法 AND 不产生写入 | `B/todo/TodoService.java:86-88`
- ✅ R1 字段类型不符 WHEN title:null/123、notes:123/["a"] 等 | `BT/todo/TodoCreateTest.java:151`
- ✅ R1 字段类型不符 THEN 400 `VALIDATION_FAILED` 列出全部不合规字段 | `B/todo/TodoService.java:64-88`
- ✅ R1 备注超长 WHEN notes trim 后 >2000 码点 | `B/todo/TodoService.java:80-84`；`BT/todo/TodoCreateTest.java:172`
- ✅ R1 备注超长 THEN 400 `VALIDATION_FAILED` field=notes | `B/todo/TodoService.java:81-83,86-88`
- ✅ R1 未知字段 WHEN body 出现 title/notes 外字段 | `B/todo/TodoService.java:63`；`BT/todo/TodoCreateTest.java:184`
- ✅ R1 未知字段 THEN 400 `UNKNOWN_FIELD`，不产生写入 | `B/common/BodyFields.java:26-31`
- ✅ R1 JSON 无法解析 WHEN body 非合法 JSON | `B/common/BodyFields.java:40-50`；`BT/todo/TodoCreateTest.java:199`
- ✅ R1 JSON 无法解析 THEN 400 `MALFORMED_REQUEST` | `B/common/GlobalExceptionHandler.java:62-66`
- ✅ R1 配额已满 WHEN 用户已有 5000 条再 POST | `B/todo/TodoService.java:36,89-93`；`BT/todo/TodoCreateTest.java:212`
- ✅ R1 配额已满 THEN 409 `QUOTA_EXCEEDED`，不写入 | `B/todo/TodoService.java:90-93`
- ✅ R1 配额已满 AND 校验通过后 INSERT 前判定（count-then-insert 竞窗为接受项）| `B/todo/TodoService.java:86-98`

### R2 列表查询
- ✅ R2 正常查询 WHEN GET `/api/v1/todos` 无参 | `B/todo/TodoController.java:56-63`；`BT/todo/TodoListTest.java:113`
- ✅ R2 正常查询 THEN 200 `{items,nextCursor}` ≤20、按 createdAt/id DESC、仅本人、空态 `[]`/`null` | `B/todo/TodoService.java:103-144`
- ✅ R2 按状态过滤 WHEN `?status=active|done` | `B/todo/TodoService.java:104-107,123-127`；`BT/todo/TodoListTest.java:166`
- ✅ R2 按状态过滤 THEN items done 全为 false/true | `B/todo/TodoService.java:123-127`
- ✅ R2 游标翻页 WHEN 静态数据集携 nextCursor 再 GET | `B/todo/TodoService.java:128-143`；`BT/todo/TodoListTest.java:212`
- ✅ R2 游标翻页 THEN 下一页无重复无遗漏，到底 `nextCursor=null` | `B/todo/TodoService.java:130-143`
- ✅ R2 游标翻页 AND 取 `limit+1` 行探活，容器无总数 | `B/todo/TodoService.java:135,138-142`
- ✅ R2 status 非法 WHEN `status=ARCHIVED` | `B/todo/TodoService.java:48,104-107`；`BT/todo/TodoListTest.java:183`
- ✅ R2 status 非法 THEN 400 `VALIDATION_FAILED` field=status | `B/todo/TodoService.java:105-107,195-198`
- ✅ R2 limit 越界 WHEN `limit=0|101|abc` | `B/todo/TodoService.java:108-118`；`BT/todo/TodoListTest.java:195`
- ✅ R2 limit 越界 THEN 400 `VALIDATION_FAILED` field=limit | `B/todo/TodoService.java:111-117`
- ✅ R2 cursor 无效 WHEN 解码/验签/绑定不符/过期 | `B/common/CursorService.java:62-97`；`BT/todo/TodoListTest.java:262`
- ✅ R2 cursor 无效 THEN 400 `INVALID_CURSOR` 四成因逐字节一致 | `B/common/CursorService.java:42,62-96,123-125`
- ✅ R2 cursor 无效 AND 不透明 HMAC 五段载荷 bindA=userId、bindB="todo" | `B/common/CursorService.java:19-20,55-60,86-89`
- ✅ R2 数据隔离 WHEN A 查询而库中有 B 的待办 | `B/todo/TodoService.java:120`；`BT/todo/TodoListTest.java:123`
- ✅ R2 数据隔离 THEN 不含 B 数据也不含计数 | `B/todo/TodoService.java:119-136`；`B/todo/TodoListPage.java:15`

### R3 单条查询
- ✅ R3 正常查询 WHEN GET 本人待办 | `B/todo/TodoController.java:65-70`；`BT/todo/TodoSingleTest.java:69`
- ✅ R3 正常查询 THEN 200 恰七键 Todo | `B/todo/TodoService.java:225-233`
- ✅ R3 不存在/非本人 WHEN 合形状 UUID 但不存在或属他人 | `B/todo/TodoService.java:226-231`；`BT/todo/TodoSingleTest.java:84`
- ✅ R3 不存在/非本人 THEN 404 `TODO_NOT_FOUND` 固定判词，三面共享 | `B/todo/TodoService.java:50,191-193`
- ✅ R3 id 非法 WHEN 不合小写 36-hex 形状 | `B/todo/TodoService.java:39-40,183-188`；`BT/todo/TodoSingleTest.java:111`
- ✅ R3 id 非法 THEN 400 `INVALID_TODO_ID`，形状闸先于查库 | `B/todo/TodoService.java:183-188,226`

### R4 编辑待办
- ✅ R4 正常部分更新 WHEN PATCH `{"done":true,"version":0}` | `B/todo/TodoController.java:72-78`；`BT/todo/TodoPatchTest.java:82`
- ✅ R4 正常部分更新 THEN 200 done=true、version+1、updatedAt 变新，未提交字段不变 | `B/todo/TodoService.java:320-343`
- ✅ R4 幂等无操作 WHEN 字段值与当前全同且 version 相等 | `B/todo/TodoService.java:310-325`；`BT/todo/TodoPatchTest.java:102,126`
- ✅ R4 幂等无操作 THEN 200 当前 Todo，version/updatedAt 不变 | `B/todo/TodoService.java:323-326`
- ✅ R4 清空备注 WHEN `{"notes":null,"version":v}` | `B/todo/TodoService.java:275-287,321`；`BT/todo/TodoPatchTest.java:126`
- ✅ R4 清空备注 THEN 200 notes 变 null | `B/todo/TodoService.java:275-277,321`
- ✅ R4 版本冲突 WHEN version 落后或超前 | `B/todo/TodoService.java:310-315`；`BT/todo/TodoPatchTest.java:140,165`
- ✅ R4 版本冲突 THEN 409 `VERSION_CONFLICT` + `data.current` 七键，不覆盖 | `B/todo/TodoService.java:311-315`；`B/common/ApiException.java:42-45`
- ✅ R4 同版本并发 WHEN 两客户端同 version 同时 PATCH | `BT/todo/TodoPatchTest.java:177`
- ✅ R4 同版本并发 THEN 恰一 200、另一 409 | `B/todo/TodoService.java:328-341`
- ✅ R4 空更新 WHEN `{}` 或仅 `{"version":0}` | `B/todo/TodoService.java:255-258,316-319`；`BT/todo/TodoPatchTest.java:337`
- ✅ R4 空更新 THEN 400 `NO_UPDATES`，数据/version 不变 | `B/todo/TodoService.java:316-319`
- ✅ R4 version 缺失/非整数 WHEN 带更新字段缺 version 或 version 为字符串/小数/负数 | `B/todo/TodoService.java:295-305`；`BT/todo/TodoPatchTest.java:360`
- ✅ R4 version 缺失/非整数 THEN 400 `VALIDATION_FAILED` field=version | `B/todo/TodoService.java:296-309`
- ✅ R4 version 缺失/非整数 AND `{"version":0}` 走 NO_UPDATES；`{"version":999}` 走 409 优先 | `B/todo/TodoService.java:311-319`；`BT/todo/TodoPatchTest.java:326,337`
- ✅ R4 更新后标题非法 WHEN title 空/空白/>200 或 notes>2000 | `B/todo/TodoService.java:264-287`；`BT/todo/TodoPatchTest.java:377`
- ✅ R4 更新后标题非法 THEN 400 `VALIDATION_FAILED` 对应字段，version 不递增 | `B/todo/TodoService.java:269-272,282-285,306-309`
- ✅ R4 修改不可变字段 WHEN body 含 id/createdAt/userId | `B/todo/TodoService.java:46,241-247`；`BT/todo/TodoPatchTest.java:284`
- ✅ R4 修改不可变字段 THEN 400 `IMMUTABLE_FIELD`；其他字段 `UNKNOWN_FIELD` | `B/todo/TodoService.java:241-254`
- ✅ R4 修改不可变字段 AND 白名单外其他字段 → 400 `UNKNOWN_FIELD` | `BT/todo/TodoPatchTest.java:284`
- ✅ R4 不存在/非本人 WHEN id 不存在或属他人 | `B/todo/TodoService.java:240`；`BT/todo/TodoPatchTest.java:274,391`
- ✅ R4 不存在/非本人 THEN 404 `TODO_NOT_FOUND` 响应完全一致 | `B/todo/TodoService.java:225-233,191-193`
- ✅ R4 id 非法 WHEN 路径 id 不合小写 36-hex | `B/todo/TodoService.java:239`；`BT/todo/TodoPatchTest.java:265`
- ✅ R4 id 非法 THEN 400 `INVALID_TODO_ID` | `B/todo/TodoService.java:183-188`

### R5 删除待办
- ✅ R5 正常删除 WHEN DELETE 本人待办 | `B/todo/TodoController.java:80-87`；`BT/todo/TodoDeleteTest.java:52`
- ✅ R5 正常删除 THEN 204 物理删除，随后 GET 404 | `B/todo/TodoService.java:150-155,225-233`
- ✅ R5 重复删除 WHEN 同 id 第二次 DELETE | `BT/todo/TodoDeleteTest.java:69`
- ✅ R5 重复删除 THEN 404 `TODO_NOT_FOUND` | `B/todo/TodoService.java:152-154`
- ✅ R5 非本人/不存在 WHEN DELETE 他人或不存在 UUID | `BT/todo/TodoDeleteTest.java:85`
- ✅ R5 非本人/不存在 THEN 404 `TODO_NOT_FOUND`，他人数据不受影响 | `B/todo/TodoService.java:152-154`
- ✅ R5 id 非法 WHEN 不合小写 36-hex | `BT/todo/TodoDeleteTest.java:97`
- ✅ R5 id 非法 THEN 400 `INVALID_TODO_ID` | `B/todo/TodoService.java:183-188`

### R6 全局防线与失败面
- ✅ R6 伪造归属 WHEN 写请求 body 夹带 userId | `B/todo/TodoService.java:63,46,241-246`
- ✅ R6 伪造归属 THEN 400 `UNKNOWN_FIELD`/`IMMUTABLE_FIELD`，归属只从令牌取 | `BT/todo/TodoCreateTest.java:184`；`BT/todo/TodoPatchTest.java:284`
- ✅ R6 限流 WHEN 同用户 1 分钟第 31 次写或第 121 次读 | `B/todo/TodoController.java:35-44,48-87`；`BT/todo/TodoGuardTest.java:55,81`
- ✅ R6 限流 THEN 429 `RATE_LIMITED` + `Retry-After`，窗口滑过恢复 | `B/todo/TodoController.java:89-94`
- ✅ R6 限流 AND 限流先于 JSON 解析，与 R7 全局桶记账隔离串行叠加 | `B/todo/TodoController.java:50,61,75,84`；`B/config/RateLimitConfig.java:112-124`
- ✅ R6 请求体超限 WHEN body UTF-8 字节 >64KB | `B/todo/TodoController.java:32,51,76,96-101`；`BT/todo/TodoGuardTest.java:98`
- ✅ R6 请求体超限 THEN 413 `PAYLOAD_TOO_LARGE` 不进入解析 | `B/todo/TodoController.java:96-101`
- ✅ R6 请求体超限 AND 按已到达体 UTF-8 字节数计，分块上传同样兜住 | `B/todo/TodoController.java:97`
- ✅ R6 数据库不可用 WHEN 端点执行时 DB 连接失败 | `B/common/GlobalExceptionHandler.java:90-100`（无单测）
- ✅ R6 数据库不可用 THEN 500 `INTERNAL` + 固定文案 + traceId | `B/common/GlobalExceptionHandler.java:92,97-99`（无单测）
- ✅ R6 数据库不可用 AND 响应不含异常类名/SQL/路径/连接信息，traceId 记服务端日志 | `B/common/GlobalExceptionHandler.java:95-99`；`B/common/LogRedactor.java`（无单测）
- ✅ R6 令牌过期 WHEN accessToken 过期调任意端点 | `B/config/SecurityConfig.java:141-145`；`BT/todo/TodoGuardTest.java:115`
- ✅ R6 令牌过期 THEN 401 `AUTH_REQUIRED`，前端 refresh 重试 | `F/server/bff.ts:196-206,131-157`；`FT/todos-bff.test.ts:53`

## 7. `guides`（64 条：✅ 64 / ❌ 0，散文式 S/WHEN-THEN 条目；清单 66 行，含 2 条拆分）

### R1 攻略列表
- ✅ R1 S1.1 ≤20/published/publishedAt DESC,id DESC/tags 批量零 N+1 | `B/guides/GuidesService.java:46-49,122-139,143-173`；`BT/guides/GuidesQueryTest.java:49,302`
- ✅ R1 S1.2 无筛选全站 published 最新 | `B/guides/GuidesService.java:84-85,176-185`；`BT/guides/GuidesQueryTest.java:81`
- ✅ R1 S1.3 合法 city 空结果 200 + 前端「去问 AI」空态 | `B/guides/GuidesService.java:123-139`；`F/components/GuideList.tsx:57-65`
- ✅ R1 S1.4 未知 city/tag → CITY_UNKNOWN/TAG_UNKNOWN | `B/guides/GuidesService.java:86-101`；`BT/guides/GuidesQueryTest.java:103`
- ✅ R1 S1.5 游标篡改/跨筛选/15min 过期 → INVALID_CURSOR | `B/common/CursorService.java:39,82-89`；`BT/guides/GuidesQueryTest.java:116`
- ✅ R1 S1.6 draft/offline 任何筛选不返回 | `B/guides/GuidesService.java:46-49`；`BT/guides/GuidesQueryTest.java:145`
- ✅ R1 S1.7 公开标签字典匿名 200 `{items:[{id,name,slug}]}`（未挂公开读限流桶，规格登记接受项）| `B/guides/GuidesController.java:51-54`；`BT/guides/GuidesQueryTest.java:283`

### R2 攻略详情
- ✅ R2 S2.1 四区块聚合、13 键 attraction/9 键 guide、images 无 id/sortOrder、tags 升序 | `B/guides/GuidesService.java:315-386,346-351`
- ✅ R2 S2.2 不存在/draft/offline 404 字节一致 | `B/guides/GuidesService.java:316-318,327-329,422-424`
- ✅ R2 S2.3 PV 异步、失败仅日志、响应无 pv | `B/guides/PvService.java:46-62`；`BT/guides/GuidesPvTest.java:49`
- ✅ R2 S2.4 stale=(today−lastVerifiedAt)>90 天、前端 A1 文案 | `B/guides/GuidesService.java:418-420`；`F/app/attractions/[slug]/page.tsx:97`
- ✅ R2 S2.5 非法 slug → 404 同形状 | `B/guides/GuidesService.java:38,316-318,422-424`
- ✅ R2 S2.6 JSON 数组 NULL→[]、标量/openHours 原样、admin 不归一 | `B/guides/GuidesService.java:342,346-348,358,360,372-383`
- ✅ R2 S2.7 transport 结构化表格、坐标 6 位、复制地址+高德外链 | `F/app/attractions/[slug]/page.tsx:76-78,89,106-120,145-169`；`F/components/CopyAddress.tsx:7-25`
- ✅ R2 S2.8 images 按 sortOrder 升序、alt 透传、PUT 即时生效（前端详情页 ISR 60s 页面级延迟）| `B/guides/GuidesService.java:346-348`；`B/guides/AdminContentService.java:972-980`
- ✅ R2 S2.9 relatedPosts 投影、status<>'offline'、sortOrder 升序、PUT 即时（前端详情页未渲染该键，归档 proposal 登记前端零改动）| `B/guides/GuidesService.java:372-383`

### R3 场景卡 / R4 PV 写侧
- ✅ R3 S3.1 200 七键、published only、404 CARD_NOT_FOUND 一致 | `B/guides/GuidesService.java:391-410,426-428`；`BT/guides/GuidesQueryTest.java:253`
- ✅ R3 S3.2 卡 PV targetType=card | `B/guides/GuidesService.java:411`；`B/guides/PvService.java:46-62`
- ✅ R4 S4.1 同 visitor 同日同 target 仅 +1 | `B/guides/PvService.java:46-57`；`BT/guides/GuidesPvTest.java:49,65`
- ✅ R4 S4.2 匿名只存 SHA256 hash、salt 走 env、IP 不落库 | `B/guides/PvService.java:40,50-53`；`BT/guides/GuidesPvTest.java:95`

### R5 admin CRUD
- ✅ R5 S5.1 非 operator 403、无 token 401 | `B/config/AdminGateInterceptor.java:38-48`；`BT/guides/AdminGuidesTest.java:118`
- ✅ R5 S5.2 创建景点 201 含 id+slug，重复 409 SLUG_TAKEN | `B/guides/AdminContentService.java:62-99`；`BT/guides/AdminGuidesTest.java:149`
- ✅ R5 S5.3 攻略 1:1、重复创建 409 GUIDE_STATE_CONFLICT | `B/guides/AdminContentService.java:222-230,253-255`
- ✅ R5 S5.4 状态机 d→p/p→o/o→p，其余 409 | `B/guides/AdminContentService.java:158-186,310-348,472-503`
- ✅ R5 S5.5 发布闸门 bodyMd 非空/sourceLinks≥1 全 https/lastVerifiedAt≤today | `B/guides/AdminContentService.java:316-320,351-366,478-482,823-844`
- ✅ R5 S5.6 转 published 追加 append-only guide_revision_log | `B/guides/AdminContentService.java:324-330`
- ✅ R5 S5.7 published 热修 PATCH 同事务重索引 | `B/guides/AdminContentService.java:265-306`
- ✅ R5 S5.8 admin GET/PATCH 未知 id → 404 NOT_FOUND | `B/guides/AdminContentService.java:1056-1062,1072-1074`
- ✅ R5 列表端点 `/admin/attractions`、`/admin/scene-cards` ≤50、updatedAt DESC、全状态、无正文 | `B/guides/AdminContentController.java:57-60,137-140`

### R6 字段校验矩阵
- ✅ R6 slug 正则 ≤96 表内 UNIQUE | `B/guides/AdminContentService.java:42,65-68,93-95`
- ✅ R6 nameEn/nameZh/card title 1–120 码点 | `B/guides/AdminContentService.java:69-70,109-113,394,426-429,652-670`
- ✅ R6 description ≤300 码点、可 NULL、strip 控制字符 | `B/guides/AdminContentService.java:71,114,664`
- ✅ R6 bodyMd 发布必填、≤20000 码点、strip 控制字符 | `B/guides/AdminContentService.java:232,268,354-356,664`
- ✅ R6 cityCode 格式 + cities.active 存在性 | `B/guides/AdminContentService.java:43,72-75,684-690`
- ✅ R6 lat/lng -90..90/-180..180、DECIMAL(9,6)、INVALID_GEO | `B/guides/AdminContentService.java:693-733`；`B/resources/db/migration/V3__content.sql:37-38`
- ✅ R6 openHours ≤7 项、day Mon..Sun、HH:mm | `B/guides/AdminContentService.java:44-45,735-757`
- ✅ R6 transport ≤6 项、mode 枚举、line/station≤80、note≤200 | `B/guides/AdminContentService.java:47,760-802`
- ✅ R6 docsRequired/checklist ≤10/≤15 项、每项 ≤200 码点 | `B/guides/AdminContentService.java:235,237,804-820`
- ✅ R6 sourceLinks 写侧 0–5、title≤80、https://、发布 ≥1 | `B/guides/AdminContentService.java:823-844,358-360`
- ✅ R6 notes 长度 500/500/200 | `B/guides/AdminContentService.java:234,236,77,120`
- ✅ R6 lastVerifiedAt YYYY-MM-DD ≤today、创建缺省置当天 | `B/guides/AdminContentService.java:847-866,252,411`
- ✅ R6 scenarioTag 7 值枚举 | `B/guides/AdminContentService.java:48-49,396-399,434-437`
- ✅ R6 attraction images PUT ≤10/https/≤500/alt≤200/重复/一次报全 | `B/guides/AdminContentService.java:913-971`；`BT/guides/AttractionImagesTest.java:186`
- ✅ R6 attraction posts PUT ≤10/POST_UNKNOWN/重复/一次报全 | `B/guides/AdminContentService.java:1001-1043`；`BT/guides/AttractionRelationsTest.java:207,252`
- ✅ R6 admin JSON 体积 >64KB → 413 PAYLOAD_TOO_LARGE（Content-Length；chunked 可绕，规格登记接受）| `B/config/AdminGateInterceptor.java:26,56-59`

### R7 RAG 索引管道 / R8 全局防线
- ✅ R7 S7.1 同事务 outbox version++、800/100 切块、码点、原子换版 | `B/guides/AdminContentService.java:628-633`；`B/guides/index/Chunker.java:20-21,27-106`；`B/guides/index/IndexConsumer.java:112-133`
- ✅ R7 S7.2 下线同事务 op=DELETE，消费者删全部向量 | `B/guides/AdminContentService.java:182,346,501`；`B/guides/index/IndexConsumer.java:99-102`
- ✅ R7 S7.3 1m/5m/15m/1h/6h 退避 5 次死信、公开读不受影响（MDC traceId 已 put，日志 pattern 未见 `%X{traceId}`）| `B/guides/index/IndexConsumer.java:42,56-64,71-89,97,134-146`
- ✅ R7 S7.4 无 embedding 积压不阻塞发布、就绪自动排空 | `B/guides/index/IndexConsumer.java:67-70`；`B/resources/application.yml:125-128`
- ✅ R7 S7.5 本地发布→消费侧可检索 ≤60s | `B/guides/index/IndexConsumer.java:56-57`；`BT/guides/index/IndexPipelineRealtimeTest.java:54`
- ✅ R8 限流 admin 写 30/min/operator、公开读 120/min（登录键 sub/匿名 IP）、429+Retry-After | `B/config/AdminGateInterceptor.java:50-55`；`B/guides/GuidesService.java:65-71`
- ✅ R8 5xx 脱敏、PV/embedding 异常不升 5xx | `B/common/GlobalExceptionHandler.java:90-100`；`B/guides/PvService.java:58-60`

### R9 景点图集 / R10 景点↔帖子关联 / R11 景点列表排序（WHEN/THEN 逐行）
- ✅ R9 S9.1 WHEN operator GET → THEN 200 `{items:[{id,url,alt,sortOrder}]}` 升序/空 [] | `B/guides/AdminContentController.java:90-93`；`BT/guides/AttractionImagesTest.java:91,107`
- ✅ R9 S9.2 WHEN PUT `{items}` 0–10 → THEN 全删全插、sortOrder=0..n-1、集合幂等 | `B/guides/AdminContentService.java:912-980`
- ✅ R9 S9.3 WHEN 非法请求 → THEN 401/403→413→MALFORMED→UNKNOWN_FIELD→404→VALIDATION_FAILED | `B/config/AdminGateInterceptor.java:37-61`
- ✅ R9 S9.4 WHEN 条目违例 → THEN TOO_MANY_IMAGES/INVALID_IMAGE_URL/DUPLICATE/长度类型/一次报全 | `B/guides/AdminContentService.java:915-971`
- ✅ R9 S9.5 WHEN 调用 → THEN 吃既有 `/admin/**` 桶、顶层码零新增 | `B/config/AdminGateConfig.java:20-23`
- ✅ R10 S10.1 WHEN operator GET → THEN 200 `{items:[{postId,title,sortOrder}]}` 升序/空 [] | `B/guides/AdminContentController.java:102-105`；`BT/guides/AttractionRelationsTest.java:111`
- ✅ R10 S10.2 WHEN PUT `{items}` 0–10 → THEN 全删全插、行级字节一致 | `B/guides/AdminContentService.java:1000-1052`
- ✅ R10 S10.3 WHEN 非法请求 → THEN 401/403→413→MALFORMED→UNKNOWN_FIELD→404→VALIDATION_FAILED | `B/config/AdminGateInterceptor.java:37-61`
- ✅ R10 S10.4 WHEN 条目违例 → THEN TOO_MANY_POSTS/POST_UNKNOWN/DUPLICATE_POST_ID/offline 可挂链/一次报全 | `B/guides/AdminContentService.java:1001-1043`
- ✅ R10 S10.5 WHEN 调用 → THEN 吃既有 `/admin/**` 桶、顶层码零新增 | `B/config/AdminGateConfig.java:20-23`
- ✅ R11 S11.1 WHEN 缺省/sort=publishedAt → THEN 现状序、游标绑定不变、page/size 400 | `B/guides/GuidesService.java:103-139,237-249`；`BT/guides/GuidesSortTest.java:87,126`
- ✅ R11 S11.2 WHEN `sort=nameEn&size=2&page=2` → THEN nameEn ASC,g.id ASC 第 3–4 位、`nextCursor:null` | `B/guides/GuidesService.java:192-217,256-287`
- ✅ R11 S11.3 WHEN `sort=nameEn&cursor` → THEN 400 `INVALID_CURSOR` 同判词同码 | `B/guides/GuidesService.java:195-199`
- ✅ R11 S11.4 WHEN `sort=pv`/空串/`nameEn desc` → THEN 400 `VALIDATION_FAILED` field=sort | `B/guides/GuidesService.java:220-234`

## 8. `home`（30 条：✅ 30 / ❌ 0，散文式 S 条目）

- ✅ R1 S1.1 固定四键、每区块 `{items,generatedAt}`、RSC 直读 | `B/home/HomeController.java:26-38`；`B/home/HomeService.java:64-75`
- ✅ R1 S1.2 区块异常 → 该键 null + WARN traceId、前端整块隐藏 | `B/home/HomeService.java:82-90`；`F/lib/home.ts:42-46`
- ✅ R1 S1.3 任何 query 参数 → 400 `UNKNOWN_FIELD` | `B/home/HomeController.java:29-35`
- ✅ R1 S1.4 匿名按 IP 60/min → 429 `RATE_LIMITED`+`Retry-After` | `B/home/HomeService.java:56-62`；`B/config/RateLimitConfig.java:60-65`
- ✅ R2 S2.1 active=1 按 sortOrder ASC ≤6、非 published 读时跳过 | `B/home/HomeService.java:101-139`
- ✅ R2 S2.2 active 0 条/全跳过 → items:[]，前端隐藏 Banner | `B/home/HomeService.java:138`；`F/lib/home.ts:42-46`
- ✅ R2 S2.3 GET/PATCH 整组替换 ≤6、1 起 sortOrder、旧 active 置 0、重复/非 published 400 带下标 | `B/home/HomeAdminService.java:41-169`
- ✅ R2 S2.4 两 admin 端点 operator 门 | `B/config/AdminGateInterceptor.java:38-48`
- ✅ R2 S2.5 PATCH 成功后主动 evict，读缓存 TTL 300s | `B/home/HomeAdminService.java:132`；`B/home/HomeService.java:78-80`
- ✅ R2 S2.6 草案裁决：active+sortOrder、硬约束 ≤6、槽位仅 guide|card、posts 不进推荐位 | `B/home/HomeAdminService.java:61-63,84-89,116-131`
- ✅ R3 S3.1 7 日 UTC SUM、published join、pv7 DESC,nameEn ASC、LIMIT10、四键不含 pv | `B/home/HotAttractionsRepository.java:22-29`；`B/home/SpotService.java:32-45`
- ✅ R3 S3.2 Redis 优先 TTL300/fail-open→SpotService、evict 在 admin 景点变更后调用、PV 不失效 | `B/home/RankingCacheService.java:47-82`；`B/guides/AdminContentService.java:97,153,165,184`
- ✅ R3 S3.3 无 PV 行 → items:[] 不造假 | `B/home/HotAttractionsRepository.java:22-29`
- ✅ R3 S3.4 UTC 日历日闭区间 [今日−6,今日] | `B/home/HotAttractionsRepository.java:26`
- ✅ R3 S3.5 四条草案裁决：ENUM、guides 唯一 PV 写者、无定时器、Redis 5min+evict | `B/resources/db/migration/V3__content.sql:110-118`；`B/home/RankingCacheService.java:47-82`
- ✅ R3 S3.6 `spot:ranking:heat` 四键/TTL300、命中 0 SQL、admin 变更删键、非白名单 type 由 safeBlock 兜 null（dev Redis 活体取证属人工环境环节）| `B/home/RankingCacheService.java:25,48-82`；`B/home/HomeService.java:68-69,82-90`
- ✅ R4 S4.1 status<>'offline'、replyCount DESC,publishedAt DESC LIMIT10、160 码点省略号、TTL3600s | `B/home/HomeService.java:145-176`
- ✅ R4 S4.2 replyCount 静态种子值口径 | `B/home/HomeService.java:148-155`；`B/resources/db/seed/V6__seed_posts.sql:6-17`
- ✅ R4 S4.3 前端跳 `/posts/{id}` | `F/lib/home.ts:61`；`F/app/posts/[id]/page.tsx:30-42`
- ✅ R4 S4.4 ≥10 条 Q&A 种子 V6（12 条）、test profile 仅 migration | `B/resources/db/seed/V6__seed_posts.sql:1-17`；`B/resources/application-test.yml:16-17`
- ✅ R5 S5.1 11 键、实时三计数、attractions 仅 published 且 createdAt DESC,slug ASC LIMIT10、s-maxage=60 | `B/home/PostsController.java:53-103`
- ✅ R5 S5.2 offline/不存在/非法 id 三态 404 `POST_NOT_FOUND` 字节一致 | `B/home/PostsController.java:61-70,110-112`
- ✅ R5 S5.3 社区 P1 前临时只读详情数据源 | `B/home/PostsController.java:30-103`
- ✅ R5 S5.4 replyCount 静态值供热帖排序、commentCount 真实计数并存 | `B/home/HomeService.java:148-149`；`B/home/PostsController.java:78-84`
- ✅ R6 S6.1 固定 6 位、每 tag 最新 published 卡、无卡跳过、三键投影、TTL300s | `B/home/HomeService.java:35-36,180-194`
- ✅ R6 S6.2 hero→/ask（匿名先登录浮层）、tile→/cards/{slug}、hero 文案取 copy 字典 | `F/lib/home.ts:59-66`；`F/components/HeroCta.tsx:18-39`
- ✅ R6 S6.3 `home_section_view` 首次入视口 1 次、`home_cta_click` props | `F/components/SectionViewTracker.tsx:20-25`；`F/lib/track.ts:15-16`
- ✅ R7 S7.1 错误封套/traceId/camelCase/未知字段拒绝沿用全局公约 | `B/common/GlobalExceptionHandler.java:30-52`
- ✅ R7 S7.2 admin 写 30/min/operator、PATCH body ≤8KB → 413 | `B/config/AdminGateInterceptor.java:50-55`；`B/home/HomeAdminController.java:20,35-38`
- ✅ R7 S7.3 公开读 `Cache-Control: public, max-age=0, s-maxage=60` | `B/home/HomeController.java:36`；`B/home/PostsController.java:101`

## 9. `qa`（34 条：✅ 34 / ❌ 0，散文式 S 条目）

- ✅ R1 S1.1 登录 SSE 帧序 meta→delta*→citations→done、15s `: ping` | `B/qa/AskController.java:35-59`；`B/qa/AskStream.java:34-72`
- ✅ R1 S1.2 <3 或 >2000 码点 → SSE 前 400 `VALIDATION_FAILED` field=message | `B/qa/AskService.java:176-183`
- ✅ R1 S1.3 首 token 前失败流发 error；15s 预算 → 已审片段+done{truncated} 落库；客户端不自动重发 | `B/qa/AskService.java:275-297,310-322,402-413`；`F/lib/chat.ts:34-90`
- ✅ R1 S1.4 同会话并发 409 `ASK_IN_PROGRESS`、不同会话可并发 | `B/qa/AskLocks.java:14-23`；`B/qa/AskService.java:219-222`
- ✅ R1 S1.5 sessionId 非本人 404 `SESSION_NOT_FOUND` 同形状 | `B/qa/AskService.java:212-218`
- ✅ R1 S1.6 10/min `ASK_RATE_LIMITED`、100/日 UTC `ASK_QUOTA_EXCEEDED`、均带 Retry-After | `B/qa/AskService.java:136-156`
- ✅ R2 S2.1 隐式建档 title 去换行截 60 码点 | `B/qa/AskService.java:226-228`；`B/qa/PromptBuilder.java:46-50`
- ✅ R2 S2.2 Prompt 仅最近 10 条、落库全量 | `B/qa/AskService.java:232-234,370-384`
- ✅ R2 S2.3 同会话后续提问可引用前文，10 组多轮评测（评测门控 `-Dqa.eval=on` 不进 CI，真实供应商判待配置）| `B/qa/AskService.java:370-384`；`BT/qa/QaEvalTest.java:273-319`
- ✅ R2 S2.4 sessions/messages 游标 20/页、PATCH 仅 `{title}` 1–80 码点 | `B/qa/ChatController.java:48-63`；`B/qa/ChatHistoryService.java:28,43-144`
- ✅ R2 S2.5 非本人 404 `SESSION_NOT_FOUND`/`MESSAGE_NOT_FOUND`，无 403 | `B/qa/ChatHistoryService.java:165-173,186-192`
- ✅ R3 S3.1 应用层余弦检索 doc_embeddings、分数降序、topK5/阈值0.5 | `B/qa/RagSearchService.java:51-71,104-118`
- ✅ R3 S3.2 citations 五字段、≤5、按文档去重留最高分、空数组不发 null | `B/qa/CitationComposer.java:31-39`；`B/qa/AskService.java:436-474`
- ✅ R3 S3.3 引用目标下线 → 详情 404 前端灰卡、不回填历史 citations | `F/components/CitationCard.tsx:19-30,52-54`
- ✅ R3 S3.4 单一 indexVersion 检索快照、原子换版不混版 | `B/qa/RagSearchService.java:73-87`；`B/guides/index/IndexConsumer.java:114-133`
- ✅ R4 S4.1 主题内无料 → "我不确定"+fallback+卡片池≥0.3最多3+社区引导 | `B/qa/AskService.java:124-127,266-273,391-400`；`F/lib/chat.ts:224-242`
- ✅ R4 S4.2 越界 → 预设拒答 off_topic、零 RAG 零 LLM 调用 | `B/qa/TopicGate.java:39-52`；`B/qa/AskService.java:128-130,260-265`
- ✅ R4 S4.3 两轨零外部事实、50 题越界编造率=0（评测门控不进 CI，桩基线）| `B/qa/AskService.java:124-130,260-273`；`BT/qa/QaEvalTest.java:110-159`
- ✅ R4 S4.4 answered 三段式 prompt 与评测锁定（≥90%）（prompt 已实装，评测不进 CI）| `B/qa/PromptBuilder.java:16-24`；`BT/qa/QaEvalTest.java:164-207`
- ✅ R5 S5.1 multipart file→201 `{imageId,visionDescription}`、仅 JPEG/PNG magic、≤10MB 413、解码失败 INVALID_IMAGE | `B/qa/ChatController.java:38-46`；`B/qa/ChatImageService.java:29,42-58,78-100`
- ✅ R5 S5.2 归属/过期 404、30 天后定时删除 BLOB+visionDescription | `B/qa/AskService.java:201-209`；`B/qa/ChatImageService.java:109-122`（孤儿整行删除、被引用过期行清空 `body`+`visionDescription` 保留 FK 壳行）；`BT/qa/ChatImageTest.java:278-300`
- ✅ R5 S5.3 上传即调 vision、失败 502 `LLM_UNAVAILABLE` 不落库（OCR 评测不进 CI）| `B/qa/ChatImageService.java:59-74`；`B/qa/VisionClient.java:48-82`
- ✅ R5 S5.4 ask 中以 visionDescription 代图计入窗口、上传时审图不重审 | `B/qa/AskService.java:201-209,370-384`；`B/qa/ChatImageService.java:65-68`
- ✅ R6 S6.1 `{solved}` 或 `{solved:false,unsolvedReason∈三枚举}` | `B/qa/ChatController.java:66-72`；`B/qa/ChatHistoryService.java:29-30,148-163`
- ✅ R6 S6.2 重复提交 409 `FEEDBACK_LOCKED` | `B/qa/ChatHistoryService.java:174-181`
- ✅ R6 S6.3 仅 assistant 本人可反馈，其余 404 `MESSAGE_NOT_FOUND` 同形状 | `B/qa/ChatHistoryService.java:165-173`
- ✅ R6 S6.4 北极星=`chat_messages.solvedStatus` 直读、`ai_query_log` 仅诊断、north-star.sql | `docs/eval/north-star.sql:8-12,38-69`；`BT/qa/NorthStarSqlTest.java:39-63`
- ✅ R7 S7.1 输入审 message/OCR 描述，命中或不可用 → SSE 前 400 `MODERATION_REJECTED` | `B/qa/AskService.java:185-197`；`B/qa/ModerationService.java:51-82`
- ✅ R7 S7.2 输出按句缓冲送审后 delta，命中 moderated+done{moderated}、被拦句不落库 | `B/qa/AskService.java:69-94,298-302,334-348,354-364`
- ✅ R7 S7.3 输出审不可用 → error{MODERATION_UNAVAILABLE} 关闭、已冲刷保留 moderated=false | `B/qa/AskService.java:303-309,340-342,354-364`
- ✅ R7 S7.4 供应商响应/堆栈不外泄、A4 图片仅审 OCR 文本降级登记 | `B/qa/ModerationService.java:20-23,79-81`；`B/qa/AskStream.java:54-64`
- ✅ R8 S8.1 SSE 开启前统一错误封套 `{code,message,fieldErrors?,traceId?}` | `B/common/GlobalExceptionHandler.java:30-52`；`B/qa/AskController.java:39-40`
- ✅ R8 S8.2 5xx 不自动重试，仅手动重试按钮 | `F/lib/chat.ts:34-90`；`F/components/AskPanel.tsx:289-297`
- ✅ R8 S8.3 camelCase + ask/feedback/PATCH 未知字段拒绝 `UNKNOWN_FIELD` | `B/qa/AskService.java:38,168-175`；`B/qa/ChatHistoryService.java:195-214`

## 10. `spots`（48 条：✅ 48 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 `Spot` 接口与真实后端数据源
- ✅ R1 S1.1 WHEN 导入真实后端返回列表/详情并逐条映射到 `Spot` | `F/lib/spots.ts:45-59,94-129`；`F/app/spots/page.tsx:16-28`；`FT/spots.test.ts:38-96`
- ✅ R1 S1.1 THEN slug 非空唯一、cityCode∈CITY_CODES、tags 属 10 真实 slug、images 恒数组、publishedAt ISO、stale 布尔；Spot 实例无 rating/summaryZh | `F/lib/spots.ts:6-30,94-129`
- ✅ R1 S1.2 WHEN 读取 `/api/v1/attractions` 与 `/api/v1/attractions/{slug}` | `F/app/spots/page.tsx:22`；`F/app/spots/[id]/page.tsx:20`
- ✅ R1 S1.2 THEN 两者 tags 按 slug 升序、详情 images 按 sortOrder 升序、不回显 id/sortOrder | `B/guides/GuidesService.java:161-173,346-351`；`BT/contract/ResponseShapeWhitelistTest.java:61-66`

### R2 城市筛选与排序
- ✅ R2 S2.1 WHEN 以任一 CityCode 调 `filterByCity` | `F/lib/spots.ts:134-136`
- ✅ R2 S2.1 THEN 返回项全等于该城市，长度 ≤ 输入，原数组不变 | `FT/spots.test.ts:98-108`
- ✅ R2 S2.2 WHEN 对相同 publishedAt 的两条 Spot 以 `publishedAt-desc` 排序 | `F/lib/spots.ts:139-147`
- ✅ R2 S2.2 THEN 按 slug 升序、重复调用序列确定 | `FT/spots.test.ts:119-131`
- ✅ R2 S2.3 WHEN 已滚动加载若干批后切城市或排序 | `F/components/SpotList.tsx:63-73`
- ✅ R2 S2.3 THEN 可见条目数回到首批 6，无旧条件残留（单一派生链+generation 复位；无 DOM 单测）| `F/components/SpotList.tsx:28-42,63-73,143-151`

### R3 卡片网格
- ✅ R3 S3.1 WHEN 在 `/spots` 渲染任一张卡片 | `F/components/SpotList.tsx:134-140`；`F/components/SpotCard.tsx:9-32`
- ✅ R3 S3.1 THEN DOM 含 `<img>` 封面、本地化城市、英文名、真实标签；无未映射 code/slug、无 `★` 评分角标 | `F/components/SpotCard.tsx:10-31`；`F/lib/copy/en.ts:351-383`（无 DOM 单测）
- ✅ R3 S3.2 WHEN 中文浏览器首次加载 `/spots` | `F/components/SpotList.tsx:25,34`
- ✅ R3 S3.2 THEN 首帧同为 FALLBACK(en)、挂载后升级 zh，无水合失配 | `F/lib/copy.ts:11-17`；`FT/copy.test.ts:6-18`（无浏览器水合测试）

### R4 无限滚动
- ✅ R4 S4.1 WHEN `ALL`+`publishedAt-desc` 连续触发加载下一批至末页 | `F/app/spots/page.tsx:16-28`；`F/components/SpotList.tsx:44-61,143-151`
- ✅ R4 S4.1 THEN 6→12→18→24→30→34，末批按钮与哨兵消失、显示终态、哨兵幂等 | `F/lib/spots.ts:132`；`FT/spots.test.ts:133-141`
- ✅ R4 S4.2 WHEN 已加载 12 条后切结果不足一批城市 | `F/components/SpotList.tsx:63-67`
- ✅ R4 S4.2 THEN 可见条目等于该城市真实数、直接终态、无旧条目残留 | `F/components/SpotList.tsx:40-42,63-73,143-151`（无 DOM 单测）

### R5 详情页路由 / R6 图片轮播
- ✅ R5 S5.1 WHEN 访问 `/spots/the-forbidden-city` | `F/app/spots/[id]/page.tsx:18-33`（路由段 `[id]` 与 `[slug]` URL 行为等价）
- ✅ R5 S5.1 THEN 200 含中英文名、城市标签、开放时间、门票、地址、description；两列布局、无示例数据与评分 | `F/app/spots/[id]/detail.module.css:94-102,211-216,267-276`
- ✅ R5 S5.2 WHEN 访问 `/spots/does-not-exist` | `F/app/spots/[id]/page.tsx:18-32`
- ✅ R5 S5.2 THEN Next 404，不渲染空详情卡片 | `F/app/spots/[id]/page.tsx:21-23,32`
- ✅ R6 S6.1 WHEN 3 张图上从索引 0 点上一张、从索引 2 点下一张 | `F/components/SpotGallery.tsx:18-21,28-36,44-66`
- ✅ R6 S6.1 THEN 落到 2 与 0；`stepGalleryIndex(0,3,-1)===2`、`stepGalleryIndex(2,3,1)===0` | `F/lib/spots.ts:162-165`；`FT/spots.test.ts:143-148`
- ✅ R6 S6.2 WHEN `images` 为空或仅 1 张 | `F/components/SpotGallery.tsx:15-16,39-43,44,68`
- ✅ R6 S6.2 THEN `stepGalleryIndex(0,0,1)===-1`，单图无箭头也无缩略图入口、主图占位 | `F/lib/spots.ts:162-165`；`FT/spot-detail.test.ts:6-35`

### R7 评论与收藏组件复用
- ✅ R7 S7.1 WHEN 已登录用户在 `/spots/{slug}` 收藏、发顶层评论、回复、删自己评论 | `F/components/SpotEngagement.tsx:26-29,57-59,65-86`；`FT/spot-api.test.ts:24-79`
- ✅ R7 S7.1 THEN 经 BFF 打 V22 端点持久化、刷新仍在；`spot_*` 触发、`post_*` 为 0（`track()` 现为 `console.debug` 骨架）| `F/lib/spotApi.ts:22-59`；`F/lib/track.ts:37-41`；`B/spotengagement/AttractionEngagementService.java:52-161`
- ✅ R7 S7.2 WHEN 不传 adapter 渲染三共享组件 | `F/components/BookmarkButton.tsx:21-37`；`F/components/CommentSection.tsx:29-47`
- ✅ R7 S7.2 THEN 仍调用真实 BFF 函数与 `track()`，与 `specs/community` R11 一致 | `F/lib/engagement.ts:251-285`；`FT/engagement.test.ts`

### R8 景点参与面后端
- ✅ R8 S8.1 WHEN 同一景点连发两次 POST /favorite 后 GET /engagement 再 DELETE | `B/spotengagement/AttractionEngagementController.java:58-87`
- ✅ R8 S8.1 THEN 201、200 `{alreadyFavorited:true}`、1 行、favoriteCount=1；DELETE 204 后归零 | `B/spotengagement/AttractionEngagementService.java:52-92`；`BT/spotengagement/AttractionFavoriteTest.java:33-63`
- ✅ R8 S8.2 WHEN 发顶层评论与回复、分页读、作者 DELETE 顶层 | `B/spotengagement/AttractionEngagementController.java:89-129`
- ✅ R8 S8.2 THEN 顶层按 createdAt ASC,id ASC、回复按需、软删排除且回复仍可读 | `B/spotengagement/AttractionEngagementService.java:57-59,119-182`；`BT/spotengagement/AttractionCommentTest.java:32-79`
- ✅ R8 S8.3 WHEN 匿名发评论/收藏、非作者删评论、以 A 景点 slug 读 B 景点评论 id | `B/config/SecurityConfig.java:140-145`；`B/spotengagement/AttractionEngagementService.java:133-148`
- ✅ R8 S8.3 THEN 分别 401 `AUTH_REQUIRED`、403 `FORBIDDEN`、404 `COMMENT_NOT_FOUND`；未知/非 published 景点 404 `ATTRACTION_NOT_FOUND` | `B/spotengagement/AttractionEngagementService.java:42-50,133-148,168-170,231-237`；`BT/spotengagement/AttractionCommentTest.java:127-152`（同景点软删父体回复仍 200；跨景点发评论仍 400 `VALIDATION_FAILED`）
- ✅ R9 S9.1 WHEN 匿名经 BFF 读三面或匿名/缺写门头写收藏 | `F/app/api/bff/attractions/[slug]/engagement/route.ts:8-10`；`F/server/bff.ts:170-203`
- ✅ R9 S9.1 THEN 三读 200；匿名写 401 `AUTH_REQUIRED` 零上游；缺头 403 `BFF_CLIENT_REQUIRED` | `FT/engagement-bff.test.ts:263-301`
- ✅ R9 S9.2 WHEN 运行 `OpenApiContractSnapshotTest` 与 `ResponseShapeWhitelistTest` | `BT/contract/OpenApiContractSnapshotTest.java:48-75`
- ✅ R9 S9.2 THEN 新端点显式申报成功码与 4xx，既有 `/api/v1/attractions*` 仅增 `tags` 无删除 | `BT/contract/ResponseShapeWhitelistTest.java:61-66,503-571`

### R10 公开排行榜端点
- ✅ R10 S10.1 WHEN 匿名依次请求 `type=heat|rating|bookmark`（top=10），dev 已跑 V23/V24 或测试自种 | `B/spotranking/SpotRankingController.java:38-52`；`B/resources/db/migration/V23__attraction_rating.sql:5-7`；`B/resources/db/seed/V24__seed_attraction_ratings.sql:5-39`
- ✅ R10 S10.1 THEN 均 200、行恰八键含 coverUrl/cityCode、metricType 依次为 views7d/rating/favoriteCount、rank 连续、非 published 不出现 | `B/spotranking/SpotRankingService.java:32-55,75-119`；`BT/spotranking/SpotRankingTest.java:39-115`
- ✅ R10 S10.2 WHEN 请求 `type=cold`、`top=0|21|abc`、`?type=heat&foo=1`，或 0 收藏库请求 `type=bookmark` | `B/spotranking/SpotRankingController.java:43-49`；`B/spotranking/SpotRankingService.java:75-88`
- ✅ R10 S10.2 THEN 前四种 400 `VALIDATION_FAILED`/`UNKNOWN_FIELD`，收藏榜 200 `items:[]` | `BT/spotranking/SpotRankingTest.java:90-97,117-141`

### R11 `/spots/ranking` 页面
- ✅ R11 S11.1 WHEN 访问 `/spots/ranking?type=heat` 并点「高分」「收藏」Tab 再点第 1 行 | `F/app/spots/ranking/page.tsx:22-37`；`F/components/SpotRankingTabs.tsx:43-54,65`
- ✅ R11 S11.1 THEN URL 依次变 `?type=rating`、`?type=bookmark`，RSC 以对应 type 取数；每行含排名/封面/名称/城市/指标；前三金银铜；点击跳 `/spots/{slug}` | `F/lib/spotRanking.ts:44-59`；`F/app/spots/ranking/ranking.module.css:144-156,179-188,252-261`；`FT/spot-ranking.test.ts:30-81`
- ✅ R11 S11.2 WHEN 中文浏览器首次加载 `/spots/ranking`，或 0 收藏库切「收藏」Tab | `F/components/SpotRankingTabs.tsx:25-27`；`F/app/spots/ranking/page.tsx:22-32`
- ✅ R11 S11.2 THEN 首帧 FALLBACK(en)、挂载后 zh，无失配；空榜显示空态、异常显示不可用提示 | `F/components/SpotRankingTabs.tsx:26-27,38-40,57-58`；`F/lib/copy.ts:11-17`

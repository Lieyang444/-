# Capability: bff-credentials — BFF 凭据与后端凭据策略（已生效行为）

> 合流自 archive/2026-12-24-revise-stack-nextjs（tasks §3.2/3.3/3.4/3.6）；
> 「浏览器 JS 全程不可见 token」「at 失效静默刷新（单飞）」两条由 archive/2026-12-27-harden-token-relay-and-status-declaration 整块替换（令牌边界改成 fail-closed）。
> 测试锚点：frontend/tests/bff.test.ts（契约 30 例，其中本 change 新增 7 例）+ backend CredentialPolicy*Test（9 例）。
> 契约背景：docs/architecture.md §4。

## Requirements

### Requirement: 浏览器 JS 全程不可见 token
BFF（`/api/bff/auth/*`）SHALL 把后端 JSON 中的 `accessToken`/`refreshToken` 剥离出响应体，改写为 HttpOnly Cookie：`at`（Max-Age=900，Path=/api/bff）与 `rt`（Max-Age=2592000，Path=/api/bff/auth），均 `HttpOnly; SameSite=Lax`，生产加 `Secure`。

剥离 SHALL 按**任意深度**定位并删除这两个键，SHALL NOT 假设它们位于响应体顶层——"令牌不在响应里"必须是**构造保证的不变量**，不是对后端当前位置的约定。提取与剥离 SHALL 只有一个实现处（与静默刷新共用），SHALL NOT 在 `tokenIssue` 与刷新两处各写一份。

对声明了 `tokenIssue` 的路由，上游 **2xx** 时 SHALL 按摘到的令牌数三分：两枚都在（任意深度）→ 落双 Cookie 并透出去除令牌键后的体；两枚都不在 → 原样透出不落 Cookie（`EMAIL_VERIFICATION_REQUIRED=true` 时注册 201 不含 token 键是 `specs/auth` S12.7 规定的合法成功，SHALL NOT 被当作失败）；只有一枚、或体不是可解析的 JSON 对象 → 契约错位，SHALL 返回 502 `UPSTREAM_SHAPE_MISMATCH`、SHALL NOT 透出该体、SHALL NOT 落任何 Cookie 并 SHALL 清空双 Cookie。上游非 2xx 时 SHALL 维持原样透传，但透传前 SHALL 同样执行剥离。

#### Scenario: 登录成功签发
- **WHEN** 登录成功（上游返回双 token）
- **THEN** BFF 响应体无 accessToken/refreshToken，Set-Cookie 恰两条且属性逐项匹配

#### Scenario: 登录失败不写凭据
- **WHEN** 上游返回 401 INVALID_CREDENTIALS
- **THEN** 封套原样透传且响应不含任何 Set-Cookie

#### Scenario: 令牌换层不外泄
- **WHEN** 上游对 login 返回 200 且双令牌嵌在下一层（如 `data.accessToken`），而 BFF 未同步改动
- **THEN** 双 Cookie 照常落位，且透给浏览器的体在**任何深度**都不含 `accessToken`/`refreshToken` 两个键（递归键扫描，非字符串值也一并删除）

#### Scenario: 半个会话不是会话
- **WHEN** 上游对 `tokenIssue` 路由返回 2xx 但只摘到一枚令牌，或体无法解析为 JSON 对象
- **THEN** 返回 502 且 `code` 为 `UPSTREAM_SHAPE_MISMATCH`；响应体不含上游内容、无任何令牌字符串；无签发 Cookie 且既有 `at`/`rt` 被清为 `Max-Age=0`

#### Scenario: 注册待验证仍照常放行
- **WHEN** `EMAIL_VERIFICATION_REQUIRED=true`，上游对 register 返回 201 且两个 token 键整个缺席
- **THEN** 状态与体原样透传（201），零 `Set-Cookie`，SHALL NOT 返回 502

### Requirement: BFF 到后端只走 Header 凭据
BFF SHALL 将 `at` 转为 `Authorization: Bearer` 打后端，并恒带 `x-bff-client: 1`；浏览器侧 Cookie 头（含 `at`/`rt` 本体与任何其他 Cookie）SHALL NOT 出现在上游请求中。

#### Scenario: 转发请求头集合
- **WHEN** BFF 转发了携带浏览器 Cookie 的登录请求
- **THEN** 上游请求含 x-bff-client: 1 且无 cookie 头

### Requirement: at 失效静默刷新（单飞）
遇上游 401 且有 `rt` 时，BFF SHALL 用 `rt` 调 `POST /api/v1/auth/refresh` 并轮换双 Cookie 后**重放一次**原请求；同一 `rt` 的并发刷新 SHALL 合并为恰一次上游调用；刷新失败（含 REFRESH_REUSED）SHALL 透传错误码并清空双 Cookie。

刷新成功（上游 2xx）时，双令牌 SHALL 由与 `tokenIssue` 同一份提取实现取得（任意深度）。上游 2xx 但未同时摘到两枚——半个都没有、只有一枚、或体不是可解析的 JSON 对象——属**上游契约错位**，SHALL NOT 被报告成 401 `TOKEN_INVALID`（那等于把发布事故伪装成用户会话过期，用户被踢下线并重登也修不好）：SHALL 返回 502 且 `code` 为 `UPSTREAM_SHAPE_MISMATCH`，并 SHALL 清空双 Cookie。清空 Cookie 的条件 SHALL NOT 继续只挂在 `status === 401` 上。

#### Scenario: 过期 at 自动续期
- **WHEN** 上游对 at 返回 401 且持有 rt
- **THEN** BFF 完成 refresh（1 次）+ 重放（1 次），客户端拿到重放结果且收到新双 Cookie

#### Scenario: refresh 被后端判重放
- **WHEN** 上游对 refresh 返回 401 REFRESH_REUSED
- **THEN** 响应透传 REFRESH_REUSED 且双 Cookie 被清空（Max-Age=0）

#### Scenario: 刷新成功体形状错位出 502 而非会话过期
- **WHEN** 上游对 refresh 返回 200 但**只摘到一枚**令牌，或体无法解析为 JSON 对象（含非 JSON），或递归搜索越限
- **THEN** 客户端收到 502 且 `code` 为 `UPSTREAM_SHAPE_MISMATCH`（**不是** 401 `TOKEN_INVALID`），双 Cookie 被清为 `Max-Age=0`，前端登录态文案 SHALL NOT 被引导成"请重新登录"
- **AND** 若错位发生在 `/api/bff/auth/refresh` 之外的静默刷新路径，SHALL NOT 重放原请求

#### Scenario: 刷新侧同样按任意深度提取（挪层不是错位）
- **WHEN** 上游对 refresh 返回 200 且双令牌齐全但嵌在下一层（如 `data.accessToken`）
- **THEN** 这**不是**契约错位：两枚都摘得到即照常轮换双 Cookie 并重放原请求（重放用的 SHALL 是新 `at`）
- **AND** 该提取 SHALL 与 `tokenIssue` 走同一份实现——两处各写一份时，"后端挪一层"就会一边能用一边失效

### Requirement: BFF 写门
BFF 的写路由（register/login/refresh/logout 及后续所有写通道）SHALL 要求请求头 `x-bff-client: 1`，缺失时 SHALL 直接返回 403 `BFF_CLIENT_REQUIRED` 且不打后端。浏览器侧唯一 fetch 封装（`frontend/src/lib/api.ts`）SHALL 对一切非安全方法（POST/PUT/PATCH/DELETE）恒带该头——**判定按方法，不按 body 是否存在**；写请求失败 SHALL NOT 被调用方当作成功。

#### Scenario: 跨站表单伪造写请求
- **WHEN** POST /api/bff/auth/login 未携带 x-bff-client 头
- **THEN** 403 BFF_CLIENT_REQUIRED，上游零调用

#### Scenario: 无 body 的写请求同样要过门（客户端侧）
- **WHEN** 前端发起无 body 的 POST（`logout` 正是这个形状）
- **THEN** `apiFetch` 仍带 `x-bff-client: 1`，请求过写门并落到真正清双 Cookie 的分支；登出失败时挂件 SHALL 回读会话而不是把界面切成未登录
- **AND** 实测反例（add-auth-pages WT-AUTH-08 抓到）：头按 body 挂载时该请求得 403、Cookie 未清，`/api/bff/auth/me` 仍返回 200，而挂件已显示"未登录"——假登出

### Requirement: 错误语义透传
BFF SHALL 原样透传上游状态码、错误封套与 `content-type`/`x-trace-id`/`retry-after` 头；上游网络不可达时 SHALL 返回 502 `UPSTREAM_UNREACHABLE`。

#### Scenario: 限流透传
- **WHEN** 上游返回 429 且带 Retry-After: 30
- **THEN** 客户端收到 429 + Retry-After: 30 + 原封套

### Requirement: SSE 透传不缓冲
`/api/bff/ask` 等 SSE 通道 SHALL 以流透传上游 body（不聚合不分块），响应头含 `cache-control: no-cache, no-transform` 与 `x-accel-buffering: no`；客户端断链 SHALL 传播 abort 到上游；流总时长预算 300s。

#### Scenario: 两帧流式响应
- **WHEN** 上游按 chunk 依次发出 meta 与 delta 帧
- **THEN** 客户端 BFF 响应为同源同序两帧，头部含 no-transform 与 x-accel-buffering: no

### Requirement: logout 无条件终结会话
logout 路由 SHALL 无论上游结果一律清空双 Cookie 并返回 204；`at` 已死而 `rt` 存活时 SHALL 改用 `rt` 作 Bearer 重试上游（保证后端族吊销可达）。

#### Scenario: 过期 at 下登出
- **WHEN** 携带死 at + 活 rt 调用 logout
- **THEN** 上游收到 Bearer rt 的调用，客户端收到 204 与双清 Cookie

### Requirement: 后端拒收 Cookie 形态凭据
后端 SHALL 在 Spring Security 链之前（order -150）对 `/api/v1/**` 上一切携带非空 `Cookie` 头的请求返回 401 `AUTH_REQUIRED`（不判别 Cookie 内容，fail-closed；含 permitAll 端点）。

#### Scenario: 带 Cookie 打健康检查
- **WHEN** GET /api/v1/health 携带任意 Cookie 头
- **THEN** 401 且 body 为 AUTH_REQUIRED 封套

### Requirement: 后端 x-bff-client 校验开关
`app.require-bff-client`（env `REQUIRE_BFF_CLIENT`，基线默认 false；`application-prod.yml` 置 true——
生产形态默认开启）开启后，`/api/v1/**` 的 POST/PUT/PATCH/DELETE SHALL 要求 `x-bff-client: 1`，缺失返回 403 `BFF_CLIENT_REQUIRED`；安全方法不受影响；Cookie 拒收规则优先于写门。

#### Scenario: 开关开启后的裸写
- **WHEN** REQUIRE_BFF_CLIENT=true 且 POST /api/v1/** 无 x-bff-client 头
- **THEN** 403 BFF_CLIENT_REQUIRED

#### Scenario: BFF 流量不受开关影响
- **WHEN** 开关开启且写请求经 BFF 转发
- **THEN** 请求携带 x-bff-client: 1 过门，落入正常认证判定

#### Scenario: prod 形态默认开启
- **WHEN** 以 `prod` profile 启动且未显式设置 `REQUIRE_BFF_CLIENT`
- **THEN** 写门生效（裸写 403）——生产护栏不依赖"别忘了设环境变量"

### Requirement: CORS 默认关闭
后端 CORS SHALL 默认整段关闭；仅当显式配置 `app.cors-allowed-origin`（本地直连 :8090 联调）时注册白名单，且不开启 credentials 模式（Cookie 已被拒）。

#### Scenario: 默认配置无 CORS 头
- **WHEN** 未设置 CORS_ALLOWED_ORIGIN 时发起跨源预检
- **THEN** 响应不含 Access-Control-Allow-* 头

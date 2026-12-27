# Spec Delta: bff-credentials

> 两个 Requirement 整块替换（与 `specs/bff-credentials/spec.md` 同名）。原条文的两条 Scenario 原文保留。

## MODIFIED Requirements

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

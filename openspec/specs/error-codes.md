# error-codes.md — 全站错误码登记表（归档时汇入，architecture.md §3.4）

> 只登记**已生效**（代码已实现并可返回）的 code；spec 里声明但未实现的登记在所属 change，归档时移入本表。

| Code | HTTP | 产生方 | 语义 | 来源 change |
|---|---|---|---|---|
| `AUTH_REQUIRED` | 401 | 后端认证入口点；后端 Cookie 拒收过滤器；BFF（缺凭据/刷新失败/透传） | 未认证或凭据不可用，需登录 | add-project-scaffold（后端）/ revise-stack-nextjs（BFF+过滤器） |
| `BFF_CLIENT_REQUIRED` | 403 | BFF 写门；后端写门开关（REQUIRE_BFF_CLIENT=true 时） | 写请求缺 `x-bff-client: 1`（疑似非客户端发起） | revise-stack-nextjs |
| `UPSTREAM_UNREACHABLE` | 502 | BFF | 后端进程不可达（网络/宕机） | revise-stack-nextjs |
| `EMAIL_TAKEN` | 409 | 后端 register | 规范化后 email 已存在（S1.2；fieldErrors.field=email） | add-account-profile |
| `INVALID_CREDENTIALS` | 401 | 后端 login | 凭据错误；email 不存在与密码错两路径响应体字节一致（S2.2） | add-account-profile |
| `TOKEN_INVALID` | 401 | 后端 refresh | token 类型错配或 rt 过期（S3.3/S3.4） | add-account-profile |
| `REFRESH_REUSED` | 401 | 后端 refresh；BFF（透传） | rt 重放/已吊销，触发族吊销（S3.2/S3.5） | add-account-profile |
| `VALIDATION_FAILED` | 400 | 后端各写入口 | 字段业务校验失败，fieldErrors 指明字段（S1.3/S1.4/S6.4/S6.5/S6.6） | add-account-profile |
| `MALFORMED_REQUEST` | 400 | 后端全局异常处理 | body 非合法 JSON 封套 | add-account-profile |
| `UNKNOWN_FIELD` | 400 | 后端全局字段白名单 | body 含未登记字段（全局契约，S1.5/S6.7） | add-account-profile |
| `RATE_LIMITED` | 429 | 后端限流器（注册 IP/登录 email/已认证读写桶） | 超限，附 `Retry-After`（S1.6/S2.4/R7） | add-account-profile |
| `METHOD_NOT_ALLOWED` | 405 | 后端路由 | 方法不提供（如 trip-profile 禁 PUT） | add-account-profile |
| `NOT_FOUND` | 404 | 后端路由 | 路由不存在 | add-account-profile |

> `fieldErrors[].code` 附加码：`CITY_UNKNOWN`（400 `VALIDATION_FAILED` 内，trip-profile cityCode 不在白名单/cities，S6.4）。

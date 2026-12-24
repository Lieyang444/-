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
| `RATE_LIMITED` | 429 | 后端限流器（注册 IP/登录 email/已认证读写桶/home 匿名聚合 IP 60/min） | 超限，附 `Retry-After`（S1.6/S2.4/R7；home S1.4） | add-account-profile / add-home-feed |
| `METHOD_NOT_ALLOWED` | 405 | 后端路由 | 方法不提供（如 trip-profile 禁 PUT） | add-account-profile |
| `NOT_FOUND` | 404 | 后端路由 | 路由不存在 | add-account-profile |
| `FORBIDDEN` | 403 | 后端 AdminGateInterceptor | JWT 有效但 sub ∉ `ADMIN_USER_IDS`（空白名单=全员 403 安全默认，S5.1） | add-attraction-guides |
| `ATTRACTION_NOT_FOUND` | 404 | 后端公开读 | slug 不存在与 draft/offline 字节一致（S2.2/S2.5 防探测） | add-attraction-guides |
| `CARD_NOT_FOUND` | 404 | 后端公开读 | 场景卡未发布/不存在/非法 slug 字节一致（S3.1） | add-attraction-guides |
| `INVALID_CURSOR` | 400 | 后端列表游标 | cursor 篡改/跨条件复用/过期（S1.5；复用 todo spec 3.4 定义） | add-attraction-guides |
| `SLUG_TAKEN` | 409 | 后端 admin 创建 | slug 表内 UNIQUE 冲突（S5.2，admin 看真话） | add-attraction-guides |
| `GUIDE_STATE_CONFLICT` | 409 | 后端 admin 状态机 | 非法迁移（9 组合矩阵）或 guide 1:1 冲突（S5.3/S5.4，三资源共用） | add-attraction-guides |
| `PUBLISH_GATE_FAILED` | 400 | 后端发布闸门 | 缺 bodyMd/外链<1 或非 https/核验日期未来（S5.5+fieldErrors） | add-attraction-guides |
| `PAYLOAD_TOO_LARGE` | 413 | 后端体积闸 | admin JSON body >64KB（依赖 Content-Length，chunked 缺口登记 MVP 接受）；recommend-slots PATCH 取 8KB UTF-8 字节闸（S7.2） | add-attraction-guides / add-home-feed |
| `POST_NOT_FOUND` | 404 | 后端公开读 | 帖子不存在/offline/非法 id 三态响应字节一致（S5.2 防探测） | add-home-feed |

> `fieldErrors[].code` 附加码：`CITY_UNKNOWN`（trip-profile cityCode 与 attractions 列表筛选共用）、`TAG_UNKNOWN`（列表筛选 tag 不存在）、`INVALID_GEO`（lat/lng 越界）——均在 400 `VALIDATION_FAILED` 内；`TARGET_NOT_FOUND`/`TARGET_NOT_PUBLISHED`（recommend-slots PATCH 目标校验，field=`items[i].targetId`，add-home-feed S2.3）。

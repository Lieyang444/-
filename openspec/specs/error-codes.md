# error-codes.md — 全站错误码登记表（归档时汇入，architecture.md §3.4）

> 只登记**已生效**（代码已实现并可返回）的 code；spec 里声明但未实现的登记在所属 change，归档时移入本表。

| Code | HTTP | 产生方 | 语义 | 来源 change |
|---|---|---|---|---|
| `AUTH_REQUIRED` | 401 | 后端认证入口点；后端 Cookie 拒收过滤器；BFF（缺凭据/刷新失败/透传） | 未认证或凭据不可用，需登录 | add-project-scaffold（后端）/ revise-stack-nextjs（BFF+过滤器） |
| `BFF_CLIENT_REQUIRED` | 403 | BFF 写门；后端写门开关（REQUIRE_BFF_CLIENT=true 时） | 写请求缺 `x-bff-client: 1`（疑似非客户端发起） | revise-stack-nextjs |
| `UPSTREAM_UNREACHABLE` | 502 | BFF | 后端进程不可达（网络/宕机） | revise-stack-nextjs |

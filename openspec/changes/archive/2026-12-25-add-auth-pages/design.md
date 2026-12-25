# Design: add-auth-pages

## 实现期更正：会话裁决只能在客户端，不能在 RSC

提案原文写的是「会话与页面的相互裁决 SHALL 在服务端（RSC）完成」。落地时实测推翻了这条，
而且推翻它的是**已归档的安全契约**，不是实现偷懒：

```
# 活体取证（2026-12-25，:3000 BFF，注册响应的 Set-Cookie）
set-cookie: at=<jwt>; Path=/api/bff;       Max-Age=900;     SameSite=Lax; HttpOnly
set-cookie: rt=<jwt>; Path=/api/bff/auth;  Max-Age=2592000; SameSite=Lax; HttpOnly

# 同一 Cookie jar 分别打两类路由，看浏览器实际送出的请求头
> GET /api/bff/auth/me HTTP/1.1
> Cookie: rt=<jwt>; at=<jwt>          ← 送
> GET /profile HTTP/1.1
                                    ← 连 Cookie: 头都没有（Path 不匹配，一条都不送）
```

`Path` 收窄到 `/api/bff*` 是 `revise-stack-nextjs` 有意为之的防线（凭据只在打到 BFF 时才出门，
配合 `SameSite=Lax` + 写门 `x-bff-client` 构成 CSRF 双保险），登记在 `specs/bff-credentials`。
**因此页面路由（`/login`·`/register`·`/profile`）在服务端永远看不到会话**，
`await headers()).get("cookie")` 拿到的是空，服务端会话判定无论怎么写都只会恒返回"匿名"
（实现期一度落地的 `src/server/session.ts` 与其测试已随之删除，代码里不留第二条假判定路径）。

要把这件事做成真·服务端 307，只有一条路：**放宽 `at`/`rt` 的 `Path`**。这是安全契约变更
（凭据出门面变大），必须另立 change 改 `specs/bff-credentials` 并重做 CSRF 三方对照，
不在本 change 里夹带。已登记为后续项。

### 顺带堵掉的一个坑：RSC 里"顺手刷新"会烧毁真实会话

即便将来 Cookie 可见，也**不能**在 RSC 里用 `rt` 去刷新——Next 只允许 Server Action / Route Handler
写 Set-Cookie，Server Component 里 `cookies().set()` 直接抛错。刷出来的新 `at`/`rt` 无处落盘，
而 `POST /refresh` 是一次性轮换（`specs/auth` S3.1：成功即吊销旧 jti）：浏览器手上仍是那份已作废的
旧 `rt`，下次 `me` 到达 BFF 时拿旧 `rt` 再刷 → 命中 S3.2「重放即族吊销」→
该用户整条 refresh 家族被吊销，**好好的人被踢下线且必须重输密码**。

一个"少看一次登录页"的服务端优化，代价是随机烧毁真实会话。这条约束在放宽 Path 之后依然成立，
所以写在这里而不是删掉。

### 现行裁决：客户端经 BFF 结算（唯一能落 Cookie 的通道）

| 场景 | 实现 | 落点 |
|---|---|---|
| 已登录访问 `/login`·`/register` | 页面把 `resumeTo=合法 next` 交给 `AuthForm`，挂载即 `fetchMe()`；命中会话 → `router.replace(resumeTo)` | `components/AuthForm.tsx` |
| 提交成功 | `redirectTo`（服务端已 `safeNext` 收敛）→ `router.replace` | 同上 |
| 未登录访问 `/profile` | `ProfileForm` 的 `fetchMe()` 拿到 null → `router.replace("/login?next=/profile")` | `components/ProfileForm.tsx` |
| 首屏表单 | `/login`·`/register` 的 `<form>` 与输入框由**服务端渲染进 HTML**（不依赖会话，SSR 成立） | `app/login`·`app/register` |

要点：

- **判定与刷新同一条路**：`fetchMe()` 打 `/api/bff/auth/me`，`at` 死则 BFF 单飞刷新并落双 Cookie
  —— 会话结算与凭据轮换不会分叉，也就不可能触发 S3.2。
- 代价是诚实的：已登录者打开 `/login` 会先看到表单再被 `replace` 走（一次 `me` 往返）。
  这是"不烧毁会话 + 不放宽凭据出门面"两个约束下的最小代价，不是遗漏。
- **上游不可达绝不当成匿名**：`fetchMe()` 抛错（非 401）时 `ProfileForm` 走既有 catch，不做跳转——
  后端抖一下不该把有会话的人弹向登录页。
- `next` 白名单仍在**服务端**收敛（`safeNext` 在 page 里跑，早于任何跳转），
  open-redirect 防线不因为跳转改到客户端而变松：客户端只可能拿到已收敛过的值。

## 为什么不删浮层

`AuthModal` 有三个挂载点（`AccountWidget`、`HeroCta`、`AskPanel`）。Hero CTA 与 `/ask` 的产品语义是
"不打断当前页面就能登录，成功后带着上下文继续"（`specs/home` S6.2 已归档），换成路由页会丢掉这个衔接。
所以本次**只收敛实现**：表单/提交/错误码/埋点搬进 `AuthForm` 一份，浮层与页面都渲染它（S10.6），
入口形态两种、提交逻辑一份。这样也不会有"改了页面忘了浮层"的漂移。

## 为什么不引入 middleware 做全局鉴权

`middleware` 跑在 Edge runtime，拿不到 `BACKEND_API_BASE` 那条 Node-only 出口（`server/backend.ts` 铁律：
地址只存在于 server runtime），要做校验就得把后端地址或 JWT 公钥推进 Edge —— 等于新增一条密钥面。
而本次的裁决**本来就做不了服务端判定**（见首节：Cookie `Path` 收窄后页面路由收不到凭据），
middleware 同样看不到会话，放宽 `Path` 之前它在架构上无从校验。等受保护页面成规模、
且 `Path` 问题单独立项解决后，再讨论 Edge 侧校验的密钥形态。

## `safeNext` 的边界

`?next=` 是页面新增的唯一一个"由用户输入决定重定向目标"的口子，因此它是 open redirect 的唯一面。
判定见 `src/lib/next.ts`：必须以 `/` 开头、第二字符非 `/` 与 `\`、不含控制字符、长度 ≤2048。
两处刻意的取舍：

- `/foo?x=//evil.com` **放行**：首个 `/` 已把它锚成路径，query 里的 `//` 不会被解析成主机；
  对 query 做二次扫描只会误伤站内深链。
- 控制字符整段拒绝：值会进 `router.replace` 与 RSC payload，CR/LF/NUL 混进去就是解析歧义与
  头注入的组合面，不值冒险。

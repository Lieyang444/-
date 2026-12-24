# 前后端分离架构（项目级架构约定）

> 状态：已批准（2026-12-24，用户确认按本方案实施前后端分离）。本文是所有 change 的继承约定；变更本文须开 change 走 OpenSpec 流程。
> 继承 `openspec/project.md` 全局约定 A1–A6，本文只补充"分离与通信"维度的决策。

## 0. 决策一览

| 决策点 | 结论 | 一句话理由 |
|---|---|---|
| 仓库形态 | 单仓双包：`src/backend` + `src/frontend` | 单人+AI 协作要求仓库自解释；独立的是**构建与部署**，不是仓库 |
| 通信风格 | RESTful（HTTP/JSON），**不用 GraphQL** | 资源边界清晰、缓存/安全语义成熟、错误封装已定型；模块数量撑不起 GraphQL 的收益 |
| API 版本 | 路径前缀 `/api/v1` | 破坏性变更才升 `/api/v2`，加字段不算 |
| 前端形态 | Vite + React + TypeScript，PWA（静态托管） | 部署为纯静态产物，与后端解耦最彻底；内容型页面 SEO 需求出现时再评估 SSR 框架 |
| 后端 | Spring Boot + Spring Security + JWT（A3），端口 **8090** | 避开本机已占用的 8080/8081 |
| 跨域策略 | dev 用 Vite proxy，prod 反代同源，**CORS 仅作为联调兜底白名单存在** | 生产同源最稳，CORS 面越小越好 |
| Token 存放 | access 只存内存；refresh 存 HttpOnly Cookie（`Path=/api/v1/auth`） | XSS 拿不走 refresh；断线恢复靠启动时静默 refresh |

## 1. 职责边界

| 职责 | 前端 | 后端 |
|---|---|---|
| UI 渲染、路由、手势/离线（SW）、PWA manifest | ✅ 全责 | ❌ |
| 文案与 i18n（A1：en 主 / zh 辅助，按 `code` 查字典） | ✅ 全责 | ❌（只输出稳定 `code`） |
| 表单即时校验（体验层） | ✅ | ❌ |
| **权威校验与业务规则** | ❌ 不信任前端 | ✅ 全责（重复校验一切输入） |
| 鉴权：token 签发/轮换、角色与归属判定 | 携带令牌、处理 401 流程 | ✅ 权威判定（JWT + 归属检查） |
| 数据归属与隔离（如 userId 从 JWT 派生） | ❌ | ✅ |
| 持久化、迁移、索引、事务 | ❌ | ✅ |
| 内容审核（A4）、埋点聚合 | 触发 `track()`、送审前端配合 | ✅ 服务端兜底 |
| 限流/配额 | 退避处理 429 | ✅ 计数与拒绝 |

**灰带裁决规则**：任何"前端也校验、后端也校验"的重复，只做**体验性前置**（即时红字），
服务端校验永远独立完整；客户端逻辑只依赖 `code` 与状态码，**永不依赖 `message` 文本**（A1）。

## 2. 目录结构

```
my-first-project/
├── openspec/                  # 规格（接口契约的 source of truth 在这里）
├── src/
│   ├── backend/               # Spring Boot（Maven）
│   │   ├── pom.xml
│   │   ├── src/main/java/com/example/app/
│   │   │   ├── common/        # ApiException、错误码、统一错误体、traceId
│   │   │   ├── config/        # SecurityConfig、CORS、Jackson（驼峰/UTC）
│   │   │   ├── auth/          # A3：注册/登录/refresh 轮换
│   │   │   └── <module>/      # 每个模块一个包：api/ service/ repo/（如 todo/）
│   │   ├── src/main/resources/{application.yml, db/migration/}
│   │   └── src/test/java/     # 单测 + 接口测试（对照 spec Scenario）
│   └── frontend/              # Vite + React + TS（PWA）
│       ├── package.json
│       ├── src/
│       │   ├── api/           # fetch 封装（401→refresh→重放）+ 每端点 typed 契约
│       │   ├── copy/          # A1 字典：{en.ts, zh.ts}，key=code/界面文案 key
│       │   ├── track/         # A5：track(event, props) + 事件白名单
│       │   ├── components/    # 展示组件（无业务）
│       │   ├── routes/        # 页面级组件（移动优先断点）
│       │   ├── lib/           # auth 状态、SW 注册等
│       │   └── mocks/         # MSW handlers——按 openspec 契约手写/生成，后端未就绪时前端独立开发
│       ├── public/            # manifest.webmanifest、sw.js、icons
│       └── tests/             # vitest 单测；e2e 见 scripts
├── scripts/                   # check.sh（两包各自 lint+test+build 的聚合入口）
└── deploy/                    # 部署资产（随部署 change 落地）：nginx.conf、Dockerfile、compose
```

边界纪律：`src/frontend` 不引 Java，`src/backend` 不引 npm 包；两包唯一共享物是
**openspec 契约文本**（人工同步 TS interface ↔ Java DTO，量小不上 codegen，列入评审清单）。

## 3. 接口约定（RESTful）

### 3.1 URL 与方法

- 前缀 `/api/v1`；资源用复数名词：`/api/v1/todos`、`/api/v1/todos/{id}`。
- 动作即方法：`GET` 列表/详情、`POST` 创建、`PATCH` 部分更新、`PUT` 全量替换（本期不用）、`DELETE` 删除。
- 非资源型端点用动作名词：`/api/v1/auth/login`、`/api/v1/ask`。
- 幂等性：`GET/DELETE` 必须幂等；`PATCH` 靠 `version` 乐观锁收敛；`POST` 默认不幂等（防重发是前端职责，见 todo spec 非目标）。

### 3.2 状态码语义（服务端强制）

| 码 | 用途 |
|---|---|
| 200/201/204 | 成功；201 带资源，204 空体 |
| 400 | 请求本身不合法（`VALIDATION_FAILED / MALFORMED_REQUEST / UNKNOWN_FIELD / …`） |
| 401 | 未认证（`AUTH_REQUIRED`）——前端触发 refresh |
| 403 | 已认证但禁止（本期仅管理端 `FORBIDDEN`）；**资源归属不符不用 403，用 404**（防探测） |
| 404 | 资源不存在（含"存在但非本人"） |
| 409 | 状态冲突（`VERSION_CONFLICT / QUOTA_EXCEEDED / 邮箱已注册`） |
| 413 / 429 | 请求体超限 / 限流（429 必带 `Retry-After`） |
| 5xx | 服务端错误，仅 `{code:"INTERNAL", message固定文案, traceId}` |

### 3.3 数据交互格式

- `Content-Type: application/json;charset=utf-8`；字段**驼峰**（全局约定）；未知字段服务端**拒绝**（400）而非忽略。
- 时间：ISO 8601 UTC 含毫秒（`2026-12-24T08:30:00.000Z`）；前端展示层再本地化。
- 分页：游标制 `{items, nextCursor}`（cursor = HMAC 签名 + userId 绑定 + 短时效，见 todo spec 3.4）；不用 offset 深分页。
- 列表不返回 `total`（MVP 无进度条需求，避免 COUNT 开销）。
- 兼容性纪律：加字段=兼容（客户端必须忽略不认识的字段）；**删字段/改名/改语义=破坏性**，必须升 `/api/v2` 并先在 spec 里登记迁移期。

### 3.4 错误处理约定

错误体全站唯一形状（见 project.md 接口约定）：

```json
{ "code": "VALIDATION_FAILED", "message": "english fallback",
  "fieldErrors": [ { "field": "title", "message": "…" } ], "traceId": "…" }
```

**前端统一处理管线**（fetch 封装内实现，页面层不得各自 catch 散落处理）：

```
响应非 2xx
 ├─ 401 且未重试过 → POST /auth/refresh（单飞锁）→ 成功则重放原请求；失败→清态跳登录
 ├─ 429            → 读 Retry-After，指数退避重试（写操作最多 1 次）
 ├─ 400 VALIDATION_FAILED → 按 fieldErrors 的 field 就地标红（文案 = copy[code+field] || copy[code]）
 ├─ 409 VERSION_CONFLICT  → 弹冲突面板：展示 current 快照，用户选"用我的/用服务器的"
 ├─ 404/403/409 其他       → 全局错误条，copy[code] 取文案
 └─ 5xx/网络断开           → 断网:SW 缓存兜底（读）+ "稍后重试"（写）；5xx:显示 traceId 供报障
```

错误码登记表：每个 change 在 spec 里声明新增 code，归档时汇入 `openspec/specs/error-codes.md`（首个归档 change 时创建）。

## 4. 跨域与鉴权

### 4.1 三环境矩阵

| 环境 | 前端 | 后端 | 跨域方案 |
|---|---|---|---|
| dev | Vite dev server :5173（MSW 可关） | :8090 | `server.proxy: /api → :8090`，**同源，无 CORS** |
| 本地联调（关 proxy） | :5173 直连 :8090 | :8090 | CORS 白名单 `http://localhost:5173` + `allowCredentials`，仅 dev profile 开启 |
| 生产 | 静态产物（CDN/静态托管） | 容器 :8090 | **同源**：nginx `location /api` 反代 → 生产配置 CORS 关闭 |

CORS 白名单只存在于 dev profile；`OPTIONS` 预检放行并缓存 1h。生产若出现 CORS 需求 = 架构违规，先改本文。

### 4.2 鉴权流（A3 落地）

- 存储：accessToken（短 TTL，15min）**只存 JS 内存**——XSS 也带不走持久凭据；refreshToken（30d）存
  `HttpOnly; SameSite=Lax; Secure(prod); Path=/api/v1/auth` Cookie，前端 JS 不可读。
- 刷新：一次性 jti 轮换 + 重放即整族吊销（沿用已验证方案）；`POST /api/v1/auth/refresh` 是唯一接受该 Cookie 的端点。
- 页面重载：内存 access 丢失 → bootstrap 时单飞调 refresh → 拿新 access 再水合 UI（期间骨架屏）。
- 登出：吊销该用户全部 refresh 族 + Set-Cookie 清 `rt`。
- 游客：仅 `permitAll` 的公开 GET（内容类模块）可匿名；私有模块（todo）不在 permitAll 名单，一律 401。
- CSRF：写操作全部走 `Authorization: Bearer`（非 Cookie 自动携带），Cookie 只用于 refresh 且 Path 锁死、SameSite=Lax → 不引入 CSRF token。

## 5. 开发 / 构建 / 部署流程

### 5.1 各自流程

```
前端：npm run dev    → :5173（MSW mock 后端契约，可独立开发）
      npm run lint / typecheck / test  → vitest
      npm run build  → dist/（纯静态：HTML/JS/SW/manifest）
后端：mvn spring-boot:run → :8090（IDEA/CLI 均可，不依赖前端）
      mvn test       → JUnit + 接口测试（对照 spec Scenario 命名）
      mvn package    → 可执行 jar → Docker 镜像
聚合：scripts/check.sh = 两包各自的 lint+test+build 串跑（目录未建则跳过，渐进纳入）
      scripts/dev.sh = 同时起两包（backend:run + frontend:dev），Ctrl-C 同停
```

### 5.2 独立发布与契约保障

| 维度 | 前端 | 后端 |
|---|---|---|
| 产物 | `dist/` 静态文件 | jar / 镜像 |
| 部署 | 静态托管/CDN，秒级原子替换 | 容器滚动重启 |
| 回滚 | 换回上一版静态目录 | 回滚镜像 tag |
| 发布顺序 | **后端先发**（新端点先可用），前端后发 | 后端必须向后兼容当前线上前端一整个版本 |
| 契约测试 | mocks/handlers 与 api/ typed 定义同源自 spec | 接口测试断言 code/字段/状态码，与 spec Scenario 一一对应 |
| 漂移防线 | code review 清单固定项：`spec ↔ TS interface ↔ Java DTO` 三方对照 | 同左 |

依赖版本锁定：前端 lockfile 提交；后端 `pom.xml` 固定版本 + `mvn dependency:tree` 进评审。

## 6. 环境变量（唯一登记处 = harness/env.md，此处为契约值）

| 变量 | 侧 | 说明 |
|---|---|---|
| `SERVER_PORT=8090` | 后端 | |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | 后端 | 本地默认 MySQL 8.4 :3306，凭据只进 `.env`（不入库） |
| `JWT_SECRET` | 后端 | ≥256bit；本地占位值仅限 dev profile |
| `CORS_ALLOWED_ORIGIN` | 后端 | 仅 dev profile 生效 |
| `VITE_API_BASE` | 前端 | dev 留空走 proxy；生产同源留空 |

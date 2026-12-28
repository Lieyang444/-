# 前后端分离架构（项目级架构约定）

> 状态：v2 已批准（v1：2026-12-24 前后端分离方案；v2：同日经 `revise-stack-nextjs` 修订——
> 用户指定技术栈 Next.js SSR+PWA + Spring Boot + MySQL + Spring AI，前端改 SSR、鉴权改 BFF/Cookie、全环境零 CORS）。
> 本文是所有 change 的继承约定；变更本文须开 change 走 OpenSpec 流程。
> 继承 `openspec/project.md` 全局约定 A1–A6，本文只补充"分离与通信"维度的决策。

## 0. 决策一览

| 决策点 | 结论 | 一句话理由 |
|---|---|---|
| 仓库形态 | 单仓双包：`backend/` + `frontend/`（根级；2026-12-24 自 `src/` 下提升） | 单人+AI 协作要求仓库自解释；独立的是**构建与部署**，不是仓库 |
| 通信风格 | RESTful（HTTP/JSON），**不用 GraphQL** | 资源边界清晰、缓存/安全语义成熟、错误封装已定型；模块数量撑不起 GraphQL 的收益 |
| API 版本 | 路径前缀 `/api/v1` | 破坏性变更才升 `/api/v2`，加字段不算 |
| 前端形态 | **Next.js（App Router + TS）SSR + ISR + PWA**，本机端口 **3000** | 攻略/场景卡/首页是公开内容页：SEO 与移动端 LCP ≤ 2.5s 需要服务端渲染；PWA 壳层保离线（v2 修订） |
| 后端 | Spring Boot + Security + JWT，端口 **8090**（仅内网监听）；RAG 为自研 OpenAI 兼容 HTTP 客户端（嵌入 `embed/OpenAiEmbeddingClient`、对话 `qa/OpenAiLlmChatClient`） | 避开 8080/8081；向量与业务同库——`doc_embeddings.embedding` 为 JSON 列、相似度在应用层 cosine，不引新中间件也不引新依赖（2026-12-25 校准：未用 MySQL 原生 VECTOR，亦未引 Spring AI；证据 `V3__content.sql`、`RagSearchService`、`VectorSearchBenchmarkTest` P95<50ms，见 `openspec/drafts/attraction-guides/spec.md` D5） |
| 通信拓扑 | 浏览器只与 Next 同源通信；Next 双角色：RSC 服务端取数 + **BFF**（`/api/bff/*`）；后端仅内网 | token 不进浏览器 JS；SSE/写操作统一收口；公网入口唯一 |
| 跨域策略 | **三环境零 CORS**；CORS 白名单仅保留为后端自测直连的可选 dev-profile 开关 | 同源在"浏览器只找 Next" topology 下天然成立 |
| Token 存放 | accessToken/refreshToken 均由 BFF 写 **HttpOnly Cookie**（`Path=/api/bff` 与 `/api/bff/auth`）；BFF 转 `Authorization: Bearer` | SSR 服务端必须可读凭据，"access 只存内存"不再可行；后端拒收 Cookie 凭据 → CSRF 面归零 |

## 1. 职责边界

| 职责 | 前端 | 后端 |
|---|---|---|
| UI 渲染、路由、手势/离线（SW）、PWA manifest | ✅ 全责 | ❌ |
| 公开内容的服务端渲染与取数缓存（RSC/ISR） | ✅ Next 服务端全责（缓存策略见 §5.1） | 只提供可缓存的公开 GET |
| 文案与 i18n（A1：en 主 / zh 辅助，按 `code` 查字典） | ✅ 全责 | ❌（只输出稳定 `code`） |
| 表单即时校验（体验层） | ✅ | ❌ |
| **权威校验与业务规则** | ❌ 不信任前端 | ✅ 全责（重复校验一切输入） |
| 鉴权：token 签发/轮换、角色与归属判定 | BFF 转发凭据、处理 401 流程 | ✅ 权威判定（JWT + 归属检查；只认 Header） |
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
├── backend/                   # Spring Boot（Maven，根级包）
│   ├── pom.xml
│   ├── src/main/java/com/myfirstproject/backend/
│   │   ├── common/        # ApiException、错误码、统一错误体、traceId
│   │   ├── config/        # SecurityConfig、Jackson（驼峰/UTC）
│   │   ├── auth/          # A3：注册/登录/refresh 轮换
│   │   ├── embed/         # 自研 OpenAI 兼容嵌入客户端（无 Spring AI 依赖）
│   │   ├── qa/            # RAG 管道、SSE、审核前置、自研对话客户端
│   │   └── <module>/      # 每个模块一个包：api/ service/ repo/
│   ├── src/main/resources/{application.yml, db/migration/}
│   └── src/test/java/     # 单测 + 接口测试（对照 spec Scenario）
├── frontend/                # Next.js（App Router + TS；SSR/ISR + PWA；:3000）
│   ├── package.json / next.config.ts（output: standalone）
│   ├── src/
│   │   ├── app/           # 路由与 RSC：page/layout；app/api/bff/ = BFF route handler
│   │   ├── server/        # 服务端取数封装（BACKEND_API_BASE 直连）+ ISR 缓存策略
│   │   ├── components/    # 展示组件（无业务）
│   │   ├── lib/           # A1 copy 字典 / A5 track / cookie、格式化工具
│   │   └── mocks/         # MSW（node interceptor）——后端未就绪时 RSC 取数替身
│   ├── public/            # manifest.webmanifest、sw.js、icons
│   └── tests/             # vitest 单测；e2e 见 scripts
├── scripts/                   # check.sh（两包各自 lint+test+build 的聚合入口）
└── deploy/                    # 部署资产（随部署 change 落地）：nginx.conf、Dockerfile、compose
```

边界纪律：`frontend/` 不引 Java，`backend/` 不引 npm 包；两包唯一共享物是
**openspec 契约文本**（人工同步 TS interface ↔ Java DTO，量小不上 codegen，列入评审清单）。
后端地址只存在于 Next **server runtime**（`BACKEND_API_BASE`），**禁止以任何 `NEXT_PUBLIC_*` 注入浏览器包**。

## 3. 接口约定（RESTful）

### 3.1 URL 与方法

- 前缀 `/api/v1`；资源用复数名词：`/api/v1/todos`、`/api/v1/todos/{id}`。
- 动作即方法：`GET` 列表/详情、`POST` 创建、`PATCH` 部分更新、`PUT` 全量替换（本期不用）、`DELETE` 删除。
- 非资源型端点用动作名词：`/api/v1/auth/login`、`/api/v1/ask`。
- 浏览器可见的对外路径一律 `/api/bff/*`（Next route handler），BFF 与 `/api/v1` 一一对应，不加业务逻辑。
- **后端接口面的机器可读形 = `GET /v3/api-docs`（OpenAPI 3，另有 `.yaml` 与 `/swagger-ui.html`）**，由 controller 自动导出；**BFF 不在文档内**（`/api/bff/*` 是 `bff.ts` 路由表的薄壳，形状归 `specs/bff-credentials`，出第二份文档就是第二个会漂移的事实源）。文档描述的是**后端**调用形状：凭据是 `Authorization: Bearer`（后端拒收 Cookie），写端点需 `x-bff-client: 1`。契约由 `contract/OpenApiContractSnapshotTest` 快照守整体面、`ResponseShapeWhitelistTest` 键集守响应字段——见 `specs/api-contract`。
- 幂等性：`GET/DELETE` 必须幂等；`PATCH` 靠 `version` 乐观锁收敛；`POST` 默认不幂等（防重发是前端职责，见 todo spec 非目标）。

### 3.2 状态码语义（服务端强制）

| 码 | 用途 |
|---|---|
| 200/201/204 | 成功；201 带资源，204 空体 |
| 400 | 请求本身不合法（`VALIDATION_FAILED / MALFORMED_REQUEST / UNKNOWN_FIELD / …`） |
| 401 | 未认证（`AUTH_REQUIRED`）——BFF 触发 refresh；`deleted` 账户沿用所在端点既有 401 码同形防探测，不泄露注销事实（auth R9） |
| 403 | 已认证但禁止（管理端 `FORBIDDEN`；auth `email_unverified` → `EMAIL_UNVERIFIED`）；**资源归属不符不用 403，用 404**（防探测） |
| 404 | 资源不存在（含"存在但非本人"） |
| 409 | 状态冲突（`VERSION_CONFLICT / QUOTA_EXCEEDED / 邮箱已注册`） |
| 413 / 429 | 请求体超限 / 限流（429 必带 `Retry-After`） |
| 423 | 账户锁定（auth `locked` → `ACCOUNT_LOCKED`，认证与受保护访问暂不可用） |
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

**统一处理管线**（客户端 fetch 封装 + BFF 内实现，页面层不得各自 catch 散落处理）：

```
响应非 2xx
 ├─ 401 且未重试过 → BFF 静默 refresh（单飞锁）→ 成功则重放原请求；失败→清 Cookie 回登录
 ├─ 403/423         → auth 状态闸门（EMAIL_UNVERIFIED / ACCOUNT_LOCKED）：按 code 显示本地文案，不触发 refresh 重放
 ├─ 429            → 读 Retry-After，指数退避重试（写操作最多 1 次）
 ├─ 400 VALIDATION_FAILED → 按 fieldErrors 的 field 就地标红（文案 = copy[code+field] || copy[code]）
 ├─ 409 VERSION_CONFLICT  → 弹冲突面板：展示 current 快照，用户选"用我的/用服务器的"
 ├─ 404/409 其他          → 全局错误条，copy[code] 取文案
 ├─ 5xx/网络断开           → 断网:SW 缓存兜底（读）+ "稍后重试"（写）；5xx:显示 traceId 供报障
 └─ SSE 流式失败           → 服务端把错误编成流内 event: error（同错误封套）；
                              流断不自动重试提问（防重复计费/重复落库），已收内容保留 + 手动重试按钮
```

错误码登记表：每个 change 在 spec 里声明新增 code，归档时汇入 `openspec/specs/error-codes.md`（首个归档 change 时创建）。

## 4. 跨域与鉴权（v2 重写）

### 4.1 三环境矩阵（全零 CORS）

| 环境 | 浏览器面对 | Next 服务端 | 后端 | 跨域方案 |
|---|---|---|---|---|
| dev | Next dev :3000（同源，含 `/api/bff/*`） | 直连 `BACKEND_API_BASE=:8090` | :8090 | 浏览器→Next 天然同源；服务端对服务端无 CORS 概念 → **零 CORS** |
| 本地直连联调（curl/接口测试工具打 :8090） | —（不经浏览器） | — | :8090 | CORS 白名单仅此时按需开 dev-profile；默认关闭 |
| 生产 | nginx → Next 容器（唯一公网入口，`/api/bff/*` 也在 Next） | 内网直连后端 | 容器**仅内网** | 后端不暴露公网 → **零 CORS**；生产配置里 CORS 相关代码路径整段关闭 |

SSE 经 Next route handler 透传时的响应头契约：`Content-Type: text/event-stream`、
`Cache-Control: no-cache`、`X-Accel-Buffering: no`；handler 内不聚合不分块，断链必须向上游 abort。

### 4.2 鉴权流（A3 落地，v2）

- **token 签发**：register/login 由 BFF 转发后端；后端在 **JSON body** 返回 `{accessToken, refreshToken}`，
  由 BFF 写 Cookie 并从 BFF 响应体中**剥离**后返回前端——浏览器 JS 全程接触不到任何 token。
- **存储**：`at`（access，15min，`HttpOnly; SameSite=Lax; Path=/api/bff; Secure(prod)`）；
  `rt`（refresh，30d，`HttpOnly; SameSite=Lax; Path=/api/bff/auth; Secure(prod)`）。
- **转发**：BFF 读 `at` → `Authorization: Bearer` 打后端；`at` 缺失/过期 → 单飞调
  `POST /api/v1/auth/refresh`（`rt` 由 BFF 转 Header 携带）→ 轮换双 Cookie 后重放原请求。
- **轮换与吊销**：一次性 jti 轮换 + 重放即整族吊销（沿用已验证方案）；登出=吊销该用户全部 refresh 族 + 清双 Cookie。
- **SSR 再水合**：RSC 直接读 `at` 渲染已登录态；过期触发 BFF 静默刷新（骨架屏期间完成）。
- **游客**：公开 GET（首页/攻略/场景卡）由 RSC 匿名直连后端 `permitAll` 端点；需登录操作（提问/写）在 BFF 缺 `at`/`rt` 时直接 401 `AUTH_REQUIRED`，客户端弹登录。
- **CSRF 结论**：后端**只接受 Header 凭据，收到 Cookie 形态凭据一律 401**，浏览器的自动携带能力对后端失效 →
  经典 CSRF 面归零，不引入 CSRF token。BFF 写端点另要求自有客户端注入的自定义头 `x-bff-client: 1`
  （跨站简单请求无法携带自定义头，跨站 fetch 需预检而被同源策略拒），双保险。

## 5. 开发 / 构建 / 部署流程

### 5.1 各自流程

```
前端：npm run dev    → :3000（RSC 取数可走 MSW node interceptor，后端未起也能独立开发）
      npm run lint / typecheck / test  → vitest（lib/copy + route handler 单测）
      npm run build  → .next/standalone 产物（node 运行时）+ static + public
后端：mvn spring-boot:run → :8090（IDEA/CLI 均可，不依赖前端）
      mvn test       → JUnit + 接口测试（对照 spec Scenario 命名）
      mvn package    → 可执行 jar → Docker 镜像
聚合：scripts/check.sh = 两包各自的 lint+test+build 串跑（目录未建则跳过，渐进纳入）
      scripts/dev.sh = 同时起两包（backend:run + frontend:dev），Ctrl-C 同停
```

### 5.2 独立发布与契约保障

| 维度 | 前端 | 后端 |
|---|---|---|
| 产物 | `.next/standalone` node 构建（镜像） | jar / 镜像 |
| 部署 | nginx → Next 容器（唯一公网入口） | 容器仅内网，随 Next 的 BFF 契约被访问 |
| 回滚 | 回滚镜像 tag | 回滚镜像 tag |
| 发布顺序 | **后端先发**（新端点先可用），前端后发 | 后端必须向后兼容当前线上前端一整个版本 |
| 契约测试 | mocks/handlers 与 typed 定义同源自 spec | 接口测试断言 code/字段/状态码，与 spec Scenario 一一对应；另有 OpenAPI 快照守接口面（`specs/api-contract`） |
| 漂移防线 | code review 清单固定项：`spec ↔ TS interface ↔ Java DTO` 三方对照 | 同左 |

依赖版本锁定：前端 lockfile 提交；后端 `pom.xml` 固定版本 + `mvn dependency:tree` 进评审。

## 6. 环境变量（唯一登记处 = harness/env.md，此处为契约值）

| 变量 | 侧 | 说明 |
|---|---|---|
| `SERVER_PORT=8090` | 后端 | 仅内网监听，生产不对公网暴露 |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | 后端 | 本地默认 MySQL 8.4 :3306，凭据只进 `.env`（不入库） |
| `JWT_SECRET` | 后端 | ≥256bit；本地占位值仅限 dev profile |
| `CORS_ALLOWED_ORIGIN` | 后端 | 默认关闭；仅本地直连 :8090 自测时按需开 dev-profile |
| `SPRINGDOC_ENABLED` | 后端 | OpenAPI 文档与 Swagger UI 总开关，默认 `true`；**生产置 `false`** → 三条文档路径 404（不透露存在），业务端点不受影响（`specs/api-contract` R4） |
| `AI_CHAT_*` / `AI_EMBED_*` / `AI_VISION_*` / `AI_MODERATION_*`（各 `_MODEL`/`_BASE_URL`/`_API_KEY`） | 后端 | 自研 OpenAI 兼容 HTTP 客户端接入（未引 Spring AI），按端点前缀分组可指向不同供应商；同前缀 MODEL+BASE_URL 齐备=已配置，API_KEY 可空；行为契约在 `specs/qa/spec.md`。**`AI_EMBED_*` 缺失即 RAG 索引静默空转**（expand-rag-knowledge-base 缺口①）。旧文档里的 `AI_BASE_URL`/`AI_API_KEY`/`MODERATION_*` 是失配名，已废 |
| `BACKEND_API_BASE` | 前端（server runtime） | Next→后端内网地址；禁止 `NEXT_PUBLIC_` 前缀 |
| `PORT=3000` | 前端 | Next 监听端口（2026-12-24 起切回 3000，实测空闲；历史上曾因 3000/3001 被占迁 3002） |

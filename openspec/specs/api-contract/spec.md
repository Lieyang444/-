# Capability: api-contract — 后端接口面的机器可读形与契约守卫（已生效行为）

> 合流自 archive/2026-12-25-add-openapi-contract（tasks §0–§4）。
> 测试锚点：backend `contract/` 四个类共 18 例 —— `OpenApiContractSnapshotTest`（2，快照 + 差集 + 更新开关）、
> `OpenApiContractTest`（9，形状如实性）、`OpenApiDisabledTest`（2，开关与写门独立）、
> `ResponseShapeWhitelistTest`（5，响应字段精确键集）。快照 = `backend/src/test/resources/openapi/contract.snapshot.json`
> （当前 34 paths / 41 operations）。
> 契约背景：docs/architecture.md §3.1（接口面登记）与 §4（凭据/写门）。实现锚点：`config/OpenApiConfig.java`、
> `config/SecurityConfig.PERMIT_ALL`、`application.yml` 的 `springdoc` 与 `app.openapi` 段。

## Requirements

### Requirement: R1 后端 SHALL 以 OpenAPI 3 暴露自身接口面
后端 SHALL 在运行时生成并暴露 OpenAPI 3 描述：`GET /v3/api-docs`（JSON）与 `GET /v3/api-docs.yaml`（YAML），并 SHALL 提供可交互的 Swagger UI 页面。描述 SHALL 由 controller 层自动导出（端点、方法、路径与查询参数、请求体与响应体 schema、Bean Validation 约束），SHALL NOT 靠手写第二份接口清单维护。`info` 与 `servers` SHALL 由配置给出，SHALL NOT 硬编码主机名或端口。

这三条路径 SHALL 在鉴权链上匿名可达（早于 `anyRequest().authenticated()`），因为文档描述的是接口形状而非数据；关闭开关时它们按 R4 消失。文档端点 SHALL NOT 参与 `/api/v1/**` 的凭据与写门判定（其路径前缀不同），也 SHALL NOT 占用任何业务限流桶。

#### Scenario: S1.1 文档端点匿名可读且与实现同源
- **WHEN** 无任何凭据请求 `GET /v3/api-docs`
- **THEN** 返回 200 且 `content-type` 为 JSON；`paths` 覆盖既有全部 `@RestController` 端点（auth / profile / guides / admin / home / posts / qa / health），每个端点带请求体或响应体 schema
- **AND** 请求 `GET /v3/api-docs.yaml` 返回同一描述的 YAML 形；`/swagger-ui.html` 返回可渲染页面且指向 `/v3/api-docs`

#### Scenario: S1.2 新增端点自动进入描述，无需第二处登记
- **WHEN** 新增一个 controller 端点而不改任何文档配置或清单
- **THEN** `/v3/api-docs` 的 `paths` 里出现该端点；除 R3 快照差集外，无需在别处登记（不存在第二份接口清单）

### Requirement: R2 文档 SHALL 如实描述后端自身的凭据、写门与流式形状
文档 SHALL 描述**后端**的调用形状，SHALL NOT 把 BFF 的形状写成后端的：

- **安全方案**：SHALL 声明 HTTP bearer（JWT）方案，并 SHALL NOT 声明任何 cookie/apiKey 会话方案——后端在 `/api/v1/**` 上拒收 `Cookie`（`CredentialPolicyFilter`），`at`/`rt` 的 Cookie 语义只属于 BFF（`specs/bff-credentials`）。
- **写门**：`/api/v1/**` 的写方法（POST/PUT/PATCH/DELETE）SHALL 在文档里声明必需请求头 `x-bff-client: 1`，并 SHALL 说明缺失时返回 403 `BFF_CLIENT_REQUIRED`。该声明 SHALL 是全局参数级，SHALL NOT 只写在某个端点的描述文字里——否则按文档调用**所有**写端点都会 403，看起来像后端故障。
- **流式**：`POST /api/v1/ask` 端点级 SHALL 同时列出 `text/event-stream` 与 `application/json` 两种 media type（controller 实况），但 **2xx 只 SHALL 列 `text/event-stream`**——handler 显式 `contentType(text/event-stream)`，`application/json` 只属于 SSE 开启前的失败分支（4xx 封套）。SSE 事件协议的事实源仍是 `specs/qa`，文档 SHALL 指向它而不是另立一份事件定义，也 SHALL NOT 把 handler 的 Java 返回类型名作为组件发布。
- **错误封套**：非 2xx 响应 SHALL 引用统一的封套 schema `{code, message, fieldErrors[]?, traceId?}`；`code` 的取值域以 `specs/error-codes.md` 为准，文档 SHALL NOT 内嵌一份会漂移的错误码副本。
- **JSON 形状如实**：凡 body 为 JSON 的请求/响应，其 media type SHALL 是 `application/json`（不是 `*/*`），schema SHALL NOT 被标成 `type: string`——后端有 12 个 handler 以 `@RequestBody String raw` 接收原文再自行解析，自动导出会得到"字符串"这一假陈述。此类 body SHALL 标为自由形态 JSON 对象并指向对应能力 spec（字段级契约的位置见 R3）。

#### Scenario: S2.1 按文档调用写端点不会被写门挡住
- **WHEN** 只看文档（不读源码）构造 `POST /api/v1/auth/login` 并带上文档声明要求的请求头
- **THEN** 请求通过写门进入业务逻辑（不因缺 `x-bff-client` 得 403 `BFF_CLIENT_REQUIRED`）
- **AND** 去掉该头重放则返回 403 `BFF_CLIENT_REQUIRED`，与文档描述一致

#### Scenario: S2.2 文档不宣称后端有 Cookie 会话
- **WHEN** 检查 `/v3/api-docs` 的 `components.securitySchemes`
- **THEN** 只有 bearer（JWT）方案，不存在 `type: apiKey/inCookie` 或 cookie 方案
- **AND** 用 `Cookie: at=<有效 token>` 而不带 `Authorization` 打受保护端点仍按 `specs/auth` 得 401——文档与实际一致，不引导用户走 Cookie 路线

#### Scenario: S2.3 流式端点不被误标为纯 JSON
- **WHEN** 查看 `paths["/api/v1/ask"].post.responses`
- **THEN** 200 响应的 content 键含 `text/event-stream`，且描述指向 `specs/qa` 的事件协议；错误分支的 `application/json` 仍挂统一封套

### Requirement: R3 契约 SHALL 由快照测试守住整体漂移
系统 SHALL 有一条随 `mvn test` 运行的契约测试：取 `/v3/api-docs`，**规范化**（丢弃 `servers` 与 `info.version` 等随环境/版本漂移的字段、按 key 稳定排序）后，与仓库内已提交快照逐字段比对。任一回退（`scripts/check.sh` 后端段）SHALL 连带失败，无需为该门新增门禁阶段。

比对失败 SHALL 报出**差集**（哪些 path/operation 新增或消失、哪些状态码或 schema 引用变化），而不是整篇文档的差异堆叠。快照 SHALL 只能通过显式开关重新生成（`-Dopenapi.snapshot.update=true`），SHALL NOT 依赖手工复制粘贴。**快照重新生成前 SHALL 人工核对新增内容是否属于 R8 响应白名单**——把未在白名单里的字段钉进快照，等于批准一次泄漏。

**本能力的门是分层的，措辞必须如实**：快照看得见端点/方法/路径与查询参数/状态码/凭据与写门声明/错误封套引用，因此它守**整体面**；它**看不见**响应字段——后端 41 个 handler 里 37 个返回 `Map<String, Object>`，springdoc 推不出字段级 schema，快照里那些响应只是 `type: object`。所以响应字段白名单（`specs/auth` R8）SHALL 由逐端点的**精确键集断言**（`containsExactly` 实际响应键）守住，SHALL NOT 声称由 OpenAPI 快照守住。

#### Scenario: S3.1 接口面漂移即红
- **WHEN** 新增或删除一个端点/方法/状态码声明，或改动凭据、写门参数、错误封套引用，而未更新快照
- **THEN** 契约测试失败并报出该 path/operation 为"新增"或"消失"；`scripts/check.sh` 后端段随之 FAIL
- **AND** 确认属预期变更后，用显式开关重生成快照并连同实现一起提交，测试转绿

#### Scenario: S3.2 环境差异不产生假红
- **WHEN** 在不同端口/不同 `info.version` 下运行契约测试
- **THEN** 测试仍绿（规范化已排除 `servers` 与版本字段）；`mvn test` 不因开发者本机 `SERVER_PORT` 不同而失败

#### Scenario: S3.3 响应多放一个字段即红——由键集测试守，不是快照
- **WHEN** 某端点在响应里多放一个字段（哪怕只是 `body.put("x", …)` 而非 DTO 字段）而未更新键集断言
- **THEN** 该端点的精确键集测试（`ResponseShapeWhitelistTest`）失败；`scripts/check.sh` 后端段随之 FAIL
- **AND** OpenAPI 快照对此**不报红**（归档前实测：给 `me` 加临时字段后快照测试仍绿）——这正是字段级门必须由键集测试承担的原因，而非文档缺失

### Requirement: R4 文档与 UI SHALL 可一键关闭且不透露存在
`SPRINGDOC_ENABLED`（默认 `true`）SHALL 同时控制文档端点与 Swagger UI。置为 `false` 时 `GET /v3/api-docs`、`/v3/api-docs.yaml`、`/swagger-ui.html` SHALL 返回 404，SHALL NOT 返回 401/403（不透露文档端点的存在），且 SHALL NOT 影响任何业务端点行为。该变量 SHALL 在 `.env.example` 与 `harness/env.md` 登记。

#### Scenario: S4.1 生产开关关闭后不暴露接口面
- **WHEN** 以 `SPRINGDOC_ENABLED=false` 启动后端并请求三条文档路径
- **THEN** 三者均 404；`GET /api/v1/health` 与任一受保护端点行为与开关无关（照旧 200 / 401）

#### Scenario: S4.2 关闭文档不改变鉴权与写门语义
- **WHEN** `SPRINGDOC_ENABLED=false` 时按 R2 的形状调用 `POST /api/v1/auth/login`
- **THEN** 带 `x-bff-client: 1` 正常进入业务逻辑，不带仍 403 `BFF_CLIENT_REQUIRED`——写门与文档开关互不影响

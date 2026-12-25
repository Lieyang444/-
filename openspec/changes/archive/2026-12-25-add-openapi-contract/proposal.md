# Proposal: add-openapi-contract

## Why（为什么现在做）

1. **接口契约目前没有机器可读形。** 后端已有 12 个 `@RestController`（auth / profile / guides / admin / home / posts / qa / health），契约只活在 Java 源码与 `specs/*` 的散文里。前端有两处**手写镜像**在跟着它跑：`frontend/src/server/bff.ts` 的路由登记表、`frontend/src/lib/api.ts` 的 `ApiErrorBody`。手写镜像的代价 2026-12-25 刚现过一次——`logout` 是**无 body 的 POST**，前端按"有没有 body"决定要不要带 `x-bff-client`，结果 403 挡在写门外却把 UI 切成未登录（假登出，`api.ts` 已修、`specs/bff-credentials` 补了场景）。"某个写端点是什么形状"这类知识只能靠人记住，就会再翻一次。
2. **R8「响应安全边界（DTO 白名单）」缺一道整体门。** 现在它由 `add-auth-security-and-status` 那批逐个 DTO 的单测守着——新增字段忘了加白名单，只有当有人**恰好**为那个 DTO 写了断言才会红。原设想用 OpenAPI 快照补这道门（schema 多一个属性就红）；**apply 取证否掉了这个设想**——本仓库 41 个 handler 里 37 个返回 `Map<String,Object>`，springdoc 推不出字段级 schema，快照根本看不见响应字段（见「实施期更正」）。字段级门改为逐端点精确键集断言，快照只守整体面。
3. **成本已经低到不值得再拖。** springdoc 对 Boot 4 是 3.x 线的**一个 starter 依赖**（springdoc.org 兼容矩阵：Boot 4.x ↔ springdoc 3.x，2.x 只到 Boot 3.x），零代码改动即可从既有 controller 出 `/v3/api-docs(.yaml)`；不需要新增 controller 注解也能得到完整**端点**清单（字段清单做不到，见上），注解只用来补"文档如实性"那几件必须写对的事。

## What Changes（改什么）

四节，对应新能力 `api-contract` 的 R1–R4。

**R1 文档生成与开关** — 加 `org.springdoc:springdoc-openapi-starter-webmvc-ui`（3.x，Boot 4 线）；开 `/v3/api-docs`、`/v3/api-docs.yaml`、`/swagger-ui.html`；`SecurityConfig` 对这三条路径 permitAll（现状 `.anyRequest().authenticated()` 在 `SecurityConfig.java:77`）；文档 info 与 `servers` 由配置给出，不硬编码主机。

**R2 文档如实性（本 change 的实质，其余都是接线）** — 三件写错比没文档更糟的事：
- (a) **后端写门要写进文档**：`CredentialPolicyFilter` 对 `/api/v1/**` 的写方法要求 `x-bff-client: 1`，缺失即 403 `BFF_CLIENT_REQUIRED`。文档不声明这个全局 header，照文档调用**所有**写端点都会 403，看起来像后端坏了。
- (b) **后端只认 `Authorization: Bearer`**：`/api/v1/**` 上一律拒收 Cookie（同一 filter）。文档 SHALL NOT 声明 cookie 安全方案——`at`/`rt` 的 Cookie 形状属于 BFF（`specs/bff-credentials`），写成后端的是第二个会漂移的事实源。
- (c) **`POST /api/v1/ask` 是 SSE**：controller 声明 `produces = {"text/event-stream", "application/json"}`（`qa/AskController.java:29`），两种 media type 都要出；事件协议仍以 `specs/qa` 为准，文档指一句即可。
外加把统一错误封套 `{code,message,fieldErrors[],traceId}`（`common/ApiException.java` + `GlobalExceptionHandler.java`）做成共享 schema 挂到各错误响应，错误码取值以 `specs/error-codes.md` 为准。

**R3 契约快照守卫** — `@SpringBootTest`（`RANDOM_PORT`，与本仓库既有接口测试同一基座；不用 MockMvc）取 `/v3/api-docs`，规范化（丢 `servers` 与 `info.version`、按 key 排序）后与已提交快照 `backend/src/test/resources/openapi/contract.snapshot.json` 比对；不一致时报出"多了/少了哪些 path、operation、状态码"的差集而不是整篇 JSON 对喷。快照更新只走显式开关（`-Dopenapi.snapshot.update=true`），不接受手工复制粘贴。该测试随 `mvn test` 落地，**`scripts/check.sh` 零改动**。

**R4 生产关闭** — `SPRINGDOC_ENABLED`（默认 `true`）一个开关同时关文档与 UI；关闭时两条路径 404（不是 401/403，不透露其存在）。`.env.example` 与 `harness/env.md` 登记该变量。

## 非目标（明确不做什么）

- **不生成 TS 客户端**（用户 2026-12-25 裁决未选该层）。登记为后续项：真有类型生成需求时，`lib/api.ts` 的手写镜像与 `bff.ts` 登记表可一并收敛。
- **不给 BFF 出文档**。`/api/bff/*` 是 `frontend/src/server/bff.ts` 路由表的薄壳，其形状归 `specs/bff-credentials`；再出第二份文档就是第二个会漂移的事实源。
- 不引入 knife4j / Scalar / 网关聚合，不做对外发布或版本化多分组。
- 不改任何端点行为、不动 DTO、不动错误码、不动限流与鉴权语义。

## 影响面

- `backend/pom.xml`：+1 依赖 `org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.1`（**需联网拉取**，本机 `~/.m2` 无 springdoc 缓存）
- `backend/src/main/resources/application.yml`：springdoc 段（开关、路径、排序）
- `backend/.../config/SecurityConfig.java`：三条路径 permitAll
- 新增 `backend/.../config/OpenApiConfig.java`：info + `bearerAccessJwt` 安全方案 + 全局 `x-bff-client` header 参数 + 封套共享 schema
- 新增 `backend/src/test/java/.../OpenApiContractTest.java` 与 `backend/src/test/resources/openapi/contract.snapshot.json`
- `.env.example`、`harness/env.md`、`docs/architecture.md` 登记
- `scripts/check.sh`：**零改动**
- 归档时新建能力 `openspec/specs/api-contract/spec.md`，`specs/README.md` 能力表加行

## 风险与前置取证（apply 第一步就做，不通就停手回报）

1. **兼容性只有文档证据，未在本机实测。** springdoc.org 明示 Boot 4.x ↔ springdoc 3.x、3.1.1 起提到 Boot 4.2 的 forwarded 属性，但"3.3.1 + Boot 4.2.1 + 本机 JDK"没跑过。前置取证＝`mvn -B dependency:resolve` 能拉到 → `mvn -q -B test` 全绿 → 起进程 `curl :8090/v3/api-docs` 拿到 JSON。任一失败即回报并换版本（3.2.0 / 3.0.3 为备选），不硬凑、不降标准。
2. **快照会把 R8 的漏洞钉成"契约"。** 首次生成后必须人工逐 schema 过一遍（重点 `me` / profile / users 相关响应）再提交；否则快照绿就等于"泄漏已被批准"。**审阅结果（3.2）**：`components.schemas` 只有 `ApiError` 与一个空的 `StreamingResponseBody`，响应体全是 `type: object`——快照没有钉住任何响应字段，因此不存在"钉进白名单外字段"的风险；该风险由 `ResponseShapeWhitelistTest` 的精确键集承接。
3. **SSE 事件体推不出 schema**：springdoc 对 `text/event-stream` 只能给粗粒度 schema，可接受；事件协议的事实源仍是 `specs/qa`，文档里指一句，不假装文档能替代它。
4. `@SpringBootTest` 段需本机 MySQL `:3306`（与既有接口测试同一前置，`check.sh` 后端段本来就要求），不新增环境要求。

## 实施期更正（apply 取证，2026-12-25）

- **本仓库的响应形状使"字段级契约"无法由文档承担**：清点 41 个 `@RestController` handler → 37 个返回 `Map<String,Object>`、12 个 `@RequestBody String raw`（仅 1 个 DTO）。springdoc 因此把 JSON 请求体推成 `type: string`（假陈述）、把响应推成 `type: object` + `additionalProperties`（看不见字段）。
- **实证**：给 `AuthController.me()` 临时塞一个字段 → `ResponseShapeWhitelistTest` 红、`OpenApiContractSnapshotTest` **绿**；临时字段已回滚。结论写进 R3/S3.3。
- **据此收口（用户 2026-12-25 裁决）**：`OpenApiConfig` 把 `*/*` 改成 `application/json`、把 string/binary 的 JSON body 改成自由形态 object 并指向对应能力 spec（不内嵌字段表）；字段白名单由逐端点 `containsExactly` 键集测试守；**不碰任何 handler 逻辑、不引入响应 DTO**（那是另一个 change 的体量）。
- 依赖已本机缓存，0.1 的前置取证可离线复跑（`mvn -o -B test`）。

## 批准

- [x] 用户已批准（2026-12-25）。批准后按 `tasks.md` 顺序执行，前置取证失败即回到本文件登记阻塞。

# Tasks: add-openapi-contract

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> **前置**：`add-auth-pages` 已归档（假登出的形状教训是本 change 的动因之一）。
> **本 change 只做后端 OpenAPI**：不给 BFF 出文档、不生成 TS 客户端（见 proposal 非目标）。

## 0. 前置取证（不通就停手回报，不硬凑）

- [x] 0.1 `cd backend && mvn -B dependency:resolve -Dincludes=org.springdoc: springdoc-openapi-starter-webmvc-ui`（或先加依赖再 `mvn -B -q test`）能拉到 springdoc 3.x；本机 `~/.m2` 原本无 springdoc 缓存，此步需联网 — 验证：`mvn -q -B test` 全绿（依赖树无 `NoSuchMethod`/`ClassNotFound`/自动配置冲突）；若 3.3.1 与 Boot 4.2.1 冲突，依次试 3.2.0 / 3.0.3 并在 proposal「风险」段登记实测定论与实际采用版本
  - **实测定论：springdoc 3.3.1 + Boot 4.2.1 + Java 25.0.5.1 无冲突，不退版本。** 加依赖后 `mvn -B test` → `Tests run: 203, Failures: 0, Errors: 0, Skipped: 5` + `BUILD SUCCESS`（自动配置无冲突、无 `NoSuchMethod`/`ClassNotFound`）。依赖现已本机缓存，复跑可离线：`mvn -o -B test`。
- [x] 0.2 起后端 `curl -s :8090/v3/api-docs` 与 `curl -s :8090/v3/api-docs.yaml` 均 200，`paths` 数与 12 个 controller 的端点数对得上 — 验证：把实测的 `paths` 计数写回本行（这是"自动导出未漏面"的基线）
  - **取证方式更正：没有重启后端进程**（用户此前取消了 `spring-boot:run`，本 change 未再擅自起服务）。改在测试 JVM 内取证（`@SpringBootTest(RANDOM_PORT)`，与既有 203 个接口测试同一基座）：`/v3/api-docs` 200 JSON、`/v3/api-docs.yaml` 200、`/swagger-ui.html` 可访问。
  - **基线：`paths=34`、`operations=41`**，与源码 41 个 `@*Mapping` 注解逐一对上（12 个 controller，不漏面）。该计数由 `OpenApiContractSnapshotTest` 每次运行时打印（`[openapi-contract] paths=34 operations=41`）。

## 1. R1 文档生成与开关接线

- [x] 1.1 `application.yml` 加 springdoc 段：开关取 `${SPRINGDOC_ENABLED:true}`、文档路径、UI 路径与 alpha 排序 — 验证：`curl :8090/v3/api-docs` 的 `info`/`servers` 来自配置而非硬编码 [no-test：配置项，由 4.1/5.1 的行为断言覆盖]
  - 已加 `springdoc.{api-docs,swagger-ui}` 段 + `app.openapi.{title,version,description,server-url}`（version 跟 `APP_VERSION`、server-url 跟 `SERVER_PORT`，不硬编码主机端口）。`OpenApiContractSnapshotTest#s3_2` 断言原文 `info.version` 与 `servers` 均非空（即配置确实写进了文档），且规范化后两者消失。
- [x] 1.2 `SecurityConfig` 对 `/v3/api-docs/**`、`/swagger-ui.html`、`/swagger-ui/**` permitAll（现 `.anyRequest().authenticated()` 在 `SecurityConfig.java:77`）；确认 `AdminGateInterceptor` 与 `CredentialPolicyFilter` 的路径范围不覆盖它们 — 验证：新增/扩充安全测试：匿名 `GET /v3/api-docs` → 200；匿名 `GET /api/v1/profile` 仍 401（放行没有外溢）
  - 匿名清单收敛成 `PERMIT_ALL` / `PERMIT_ALL_GET` 两个常量 + `isAnonymous(path, method)`，过滤链与 `OpenApiConfig` 共用同一份事实源（否则文档要么宣称 register 也要带 token，要么宣称受保护端点不用带）。坑：Ant 语义下 `/v3/api-docs` 与 `/v3/api-docs.yaml` **不被** `/v3/api-docs/**` 匹配，必须逐个列。
  - 放行未外溢：`OpenApiContractTest#s1_1_docsAreAnonymousReadableJsonAndYaml`（200 + content-type + YAML + UI）与 `#s1_1_docAllowlistDoesNotLeakToBusinessEndpoints`（匿名 `GET /api/v1/auth/me` 仍 401 `AUTH_REQUIRED`；实际断言用 `auth/me`，与 profile 同为 `anyRequest().authenticated()` 覆盖的受保护端点）。`CredentialPolicyFilter` 只作用于 `/api/v1` 前缀、`AdminGateInterceptor` 只拦 `/api/v1/admin/**`，均不覆盖文档路径；文档路径也不进任何限流桶（限流是逐 controller 调 `tryAcquire`）。
- [x] 1.3 新增 `config/OpenApiConfig.java`：`OpenAPI` bean（info、`servers` 由配置、`bearerAccessJwt` HTTP bearer 方案） — 验证：契约测试断言 `components.securitySchemes` 只含 bearer（S2.2 的"无 cookie 方案"这一半先红）
  - 已落地（红→绿）：`OpenApiContractTest#s2_2_onlyBearerSecuritySchemeNoCookie` —— 方案键必须是 `bearerAccessJwt`、`type=http`/`scheme=bearer`，且不存在 `apiKey`/`cookie` 键。

## 2. R2 文档如实性（实质内容，别当接线活）

- [x] 2.1 全局 `x-bff-client: 1` header 参数声明（作用于 `/api/v1/**` 全部写方法），描述写明缺失 → 403 `BFF_CLIENT_REQUIRED` — 验证：S2.1 两条（带头过门 / 去头 403）与文档声明的 required 标记同时成立
  - 文档侧：`OpenApiContractTest#s2_1_everyWriteOpDeclaresTheBffClientHeaderAsRequired` 遍历 41 个 operation 的全部写方法 → **23 个写 operation 全部带 `required: true` 的 `x-bff-client`**（"缺头"与"非 required"两个列表都为空）。声明为参数级、枚举 `_enum=["1"]`，描述同时写明生产 `REQUIRE_BFF_CLIENT=true` 缺失即 403、本地 dev 默认关闭这道门。
  - 行为侧（S2.1 两条实测）：`OpenApiDisabledTest#s4_2` 以生产口径（`app.require-bff-client=true`）验证 `POST /api/v1/auth/register` 不带头 403 `BFF_CLIENT_REQUIRED`、带头 201；既有 `CredentialPolicyWriteGateTest` 继续守 Cookie 优先于写门。
- [x] 2.2 `POST /api/v1/ask` 的 responses 同时出 `text/event-stream` 与 `application/json`，描述指向 `specs/qa` 的事件协议；不内嵌第二份事件定义 — 验证：S2.3
  - `AskController` 加 `@Operation`（描述指向 `openspec/specs/qa`，不复制事件字段表）。
  - **实现期更正（已回写 delta R2）**：端点级确实是两种 media type，但 springdoc 把它们都挂在 **200** 上，而 handler 显式 `contentType(text/event-stream)`——200 恒为 SSE，JSON 只属于 SSE 开启前的 4xx 封套。`OpenApiConfig.fixStreamingShape` 把 200 收成只有 `text/event-stream`（schema 为 string + 指向 specs/qa），并清掉随之成为孤儿的 `StreamingResponseBody` 组件（Java 返回类型名不进契约面）。测试 `#s2_3_askListsBothMediaTypesAndPointsAtTheQaSpec` 三条都钉住。
- [x] 2.3 统一错误封套 `{code,message,fieldErrors[]?,traceId?}` 做成共享 schema 并挂到各非 2xx 响应；`code` 取值域指 `specs/error-codes.md`，不复制错误码表 — 验证：抽查 3 个端点（401/400/429）的 response schema 均 `$ref` 到同一封套组件 [no-test：由 3.1 快照与抽查共同覆盖，避免为文档描述写脆断言]
  - `ApiError` 组件 + `forceEnvelopeOnErrors`（controller 自己声明的错误响应也改写过去）+ 按实况补齐分支（有 requestBody → 400；受保护或 login/refresh → 401；写方法 → 403；非 health → 429）。
  - 仍写了断言（比"抽查"更强）：`#s2_3_errorResponsesAllRefTheSharedEnvelope` 核 `me.get.401` / `login.post.400` / `attractions.get.429` 均 `$ref` 到 `#/components/schemas/ApiError`；`ApiError` 属性恰为 `{code,message,fieldErrors,traceId}`、`required=[code,message]`、`code` **无 enum 副本**且描述指向 `specs/error-codes.md`。
- [x] 2.4 反向核查：文档里不得出现 cookie 安全方案、不得出现 BFF 路径（`/api/bff/*`） — 验证：S2.2
  - `#s2_2_onlyBearerSecuritySchemeNoCookie` + `#s2_2_docsContainNoBffPaths`。快照全文再人工核一遍：无 `apiKey`/`password_hash`/`salt`/`verification_code`/`/api/bff`；字符串 "cookie" 只出现在两段中文描述里（bearer 方案描述 + `info.description` 的"后端拒收 Cookie"），不是安全方案键。
- [x] 2.5（实施期新增，用户裁决 A）JSON body 形状如实：`*/*` → `application/json`；12 个 `@RequestBody String raw` 导出的 `type: string` 假陈述改为 free-form JSON object + 指向对应能力 spec
  - `OpenApiConfig.correctWireShapes/fixJsonContent/freeFormJson`。不手抄字段清单（抄一份就是第二个事实源）。

## 3. R3 契约快照守卫

- [x] 3.1 新增 `OpenApiContractTest`（`@SpringBootTest` + MockMvc）：取 `/v3/api-docs` → 规范化（丢 `servers`/`info.version`、按 key 排序）→ 与 `src/test/resources/openapi/contract.snapshot.json` 比对；失败输出**差集**（新增/消失的 path 与 schema 属性），并提供 `-Dopenapi.snapshot.update=true` 重生成 — 验证：S3.2（换 `SERVER_PORT`/版本仍绿）；人为给某响应 DTO 加一个临时字段 → 测试红且报出该属性（S3.1，验证后回滚该字段）
  - 实际拆成两个类：`OpenApiContractSnapshotTest`（快照 + 差集 + 更新开关，不用 MockMvc，走仓库既有的 `RANDOM_PORT` 真实 HTTP 基座）与 `OpenApiContractTest`（形状如实性断言）。差集实测输出示例（本轮 SSE 校正时）：报出 5 处"新增/消失"的精确 JSON 路径，无整篇 JSON 对喷。
  - S3.2 绿：`#s3_2_environmentDependentFieldsAreNormalizedAway`（`servers`、`info.version` 规范化掉 → 换端口/版本不假红）。
  - **S3.1 语义实证否证了原设想（关键取证，已回写 delta R3/S3.3）**：给 `AuthController.me()` 临时加一个字段后 → `OpenApiContractSnapshotTest` **不红**（响应体只有 `type: object`，看不见字段），`ResponseShapeWhitelistTest#meExposesExactlyIdEmailCreatedAt` **红**。临时字段已回滚。原因：41 个 handler 里 37 个返 `Map<String,Object>`、12 个收 `@RequestBody String`，springdoc 推不出字段级 schema。字段级门因此由 `ResponseShapeWhitelistTest`（5 条 `containsExactly` 精确键集：register/login、refresh、me、trip-profile GET/PATCH、admin attractions item）承担，快照只守接口面。
- [x] 3.2 **首次快照人工审阅后才提交**：逐 schema 核对新增/存在字段是否都在 R8 响应白名单内，重点是 `me` / profile / users / admin 响应 — 验证：把审阅结论（核对了哪几个 schema、是否发现白名单外字段）写回本行 [no-test：人工审阅，但这是本 change 唯一防"把泄漏钉成契约"的关口，不可跳]
  - **审阅结论：未发现白名单外字段——因为快照根本没有把任何响应字段钉成契约。** 核对范围：`components.schemas`（校正后只剩 `ApiError{code,fieldErrors,message,traceId}`；原孤儿组件 `StreamingResponseBody` 为空、无字段、属实现细节噪音，已由 `pruneUnreferencedSchemas` 清掉）、`securitySchemes`（仅 `bearerAccessJwt{http,bearer,JWT}`）、每个 operation 的凭据与写门声明。
  - 凭据分布与 `SecurityConfig` 逐条对上：**30 个 operation 带 bearer，11 个匿名** = `GET health/attractions/attractions/{slug}/scene-cards/{slug}/tags/home/sections/posts/{id}` + `POST auth/register,login,refresh,logout`，与 `PERMIT_ALL` / `PERMIT_ALL_GET` 一一对应，无多放无漏放。快照现为 34 paths / 41 operations / 97KB。
  - 响应字段泄漏风险由 `ResponseShapeWhitelistTest` 承接（`me` 恰 `{id,email,createdAt}`、session 双层键集、trip-profile 六键、admin 列表项六列）——本 change 未新增任何响应字段。
- [x] 3.3（实施期新增，用户裁决 A）字段级白名单的门落地 + S3.3 语义实证（见 3.1 与 proposal「实施期更正」）

## 4. R4 开关与登记

- [x] 4.1 `SPRINGDOC_ENABLED=false` 启动：三条文档路径 404（非 401/403），业务端点行为不变 — 验证：S4.1、S4.2 实测各一次，命令与输出贴回本行
  - 命令：`cd backend && mvn -o -B test -Dtest='OpenApi*Test,ResponseShapeWhitelistTest' -DfailIfNoSpecifiedTests=false` → `Tests run: 18, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS`（其中 `OpenApiDisabledTest` 2 条，`@TestPropertySource({"SPRINGDOC_ENABLED=false","app.require-bff-client=true"})`）。
  - **S4.1**：`/v3/api-docs`、`/v3/api-docs.yaml`、`/swagger-ui.html` 三者均 **404**（不是 401/403——不透露文档端点存在）；同时刻 `GET /api/v1/health` 200、匿名 `GET /api/v1/auth/me` 401 `AUTH_REQUIRED`。
  - **S4.2**：同上下文 `POST /api/v1/auth/register` 不带 `x-bff-client` → 403 `BFF_CLIENT_REQUIRED`；带 → 201。写门与文档开关互不影响。
  - 契约套件最终状态：`OpenApiContractSnapshotTest` 2 + `OpenApiContractTest` 9 + `OpenApiDisabledTest` 2 + `ResponseShapeWhitelistTest` 5 = **18/18 绿**。
- [x] 4.2 `.env.example` 加 `SPRINGDOC_ENABLED`（含默认值与"生产置 false"注释）、`harness/env.md` 变量表补行、`docs/architecture.md` 登记"后端接口面 = `/v3/api-docs`，BFF 不在文档内" — 验证：三处文字与实测行为一致 [no-test：纯登记]
  - `.env.example`：`SPRINGDOC_ENABLED` 注释块（默认 true / 生产 false / 关闭后 404 语义）+ `APP_VERSION`、`OPENAPI_SERVER_URL`。
  - `harness/env.md` §必需环境变量行补 `SPRINGDOC_ENABLED`（默认 true、生产置 false，契约测试不依赖开关）。
  - `docs/architecture.md`：§3.1 新增"后端接口面的机器可读形 = `/v3/api-docs`，**BFF 不在文档内**，凭据是 Bearer、写端点需 `x-bff-client`，两道门分别是谁"；§5.2 契约测试行补 OpenAPI 快照；§6 变量表加 `SPRINGDOC_ENABLED` 行。三处措辞与 4.1 实测一致。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（含新契约测试进后端段） — 验证：`RESULT: PASS`，且日志里能看到 `OpenApiContractTest` 被执行
  - **实测**：`sh scripts/check.sh` → `[ok] backend: mvn test` + `[ok] frontend: tsc --noEmit` + `[ok] frontend: vitest` → **`RESULT: PASS`**（1m9s）。`check.sh` 把后端输出重定向掉，故以 surefire 报告为凭：`backend/target/surefire-reports/` 下四个契约类均产出且全绿（Snapshot 2 / Contract 9 / Disabled 2 / ResponseShape 5），全量汇总 **221 tests, 0 failures, 0 errors, 5 skipped**（原 203 + 本 change 新增 18）。
- [x] 9.2 三方对照：`specs/api-contract` R1–R4 ↔ `OpenApiConfig`/`application.yml`/`SecurityConfig` ↔ `OpenApiContractTest` + 快照 — 逐条 Scenario 能指到实现或测试
  - R1/S1.1 ↔ `application.yml` springdoc 段 + `SecurityConfig.PERMIT_ALL` + `OpenApiConfig.backendOpenApi` ↔ `OpenApiContractTest#s1_1_*`（4 条）；S1.2 由"无第二份清单"结构保证（快照差集是唯一出口）。
  - R2/S2.1 ↔ `addBffClientHeader`（23 个写 operation）↔ `#s2_1_*` + `OpenApiDisabledTest#s4_2`；S2.2 ↔ `bearerAccessJwt` 方案（无 cookie）↔ `#s2_2_*`（2 条）；S2.3 ↔ `fixStreamingShape` + `AskController @Operation` ↔ `#s2_3_ask…`；R2 封套/JSON 形状 ↔ `errorEnvelope`/`correctWireShapes` ↔ `#s2_3_error…`。
  - R3/S3.1、S3.2 ↔ `OpenApiContractSnapshotTest`（规范化 + 差集 + 更新开关）；S3.3 ↔ `ResponseShapeWhitelistTest`（5 条，实证已做）。
  - R4/S4.1、S4.2 ↔ `springdoc.{api-docs,swagger-ui}.enabled` ↔ `OpenApiDisabledTest`（2 条）。
- [x] 9.3 按 `skills/requesting-code-review/` 自检 diff（范围只碰后端文档面、无端点行为改动、无新密钥面）
  - 改动面：`pom.xml`（+1 依赖 springdoc 3.3.1）、`application.yml`（springdoc + `app.openapi` 两段纯配置）、`SecurityConfig`（匿名清单常量化 + 三条文档路径 + `isAnonymous`，鉴权语义无改动）、`AskController`（只加 `@Operation` 注解，方法体零改动）、新增 `OpenApiConfig`、新增 4 个测试类 + 快照。无端点行为改动（全量 `mvn -B test` 203→221 全绿，0 个既有用例被改）、无新密钥面（`APP_VERSION`/`OPENAPI_SERVER_URL` 是非敏感展示值）。
  - 逐条核对结论：**范围**——diff 只含本 change，无顺手重构（SecurityConfig 的常量化是 R1 要求"文档与过滤链同一份清单"的直接后果，不是格式化）；调试残留已清（`tempLeakProbe` 全域搜不到，仅快照测试保留两行刻意的 `[openapi-contract]` 计数打印，0.2 基线靠它）。**spec 一致**——实现期发现的三处偏差（快照看不见字段、SSE 200 不该带 JSON、JSON body 被标 string）全部回写 delta 与 proposal，未夹带"文档说了算"的私改。**测试**——断言的是文档/线上形状而非实现细节；没有为过而放宽断言（S2.3 反而从"包含两种 media type"收严为"200 恰一种 + 端点级两种 + 内部类型名不进契约面"）。**错误处理/安全/数据**——零迁移、零 SQL、零硬编码密钥；新增的匿名面只有描述性文档路径，且实测放行未外溢。**命名**——`bearerAccessJwt`/`ApiError`/`x-bff-client` 全部沿用仓库既有术语，无第二份匿名清单。**文档**——`.env.example`、`harness/env.md`、`harness/commands.md`（快照重生成分支）、`docs/architecture.md` 三处均已回写。
- [x] 9.4 归档：delta 合入新建能力 `openspec/specs/api-contract/spec.md`，`specs/README.md` 能力表加行；目录移入 `changes/archive/YYYY-MM-DD-add-openapi-contract/`，同步 `changes/README.md`；提交
  - 归档实测：新能力 `openspec/specs/api-contract/spec.md`（R1–R4，含头部测试锚点与快照基线 34/41）；`specs/README.md` 能力表加 `api-contract` 行；本目录移入 `archive/2026-12-25-add-openapi-contract/`；`changes/README.md` 从"进行中"移除并写入"已归档"，后续项（TS 类型生成）保留登记。

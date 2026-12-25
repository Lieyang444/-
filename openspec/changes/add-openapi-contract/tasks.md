# Tasks: add-openapi-contract

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> **前置**：`add-auth-pages` 已归档（假登出的形状教训是本 change 的动因之一）。
> **本 change 只做后端 OpenAPI**：不给 BFF 出文档、不生成 TS 客户端（见 proposal 非目标）。

## 0. 前置取证（不通就停手回报，不硬凑）

- [ ] 0.1 `cd backend && mvn -B dependency:resolve -Dincludes=org.springdoc: springdoc-openapi-starter-webmvc-ui`（或先加依赖再 `mvn -B -q test`）能拉到 springdoc 3.x；本机 `~/.m2` 原本无 springdoc 缓存，此步需联网 — 验证：`mvn -q -B test` 全绿（依赖树无 `NoSuchMethod`/`ClassNotFound`/自动配置冲突）；若 3.3.1 与 Boot 4.2.1 冲突，依次试 3.2.0 / 3.0.3 并在 proposal「风险」段登记实测定论与实际采用版本
- [ ] 0.2 起后端 `curl -s :8090/v3/api-docs` 与 `curl -s :8090/v3/api-docs.yaml` 均 200，`paths` 数与 12 个 controller 的端点数对得上 — 验证：把实测的 `paths` 计数写回本行（这是"自动导出未漏面"的基线）

## 1. R1 文档生成与开关接线

- [ ] 1.1 `application.yml` 加 springdoc 段：开关取 `${SPRINGDOC_ENABLED:true}`、文档路径、UI 路径与 alpha 排序 — 验证：`curl :8090/v3/api-docs` 的 `info`/`servers` 来自配置而非硬编码 [no-test：配置项，由 4.1/5.1 的行为断言覆盖]
- [ ] 1.2 `SecurityConfig` 对 `/v3/api-docs/**`、`/swagger-ui.html`、`/swagger-ui/**` permitAll（现 `.anyRequest().authenticated()` 在 `SecurityConfig.java:77`）；确认 `AdminGateInterceptor` 与 `CredentialPolicyFilter` 的路径范围不覆盖它们 — 验证：新增/扩充安全测试：匿名 `GET /v3/api-docs` → 200；匿名 `GET /api/v1/profile` 仍 401（放行没有外溢）
- [ ] 1.3 新增 `config/OpenApiConfig.java`：`OpenAPI` bean（info、`servers` 由配置、`bearerAccessJwt` HTTP bearer 方案） — 验证：契约测试断言 `components.securitySchemes` 只含 bearer（S2.2 的"无 cookie 方案"这一半先红）

## 2. R2 文档如实性（实质内容，别当接线活）

- [ ] 2.1 全局 `x-bff-client: 1` header 参数声明（作用于 `/api/v1/**` 全部写方法），描述写明缺失 → 403 `BFF_CLIENT_REQUIRED` — 验证：S2.1 两条（带头过门 / 去头 403）与文档声明的 required 标记同时成立
- [ ] 2.2 `POST /api/v1/ask` 的 responses 同时出 `text/event-stream` 与 `application/json`，描述指向 `specs/qa` 的事件协议；不内嵌第二份事件定义 — 验证：S2.3
- [ ] 2.3 统一错误封套 `{code,message,fieldErrors[]?,traceId?}` 做成共享 schema 并挂到各非 2xx 响应；`code` 取值域指 `specs/error-codes.md`，不复制错误码表 — 验证：抽查 3 个端点（401/400/429）的 response schema 均 `$ref` 到同一封套组件 [no-test：由 3.1 快照与抽查共同覆盖，避免为文档描述写脆断言]
- [ ] 2.4 反向核查：文档里不得出现 cookie 安全方案、不得出现 BFF 路径（`/api/bff/*`） — 验证：S2.2

## 3. R3 契约快照守卫

- [ ] 3.1 新增 `OpenApiContractTest`（`@SpringBootTest` + MockMvc）：取 `/v3/api-docs` → 规范化（丢 `servers`/`info.version`、按 key 排序）→ 与 `src/test/resources/openapi/contract.snapshot.json` 比对；失败输出**差集**（新增/消失的 path 与 schema 属性），并提供 `-Dopenapi.snapshot.update=true` 重生成 — 验证：S3.2（换 `SERVER_PORT`/版本仍绿）；人为给某响应 DTO 加一个临时字段 → 测试红且报出该属性（S3.1，验证后回滚该字段）
- [ ] 3.2 **首次快照人工审阅后才提交**：逐 schema 核对新增/存在字段是否都在 R8 响应白名单内，重点是 `me` / profile / users / admin 响应 — 验证：把审阅结论（核对了哪几个 schema、是否发现白名单外字段）写回本行 [no-test：人工审阅，但这是本 change 唯一防"把泄漏钉成契约"的关口，不可跳]

## 4. R4 开关与登记

- [ ] 4.1 `SPRINGDOC_ENABLED=false` 启动：三条文档路径 404（非 401/403），业务端点行为不变 — 验证：S4.1、S4.2 实测各一次，命令与输出贴回本行
- [ ] 4.2 `.env.example` 加 `SPRINGDOC_ENABLED`（含默认值与"生产置 false"注释）、`harness/env.md` 变量表补行、`docs/architecture.md` 登记"后端接口面 = `/v3/api-docs`，BFF 不在文档内" — 验证：三处文字与实测行为一致 [no-test：纯登记]

## 9. 收尾

- [ ] 9.1 `sh scripts/check.sh` 全绿（含新契约测试进后端段） — 验证：`RESULT: PASS`，且日志里能看到 `OpenApiContractTest` 被执行
- [ ] 9.2 三方对照：`specs/api-contract` R1–R4 ↔ `OpenApiConfig`/`application.yml`/`SecurityConfig` ↔ `OpenApiContractTest` + 快照 — 逐条 Scenario 能指到实现或测试
- [ ] 9.3 按 `skills/requesting-code-review/` 自检 diff（范围只碰后端文档面、无端点行为改动、无新密钥面）
- [ ] 9.4 归档：delta 合入新建能力 `openspec/specs/api-contract/spec.md`，`specs/README.md` 能力表加行；目录移入 `changes/archive/YYYY-MM-DD-add-openapi-contract/`，同步 `changes/README.md`；提交

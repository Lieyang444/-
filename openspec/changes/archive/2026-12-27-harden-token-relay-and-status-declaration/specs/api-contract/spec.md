# Spec Delta: api-contract

> 两个 Requirement 新增（R5、R6，接续现有 R1–R4）。R1–R4 零改动。

## ADDED Requirements

### Requirement: R5 文档申报的状态码 SHALL 与运行时可返回值一致
`/v3/api-docs` 里每个 operation 声明的 **2xx 状态码 SHALL 等于该 handler 运行时实际会返回的状态码**。自动导出只在 handler 返回裸对象时给出 `200`，而 handler 一旦显式构造 `ResponseEntity`，springdoc SHALL NOT 被留在 `200` 上——SHALL 由 handler 上的 `@ResponseStatus` 或 `@ApiResponses`（`@ApiResponse` 列表）显式申报。

申报机制本身 SHALL 按实测而非直觉书写（springdoc 3.3.1 实测）：handler 上的 `@ResponseStatus` **会**被采信（不是只作用于异常）；而 handler 上只要出现**任意一条** `@ApiResponse`，springdoc 就**不再**自动导出返回类型那个成功码——只补报 `201` 会把原来的 `200` 一起抹掉，且 `@ApiResponse` 不带 `content = @Content(schema = …)` 时连 `$ref` 也一起丢。

具体判据（实现前须逐条实测，SHALL NOT 凭印象填表）：

- handler 返回 `ResponseEntity.noContent()` ⇒ 申报 **204**，且该 response SHALL NOT 带 `content`（204 无响应体）。
- handler 无条件返回 `ResponseEntity.status(HttpStatus.CREATED)` ⇒ 申报 **201**。
- handler 按条件在 200/201 之间二选一 ⇒ SHALL **双申报 `200` 与 `201`**，SHALL NOT 二选其一（申报单边等于让按文档调用的一方判错）。
- handler 可达的业务错误码（以 `specs/error-codes.md` 为准，如 register 的 `409 EMAIL_TAKEN`）SHALL 在对应 operation 上申报，并 SHALL 引用统一封套 `$ref: ApiError`（R2），SHALL NOT 内嵌错误码副本。

一致性 SHALL 由快照守住：状态码声明属快照可见面（R3），重生成前 SHALL 人工核对差集**方向**——每条差集须能说出"哪个 handler 的哪一处 `ResponseEntity` 变了"，说不出即为实现错误而非快照过期。

**灰带声明（须如实登记，SHALL NOT 静默扩大范围）**：本条对 **2xx 全量生效**；**4xx 只做已登记的具体码**（本次为 register 的 409）。`specs/error-codes.md` 里另有 404×10、409×6、405×1、413×2、423×1 等运行时可达但快照未申报的码——它们由 `GlobalExceptionHandler` 产生，而 springdoc 看不见 `@RestControllerAdvice`，补法与 2xx 属另一套设计（`@ApiResponse` 逐个挂或全局 `OpenApiCustomizer` 按异常类型推导），SHALL 单列后续 change 处理，SHALL NOT 在本 change 顺带半做。

#### Scenario: S5.1 申报与实况逐条对照
- **WHEN** 校验 `/v3/api-docs` 中每个带 `@ResponseStatus` 或显式 `@ApiResponse` 的 operation
- **THEN** 其申报的 2xx 集合包含该 handler 运行时可返回的全部 2xx 状态码；204 声明不含 `content` 键
- **AND** 快照中 201 与 204 的计数 SHALL NOT 为 0（归档前实测：58 paths / 79 operations，2xx 只有 `200×79`，201 与 204 全为 0，而运行时实有 13 处 `noContent()` 与 13 处 `HttpStatus.CREATED`）

#### Scenario: S5.2 条件 201 端点双申报
- **WHEN** 查看三个"命中创建返回 201、命中已存在返回 200"的端点（收藏 toggle 两处与 waitlist）
- **THEN** 其 `responses` 同时含 `200` 与 `201` 两个键
- **AND** 只申报单边（例如仅 `201`）时契约测试报红——按文档调用的一方不会被告知幂等重放返回 200

#### Scenario: S5.3 可达的业务错误码进入申报
- **WHEN** 查看 `POST /api/v1/auth/register` 的 `responses`
- **THEN** 除 `200`/`400`/`403`/`429` 外还含 `409`，其 `content` 引用 `ApiError` 组件（不是内联的字符串 schema）
- **AND** 该申报 SHALL NOT 改变运行时行为——状态码仍由业务代码抛出，注解只描述不规定

#### Scenario: S5.4 申报改动零运行时影响
- **WHEN** 给 handler 加 `@ResponseStatus(HttpStatus.NO_CONTENT)` 或 `@ResponseStatus(HttpStatus.CREATED)`
- **THEN** 该端点的实际响应状态码与响应体逐字节不变（handler 返回 `ResponseEntity` 时其显式状态优先于 `@ResponseStatus`，注解只被 springdoc 读取用于文档）
- **AND** 既有针对该端点的断言 SHALL NOT 因加注解而需要改动

### Requirement: R6 成功体形状按能力各自成文，不存在全站成功封套
仓库中 SHALL NOT 存在"所有成功响应都必须包成 `{code, message, data}`"这类全站规范。`docs/architecture.md` §3.3/§3.4 规定的是**错误体**形状；成功体的形状 SHALL 以各能力 spec 的 Scenario 逐端点登记（如 `specs/auth` S1.1 的 `{user:{…},accessToken,refreshToken}` 是扁平的，`specs/community` 与 `specs/todo` 另有各自的包装约定）。

因此：某个端点返回扁平 JSON **不构成契约违规**，SHALL NOT 被登记为待修问题，也 SHALL NOT 被"顺手统一"。想把成功体统一成封套是一次**跨能力契约变更**，SHALL 先修订所有声明了成功体形状的能力 spec，SHALL NOT 在只改实现的 change 里夹带。

统计事实（用于防止把该说法再立起来）：后端 18 个 DTO 继承 `BaseResponse`，只覆盖 `post`/`community`/`todo` 三个包；另有 78 个 handler 直接返回 `Map<String, Object>`。"多数派"本身不是规范来源。

#### Scenario: S6.1 扁平成功体不被判为违规
- **WHEN** 以 `POST /api/v1/auth/login` 的成功体为例核对契约
- **THEN** 它与 `specs/auth` S2.1 登记的形状一致即判为合规；不存在任何测试或文档条款因其"未包成 `{code,message,data}`"而判红

#### Scenario: S6.2 封套化须先改 spec
- **WHEN** 有人提出把某能力或全站的成功体包成统一封套
- **THEN** 该 change 的 proposal 里 SHALL 先列出受影响的能力 spec 及其 Scenario 编号并整块修订；只改实现不改 spec 的封套化 SHALL 在提案评审阶段被驳回

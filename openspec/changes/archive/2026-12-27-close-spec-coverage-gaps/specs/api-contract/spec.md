## MODIFIED Requirements

### Requirement: R6 成功体形状按能力各自成文，不存在全站成功封套
仓库中 SHALL NOT 存在"所有成功响应都必须包成 `{code, message, data}`"这类全站规范。`docs/architecture.md` §3.3/§3.4 规定的是**错误体**形状；成功体的形状 SHALL 以各能力 spec 的 Scenario 逐端点登记（如 `specs/auth` S1.1 的 `{user:{…},accessToken,refreshToken}` 是扁平的，`specs/community` 与 `specs/todo` 另有各自的包装约定）。

因此：某个端点返回扁平 JSON **不构成契约违规**，SHALL NOT 被登记为待修问题，也 SHALL NOT 被"顺手统一"。想把成功体统一成封套是一次**跨能力契约变更**，SHALL 先修订所有声明了成功体形状的能力 spec，SHALL NOT 在只改实现的 change 里夹带。

统计事实（用于防止把该说法再立起来）：后端 18 个 DTO 继承 `BaseResponse`，只覆盖 `post`/`community`/`todo` 三个包；另有 78 个 handler 直接返回 `Map<String, Object>`。"多数派"本身不是规范来源。

#### Scenario: S6.1 扁平成功体不被判为违规
- **WHEN** 以 `POST /api/v1/auth/login` 的成功体为例核对契约
- **THEN** 它与 `specs/auth` S2.1 登记的形状一致即判为合规；不存在任何测试或文档条款因其"未包成 `{code,message,data}`"而判红

#### Scenario: S6.2 封套化须先改 spec
- **WHEN** 有人提出把某能力或全站的成功体包成统一封套
- **THEN** 该 change 的 proposal 里 SHALL 先列出受影响的能力 spec 及其 Scenario 编号并整块修订；只改实现不改 spec 的封套化 SHALL 在提案评审阶段被驳回。该驳回由可执行门禁落实：`openspec/changes/templates/proposal.md` 登记必填项，`scripts/check.sh` 第 3 节对进行中 change 检出「封套化提案缺少 `specs/<capability>` 与 Scenario 编号或缺少对应 delta」时判 `[FAIL]`

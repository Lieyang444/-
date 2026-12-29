# Proposal: add-jacoco-coverage-gate

## Why（为什么现在做）

2026-12-29 的 service 层覆盖诊断给出一个否定式结论：**本仓库没有任何行/分支覆盖率度量**
（`backend/pom.xml` 的 `<build><plugins>` 今天只有 `spring-boot-maven-plugin` 一项，全仓 `grep -ri jacoco|cobertura` 零命中）。
因此"某个 Service 的某条分支没被走过"这类命题**当前不可证伪**——只能说"没证据"，不能说"没覆盖"。

现有四路取证都只能证明"行为面被钉住"，给不出分母：

| 取证 | 结论 | 给不出的东西 |
|---|---|---|
| 28 个 Controller 的路径字面量在测试中全部有引用 | 端点面被触及 | 端点内的分支 |
| main 里 167 枚 `UPPER_SNAKE` 错误码，158 枚被测试字面断言 | 失败面几乎全被钉 | 未断言的 9 枚是否真不可达 |
| `qa/AiStubServer.java` 有 `FAIL_500`/`RESOLVE_FAIL_500`/`FAIL_503`/`GARBAGE`/`HANG`/`failEmbeds` | 上游故障面被注入 | 故障分支之后的代码走了多远 |
| `docs/spec-coverage-audit.md` 801 条全 ✅ | spec 条款↔代码对位 | 代码里**没有 spec 条款**的那部分 |

两个直接代价：

1. **补测只能靠静态推断排序**（分支密度 × spec 锚定密度），下一笔 `expand-service-branch-tests` 既无法证明"补对了地方"，也无法证明收益。
2. **覆盖回退无人守**：今天删掉一条断言、或给某个 service 加一条没测试的 `if`，全部门禁照绿。`harness/feedback.md:38-42`「尚未具备的反馈」里"自动化测试基线"一项至今未勾。

不做会一直难受：只要没有分母，"覆盖够不够"就永远是观点而不是数字，而本仓 99 个测试类 / 623 tests 的规模已经大到无法靠人脑盘点。

## What Changes（改什么）

- `backend/pom.xml` 新增**构建期**插件 `org.jacoco:jacoco-maven-plugin:0.8.16`（不进 `<dependencies>`、不进运行时、不进产物；`target/` 已在 `.gitignore`）。
- `mvn test` 结束时产出 `backend/target/site/jacoco/`（html / xml / csv）覆盖率报告，**随 `scripts/check.sh` 后端段一起产出**，不新增任何命令。
- 覆盖率地板：`jacoco:check` 的 BUNDLE 级 `LINE` 与 `BRANCH` 最小覆盖率随 `mvn test` 强制，跌破即 `BUILD FAILURE` ⇒ `scripts/check.sh` 后端段连带 FAIL（与 `specs/api-contract` R3 的契约门同一机制、同一判例）。地板数值 = 实测基线**向下**取整到 5% 步进；口径为 **ratchet 只升不降**，下调须另开 change。
- 旁路开关：`-Djacoco.skip=true`（紧急/离线旁路用，**不靠注释 pom** —— `harness/guardrails.md`「跳过检查」条）。
- 工程契约文档同步三处：`harness/commands.md` 现状段、`openspec/project.md:31` 测试框架行、`harness/feedback.md`「尚未具备的反馈」清单。

## 非目标（明确不做什么）

- **零 `src/` 改动**：不改生产代码，也**不新增/修改任何测试断言**。补测是下一笔 `expand-service-branch-tests` 的事（`AGENTS.md` 规则 7「一次一个 change」）。
- 不设前端覆盖率门槛（vitest `--coverage` 另案；本 change 只管后端）。
- 不做按包/按类的分级地板、不做"新增代码覆盖率"（patch coverage）——第一版只要两个诚实的全局数。
- 不接 SonarQube / Codecov / CI 徽章（违背 `openspec/project.md:46` 离线友好与"约定必须靠本仓库文件自解释"）。
- 不动 `scripts/check.sh`（除非 tasks 2.1 实测暴露执行序问题，届时按 design.md D6 的兜底方案改，并如实登记）。
- 不引入任何生产依赖，不改 Java/Boot 版本。

## 影响面

- 受影响 specs/capability：**全新 capability `specs/quality-gates`**（`## ADDED Requirements` 两条：R1 报告随统一门产出、R2 地板只升不降）。
  为什么不塞进 `api-contract`、也不"只写 harness 文档"：见 `design.md` D1。
- 受影响代码/系统：
  - `backend/pom.xml`（+1 个 plugin 块，无新依赖坐标进 `<dependencies>`）
  - 文档：`harness/commands.md`、`harness/feedback.md`、`openspec/project.md`
  - 新产物：`backend/target/site/jacoco/**`（被 `.gitignore` 的 `target/` 覆盖，不入库）
  - 门禁时长：`mvn test` 增加 agent 挂载与报告生成开销，实测增量在 tasks 9.1 如实登记（当前基线：`check.sh` 127.2s）
- 风险与回滚：
  | 风险 | 处置 |
  |---|---|
  | 执行序：`report`/`check` 若在同一 `test` 阶段早于 surefire 跑，会拿不到 agent 数据 → 假红 | tasks 1.1 先只出报告并核对 CSV 非 0，tasks 2.1 用 0.99 的不可达阈值**强制红一次**证明门真在跑；若确属执行序问题走 `design.md` D6 兜底 |
  | 地板一次定太高，后续无关 change 全被卡红 | 2.2 取"基线向下取整"，宁可松；上调走 ratchet，不在本 change 追高 |
  | 首次跑需从 Maven Central 拉插件，`mvn -o` 假红 | `harness/env.md` 已记同类坑（`.m2` 只缓存 jar 不缓存插件依赖）：首跑不带 `-o`；本 change 已在 tasks 1.1 显式要求联网首跑 |
  | JDK 25 运行时 × `release 21` 字节码的插桩兼容性 | 选 0.8.16（当前 Central 最新，见 design.md D5）；tasks 1.1 的实测即验收点 |
  | 覆盖率数字被 DTO/Entity/Config 稀释，看起来"很低" | 如实记录，不做排除裁量（design.md D3）；先要真分母，裁量另开 change |
  回滚 = revert 本 change 的 pom 提交（单个 plugin 块），零数据、零接口、零迁移影响。

> 依据 `openspec/project.md:48`「新增依赖必须在所属 change 的 design.md 里说明理由」：JaCoCo 是新增构建依赖，理由与备选见 `design.md`。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-29，三点定调：按 tasks 顺序执行；
  D3 采**全量分母**、不排除 DTO/Entity/Config；D4 第一版即开强制地板、基线向下取整 5% 步进 ratchet）

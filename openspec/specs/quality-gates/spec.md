# Capability: quality-gates — 后端量化的工程门（已生效行为）

> **本能力管工程门，不含产品行为**——`specs/` 里唯一的非产品 capability，其余条目描述用户可感知的系统行为，本条描述"什么情况下 `scripts/check.sh` 会红"。
> 合流自 archive/2026-12-29-add-jacoco-coverage-gate（tasks §1–§4，零 `src/` 改动）。
> 实现锚点：`backend/pom.xml` 的 `jacoco-maven-plugin:0.8.16`（三个 execution：`jacoco-prepare-agent` /
> `jacoco-report` / `jacoco-check`）；统一门后端段 = `scripts/check.sh:67` 的 `mvn -q -B test`。
> 基线事实源：`changes/archive/2026-12-29-add-jacoco-coverage-gate/design.md` §基线
> （LINE 6064/6538 = 92.75%、BRANCH 2461/3123 = 78.80%；分包 branch 缺口降序；报告可信度交叉核对）。
> 判例同源：`specs/api-contract` R3（"随 `mvn test` 运行的门……无需为该门新增门禁阶段"）。

## Requirements

### Requirement: R1 后端覆盖率报告 SHALL 随统一门产出

系统 SHALL 在 `backend/pom.xml` 挂 `org.jacoco:jacoco-maven-plugin:0.8.16`，由三个 execution 组成：
`jacoco-prepare-agent`（`prepare-agent`，走插件默认的 `initialize` 阶段）、`jacoco-report`
（`report`，**显式绑 `test` 阶段**）、`jacoco-check`（`check`，**显式绑 `test` 阶段**）。
因为统一门 `scripts/check.sh` 的后端段只有一句 `mvn -q -B test`，绑定 `test` 阶段意味着
覆盖率数据、报告与阈值检查都**不需要新增门禁阶段**即随每次 `mvn test` 发生。
执行序 SHALL 为 surefire → `report` → `check`（实测该顺序，故 `report` 读到的 execution data 非空）。

报告 SHALL 落在 `backend/target/site/jacoco/`（`index.html`、`jacoco.xml`、`jacoco.csv`），
且**不入库**（`target/` 已在 `.gitignore`）。分母 SHALL 为全量 `com.myfirstproject.backend.**`，
SHALL NOT 靠 `<excludes>` 排除 DTO/Entity/Config 来抬高比率——需要排除口径时另开 change 裁决。

旁路 SHALL 只用 jacoco 自带属性 `-Djacoco.skip=true`，SHALL NOT 新增自定义 flag、
SHALL NOT 以注释掉 plugin 的方式跳过（属 `harness/guardrails.md`「跳过检查」，须先征得用户同意）。

#### Scenario: S1.1 跑统一门即产出报告，无需额外命令
- **WHEN** 执行 `sh scripts/check.sh`（或单独 `cd backend && mvn -q -B test`）且测试全部通过
- **THEN** 日志出现 `--- jacoco:0.8.16:report (jacoco-report) @ backend ---` 与
  `--- jacoco:0.8.16:check (jacoco-check) @ backend ---`，且 `backend/target/site/jacoco/jacoco.csv` 被更新
- **AND** 该 CSV 的 `LINE_MISSED+LINE_COVERED` 与 `BRANCH_MISSED+BRANCH_COVERED` 合计非 0
  （证明 agent 数据在 `report` 之前已落盘，而非拿到空数据出假绿）

#### Scenario: S1.2 旁路必须显式、可搜索
- **WHEN** 执行 `cd backend && mvn -q -B test -Djacoco.skip=true`
- **THEN** 日志出现 `Skipping JaCoCo execution because property jacoco.skip is set.`，
  本次运行不生成/不更新 `backend/target/jacoco.exec` 与 `backend/target/site/jacoco/`
- **AND** 测试本身仍照常执行并通过（旁路只关掉覆盖率，不关掉测试）

### Requirement: R2 覆盖率地板 SHALL 只升不降

系统 SHALL 用 `jacoco-check` 的一条 `element=BUNDLE` 规则约束两项指标：
`LINE` 的 `COVEREDRATIO` 最小值 **0.90**、`BRANCH` 的 `COVEREDRATIO` 最小值 **0.75**。
两个值由定值时的实测基线（LINE 6064/6538 = 92.75%、BRANCH 2461/3123 = 78.80%）**向下**取整到
5% 步进得到。阈值口径 SHALL 为 ratchet：**只允许上调**——上调须在同一 change 里附新的实测基线；
下调或移除阈值 SHALL 另开 change 说明理由，SHALL NOT 为让 `scripts/check.sh` 变绿而降阈值
（属 `harness/guardrails.md`「放宽断言/门槛以求绿」）。

**措辞必须如实，不得写成"覆盖率有保障"**：地板比基线松 2.75pp / 3.80pp，因此它守得住
"大跳水"与"整片新增代码无测试"，**守不住 3 个百分点以内的小回退**——后者只能靠
分包阈值或 code review 发现。本能力 SHALL NOT 声称守得住小回退。

#### Scenario: S2.1 跌破地板 → 统一门红
- **WHEN** 覆盖率低于阈值（例：把 LINE 阈值临时上调至 0.95 以复现跌破）而测试全部通过
- **THEN** maven 打 `Rule violated for bundle backend: lines covered ratio is 0.92, but expected minimum is 0.95`
  并 `BUILD FAILURE`（串中前一个数为实测比率、后一个为阈值）
- **AND** `sh scripts/check.sh` 后端段打 `[FAIL] backend: mvn test 失败（cd backend && mvn -B test 看详情）`、
  末行 `RESULT: FAIL`、退出码非 0——不新增任何门禁阶段即已连带失败

#### Scenario: S2.2 小回退不被拦（已知残余风险）
- **WHEN** 一次改动使 LINE 从 92.75% 掉到 91%（仍在 0.90 之上）且未新增测试
- **THEN** 门**照常通过**——地板不报警，这是"向下取整 + 只设 BUNDLE 级两条"的既定代价
- **AND** 需要在该粒度上报警时，SHALL 另开 change 引入 `element=PACKAGE` 级阈值或提高 BUNDLE 值，而不是临时放宽本条

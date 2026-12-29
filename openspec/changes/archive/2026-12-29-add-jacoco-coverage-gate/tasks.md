# Tasks: add-jacoco-coverage-gate

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 本 change 零 `src/` 改动，"TDD"落在**门本身**：必须先看到地板红一次（2.1），才允许定阈值（2.2）。
> 网络前置：1.1 首次跑 **不得带 `-o`**（`.m2` 无 jacoco 缓存，`harness/env.md` 已记同类离线假红坑）。

## 1. 只出报告，先拿到真分母（不带阈值）

- [x] 1.1 `backend/pom.xml` 的 `<build><plugins>` 追加 `org.jacoco:jacoco-maven-plugin:0.8.16`，本次只加 `prepare-agent`（默认 `initialize`）与 `report`（显式绑 `test` 阶段）两个 execution；同时把 `<argLine>` 与 surefire 的既有配置对齐（若 pom 无 `argLine` 属性则不新增，靠 jacoco 注入） — 验证：`cd backend && mvn -q -B test` 退出码 0，且 `backend/target/site/jacoco/jacoco.csv` 存在；`awk` 汇总 CSV 的 `BRANCH_MISSED+BRANCH_COVERED` 与 `LINE_MISSED+LINE_COVERED` **合计非 0**（这一步同时证明 D2/D6 关心的"agent 数据在 report 之前已落盘"）
- [x] 1.2 把实测数字填进 `design.md` §基线：BUNDLE 级 line/branch 比率 + 六个重点包（`usermodule`、`home`、`post`、`guides`、`qa`、`search`）的 `BRANCH_MISSED/BRANCH_TOTAL` — 验证：表格数字与 `jacoco.csv` 逐行一致，且"重点包 branch 总数之和 ≤ BUNDLE 总数"能自证；顺带记下 `check.sh` 本轮耗时（对比基线 127.2s）
- [x] 1.3 交叉核对报告可信度：挑两条已知事实当尺子——① `mail/SmtpMailSender.java` 应接近 0 覆盖（真 SMTP 通道无测试）；② `auth/JwtService.java` 应显著高（`JwtServiceTest` 10 条纯单测） — 验证：两条与预期同向；若反向，说明 agent 范围/编码有毛病，停下按 `skills/systematic-debugging/` 排查，不得带着可疑分母去定阈值

## 2. 地板：先证明能红，再定真值

- [x] 2.1 加第三个 execution `check`（绑 `test` 阶段），阈值**临时**写不可达值 `LINE=0.99`、`BRANCH=0.99` — 验证：**必须红**，贴出 `cd backend && mvn -q -B test` 的原文片段（形如 `Rule violated for bundle backend: lines covered ratio is 0.xx, but expected minimum is 0.99`）与 `BUILD FAILURE`；再跑 `sh scripts/check.sh` 确认后端段随之 `bad`、末行 `RESULT: FAIL`。**这一步不红 = 门不在 `mvn test` 路径上**，按 `design.md` D6 兜底（`check` 改绑 `verify` + check.sh 后端段追加 `jacoco:check`）并回写 proposal 的 What 与文档措辞，禁止跳过
- [x] 2.2 阈值改为基线**向下**取整到 5% 步进（LINE、BRANCH 各一个数） — 验证：`cd backend && mvn -q -B test` 回到 `BUILD SUCCESS`；随后把 LINE 临时上调 `0.05` 复跑确认仍 FAIL、再改回（证明阈值真在管，而不是碰巧绿）
- [x] 2.3 旁路开关只依赖 jacoco 自带属性，不新增自定义 flag — 验证：`cd backend && mvn -q -B test -Djacoco.skip=true` 绿，且 `backend/target/site/jacoco/` 在该次运行后不更新（贴目录时间戳或删后复跑证明未重生成）

## 3. 契约文档同步（[no-test]：纯文档，无可测行为；但描述必须与实际 pom 逐字对得上）

- [x] 3.1 `harness/commands.md:15` 现状段补一句：后端段现额外含覆盖率地板（两个数与所在文件）、跌破时的失败措辞样例、`-Djacoco.skip=true` 旁路 — 验证：按该句在本地复现一次"跌破→红"（2.1 的输出即可复用），文档里的样例串必须与实测输出逐字一致
- [x] 3.2 `openspec/project.md:31` 测试框架行的备注补"后端覆盖率地板随 `mvn test`（ratchet 只升不降）"，保持该句"单一入口只收 mvn/typecheck/vitest"仍为真 — 验证：读回该行，确认没有宣称新门禁阶段
- [x] 3.3 `harness/feedback.md:32` 那行「自动化测试基线（check.sh 内含）」改写为已具备并附**实测数字**（623 tests + 两个地板值 + 报告位置），不许只打个勾而语义不符 — 验证：勾选项里的每个数字都能在 `design.md` §基线 或 `jacoco.csv` 找到出处

## 4. spec delta（新 capability）

- [x] 4.1 写 `specs/quality-gates/spec.md` delta：`## ADDED Requirements` 两条 —— R1「覆盖率报告 SHALL 随统一门产出」、R2「覆盖率地板 SHALL 只升不降」；每条 ≥1 Scenario，WHEN/THEN 具体到可判定（含阶段绑定、报告路径、旁路开关名、跌破后果） — 验证：逐条与 `backend/pom.xml` 实际 execution/phase/阈值对得上；措辞按 `design.md` D4 的代价如实写（"守得住大跳水与整片新增无测试，守不住小回退"），禁止写成"覆盖率有保障"

## 9. 收尾

- [x] 9.1 `scripts/check.sh` 全绿（贴末行 `RESULT: PASS` 与耗时；把时长增量写进 `design.md` §基线 第③条）
- [x] 9.2 按 `skills/requesting-code-review/` 自检 `git diff`：应只含 `backend/pom.xml` + 三处文档 + 本 change 目录，出现任何 `src/` 改动即为夹带
- [x] 9.3 归档：delta 合入新建的 `openspec/specs/quality-gates/spec.md`，`openspec/specs/README.md` 的 capabilities 表新增一行（标注"首个非产品 capability，管工程门"），本目录移入 `changes/archive/2026-12-29-add-jacoco-coverage-gate/`
- [x] 9.4 提交（一笔，message 带 change-id），归档后复跑 `scripts/check.sh` 确认"无进行中 change"仍绿
- [x] 9.5 把 `design.md` §基线 的重点包 branch 缺口排序结果，作为下一笔 `expand-service-branch-tests` 的 proposal 输入（只登记事实，本 change 不补测）

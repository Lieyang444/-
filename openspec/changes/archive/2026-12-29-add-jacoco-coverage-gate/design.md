# Design: add-jacoco-coverage-gate

## 方案概述

给统一门补一个**量化分母**：在 `backend/pom.xml` 挂 `jacoco-maven-plugin`，让 `mvn test` 在跑完
623 个用例后顺带产出 BUNDLE 级 line/branch 覆盖率报告，并用 `jacoco:check` 的两个阈值把结果变成
**会红的门**。整个改动是一个 plugin 块 + 三处工程文档，零 `src/` 改动、零迁移、零新命令。

关键在于"挂在哪个阶段"：本仓唯一的绿是 `sh scripts/check.sh`，其后端段就一句 `mvn -q -B test`
（`scripts/check.sh` 第 4 节）。所以覆盖率门必须**随 `mvn test` 生效**，否则它永远是装饰品。
判例已在仓库里：`openspec/specs/api-contract/spec.md:51` 的 R3 就是这么写的——"一条随 `mvn test`
运行的契约测试……任一回退（`scripts/check.sh` 后端段）SHALL 连带失败，**无需为该门新增门禁阶段**"。

## 关键决策

| # | 决策 | 备选 | 选择理由与代价 |
|---|---|---|---|
| D1 | 新开 capability `specs/quality-gates/spec.md`（ADDED 两条 Requirement） | ① 塞进 `api-contract`（那里已有"随 `mvn test` 的门"这条判例）② 不写 spec，只更新 `harness/commands.md` | ①否：`api-contract` 通篇是**对外接口契约**（凭据/状态码/错误封套/响应白名单），把"覆盖率地板"钉进去会让该 spec 变成工程杂项筐，且它的 R 编号已被 12 处测试与文档引用。②否：`openspec/AGENTS.md` 明确 specs/ 是"系统**当前**行为的唯一事实源"，而"跌破地板会让 check.sh 红"是一条可判定的系统事实，只写 harness 文档就会出现"门存在但事实源查不到"——本仓已经为此付过代价（`docs/spec-coverage-audit.md` 需要专门写"取证口径"节）。代价：这是第一个非产品 capability，`specs/` 目录从此混装两类东西；用命名（`quality-gates`）与 `specs/README.md` 一句话划清，不另立目录树 |
| D2 | `report` 与 `check` 都绑到 **`test` 阶段**，`check.sh` 一个字不改 | ① 绑 `verify`，同时把 check.sh 后端段改成 `mvn -q -B test jacoco:check` ② check.sh 新增第 5 节跑覆盖率 | ① 要改统一门脚本，而 `harness/commands.md:15` 与 `openspec/project.md:31` 都把后端段语义钉成"只收 mvn/typecheck/vitest"——绑 `test` 阶段能让这两句**继续字面为真**（覆盖率检查就是 `mvn test` 的一部分）。② 更糟：新增门禁阶段等于给"绿"造第二个入口，违背 `harness/commands.md:24`「不为绕过脚本而手敲等价命令序列」的反向精神。兜底见 D6。代价：`test` 阶段内 plugin 执行序与 surefire 的关系要靠实测确定（tasks 1.1/2.1 即为此设） |
| D3 | 分母 = **全量** `com.myfirstproject.backend.**`，不排除 DTO/Entity/Config/record | `<excludes>` 掉 `*DTO`/`*Response`/`*Entity`/`*Config`，让数字"好看且贴近业务" | 排除项是**主观裁量**，第一版要的是可信的真分母，不是好看的数。本仓的形状恰恰依赖这些类：`post/` 与 `guides/` 大量 handler 返回 `Map<String,Object>`（`api-contract` R3 明文"41 个 handler 里 37 个返回 Map"），把 record/DTO 排除后剩下的分母会**虚高**。代价：报告出来的数字会偏低、且会被 `config/` 里只有 Spring 装配代码的类拉低——如实写进 design 基线表，并留一句"是否引入排除口径另开 change 裁决" |
| D4 | 阈值只设 **BUNDLE 级两条**：`LINE` 与 `BRANCH`，值 = 基线向下取整到 5% 步进；ratchet 只升不降 | ① 每包一条 `element=PACKAGE` 规则（service 包各设阈值）② 只出报告不设阈值（纯观测） | ① 现在没有基线，给 15 个包各拍一个数等于拍脑袋，且首版就把未来 change 卡死；等分母真实存在后，`expand-service-branch-tests` 再按包收紧更准。② 否：只出报告的覆盖率一周后就是装饰——`harness/feedback.md:32` 那条"自动化测试基线"勾不掉，覆盖回退仍然无人守。代价：地板比现状松（取整向下），首版**守不住小回退**，只能守住大跳水和"整片代码新增无测试"；这点如实写进 `specs/quality-gates` R2 的措辞，不许写成"覆盖率有保障" |
| D5 | 版本钉 **0.8.16**（Central 当前最新，实测 `jacoco-maven-plugin-0.8.16.pom` 返回 200） | 0.8.12 / 0.8.13 等旧线 | 运行期是 JDK 25（`mvn -v` 报 `Java version: 25.0.5.1, runtime: D:\Java\jdk-25`，与 `harness/env.md` 记的"本机 JDK 25"一致），编译目标 `release 21`（`mvn help:evaluate -Dexpression=maven.compiler.release` = 21）。JaCoCo 对新高版本 class file 的支持是逐版加的，取最新可免掉"agent 拒绝插桩"这一类假红。代价：新增一个需联网拉取的构建依赖（首次跑不能 `-o`，`harness/env.md` 已有同类坑的记录） |
| D6 | 兜底：若实测发现 `check` 在 `test` 阶段**早于** surefire 执行（拿到 0 覆盖 → 假红），改为 `check` 绑 `verify` 且把 check.sh 后端段改成 `mvn -q -B test jacoco:check`，并在 `harness/commands.md` 与 `specs/quality-gates` 同步措辞 | 直接绑 `verify` 一步到位；或给 jacoco 加 `<phase>integration-test</phase>` | 不预设结论：D2 的方案更干净，但只有在"报告里 line 覆盖非 0"被验证后才有资格选它。所以 tasks 1.1 明确以"CSV 合计非 0"为验收点、2.1 用 0.99 不可达阈值**强制红一次**——红得对，才说明门真的在 `mvn test` 路径上。代价：可能走到需要改脚本的分支（届时该改动属于本 change 范围，不算夹带，但必须在本 proposal 的 What 与文档里回写） |
| D7 | 旁路只给 `-Djacoco.skip=true`（jacoco 自带属性，不额外发明） | 把 plugin 注释掉；或给 check.sh 加 `--skip-coverage` | `harness/guardrails.md`「跳过检查：`--no-verify`、注释掉失败测试、放宽断言以求绿」列为必须先征得用户同意；给一个显式、可搜索、只在命令行生效的开关，比留在 pom 里的注释安全得多。代价：命令行旁路无法在本地强制禁用（无 CI 层可管），属已知残余风险 |

## 数据/接口形状

**零迁移、零新表、零新列、零新 HTTP 形状。** 新增的只有构建产物与两个阈值数字：

```
backend/pom.xml  <build><plugins> 追加（唯一代码性改动）：
  org.jacoco:jacoco-maven-plugin:0.8.16
    exec-prepare-agent   prepare-agent   (initialize，默认)  → argLine 挂 agent
    exec-report          report          (test)               → target/site/jacoco/{index.html,jacoco.xml,jacoco.csv}
    exec-check           check           (test)               → BUNDLE minimum: LINE=<待实测>, BRANCH=<待实测>
  旁路：-Djacoco.skip=true
```

## 基线（tasks 1.1–1.2 实测，2026-12-29；本表即地板取整依据与后续 ratchet 的事实源）

数据来源：`cd backend && mvn -B -f backend/pom.xml test` → `backend/target/site/jacoco/jacoco.csv`
（623 tests / 6 skipped / 0 failed，`BUILD SUCCESS`，`jacoco:0.8.16:report` 打印
`Loading execution data file ...\backend\target\jacoco.exec`）。

### ① BUNDLE 级实测与据此定的地板

| 指标 | covered | total | 实测比率 | **定的地板** |
|---|---|---|---|---|
| LINE | 6064 | 6538 | **92.75%** | **0.90** |
| BRANCH | 2461 | 3123 | **78.80%** | **0.75** |

两个地板按 D4 由实测**向下**取整到 5% 步进（92.75→90、78.80→75），即首版比现状松 2.75pp / 3.80pp。
D4 的代价在此坐实：这个宽度守得住"大跳水"和"整片新增无测试"，**守不住 3pp 以内的小回退**。

### ② 分包 branch 缺口（按未覆盖分支数降序；即下一笔 `expand-service-branch-tests` 的排序输入）

| Package | BRANCH covered/total | 未覆盖分支数 | LINE covered/total |
|---|---|---|---|
| `guides` | 457/657（69.6%）| **200** | 972/1107 |
| `qa` | 412/504（81.7%）| 92 | 1049/1119 |
| `guides.facts` | 195/248（78.6%）| 53 | 369/415 |
| `guides.index` | 130/177（73.4%）| 47 | 287/299 |
| `usermodule` | 128/168（76.2%）| 40 | 345/366 |
| `post` | 155/190（81.6%）| 35 | 485/518 |
| `auth` | 167/200（83.5%）| 33 | 504/530 |
| `community` | 134/164（81.7%）| 30 | 407/442 |
| `home` | 111/140（79.3%）| 29 | 364/391 |
| `config` | 144/172（83.7%）| 28 | 301/317 |
| `spotengagement` | 53/72（73.6%）| 19 | 182/191 |
| `common` | 48/60（80.0%）| 12 | 173/183 |
| `search` | 97/109（89.0%）| 12 | 170/177 |
| `profile` | 67/78（85.9%）| 11 | 108/114 |
| `todo` | 120/130（92.3%）| 10 | 232/239 |
| `spotranking` | 32/40（80.0%）| 8 | 60/62 |
| `embed` | 10/12（83.3%）| 2 | 36/40 |
| `mail` | 1/2（50.0%）| 1 | 17/23 |
| `web` / 根包 | 0/0 | 0 | 2/2、1/3 |

诊断时的静态推断与实测**部分不符**，如实登记：静态"分支密 × spec 锚定薄"点名的
`usermodule`（40）与 `home`（29）确实有缺口，但**真实最大缺口在 `guides`（200 条未覆盖分支，
其中 `AdminContentService` 一类就占 152 条：branch 290/442）**，`qa`（92）次之。下一笔的优先级
应按本表重排，不再按锚定密度。

### ③ 报告可信度交叉核对（tasks 1.3）

| 尺子 | 预期 | 实测 | 判定 |
|---|---|---|---|
| `auth.JwtService`（`JwtServiceTest` 10 条纯单测 + 3 处集成引用） | 显著高 | LINE 64/69（92.8%）、BRANCH 23/28 | ✓ 同向 |
| `mail.SmtpMailSender`（真 SMTP 通道无测试） | 接近 0 | LINE 6/12（**50%**） | ⚠ 需解释，非反向 |

`SmtpMailSender` 的 50% 是真实形状而非 agent 故障：该类把纯映射 `message(...)` 特意抽成
`static`（源码注释："纯映射，独立出来才能不连 SMTP 服务器就验证一封信的四个字段都落对了"），
`mail/MailSenderTest.java:69` 测的正是这个静态映射（覆盖 6 行）；未覆盖的 6 行是构造器 +
`send()`，0 分支——**恰是"真发信通道无测试"这条事实本身**。尺子①的表述据此修正，报告方向可信。

### ④ 门禁时长

`mvn test`（含 agent 挂载与报告生成）单次 **128.3s**；改动前同命令约 120s 量级。
`scripts/check.sh` 全量：改动前基线 **127.2s** → 加门后实测 **122.4s**（`RESULT: PASS`，
623 tests 全绿）。**增量为负、落在运行间波动内**——即"地板+报告"对统一门没有可测的时间代价，
不必为此放宽任何东西。

## 下一笔 `expand-service-branch-tests` 的 proposal 输入（tasks 9.5，只登记事实）

本 change 零 `src/` 改动、不补一条测试；下列事实由 `jacoco.csv` 实测得到，供下一笔立项时直接引用：

1. **真实最大缺口在 `guides`（200 条未覆盖分支），不是诊断阶段静态推断的 `usermodule`/`home`。**
   下一笔的优先级 SHALL 按本表 §② 的降序排，不再按"spec 锚定密度"推断。
2. `guides` 的 200 条里 **152 条集中在 `AdminContentService`（branch 290/442）**——单类即占
   BUNDLE 未覆盖分支（662）的 23%，是最小工作量最大收益的一处。
3. `qa`（92）／`guides.facts`（53）／`guides.index`（47）为第二梯队；诊断阶段点名的
   `usermodule`（40）、`post`（35）、`auth`（33）、`home`（29）实际缺口都小于 `guides` 一个类。
4. 地板留有上行空间：LINE 现 92.75%（地板 0.90）、BRANCH 现 78.80%（地板 0.75）。按 `specs/quality-gates`
   R2 的 ratchet 口径，下一笔每补一批分支测试后 SHALL 附新的实测基线并把阈值**上调**（不得只补测试不抬阈值，
   否则门形同虚设）。
5. 待裁决项（下一笔的 proposal 要回答，本 change 不裁决）：是否引入 `element=PACKAGE` 级阈值；
   是否给 DTO/Entity/Config 设 `<excludes>` 口径（D3 已记为"另开 change 裁决"）。


## 回滚

`git revert` 本 change 的 pom 提交即完全回退：无数据、无接口、无迁移、无前端影响；
文档三处随同一提交回退（若分提交，须连同文档一并 revert，否则 `harness/commands.md` 会宣称一个不存在的门）。

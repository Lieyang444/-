# commands.md — 统一命令面

> Agent 可用的动作只有这几个入口。命令语义保持稳定；技术栈定了往脚本里填，不改文档结构。

## 命令

| 命令 | 语义 | 何时用 |
|---|---|---|
| `scripts/check.sh` | **唯一"绿"的标准**：静态检查 + 测试 + 构建 | 每完成一个任务项（阶段级全量）；宣布完成前 |
| `scripts/setup.sh` | 安装依赖 / 初始化本地环境（幂等） | 首次拉仓、依赖变更后 |
| `scripts/dev.sh` | 本地起服务（前/后端） | 联调、演示（技术栈定了再实现） |

## 现状

- `check.sh`：结构校验 + 渐进构建校验（`backend/pom.xml` 存在 → `mvn test`；`frontend/node_modules` 存在 → `tsc --noEmit` + `vitest`）。后端段含 OpenAPI 契约快照门：接口面（端点/方法/状态码/凭据/写门）变化会让 `OpenApiContractSnapshotTest` 红，确认变更后用 `cd backend && mvn -o -B test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true` 重生成快照（先按 `specs/api-contract` R3 人工审阅）。
  - 后端段还含**覆盖率地板**（`add-jacoco-coverage-gate`）：阈值在 `backend/pom.xml` 的 `jacoco-check` execution（显式绑 `test` 阶段，故随 `mvn test` 生效、无需新增门禁阶段），要求 BUNDLE 级 `LINE ≥ 0.90`、`BRANCH ≥ 0.75`，口径 ratchet **只升不降**。跌破时 maven 打 `Rule violated for bundle backend: lines covered ratio is 0.92, but expected minimum is 0.95` 并 `BUILD FAILURE`（该串为把 LINE 临时上调至 0.95 复现时的实测原文：`0.92` = 实测比率、`0.95` = 阈值），本脚本后端段随之打 `[FAIL] backend: mvn test 失败（cd backend && mvn -B test 看详情）`、末行 `RESULT: FAIL`。报告随门产出在 `backend/target/site/jacoco/`（`index.html`/`jacoco.xml`/`jacoco.csv`，`target/` 不入库）。临时旁路 `-Djacoco.skip=true`（须先按 `harness/guardrails.md`「跳过检查」征得用户同意）。
- `dev.sh`：已实装，双服务同起（后端 :8090 / 前端 :3000 Next.js，浏览器仅面对 :3000），Ctrl+C 时 trap 同停。
- `setup.sh`：未创建。前端依赖暂以 `cd frontend && npm install` 手工执行（Git Bash 需先按 `harness/env.md` 导出 Node PATH；`dev.sh`/`check.sh` 已内置该导出）。

命令面契约（两包 lint/test/build 聚合、双进程同停）见 `docs/architecture.md` §5.1。

## 规则

- **不为绕过脚本而手敲等价命令序列**——等价逻辑应沉淀进脚本，让所有人/所有 agent 共享同一反馈。
- 脚本必须幂等、非交互（无需人工输入）、失败时非零退出并打印可定位的错误。
- 新增命令 = 更新本表 + 在脚本头部写 usage。

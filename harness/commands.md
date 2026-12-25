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
- `dev.sh`：已实装，双服务同起（后端 :8090 / 前端 :3000 Next.js，浏览器仅面对 :3000），Ctrl+C 时 trap 同停。
- `setup.sh`：未创建。前端依赖暂以 `cd frontend && npm install` 手工执行（Git Bash 需先按 `harness/env.md` 导出 Node PATH；`dev.sh`/`check.sh` 已内置该导出）。

命令面契约（两包 lint/test/build 聚合、双进程同停）见 `docs/architecture.md` §5.1。

## 规则

- **不为绕过脚本而手敲等价命令序列**——等价逻辑应沉淀进脚本，让所有人/所有 agent 共享同一反馈。
- 脚本必须幂等、非交互（无需人工输入）、失败时非零退出并打印可定位的错误。
- 新增命令 = 更新本表 + 在脚本头部写 usage。

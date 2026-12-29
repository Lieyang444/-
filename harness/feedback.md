# feedback.md — 反馈回路

> 原则：**每类改动都有一条固定的"跑什么 → 看什么"路径**，反馈越快越靠近改动点越好。
> Agent 不允许用"看起来没问题"替代任何一条。

## 改动 → 验证 映射

| 改动类型 | 立即跑 | 阶段级再跑 | 需要人看什么 |
|---|---|---|---|
| 纯文档（skills/harness/openspec） | `scripts/check.sh`（结构校验） | — | 描述与现状是否一致 |
| 后端逻辑 | 相关单测（改哪个测哪个） | `scripts/check.sh` | 接口真实调用一次的响应 |
| 接口契约变化 | 契约测试 + 消费方测试 | `scripts/check.sh` | 请求/响应示例贴进 change |
| 数据库结构 | 迁移脚本重复执行一次 | `scripts/check.sh` | 迁移可回滚说明 |
| 前端页面 | 类型检查 + 单测 | `scripts/check.sh` | 浏览器实际打开的截图/表现 |
| 配置/环境变量 | `scripts/setup.sh` 重跑 | `scripts/check.sh` | `.env.example` 是否同步 |
| 修 bug | **先跑复现测试（必须红）** | `scripts/check.sh` | 红→绿两次输出 |

## 反馈速度分层（优先用最快的）

1. 单条测试/单文件检查（秒级）
2. `scripts/check.sh` 全量（分钟级）
3. 起服务真实调用（十分钟级，仅里程碑用）

## 观测要求

- 验证输出必须**贴原文关键片段**（命令、退出码、失败断言），不转述结论。
- 测试数为 0 或全 skip 视为红灯，不是绿灯。
- 同一错误连续两次没头绪 → 回 `skills/systematic-debugging/`，禁止第三次盲改。

## 尚未具备的反馈（首个 change 补齐后勾选）

- [x] 自动化测试基线（check.sh 内含）：后端 `mvn test` **623 tests / 6 skipped / 0 failed**（需本机 MySQL），并随该次运行产出 BUNDLE 覆盖率报告（`backend/target/site/jacoco/`）与地板检查——地板 `LINE ≥ 0.90`、`BRANCH ≥ 0.75`（定值依据的实测基线为 **92.75% / 78.80%**，见 `openspec/changes/archive/2026-12-29-add-jacoco-coverage-gate/design.md` §基线）；覆盖率口径 ratchet 只升不降，旁路须先征得同意
- [ ] Lint/格式化（统一风格，零告警门槛）
- [ ] 构建产物冒烟（启动自检）
- [ ] 端到端关键路径脚本

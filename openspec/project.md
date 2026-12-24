# Project: my-first-project

> 本文件是 AI 的项目上下文。所有 change 的 proposal/design 默认继承这里的约定。
> 约定变化时**先更新本文件**，再改代码。

## Project Overview

- 愿景：（待首个 change 明确；当前仓库仅为 AI Coding 工程骨架）
- 当前状态：Harness + OpenSpec + Superpowers 骨架已初始化，尚无业务代码。

## Tech Stack

| 项 | 选型 | 备注 |
|---|---|---|
| 语言/运行时 | TBD | 由首个 change 决定并回填 |
| 后端 | TBD | |
| 前端 | TBD | |
| 数据库 | TBD | |
| 测试框架 | TBD | 定稿前 `scripts/check.sh` 只做占位校验 |

## Project Conventions

- **代码**：优先遵循所选生态的官方风格；注释解释"为什么"，不复述"是什么"。
- **分支/提交**：conventional commits（`feat:` / `fix:` / `docs:` …）；一个 change 对应若干可回溯提交，提交信息带 change-id。
- **目录**：业务代码只进 `src/`；规格只进 `openspec/`；方法只进 `skills/`；工程外壳只进 `harness/` 与 `scripts/`。
- **命名**：change-id 用 kebab-case 动词开头（`add-`、`refactor-`、`fix-`）。

## Important Constraints

- 离线/弱网友好：不引入必须由外部 SaaS 才能跑通的流程。
- 单人 + AI 协作优先：任何约定必须能靠本仓库文件自解释，不依赖外部 wiki。
- 依赖最小化：新增依赖必须在所属 change 的 design.md 里说明理由。

## Workflow

需求先进 `openspec/changes/`（proposal → spec deltas → tasks），批准后实现，
完成即归档进 `openspec/changes/archive/` 并更新 `openspec/specs/`。
完整规则见 `openspec/AGENTS.md`。

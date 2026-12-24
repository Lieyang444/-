# AGENTS.md — Agent 总入口

任何 AI 编码代理进入本仓库，**先按此顺序读**：

1. `AGENTS.md`（本文件）— 硬规则与导航
2. `openspec/project.md` — 项目上下文（技术栈、约定、约束）
3. `openspec/AGENTS.md` — 规格工作流（变更怎么提、spec 怎么写）
4. `harness/` — 环境契约、命令面、反馈回路、护栏
5. `skills/README.md` — 可用技能清单；**执行任何阶段性动作前先查对应 SKILL.md**

## 硬规则（不可协商）

1. **No spec, no code.** 没有已批准的 change（`openspec/changes/<id>/` 且用户已确认 tasks）不得写 `src/` 业务代码。探索、读码、草稿设计不受限。
2. **完成 = 证据。** 声称"完成/修复/通过"前，必须实际运行 `scripts/check.sh`（或 change 中指定的验证命令）并展示输出。参见 `skills/verification-before-completion/`。
3. **TDD。** 新增/修改行为先写失败测试再实现（例外须在 change 的 proposal 里声明理由）。参见 `skills/test-driven-development/`。
4. **环境事实以 `harness/env.md` 为准。** 版本、端口、PATH 等以其记录为准，发现漂移先修正文档再继续。
5. **最小改动。** 只改与当前 change 相关的代码；顺手重构、升级依赖需另开 change。
6. **护栏优先。** `harness/guardrails.md` 列出的操作（删库、force push、改 CI 密钥等）一律先征得用户同意。
7. **一次一个 change。** 上下文里只推进一件事；发现新问题记入 `openspec/changes/` 草案或 TODO，不顺手做。

## 动作 → 技能 映射

| 所处阶段 | 必须先加载的技能 |
|---|---|
| 需求模糊、设计新功能 | `skills/brainstorming/` |
| 设计已批准，拆任务 | `skills/writing-plans/` |
| 按 tasks.md 实现 | `skills/executing-plans/` + `skills/test-driven-development/` |
| 遇到 bug / 测试挂了 | `skills/systematic-debugging/` |
| 提交 / 合并前 | `skills/requesting-code-review/` |
| 宣布任何任务完成前 | `skills/verification-before-completion/` |

## 生命周期速查

```
想法 → (brainstorming) → openspec/changes/<id>/ 起草
     → 用户批准 proposal+tasks → (TDD 实现, 每步 check.sh)
     → 自检 + code review → 归档 changes/archive/YYYY-MM-DD-<id>/
     → deltas 合入 openspec/specs/（新的系统事实源）
```

## 命令面（详见 harness/commands.md）

```bash
scripts/check.sh    # 统一验证：lint + 测试 + 构建（唯一"绿"的标准）
```

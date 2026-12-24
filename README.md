# my-first-project

一个以 **Harness + OpenSpec + Superpowers** 三层理念初始化的 AI Coding 项目骨架。
目标：让 AI 编码代理在「可约束、可验证、可复现」的环境中工作，而不是靠聊天记忆写代码。

## 三层理念

| 层 | 参考 | 回答的问题 | 落点 |
|---|---|---|---|
| **Harness（约束层）** | Harness Engineering：模型之外的一切工程化外壳 | AI 如何**可靠地跑起来**：环境、动作面、反馈回路、护栏 | `AGENTS.md`、`harness/`、`scripts/` |
| **OpenSpec（规格层）** | [Fission-AI/OpenSpec](https://github.com/Fission-AI/OpenSpec) | **建什么**：先对齐需求再写代码，spec 是唯一事实源 | `openspec/` |
| **Superpowers（方法层）** | [obra/superpowers](https://github.com/obra/superpowers) | **怎么干**：头脑风暴 → 计划 → TDD → 调试 → 审查 的可组合技能 | `skills/` |

三者关系：**OpenSpec 定义目标状态，Superpowers 规定工作动作，Harness 提供运行环境与反馈护栏。**

## 目录结构

```
my-first-project/
├── AGENTS.md                # 唯一入口：任何 agent 先读这里（阅读顺序 + 硬规则）
├── openspec/                # 规格层（SDD）
│   ├── project.md           #   项目上下文：技术栈、约定、约束
│   ├── AGENTS.md            #   OpenSpec 工作流与 spec 格式规范
│   ├── specs/               #   已归档的"系统当前行为"（事实源）
│   └── changes/             #   进行中的变更（proposal/tasks/design/spec deltas）
│       ├── templates/       #     新 change 的四个模板
│       └── archive/         #     已完成变更（YYYY-MM-DD-名称）
├── skills/                  # 方法层（每技能一个目录 + SKILL.md，带 frontmatter）
│   ├── using-skills/        #   元技能：技能如何被加载/触发
│   ├── brainstorming/       #   动手前澄清意图
│   ├── writing-plans/       #   拆成可执行的小步任务
│   ├── executing-plans/     #   按计划逐项执行 + 复核
│   ├── test-driven-development/  # RED-GREEN-REFACTOR
│   ├── systematic-debugging/     # 四阶段根因分析
│   ├── requesting-code-review/   # 提交前自检清单
│   └── verification-before-completion/ # 声称完成前必须拿证据
├── harness/                 # 约束层
│   ├── env.md               #   环境契约：工具、版本、端口、环境变量
│   ├── commands.md          #   统一命令面：setup/run/test/check
│   ├── feedback.md          #   反馈回路：改什么 → 跑什么验证
│   └── guardrails.md        #   护栏：禁止事项、危险操作、提交纪律
├── scripts/
│   └── check.sh             #   统一验证入口（所有"完成"以它为准）
├── docs/
│   └── workflow.md          #   端到端流程：一句话需求 → 归档
└── src/                     # 应用代码（首个 change 批准后再出现）
```

## 快速开始

1. 和 agent 说清楚你想做什么 → agent 按 `skills/brainstorming` 澄清意图；
2. 意图清晰后按 `openspec/AGENTS.md` 在 `openspec/changes/<change-id>/` 起草变更（proposal + spec deltas + tasks）；
3. **你审阅并批准**后，agent 按 `skills/executing-plans` + TDD 实现，每步跑 `scripts/check.sh`；
4. 完成后归档 change，spec deltas 合入 `openspec/specs/`，成为下一轮的事实源。

> 本骨架是理念的手写落地，不依赖任何 CLI。日后想换官方工具，可直接运行
> `npm install -g @fission-ai/openspec@latest && openspec init`，目录形状与本项目兼容。

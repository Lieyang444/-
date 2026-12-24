---
name: using-skills
description: 会话开始、或面对任何阶段性工作之前加载——用于确定"当前动作应受哪个技能约束"。
---

# Using Skills

## 规则

1. **先查技能，再动手。** 任何非平凡动作（写代码、修 bug、拆任务、宣布完成）前，
   对照 `skills/README.md` 索引判断是否有技能约束此动作；有则先读该 SKILL.md。
2. 技能是**强制流程**。与"我觉得这样更快"冲突时，以技能为准；确要偏离，向用户说明并获认可。
3. 多技能可叠加（如 executing-plans + TDD）；约束更严的优先生效。

## 判别速查

- 要写**新行为**代码？→ brainstorming（没设计）/ writing-plans（有设计没任务）
- 有 tasks.md 在手？→ executing-plans（+ test-driven-development）
- 有东西**坏了**？→ systematic-debugging
- 想说**"完成了"**？→ verification-before-completion（无条件）

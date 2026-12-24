# workflow.md — 端到端流程（一句话需求 → 归档）

三层在同一个循环里各司其职：

```
用户一句话需求
   │
   ▼
[Superpowers] skills/brainstorming          … 问出真实意图，回放确认
   │
   ▼
[OpenSpec]    openspec/changes/<id>/ 起草    … proposal + spec deltas + tasks
   │            （技术抉择写 design.md；范围外想法记非目标）
   ▼
★ 人工闸门：用户批准 proposal 与 tasks ★     … 未批准不得碰 src/
   │
   ▼
[Superpowers] executing-plans + TDD 循环     … 红→绿→重构，每项带验证输出
   │[出错]  systematic-debugging（四阶段，先复现后修）
   ▼
[Harness]     scripts/check.sh 全绿          … 唯一"绿"的标准（feedback.md 映射表）
   │
   ▼
[Superpowers] requesting-code-review         … 自看 diff，按严重度报告
[Superpowers] verification-before-completion … 贴命令与输出，不写形容词
   │
   ▼
[OpenSpec]    归档：deltas 合入 specs/，
              change 移入 changes/archive/YYYY-MM-DD-<id>/
   │
   ▼
specs/ 成为下一轮的唯一事实源 → 回到顶部
```

## 各层在流程中的职责边界

| 阶段 | OpenSpec 说 | Superpowers 说 | Harness 说 |
|---|---|---|---|
| 想清楚 | 需求写成 Requirement/Scenario | brainstorming 提问法 | 约束以 env.md 为准 |
| 拆计划 | tasks.md 格式与粒度 | writing-plans 标准 | 每项标注验证命令 |
| 实现 | artifacts 与代码同步更新 | TDD、逐项执行 | 命令面只有 commands.md 那几个 |
| 验证 | Scenario 逐条对验 | verification 技能 | feedback.md 映射 + check.sh |
| 收尾 | archive + specs 更新 | code-review 清单 | guardrails 管提交纪律 |

## 为什么这样组合

- 只有 OpenSpec：规格很美，执行走样（跳步、假完成）→ 用 Superpowers 强制过程。
- 只有 Superpowers：流程正确但"跑不起来/验证不了"→ 用 Harness 提供环境与反馈。
- 只有 Harness：跑得快但方向错 → 用 OpenSpec 先对齐目标。

# OpenSpec 工作流规范（本目录的运作手册）

> 理念参考 [Fission-AI/OpenSpec](https://github.com/Fission-AI/OpenSpec)：
> **先对齐、再动手（Agree before you build）**；流动不僵化、迭代不瀑布、轻量优先、brownfield 友好。

## 核心概念

| 概念 | 含义 | 位置 |
|---|---|---|
| **Spec** | 系统**当前**行为的唯一事实源（已生效的事实） | `openspec/specs/<capability>/spec.md` |
| **Change** | 一次进行中的变更提案（含对 spec 的增删改） | `openspec/changes/<change-id>/` |
| **Delta** | change 对 spec 的增量，归档时合入 specs/ | `changes/<id>/specs/<capability>/spec.md` |
| **Archive** | 已完成变更的历史留档 | `changes/archive/YYYY-MM-DD-<change-id>/` |

## Change 目录结构

```
openspec/changes/<change-id>/
├── proposal.md      # Why + What（必备）：问题、范围、非目标
├── tasks.md         # 实施清单（必备）：编号小步，实现时逐项打勾
├── design.md        # 技术方案（可选：跨模块/有技术抉择时写）
└── specs/
    └── <capability>/spec.md   # spec delta：ADDED / MODIFIED / REMOVED Requirements
```

模板见 `changes/templates/`。新 change 从模板复制起步。

## 生命周期（propose → apply → archive）

1. **propose**：创建 `changes/<change-id>/`，写 proposal + deltas + tasks。
   需求模糊时先执行 `skills/brainstorming/`；拆解任务时执行 `skills/writing-plans/`。
2. **review**：人类审阅。**未经用户明确批准不得进入 apply。**
3. **apply**：按 `tasks.md` 顺序实现（TDD），每步跑验证；
   实现中发现设计不对 → **先改 artifacts（proposal/design/tasks/deltas）再继续写码**，保持文档与代码同步。
4. **archive**：全部任务完成且 `scripts/check.sh` 通过后——
   a. 将 deltas 合入 `openspec/specs/<capability>/spec.md`（ADDED 追加；MODIFIED 用新块整体替换同名 Requirement；REMOVED 删除）；
   b. 把整个 change 目录移动到 `changes/archive/YYYY-MM-DD-<change-id>/`。

## Spec 格式（纯 Markdown，无特殊语法）

- 一个 capability 一个目录：`specs/auth/spec.md`、`specs/home/spec.md`…
- Requirement 用 **SHALL** 陈述可验收行为；每个 Requirement **至少一个 Scenario**。

```markdown
## Requirements

### Requirement: 游客可浏览首页热榜
系统 SHALL 在未登录状态下返回首页热榜数据（公开只读）。

#### Scenario: 未登录访问
- **WHEN** 匿名用户 GET /api/home
- **THEN** 返回 200 且包含 hotAttractions 列表
```

### Delta 格式（change 内的 specs/）

用三个固定小节标记增删改：

```markdown
## ADDED Requirements
### Requirement: …（新需求全文）
#### Scenario: …

## MODIFIED Requirements
### Requirement: …（与 specs/ 中同名的 Requirement，写**修改后的全文**）

## REMOVED Requirements
### Requirement: …（将被删除的原名）
```

## 质量自检（提交审阅前逐项核对）

- [ ] proposal 说清 Why / What / **非目标**
- [ ] 每个 Requirement 可客观验收（能判定真假，不是"体验好"这类空话）
- [ ] 每个 Requirement ≥1 个 Scenario（WHEN/THEN 具体到可测试）
- [ ] tasks.md 每项 ≤ 半天粒度，含验证方式
- [ ] delta 中 MODIFIED 块与将替换的原 Requirement 同名
- [ ] 不违背 `project.md` 的 Important Constraints

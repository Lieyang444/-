# skills/ — 可组合的工作方法库

> 理念参考 [obra/superpowers](https://github.com/obra/superpowers)：
> 技能是**强制工作流，不是建议**。执行对应阶段动作前，先加载并遵守相应 SKILL.md。

## 格式约定

每个技能一个目录，内含 `SKILL.md`：

```markdown
---
name: skill-name        # kebab-case，与目录同名
description: 一句话说明"何时必须使用本技能"（触发条件写在前面）
---
正文：流程 checklist + 反模式
```

`description` 决定何时触发，必须写清**触发时机**而非仅功能描述。

## 技能索引

| 技能 | 何时触发（强制） |
|---|---|
| `using-skills` | 会话开始 / 不确定该用哪个技能时 |
| `brainstorming` | 任何新行为、新组件、新接口动代码之前 |
| `writing-plans` | 设计获批准之后、写第一行代码之前 |
| `executing-plans` | 按已批准的 tasks.md 实现时 |
| `test-driven-development` | 实现任何有行为的代码时（RED-GREEN-REFACTOR） |
| `systematic-debugging` | 遇到任何 bug、测试失败、行为异常时（禁止瞎猜改） |
| `requesting-code-review` | 提交、合并、或里程碑完成时 |
| `verification-before-completion` | **宣布任何工作完成之前**（最后一次动作之后） |

## 基本工作流（顺序即流程）

```
brainstorming → [spec: propose/批准] → writing-plans
→ executing-plans + test-driven-development（循环）
→ systematic-debugging（出错时插入）
→ requesting-code-review → verification-before-completion → [spec: archive]
```

## 与 IDE 技能注册的关系

本目录是**正文**（唯一事实源）。IDE 的技能扫描器读的是项目级技能目录
`.codebuddy/skills/<name>/SKILL.md`——那里每个技能只有一个注册入口，
内容是触发用的 `description` ＋ 一句"必须先读本目录同名 SKILL.md"。

新增技能时两处都要建同名目录；改流程只改本目录，改触发词才动 `.codebuddy/`。
技能列表在会话启动时扫描，改完注册入口需重新加载窗口才生效。详见 `.codebuddy/skills/README.md`。

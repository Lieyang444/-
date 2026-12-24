---
name: executing-plans
description: 已批准的 tasks.md 在手、开始写实现时使用——按项推进并逐项验证，不偏离计划。
---

# Executing Plans（照单执行 + 逐项验证）

## 流程

1. **先复述计划。** 把 tasks.md 的剩余项和目标复述一遍，确认理解一致（发现矛盾先停下问）。
2. 一次只做一个任务项：
   - 按 `test-driven-development` 先写失败测试
   - 实现到该测试通过（最小代码）
   - 跑该任务的验证命令，看到真实输出才打勾
3. 每项完成做一次小提交（提交信息带 change-id）。
4. 每完成一个阶段跑 `scripts/check.sh`，别攒到最后一次性爆雷。
5. 全部完成后 → `requesting-code-review` → `verification-before-completion` → 归档。

## 遇到偏离怎么办

| 情况 | 做法 |
|---|---|
| 任务描述与实际不符 | 停下，更新 tasks.md（或 design.md），说明后继续 |
| 发现更好的方案 | 告诉用户并说明代价；**不擅改范围** |
| 被 bug 卡住 | 转 `systematic-debugging`，不要靠改改试试 |
| 需要新增依赖/改约定 | 先更新 `openspec/project.md` / design.md，取得同意 |

## 反模式

- 一口气做完 5 项再统一测试。
- 打勾但没跑过验证。
- 顺手重构无关文件（属于另一个 change）。
- "应该没问题"当作通过——必须有命令输出。

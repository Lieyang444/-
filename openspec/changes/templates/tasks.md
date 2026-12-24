# Tasks: <change-id>

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。

## 1. <阶段名，如"数据层">

- [ ] 1.1 <具体动作，含文件路径> — 验证：<命令或观察点>
- [ ] 1.2 <…> — 验证：<…>

## 2. <阶段名，如"接口层">

- [ ] 2.1 <…> — 验证：<…>

## 9. 收尾

- [ ] 9.1 `scripts/check.sh` 全绿
- [ ] 9.2 按 `skills/requesting-code-review/` 自检一遍 diff
- [ ] 9.3 归档：deltas 合入 specs/，目录移入 archive/（见 openspec/AGENTS.md）

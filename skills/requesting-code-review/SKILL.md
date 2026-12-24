---
name: requesting-code-review
description: 提交、合并、推送或一个里程碑完成时使用——在把这些状态呈交给用户之前先自检 diff。
---

# Requesting Code Review（先自我评审，再交人）

## 评审自己的 diff

```bash
git diff <base>...HEAD        # 只看本 change 引入的内容
git log --oneline <base>..HEAD
```

逐项核对：

- [ ] **范围**：diff 里只有本 change 的东西？无顺手重构、无无关格式化、无调试残留（print/TODO/注释掉的代码）。
- [ ] **spec 一致**：实现与 `changes/<id>/specs/` 的 Requirement/Scenario 一一对应；有偏差已同步文档。
- [ ] **测试**：每个行为改动都有测试；测试断言的是行为不是实现；没有为通过而放宽断言/跳过用例。
- [ ] **错误处理**：外部输入有校验；失败路径有明确错误码/提示，不吞异常。
- [ ] **安全**：无硬编码密钥/token；无 `rm -rf`、`force push` 等危险脚本残留；SQL 参数化；输出转义。
- [ ] **数据**：迁移可重复执行、可回滚；不改动无关表。
- [ ] **命名与重复**：新名字与仓库既有术语一致（对照 `openspec/project.md`）；没有复制粘贴第二次。
- [ ] **文档**：新增约定/依赖/环境变量已回写 `project.md` / `harness/env.md` / `commands.md`。

## 交付时向用户报告

1. 本 change 做了什么（对照 tasks.md 完成项）
2. 实际跑过的验证命令与关键输出
3. 按严重度列出的遗留问题（Critical 会阻塞归档）
4. 下一步建议（归档 / 后续 change）

## 收到评审意见时

- 先复述确认理解，再改；每条意见都要落到 diff 或明确说明不改的理由。
- 新意见扩大范围 → 记入下一个 change，不在本 change 夹带。

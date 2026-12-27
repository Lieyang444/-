# Proposal: <change-id>

## Why（为什么现在做）

<当前的问题/机会。写给两周后的自己和 AI 看：什么不变会一直难受。>

## What Changes（改什么）

- <用户能感到的变化 1>
- <用户能感到的变化 2>

## 非目标（明确不做什么）

- <本次刻意不覆盖的内容，防止范围蔓延>

## 影响面

- 受影响 specs/capability：<如 specs/home、specs/auth，或"全新 capability: xx">
- 受影响代码/系统：<模块、接口、数据库表>
- 风险与回滚：<主要风险 + 出问题怎么退>

> **封套化硬门（`specs/api-contract` R6 S6.2）**：若本提案要把某能力或全站的成功体包成统一封套，
> 「影响面」SHALL 逐条列出受影响的能力 spec 及其 Scenario 编号（如 `specs/auth S2.1`）并整块修订对应
> `specs/<capability>/spec.md` delta；只改实现不改 spec 的封套化在提案评审阶段由 `scripts/check.sh` 第 3 节驳回。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

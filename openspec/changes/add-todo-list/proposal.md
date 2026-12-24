# Proposal: add-todo-list

## Why（为什么现在做）

需要一个最小可用的个人待办清单作为本项目的首个业务模块：验证 OpenSpec → TDD → 归档 全流程，
同时为后续模块提供认证、错误体、分页等横切约定的第一个落地样板。

## What Changes（改什么）

- 新增 Todo 单用户私有 CRUD 模块：创建、状态过滤分页列表、乐观锁部分更新、硬删除
- 新增数据表 `todo` 与 `POST/GET/PATCH/DELETE /api/todos` 四端点
- 确立统一错误体 `{code, message, fieldErrors?}` 与驼峰命名规范（前后端/DB 一致）

## 非目标（明确不做什么）

见 `specs/todo/spec.md` 第 1 节"不包含"清单：无协作、无提醒/子任务/标签/分组、无批量、无软删除、无离线合并。

## 影响面

- 受影响 specs/capability：全新 capability `todo`（归档时创建 `openspec/specs/todo/spec.md`）
- 受影响代码/系统：`src/` 内新模块 + 数据库迁移一份；依赖已登录身份（auth 为前置依赖，最小实现另行拆任务）
- 风险与回滚：新表新端点，无存量数据风险；回滚 = 下线端点 + drop 表

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现

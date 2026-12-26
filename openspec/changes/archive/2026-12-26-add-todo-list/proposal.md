# Proposal: add-todo-list

> v2：已并入 2026-12-24 spec 评审修订（限流/配额/单查端点/游标签名/DB 类型映射等）。

## Why（为什么现在做）

需要一个最小可用的个人待办清单作为本项目的首个业务模块：验证 OpenSpec → TDD → 归档 全流程，
同时为后续模块提供认证、错误体、分页、限流等横切约定的第一个落地样板。

## What Changes（改什么）

- 新增 Todo 单用户私有 CRUD 模块：创建、状态过滤游标分页列表、**单条查询**、乐观锁部分更新（幂等无操作返回 200）、硬删除
- 新增数据表 `todo`（utf8mb4、DATETIME(3)、`idx_user_done_created`）与 5 个端点
- 限额防线：写限流 30/min + 读 120/min（429 + Retry-After）、单用户 5000 条配额（409）、请求体 64KB（413）
- 确立统一错误体 `{code, message, fieldErrors?, traceId?}`（5xx 仅固定文案 + traceId）与驼峰命名规范（前后端/DB 一致）
- 游标为 HMAC 签名 + userId 绑定 + 15 分钟过期

## 非目标（明确不做什么）

见 `specs/todo/spec.md` 第 1 节"不包含"清单：无协作、无提醒/子任务/标签/分组、无批量、无软删除、无离线合并、无服务端创建去重（双击防重属前端）。

## 影响面

- 受影响 specs/capability：全新 capability `todo`（归档时创建 `openspec/specs/todo/spec.md`）
- 受影响代码/系统：`src/` 内新模块 + 数据库迁移一份；依赖已登录身份（auth 为前置依赖，最小实现另行拆任务）；**限流需要跨请求状态（内存计数即可，MVP 单实例）**
- 内容审核范围声明（全局约定 A4 要求）：Todo 文本**仅创建者本人可见、无公开面，本期不接内容审核**；若未来出现任何共享/公开途径，须另开 change 补审核
- 埋点（全局约定 A5）：前端 CRUD 动作接 `track(event, props)`，事件名 `todo_create` / `todo_toggle` / `todo_delete`，进 `docs/tracking-events.md`；服务端本期不新增事件
- 文案（全局约定 A1）：接口不做 i18n，错误响应只带稳定 `code` + 英文 fallback `message`，前端按 code 查字典渲染 en/zh
- 风险与回滚：新表新端点，无存量数据风险；回滚 = 下线端点 + drop 表。限流误伤风险通过 30/min 宽松阈值 + Retry-After 缓解

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现
      ——2026-12-26 用户指令"提交并实现"：批准实现，且与 MVP 关系的裁决 = 照做。
      批准期重写 tasks.md（v1 地基四项复用先行 change 已落成）并新增 design.md，
      对 spec v2 的三处落点偏离（`/api/v1` 前缀、游标复用 CursorService、UUIDv7）
      与其余裁决见 `design.md` D1–D16。

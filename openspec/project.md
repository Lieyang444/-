# Project: my-first-project

> 本文件是 AI 的项目上下文。所有 change 的 proposal/design 默认继承这里的约定。
> 约定变化时**先更新本文件**，再改代码。

## Project Overview

- 愿景：（待首个业务 change 明确；当前为 AI Coding 工程骨架 + Todo 模块进行中）
- 当前状态：三层骨架就绪；`add-todo-list` change 待批准。

## 全局约定（所有模块共用）

| # | 约定 | 内容 |
|---|---|---|
| A1 | 语言 | UI 与内容**默认英文**；用户可见辅助文案 zh 双语；接口**不做 i18n 框架**——响应只带稳定 `code`，文案由前端字典文件按 code 映射（5xx 的 `message` 为英文固定文案） |
| A2 | 端形态 | 移动优先响应式 Web（PWA），不做原生 App |
| A3 | 鉴权 | 邮箱 + 密码注册登录（Spring Security + JWT）；游客可浏览公开内容，**提问/发帖等写行为需登录**；私有模块（如 Todo）对游客一律 401 |
| A4 | 内容审核 | UGC（帖子/评论）与 AI 输出统一过内容安全接口（阿里云/腾讯云天盾类），命中即拦并提示——**上线前一票否决项**。范围只含"会公开展示或 AI 生成"的内容；纯私有文本（如 Todo）是否在范围内须在所属 change 的 proposal 显式声明 |
| A5 | 埋点 | 全站事件统一走 `track(event, props)`；核心事件表由各模块 change 增补进 `docs/tracking-events.md`（待建），命名 `域_动作`（如 `todo_create`） |
| A6 | 坐标 | 经纬度仅存储与前端传参；地图渲染用 iframe 嵌入高德/腾讯网页版（规避自建地图资质），**本期不自绘地图**；涉及坐标的表用 WGS84，`DECIMAL(9,6)` |

## Tech Stack

| 项 | 选型 | 备注 |
|---|---|---|
| 语言/运行时 | Java 21（本机 JDK 25） | A3 定了 Spring 系 |
| 后端 | Spring Boot + Spring Security + JWT，端口 **8090**（仅内网） | A3；RAG 走自研 OpenAI 兼容 HTTP 客户端（`embed/OpenAiEmbeddingClient`、`qa/OpenAiLlmChatClient`），**未引 Spring AI**（2026-12-25 按 `drafts/attraction-guides` D5 校准） |
| 前端 | **Next.js（App Router + TS）SSR + ISR + PWA**，dev :3002 + 字典文件（en 默认 / zh 辅助） | A1、A2；v2 修订（revise-stack-nextjs，2026-12-24） |
| 数据库 | MySQL 8.4 本机 :3306，utf8mb4；RAG 向量与业务同库：`doc_embeddings.embedding` 为 **JSON 列** ＋ 应用层 cosine（`RagSearchService`） | 迁移用 Flyway；向量维度随 `AI_EMBED_MODEL`（不钉死在 schema）；"不引新中间件"达成，规模化换 ANN 索引须另立 change |
| 通信 | RESTful `/api/v1`，JSON 驼峰，游标分页；跨域与鉴权方案 | 见 `docs/architecture.md` §3–§4 |
| 测试框架 | 后端 JUnit5 接口测试（`mvn test`，需本机 MySQL）；前端 vitest 单测 ＋ Playwright 浏览器 E2E（`frontend/tests/e2e/`） | 单一入口 `scripts/check.sh` 只收 mvn/typecheck/vitest；**浏览器 E2E 不入自动门禁**（用户 2026-12-24 指令，手工 `npm run test:e2e` 触发）；后端**覆盖率地板**（BUNDLE `LINE ≥ 0.90`、`BRANCH ≥ 0.75`，ratchet 只升不降，阈值在 `backend/pom.xml`）随 `mvn test` 生效，**不是新增的门禁阶段**（见 `specs/quality-gates`） |
| 内容安全 | 阿里云/腾讯云天盾类接口 | A4，接口适配层随含 UGC 的 change 落地 |

## Project Conventions

- **代码**：优先遵循所选生态的官方风格；注释解释"为什么"，不复述"是什么"。
- **分支/提交**：conventional commits（`feat:` / `fix:` / `docs:` …）；一个 change 对应若干可回溯提交，提交信息带 change-id。
- **接口**：错误体统一 `{code, message, fieldErrors?, traceId?}`；`code` 为 UPPER_SNAKE 稳定契约，客户端逻辑只依赖 `code` 不依赖 `message`。
- **命名**：JSON 字段与 DB 列统一驼峰；change-id 用 kebab-case 动词开头（`add-`、`refactor-`、`fix-`）。
- **目录**：业务代码只进 `src/`；规格只进 `openspec/`；方法只进 `skills/`；工程外壳只进 `harness/` 与 `scripts/`。

## Important Constraints

- **内容审核是一票否决项**（A4）：含公开 UGC / AI 输出的模块，未接审核不得上线。
- **不自绘地图**（A6）：任何"地图渲染"需求一律 iframe 嵌入。
- 离线/弱网友好：不引入必须由外部 SaaS 才能跑通的**核心链路**（内容审核属 A4 例外，且需失败兜底策略）。
- 单人 + AI 协作优先：任何约定必须能靠本仓库文件自解释，不依赖外部 wiki。
- 依赖最小化：新增依赖必须在所属 change 的 design.md 里说明理由。

## Workflow

需求先进 `openspec/changes/`（proposal → spec deltas → tasks），批准后实现，
完成即归档进 `openspec/changes/archive/` 并更新 `openspec/specs/`。
完整规则见 `openspec/AGENTS.md`。

# env.md — 环境契约

> 唯一事实源：工具版本、路径、端口、环境变量。agent 不得凭记忆假设环境；
> 发现实际与本文不符，先核实并更新本文，再继续工作。

## 本机事实（初始化时探测，2026-12-24）

| 项 | 值 | 验证命令 |
|---|---|---|
| OS | Windows 11（Git Bash 环境执行 shell） | `uname -s` |
| Node.js | v26.15.1（**不在 bash 默认 PATH**） | `export PATH="/c/Program Files/nodejs:$PATH" && node -v` |
| npm | 11.21.3 | 同上，`npm -v` |
| Java | JDK 25（工程目标 release 21） | `java -version` |
| Maven | 可用（mvn -v） | `mvn -v` |
| MySQL | 8.4.9 本机（root/123456 为本地开发凭据，勿用于任何远程） | `mysql --version` |

## 项目登记（add-project-scaffold 回填，2026-12-24）

| 项 | 值 |
|---|---|
| 后端端口 | 8090（避开 8080/8081/3000/3001 已占用端口；`application.yml` 默认值与此一致） |
| 前端端口 | 3002（Next.js；3000/3001 已占用，3002 已实测空闲 2026-12-24；原 Vite :5173 随 revise-stack-nextjs 废弃，代码迁移见该 change tasks §3） |
| 数据库名 | TBD（骨架未接库；todo change 引入 MySQL schema 时登记） |
| 必需环境变量 | 见 `.env.example`：后端 `SERVER_PORT`（`REQUIRE_BFF_CLIENT` 生产置 true、`CORS_ALLOWED_ORIGIN` 仅本地直连联调时设；`AI_*`/`MODERATION_*` 随 add-ai-assistant 启用）+ 前端 `PORT` / `BACKEND_API_BASE`（全部有本地默认值，可不设） |

## 约定

- 端口/库名/环境变量只在本文件与 `.env.example` 登记；代码里的默认值必须与此一致。
- 需要新工具链（如 pnpm、docker）→ 在所属 change 的 design.md 声明，装好后回填本文。
- 任何"我这跑得通"的争议，以在**干净 shell 里重跑验证命令**的结果为准。

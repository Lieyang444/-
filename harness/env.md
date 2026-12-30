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
| 前端端口 | 3000（Next.js；2026-12-24 用户指定切回 3000 并实测空闲——历史上 3000/3001 曾被占才迁 3002；原 Vite :5173 随 revise-stack-nextjs 废弃，代码迁移见该 change tasks §3） |
| 数据库名 | `wanderchina`（开发；2026-12-25 由 `myfirstproject` mysqldump 全量搬迁含 flyway_schema_history，22/22 表行数对账一致；原型 13 表曾改名 `wanderchina_legacy` 存底，2026-12-25 冒烟验证后经用户确认连同旧库 `myfirstproject` 一并 DROP，本机现仅存 `wanderchina`+`myfirstproject_test` 两库）/ `myfirstproject_test`（接口测试固定用，基类 clean→migrate 自重建；test 钉 `ddl-auto=none`，dev 为 `update`）。本机 MySQL 8.4 root/123456，JDBC `createDatabaseIfNotExist=true` 首启自动建库 |
| 测试依赖 | **后端接口测试需本机 MySQL(3306) 运行**（Flyway 真实迁移；无 Docker，不用 Testcontainers）。测试库与开发库分离，基座每用例清表 |
| 前端依赖 | 运行时仅 `next`/`react`/`react-dom` + 两个 self-host 字体包；`lucide-react@^1.96.0` 由 add-post-engagement-ui 引入（图标 `ThumbsUp`/`ThumbsDown`/`Bookmark`/`BookmarkCheck`，理由与体积口径见该 change design D1）。测试侧刻意不装 jsdom/@testing-library——vitest 跑 node 环境，可测逻辑全部收在 `src/lib/*.ts` 纯函数（design D2） |
| 必需环境变量 | 见 `.env.example`：后端 `SERVER_PORT` / `DB_URL` / `DB_USER` / `DB_PASSWORD` / `JWT_SECRET`（生产必注入；全部有本地默认值，可不设；`REQUIRE_BFF_CLIENT` 生产置 true（`application-prod.yml` 已钉）、`CORS_ALLOWED_ORIGIN` 仅本地直连联调时设；`SPRINGDOC_ENABLED` **默认 false**（基线即关文档与 Swagger UI；本地要调 Swagger 显式传 `SPRINGDOC_ENABLED=true`，`application-test.yml` 已钉占位符键为 true 供契约快照/文档测试，`OpenApiDisabledTest` 负责 S4.1/S4.2）；`app.insecure-allowed` 默认 false，本地开发要用不安全默认密钥/口令裸起时显式传 `--app.insecure-allowed=true`（禁用于生产，详见下方约定）；AI 侧按**端点前缀**分组共 12+2 枚（`AI_{CHAT,EMBED,VISION,MODERATION}_{MODEL,BASE_URL,API_KEY}` + `AI_MODERATION_TIMEOUT_MS` / `AI_VISION_TIMEOUT_MS`，逐一对齐 `application.yml:128-152` 实读占位符；不存在 `AI_BASE_URL`/`MODERATION_*` 这种全局名，写它不生效）——同前缀 `*_MODEL` + `*_BASE_URL` 齐备即"已配置"，`*_API_KEY` 可空以兼容本地无鉴权端点；**`AI_EMBED_*` 缺失时 RAG 索引消费者静默空转**（outbox 只积压、`doc_embeddings` 保持 0 行、提问全走兜底轨且不报错），详见 `.env.example` 的 AI 段与 expand-rag-knowledge-base；`EMAIL_VERIFICATION_REQUIRED` 默认 false、`EMAIL_VERIFICATION_LINK_BASE` 默认 `http://localhost:3000/verify-email`，`SPRING_MAIL_*` 缺省即发信落日志（`LogMailSender`，本地从日志行取链接）——均随 add-account-security 启用，详见 `.env.example` 注释）+ 前端 `PORT` / `BACKEND_API_BASE` |
| AI 写作辅助与工具循环（add-ai-writing-and-attraction-tools，2026-12-29 回填） | **没有第 5 组端点判据**：`POST /api/v1/ai/assist` 与对话侧 resolve pass 复用 `AI_CHAT_MODEL` + `AI_CHAT_BASE_URL`（同"已配置"口径、每调用现读，`AI_CHAT_API_KEY` 可空）。护栏常量在 `application.yml` 的 `app.ai.assist.*`，本轮刻意不开 env 名：`max-content-codepoints=8000`（S9.3 输入上限）/ `titles=3`（S9.1）/ `tags=5`（S9.8，取值域限 `tags` 字典 name）/ `polish-timeout-ms=12000`（非流式单次上限）/ `tool-rounds=2`（S10.3 轮次上限）。限流另加专属桶 `app.rate-limit.ai-assist-per-min=20`（键 `u:sub`）；已知耦合：`JwtAuthFilter` 对所有已认证非安全方法仍计全局 `authWriteLimiter`（用户定调不开路径豁免，见该 change proposal 批准节） |

## 约定

- 端口/库名/环境变量只在本文件与 `.env.example` 登记；代码里的默认值必须与此一致。
- **本地 opt-out（harden-backend-for-public-launch R1）**：`ProdConfigGuard` 不看 profile、默认强制——
  默认 JWT 串 / 本地 DB 口令 / 弱密钥在位时裸起直接拒启动。本地开发确需沿用不安全默认值时传
  `SPRING_BOOT_RUN_ARGUMENTS="--app.insecure-allowed=true"` 或 java 启动参数 `--app.insecure-allowed=true`；
  `application-test.yml` 固定 `app.insecure-allowed: true`（测试库口令/短密钥为既有事实）。
  本地调 Swagger / `/v3/api-docs` 显式传 `SPRINGDOC_ENABLED=true`（基线默认 false）。
  仓库无独立 `backend/README.md`，上述启动口径统一登记在本文件，不另建第二份事实源。
- JDBC URL 时区参数必须成对：`connectionTimeZone=UTC`（驱动读写换算）+ `forceConnectionTimeZoneToSession=true`（真正 SET 会话时区）。只写前者时 `NOW()` 仍按系统 +08:00，与 UTC 存量 DATETIME 差 8 小时（16C 的 s2_1 集成测试实测踩中）。
- 需要新工具链（如 pnpm、docker）→ 在所属 change 的 design.md 声明，装好后回填本文。
- **跑 `mvn test` / `scripts/check.sh` 前的两项本机前置**（缺任一项都会以"个别测试类整批
  `Failed to load ApplicationContext`"的面貌出现，与被测代码无关）：
  ① **Redis 必须在 `localhost:6379` 运行**（`spring.data.redis` 指向它；本机发行版在仓库同级
  `redis-8.12.2/`，起服务 `./redis-server.exe --port 6379 --save "" --appendonly no`，自检 `./redis-cli.exe PING`）；
  ② **MySQL `max_connections` 需 ≥ 400**（默认 151：接口测试按属性集缓存多个 Spring 上下文，
  每份一个 Hikari 池，544 例跑到后段就把 151 耗光，症状是 Flyway `flywayInitializer` 报
  `"Too many connections"` 且只有少数几个类红）。重启 mysqld 会退回默认值，重设：
  `mysql -uroot -p123456 -e "SET GLOBAL max_connections = 400;"`（运行时生效，不写 my.ini）；
  ③ **Windows 提交内存（commit）需留 ≥ 2 GB 余量**——不足时 `mvn` 连 `mvn -v` 都起不来
  （`os::commit_memory ... 页面文件太小 (errno=1455)` + `hs_err_pid*.log`），`vitest` 则报
  `Error: spawn UNKNOWN (errno -4094)`，两者都以"与被测代码无关"的红出现。判据看
  `Get-CimInstance Win32_OperatingSystem` 的 `FreeVirtualMemory`（不是物理内存）；处置是释放
  内存或调大页面文件，**不要靠压小 `-Xmx` 绕过**（跑出来的绿不作数）。
- **本机 MySQL/Redis 都没有注册 Windows 服务**（`Get-Service -Name '*mysql*','*redis*'` 查不到），
  每次开机须手起进程（2026-12-29 实录）：
  `& 'C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqld.exe' --defaults-file='C:\ProgramData\MySQL\MySQL Server 8.4\my.ini' --console`
  （datadir 是同目录 `Data\`，两库已在；起完仍要按 ② 重设 `max_connections`）；
  Redis 的 `--save ""` **必须用会保留空参数的 shell**——PowerShell 5.1 会把空串实参吞掉，
  redis 以 `Invalid argument during startup: Not enough parameters available for --save` 立刻退出
  （Git Bash / cmd 传法正常）。就绪判据：`SELECT @@global.max_connections` 回 400 且 `redis-cli ping` 回 PONG。
- **`mvn -o`（离线）首次跑测试会假红**（add-ai-writing-and-attraction-tools 实测，2026-12-29）：本机
  `.m2` 只缓存了 `maven-surefire-plugin:3.6.1` 的 jar、未缓存其依赖，离线跑会在插件装载阶段炸
  `Unable to load the mojo 'test' … A required class is missing: SurefireReportParameters`
  （与被测代码无关，且 `test-compile` 在离线下一切正常，最容易误判成代码问题）。
  处置：**首次 `mvn test` 不带 `-o`**，插件依赖落缓存后方可用 `-o` 提速。
- **离线采集作业不在 CI、不在后端进程内**（add-attraction-fact-collection R13/D7）：触发方式只有
  `node docs/collect/run.mjs [--offline] --plan docs/collect/plan.example.json`（操作员在场手动跑），
  依赖面是 `frontend/node_modules` 里已有的 `@playwright/test` chromium + node 内置模块——
  **不装新包**（`backend/pom.xml`/`frontend/package.json` 零改）。合规前置：每次作业 SHALL 先重取
  `<host>/robots.txt` 落 `docs/collect/robots/<host>-<YYYYMMDD>.txt` 再判定目标 URL，
  限速 ≥5 s/请求、单次 ≤60 请求；禁列清单与 robots 复核记录见 `docs/collect/README.md`（复核过期即重取）。
- 任何"我这跑得通"的争议，以在**干净 shell 里重跑验证命令**的结果为准。

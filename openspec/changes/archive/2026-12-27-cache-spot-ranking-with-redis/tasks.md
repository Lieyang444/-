# Tasks: cache-spot-ranking-with-redis

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 `[no-test]` 并说明理由。
> 验证入口：`sh scripts/check.sh`（唯一"绿"标准，后端 `mvn test` 需本机 MySQL 3306）。

## 1. 依赖、配置与缓存服务（TDD 红→绿）

- [x] 1.1 `backend/pom.xml` 添加 `spring-boot-starter-data-redis`；`application.yml` 添加 `spring.data.redis.host/port` 与 `app.ranking.ttl-seconds`；`application-test.yml` 设 `app.ranking.redis-enabled: false` 做测试隔离 — 验证：`cd backend && mvn -B -q test-compile`
      依赖由 Boot 4.2.1 BOM 管版本，Lettuce 连接 `localhost:6379`（可 env 覆盖），`connect-timeout/timeout=2s`，`app.ranking.ttl-seconds=3600`；`mvn -B -q test-compile` exit 0。
- [x] 1.2 先写 `RankingCacheServiceTest`（红态：类不存在）覆盖 `getRanking("heat")` 的 Redis 命中零 SQL、miss 写 `spot:ranking:heat` 与 TTL、Redis 异常 fail-open、非法 type、`SpotService.getRanking` 委托；再实现 `RankingCacheService` 与 `SpotService`（绿） — 验证：`mvn -B -q -Dtest=RankingCacheServiceTest test`
      红态编译失败（缺 `RankingCacheService`/`SpotService`）；绿态 **5/5**（命中零 SQL、miss→单飞 DB+`SET spot:ranking:heat PT1H`、GET 异常 fail-open 且不写 Redis、写异常仍返回、非法 type 拒绝）。Jackson 3 `tools.jackson.databind.ObjectMapper` 与项目一致。
- [x] 1.3 `HomeService.loadHotAttractions()` 改调 `spotService.getRanking("heat")`，移除直接 `HotAttractionsRepository` 依赖；复跑 `HomeCacheTest`/`HomeFeedTest`/契约门确认 `/api/v1/home/sections` 响应四键与单飞语义零回归 — 验证：`mvn -B -q -Dtest=HomeCacheTest,HomeFeedTest,OpenApiContractSnapshotTest,ResponseShapeWhitelistTest test`
      `RankingCacheServiceTest` 5/5 + `HomeCacheTest` 2/2（100 并发仅 1 次 `rank()`、故障区块兜 null）+ `HomeFeedTest` 21/21 + `OpenApiContractSnapshotTest` 2/2 + `ResponseShapeWhitelistTest` 14/14 全绿。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（后端全量 `mvn test`、前端 `typecheck` / `vitest`）
      **exit 0 / `RESULT: PASS`**（100.4s，第 3 节列出 proposal+tasks，第 4 节三项 `[ok]`）。
- [x] 9.2 最小面活体探针：dev `:8090` + 本机 Redis 8.12.2（`:6379`），验证 `spot:ranking:heat` 落库、不含 `pv7`、命中时零 SQL 且 `/api/v1/home/sections` 200 形状不变；用完停后端
      本机 Redis 8.12.2 `PONG`；首请求 `/api/v1/home/sections` 200/5481B 后 `GET spot:ranking:heat` 得 9 条公开四键 JSON（无 `pv7`），`TTL=3600`。随后开 `redis-cli MONITOR` 再发两次请求，命令流只出现 `"GET" "spot:ranking:heat"` ×2、无 `SET` 与回落，响应 200 且四区块与四键形状不变；探针键已 `DEL`，后端 `:8090` / MONITOR 已停，Redis 8.12.2 仍运行。注：该 Windows 构建的 `INFO stats.keyspace_hits` 恒为 0，故以 MONITOR 命令流为命中判据。
- [x] 9.3 按 `skills/requesting-code-review/` 自检 diff（零新增顶层错误码、零契约快照变化、既有区块零回归）
      5 个已跟踪文件（`+31/−21`）＋ 3 个新文件；`contract.snapshot.json`、`error-codes.md`、`specs/error-codes.md`、前端、数据库迁移零改动；`HomeService` diff 仅替换 hotAttractions 取数源，`hotPosts`/`editorPicks`/`sceneEntries` 分支逐字不变。
- [x] 9.4 归档：delta 合入 `specs/home` S3.2（并补 S3.6），目录移入 `changes/archive/2026-12-27-cache-spot-ranking-with-redis/`，同步两份 README；两笔提交（实现 + 文档归档）
      `specs/home` R3 整块替换（S3.2 改两级缓存、新增 S3.6，S3.5④ 登记本 change 兑现 Redis 共享缓存灰带项）；归档后 `sh scripts/check.sh` → `RESULT: PASS` 且打印 `(无进行中 change)`；实现与文档归档分两笔提交。

# Tasks: refine-ranking-cache-ttl-and-eviction

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 `[no-test]` 并说明理由。
> 验证入口：`sh scripts/check.sh`（唯一"绿"标准，后端 `mvn test` 需本机 MySQL 3306）。

## 1. 方法 1 分层与 TTL（TDD 红→绿）

- [x] 1.1 `SpotService` 归位为回源 DB 层（`getRanking(type)` 查 `HotAttractionsRepository.rank()` 并做公开四键投影）；`RankingCacheService.getRanking(type)` 改调 `SpotService`，TTL 改 300s；`HomeService` 改调 `RankingCacheService`；`application.yml` `app.ranking.ttl-seconds: 300` — 验证：`mvn -B -q -Dtest=RankingCacheServiceTest,HomeCacheTest,HomeFeedTest test`
      红态编译失败（缺 `evict`、构造签名不匹配）；绿态 `RankingCacheServiceTest` 7/7（命中零 `SpotService`、miss 调一次 `SpotService` 并 `SET PT5M`、GET/SET 异常 fail-open、非法 type 拒绝）＋ `SpotServiceTest` 2/2 ＋ `HomeCacheTest` 2/2 ＋ `HomeFeedTest` 21/21。`application.yml` `localhost:6379` 连接配置沿用，TTL 默认 300s。
- [x] 1.2 新增 `RankingCacheService.evict(type)`（方法 2）：删 `spot:ranking:{type}` 与本地兜底；在 `AdminContentService` 景点创建/修改/发布/下架成功后调用；新增 `RankingCacheEvictionTest` 验证 — 验证：`mvn -B -q -Dtest=RankingCacheEvictionTest,AdminGuidesTest test`
      `RankingCacheEvictionTest` 1/1（admin 创建/修改/发布/下架 4 次变更恰 `evict("heat")` ×4）；`AdminGuidesTest` 14/14 全绿；Redis delete 异常只告警不抛，不破坏 admin 写成功语义。

## 9. 收尾

- [x] 9.1 `sh scripts/check.sh` 全绿（后端全量 `mvn test`、前端 `typecheck` / `vitest`）
      **exit 0 / `RESULT: PASS`**（108.7s，第 3 节列出 proposal+tasks，第 4 节三项 `[ok]`）。
- [x] 9.2 活体探针：dev `:8090` + Redis 8.12.2，验证 `spot:ranking:heat` TTL=300、命中零 SQL、admin 变更景点后 key 被删；用完停后端
      `GET /api/v1/home/sections` 首请求回填 `spot:ranking:heat`（9 条公开四键、不含 `pv7`），`TTL=300`；`redis-cli MONITOR` 捕获命中请求仅 `"GET" "spot:ranking:heat"`、无 `SET`；以 `ADMIN_USER_IDS` 启用 operator 后 `POST /api/v1/admin/attractions` 201，`EXISTS spot:ranking:heat` 由 1→0。探针用户与景点已清净，后端 `:8090` 已停，Redis 8.12.2 仍运行。
- [x] 9.3 自检 diff（零契约快照变化、零新增错误码、既有区块零回归）
      7 个已跟踪文件（`+128/−106`）＋ 2 个新文件；契约快照、`error-codes.md`、前端、迁移零改动；`HomeService` 其余三区块分支逐字不变；`AdminContentService` 仅 4 处景点变更方法末各加 1 行 `evict("heat")`。
- [x] 9.4 归档：delta 合入 `specs/home` R3，目录移入 `changes/archive/2026-12-27-refine-ranking-cache-ttl-and-eviction/`，同步两份 README；两笔提交
      `specs/home` R3 整块替换（S3.2 五分钟两级缓存 + 方法 2 主动失效，S3.6 活体边界），归档后 `sh scripts/check.sh` → `RESULT: PASS` 且打印 `(无进行中 change)`；实现与文档归档分两笔提交。

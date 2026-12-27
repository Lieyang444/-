# Proposal: cache-spot-ranking-with-redis

## 目的

景点排行榜（现有 `/api/v1/home/sections` 的 `hotAttractions` 区块）此前仅靠进程内
`BlockCache`（TTL 3600s）挡住 MySQL；多实例部署或重启后每个实例都要重跑聚合 SQL。
本 change 在排行榜读取路径前加一层 Redis 缓存，使热点榜可跨实例共享、命中时不查 MySQL。

## 现状取证（2026-12-27）

- 仓库中**不存在** `SpotService` 与 `getRanking()`；现有榜单读链路为
  `HomeService.sections()` → `rankCache.get("rank", this::loadHotAttractions)` →
  `HotAttractionsRepository.rank()`（近 7 天 PV 前十，SQL 出口唯一）。
- 现有 `homeRankCache`（`BlockCache`，`HomeConfig`）已提供 TTL 3600s、single-flight 与
  serve-stale；`HomeCacheTest` 用 `MockitoBean(HotAttractionsRepository)` 断言 100 并发仅 1 次 `rank()`。
- 本机原先未安装 Redis；已安装并启动 **Redis 8.12.2**（`localhost:6379`，`PONG`）。
- 后端为 Spring Boot 4.2.1（Jackson 3 `tools.jackson.databind.ObjectMapper`）。

## 设计裁决（按用户指令映射到实际代码）

1. `pom.xml` 添加 `spring-boot-starter-data-redis`（Boot BOM 管版本，零版本号硬编码）。
2. `application.yml` 的 `spring.data.redis` 配 `localhost:6379`，并暴露 `app.ranking.ttl-seconds: 3600`（与 S3.2 一致）。
3. 新建 `RankingCacheService`：主方法 `getRanking(String type)`，缓存 key 严格 `spot:ranking:{type}`
   （现支持 `heat`），**先查 Redis**；命中直接反序列化返回，零 MySQL；未命中回源 DB 并写 Redis（EX 3600）。
   Redis 异常（未启动/超时）**fail-open**：降级到既有 `BlockCache`（保留 single-flight / serve-stale），
   绝不把缓存故障变成首页 500。
4. 新建 `SpotService.getRanking(String type)`：按用户指定的类名/方法名作为榜单唯一入口，
   自身不碰 JdbcTemplate / Repository，全部委托 `RankingCacheService` 决定走 Redis 还是 DB；
   仅输出公开四键 `{attractionId, slug, nameEn, cityCode}`，`pv7` 不外泄（S3.1）。
5. `HomeService.loadHotAttractions()` 改为调 `spotService.getRanking("heat")`，移除对
   `HotAttractionsRepository` 的直接依赖；`rankCache` 继续服务 `hotPosts`，响应体形状与状态码零变化。

## 影响面

- 新增：`RankingCacheService.java`、`SpotService.java`、`RankingCacheServiceTest.java`。
- 修改：`pom.xml`、`application.yml`、`application-test.yml`（测试隔离关闭 Redis 写）、
  `HomeService.java`、`HomeConfig.java`（按需）、`openspec/changes/README.md`。
- 既有接口形状 `/api/v1/home/sections`、契约快照、错误码、前端零改动；零新表、零迁移。
- 测试环境默认关 Redis 缓存（`app.ranking.redis-enabled: false`），避免测试污染本机共享 Redis；
  活体探针在 dev 配置下确认真实 Redis 命中。

## 非目标

- 不新增景点排行榜 API、不引入多类型榜单（`heat` 为现有近 7 天 PV 榜的 key 名）。
- 不做 Redis 集群/Sentinel、不引入缓存预热定时任务、不改 PV 计数写入路径。
- 不替换 `hotPosts` 与 `editorPicks`/`sceneEntries` 的现有缓存。

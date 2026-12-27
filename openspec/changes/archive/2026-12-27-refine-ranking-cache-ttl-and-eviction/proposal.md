# Proposal: refine-ranking-cache-ttl-and-eviction

## 目的

按用户 2026-12-27 最新口径细化已交付的景点排行榜 Redis 缓存层：
1. `RankingCacheService` 方法 1「查询排行榜缓存」：Redis 有 → 直接返回（零 MySQL）；
   没有 → 调原来的 `SpotService` 查数据库；查完把结果写一份到 Redis，**5 分钟（300s）后自动删除**。
2. `RankingCacheService` 方法 2「清除排行榜缓存」：景点数据有变化时，删掉 Redis 里那份缓存。
3. `application.yml` 的 `localhost:6379` 连接配置已存在，保持。

## 与上一 change 的差异（cache-spot-ranking-with-redis）

| 项 | 上一 change | 本 change |
|---|---|---|
| 职责分层 | `SpotService` 纯委托 → `RankingCacheService` 持有 DB | **反转**：`SpotService` 归位为回源 DB 层，`RankingCacheService` 为缓存层，miss 调 `SpotService.getRanking(type)` |
| `HomeService` | 调 `SpotService` | 改调 `RankingCacheService.getRanking("heat")` |
| TTL | 3600s | **300s（5 分钟）** |
| 主动失效 | 无 | 新增 `RankingCacheService.evict(type)`，在 `AdminContentService` 景点创建/修改/发布/下架成功后调用 |
| 进程内兜底 | Redis 与 miss 都经 `BlockCache` | 仅 `redis-enabled=false`（测试隔离）与 Redis 异常 fail-open 时用 `BlockCache` 保住单飞；Redis 正常 miss 直接调 `SpotService` |

## 影响面

- 修改：`RankingCacheService.java`、`SpotService.java`、`HomeService.java`、`AdminContentService.java`、
  `application.yml`（TTL 默认 300）、`RankingCacheServiceTest.java`、新增 `RankingCacheEvictionTest.java`。
- 不改：API 形状 `/api/v1/home/sections`、契约快照、错误码、前端、迁移、BFF。
- Redis 5 分钟过期属用户明确裁决，覆盖 home S3.2 原「小时级」口径；S3.2/S3.6 同步更新。

## 非目标

- 不在每次 PV 写入时清缓存（会把缓存打穿）；只在景点内容/状态变更时清。
- 不新增排行榜类型或管理端点；清缓存为服务内部调用，不暴露写接口。

# Design: refine-ranking-cache-ttl-and-eviction

## D1 两个方法与职责分层

```
HomeService.sections()
  └─ safeBlock("hotAttractions", () -> blockOf(rankingCache.getRanking("heat")))
       └─ RankingCacheService.getRanking(type)          [方法1]
            ├─ Redis GET spot:ranking:{type}
            │    └─ 命中 → 反序列化直接返回（0 次 SpotService / MySQL）
            └─ 未命中 → SpotService.getRanking(type)    [原查库服务，SQL 唯一出口 HotAttractionsRepository.rank()]
                   └─ Redis SET key json EX 300s → 返回
```

- `SpotService.getRanking(type)` 只负责 DB 查询与公开四键投影 `{attractionId, slug, nameEn, cityCode}`（不含 `pv7`），
  类型白名单 `^[a-z0-9_-]{1,32}$` 且仅支持 `"heat"`；不再知道 Redis 存在。
- `RankingCacheService.getRanking(type)` 负责 Redis 命中/回填与 TTL；Redis 异常时 fail-open 直接调 `SpotService`，
  不把缓存故障变成首页 500。测试 profile `app.ranking.redis-enabled=false` 时经本地 `homeRankCache`
  单飞调用 `SpotService`，保住 `HomeCacheTest` 100 并发 ≤1 次 SQL 不变量。

## D2 方法 2：清除缓存与挂接时机

- `RankingCacheService.evict(String type)`：校验 `type` 后 `redis.delete("spot:ranking:" + type)`，
  并 `fallback.evict(key)`；Redis 异常仅 WARN 不抛，避免影响 admin 写成功语义。
- 挂接点：`AdminContentService` 的景点数据变更方法——`createAttraction`、`patchAttraction`、
  `publishAttraction`、`offlineAttraction`——在 DB 更新完成后调用 `rankingCache.evict("heat")`。
  这些操作会改变榜单 join 的 `attractions` 行（名称、城市、published 状态），故必须失效；
  图集/关联帖/场景卡/攻略变更不改榜单四键投影，不挂接。
- 不做 PV 写入侧失效：每次浏览都清缓存会抵消 5 分钟缓存收益，5 分钟 TTL 自然收敛 PV 排行。

## D3 配置与测试

- `application.yml`：`spring.data.redis.host/port` 保持 `localhost:6379`；
  `app.ranking.ttl-seconds` 默认 `300`（可用 `RANKING_TTL_SECONDS` 覆盖）。
- `RankingCacheServiceTest`：命中零 `SpotService` 调用、miss 调一次 `SpotService` 并 `SET PT5M`、
  GET/SET 异常 fail-open、`evict` 删 `spot:ranking:heat`、非法 type 拒绝。
- `RankingCacheEvictionTest`（集成）：`@MockitoSpyBean RankingCacheService`，admin 创建/修改/发布/下架景点后
  `verify(cache, times(4)).evict("heat")`。
- `HomeCacheTest` 等既有测试零断言删除。

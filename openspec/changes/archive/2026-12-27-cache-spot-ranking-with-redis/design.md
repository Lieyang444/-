# Design: cache-spot-ranking-with-redis

## D1 读链路与职责

```
GET /api/v1/home/sections
  └─ HomeService.sections()
       └─ safeBlock("hotAttractions", () -> blockOf(spotService.getRanking("heat")))
            └─ SpotService.getRanking(type)  [仅参数校验与委托，不碰 DB]
                 └─ RankingCacheService.getRanking(type)
                      ├─ Redis GET spot:ranking:{type}  ── hit ──> 反序列化返回（0 次 SQL）
                      └─ miss / Redis 异常
                           └─ homeRankCache BlockCache.get(key, () -> hotAttractions.rank() 投影)
                                └─ Redis SET key json EX 3600（仅 Redis 可用时）
```

- `RankingCacheService` 是唯一同时持有 Redis 与 DB 回源的服务；`SpotService` 与 `HomeService`
  都不直接查 MySQL（S3.1 SQL 出口仍为 `HotAttractionsRepository.rank()`，只是调用方变为缓存服务）。
- 公开四键投影在 `RankingCacheService.loadFromDb()` 内完成，缓存内容与 API 响应同形，
  `pv7` 既不进 Redis 也不进响应（S3.1）。

## D2 key 与序列化

- Key：`spot:ranking:{type}`，`type` 白名单 `^[a-z0-9_-]{1,32}$` 且现仅支持 `"heat"`；
  非法/未知 `type` 抛 `IllegalArgumentException`（由调用方 `safeBlock` 兜为 null，不产生新错误码）。
- Redis 值：JSON 数组 `[{"attractionId":...,"slug":...,"nameEn":...,"cityCode":...}]`，
  用 Boot 4 的 `tools.jackson.databind.ObjectMapper` 序列化/反序列化
  （`new TypeReference<List<Map<String,Object>>>() {}`），与项目现有 Jackson 3 对齐。
- TTL：`app.ranking.ttl-seconds`（默认 3600，与 home S3.2 一致），`Duration` 构造。

## D3 降级与并发（fail-open）

| Redis 状态 | 行为 |
|---|---|
| 命中 | 直接返回，`HotAttractionsRepository.rank()` 调用数 0 |
| 可用但未命中 | 经 `homeRankCache` 单飞加载 DB（100 并发 ≤1 次 SQL），写完 Redis 后返回 |
| GET/SET 抛异常（未启动/超时/协议错） | 记 WARN，照常经 `homeRankCache` 加载 DB 返回；不重试、不缓存失败，不把缓存故障变成 500 |

- 进程内 `BlockCache` 保留，因此在 Redis 不可用时 `HomeCacheTest` 的 A-缓存单飞与
  serve-stale 语义逐字成立；Redis 恢复后下一次 miss 自然回填。
- 双层缓存存在短时间不一致窗口（Redis TTL 到期前 Redis 优先），MVP 接受，无主动失效需求。

## D4 测试与环境隔离

- `application-test.yml` 设 `app.ranking.redis-enabled: false`：测试跑 `mvn test` 时
  不写本机共享 Redis，避免 `HomeCacheTest` 的 mock 榜单串味到 `HomeFeedTest` 等用例。
- `RankingCacheServiceTest` 以 Mockito 构造 `StringRedisTemplate` + `ValueOperations`，
  直接覆盖：命中零 SQL、miss 写 key/TTL、Redis 异常 fail-open、非法 type、SpotService 委托。
- `HomeCacheTest` / `HomeFeedTest` / 契约门保持 0 断言删除，验证既有四键响应与单飞不回归。

## D5 活体取证（dev，Redis 已运行）

启动后端 `:8090` 后：`redis-cli DEL spot:ranking:heat` → `GET /api/v1/home/sections`
→ `redis-cli GET spot:ranking:heat` 应含公开四键且不含 `pv7`；再次请求命中 Redis
（以 `redis-cli INFO stats` 的 `keyspace_hits` 增量或临时清空 DB 表对比验证），
`/api/v1/home/sections` 200 且 `hotAttractions.items` 形状不变。取证后按需清理测试键。

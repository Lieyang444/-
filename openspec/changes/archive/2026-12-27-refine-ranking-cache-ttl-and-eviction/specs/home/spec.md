# Spec Delta: home（refine-ranking-cache-ttl-and-eviction）

## MODIFIED Requirements

### R3 热门景点榜（hotAttractions）

- **S3.1 口径**：`SUM(pv) WHERE targetType='attraction' AND date ∈ [UTC今日−6, 今日]`，
  join **published** attractions，`ORDER BY pv7 DESC, nameEn ASC`（决胜键=投影字段 `nameEn`，
  与 §3.2 SQL 逐字一致，保稳定），LIMIT 10；
  投影仅 `{attractionId, slug, nameEn, cityCode}`——**不含 pv 原值**（防刷榜窥探，同 guides S2.3）。
- **S3.2 五分钟两级缓存**：`RankingCacheService` 为缓存层，`SpotService.getRanking(type)` 为原查库层
  （SQL 唯一出口 `HotAttractionsRepository.rank()`，零 Redis 感知）。方法 1 `RankingCacheService.getRanking(type)`
  SHALL **先读 Redis** `spot:ranking:{type}`：命中则反序列化直接返回，**不调 `SpotService`、零 MySQL**；
  未命中则调 `SpotService.getRanking(type)` 得公开四键投影，写回 Redis 且 **TTL=300s（5 分钟自动过期）**。
  Redis 读写异常时 SHALL fail-open 直接调 `SpotService`，不把缓存故障变成首页 500；测试 profile
  `app.ranking.redis-enabled=false` 时经进程内 `homeRankCache` 单飞调用 `SpotService` 保住 A-缓存不变量。
  方法 2 `RankingCacheService.evict(type)` SHALL 删除 `spot:ranking:{type}` 与本地兜底键，
  在 admin 景点创建/修改/发布/下架成功后调用；PV 写入侧不触发失效，由 5 分钟 TTL 自然收敛。
- **S3.3 冷启动诚实**：窗口内无任何 PV 行 → `items:[]`（区块隐藏）。不造假数据、不按创建时间兜底。
- **S3.4 时间基准**："近 7 天"按 UTC 日历日闭区间（与 PV 日去重的 UTCday 口径一致）。
- **S3.5 草案口径裁决（四条）**：①草案 `page_view_stats.target_type(attraction|guide|post)`
  落地为已建表的 `ENUM('attraction','card','post')`（V3 guides 建表，本 change 零 DDL）——
  草案 F2"攻略浏览量"即含攻略正文的景点公开详情页 PV，guides S2.3 已裁决记 `attraction`
  （**guide 归并 attraction，无独立 `'guide'` 枚举值**；`'card'` 为场景卡、`'post'` 为社区 P1
  预留），本榜只消费 `'attraction'`。②PV 写侧归 guides 详情/卡页端点异步 upsert + 访客日
  去重（`page_view_visitors`），首页零写入——草案 §1.5"各模块写 `page_view_stats`"在本仓库
  的唯一写者就是 guides。③草案"首页定时聚合读取"**无定时器落地**：以 S3.2 按需加载 +
  5 分钟 TTL 的 single-flight 等效（聚合 SQL ≤1 次/缓存窗口，见验收 A-缓存）。④草案
  "Redis/本地缓存"原取**本地缓存**（architecture v2 单实例裁决；Redis 共享缓存属已登记
  多实例灰带，扩实例时另开 change）——`cache-spot-ranking-with-redis` 已就 `hotAttractions`
  兑现 Redis 共享缓存，本 change 进一步把 TTL 定为 5 分钟并补齐景点变更主动失效；其余区块维持本地缓存不变。
- **S3.6 活体取证与边界**：dev 下 Redis 8.12.2（`localhost:6379`）运行后，
  `GET /api/v1/home/sections` 首次经 `SpotService` 回源并在 Redis 落 `spot:ranking:heat`
  （JSON 数组、仅四键、不含 `pv7`、TTL=300s），命中期间 `SpotService`/聚合 SQL 0 次；
  admin 景点变更成功后 `spot:ranking:heat` 被删除；非白名单 `type` 抛 `IllegalArgumentException`，
  由 `HomeService.safeBlock` 兜为该区块 null，不新增顶层错误码。

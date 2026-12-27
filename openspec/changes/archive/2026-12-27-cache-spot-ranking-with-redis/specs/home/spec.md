# Spec Delta: home（cache-spot-ranking-with-redis）

## MODIFIED Requirements

### R3 热门景点榜（hotAttractions）

- **S3.1 口径**：`SUM(pv) WHERE targetType='attraction' AND date ∈ [UTC今日−6, 今日]`，
  join **published** attractions，`ORDER BY pv7 DESC, nameEn ASC`（决胜键=投影字段 `nameEn`，
  与 §3.2 SQL 逐字一致，保稳定），LIMIT 10；
  投影仅 `{attractionId, slug, nameEn, cityCode}`——**不含 pv 原值**（防刷榜窥探，同 guides S2.3）。
- **S3.2 两级缓存**：`SpotService.getRanking(type)` 自身不查库，委托 `RankingCacheService`；
  缓存 key 为 `spot:ranking:{type}`（现支持 `heat`，对应本榜），TTL 3600s。
  `RankingCacheService` SHALL **先读 Redis**：命中则反序列化直接返回，零 MySQL 查询；
  未命中经进程内 `homeRankCache`（single-flight + serve-stale，到期异步刷新、失败保留旧值并告警）
  加载 `HotAttractionsRepository.rank()` 的公开四键投影后写回 Redis。Redis 读写异常时 SHALL
  fail-open 降级到进程内缓存，不把缓存故障变成首页 500；测试 profile 默认关 Redis 写以隔离共享实例。
  验收以查询计数器断言聚合 SQL ≤1 次/缓存窗口/实例（MVP F2"不每次实时查"）。
- **S3.3 冷启动诚实**：窗口内无任何 PV 行 → `items:[]`（区块隐藏）。不造假数据、不按创建时间兜底。
- **S3.4 时间基准**："近 7 天"按 UTC 日历日闭区间（与 PV 日去重的 UTCday 口径一致）。
- **S3.5 草案口径裁决（四条）**：①草案 `page_view_stats.target_type(attraction|guide|post)`
  落地为已建表的 `ENUM('attraction','card','post')`（V3 guides 建表，本 change 零 DDL）——
  草案 F2"攻略浏览量"即含攻略正文的景点公开详情页 PV，guides S2.3 已裁决记 `attraction`
  （**guide 归并 attraction，无独立 `'guide'` 枚举值**；`'card'` 为场景卡、`'post'` 为社区 P1
  预留），本榜只消费 `'attraction'`。②PV 写侧归 guides 详情/卡页端点异步 upsert + 访客日
  去重（`page_view_visitors`），首页零写入——草案 §1.5"各模块写 `page_view_stats`"在本仓库
  的唯一写者就是 guides。③草案"首页定时聚合读取"**无定时器落地**：以 S3.2 按需加载 +
  3600s single-flight serve-stale 等效（聚合 SQL ≤1 次/小时，见验收 A-缓存）。④草案
  "Redis/本地缓存"原取**本地缓存**（architecture v2 单实例裁决；Redis 共享缓存属已登记
  多实例灰带，扩实例时另开 change）——本 change `cache-spot-ranking-with-redis` 已就
  `hotAttractions` 这一块兑现 Redis 共享缓存（S3.2/S3.6），其余区块维持本地缓存不变。
- **S3.6 活体取证与边界**：dev 下 Redis 8.12.2（`localhost:6379`）运行后，
  `GET /api/v1/home/sections` 首次回源并在 Redis 落 `spot:ranking:heat`（JSON 数组、仅四键、
  不含 `pv7`），命中期间聚合 SQL 0 次；`SpotService.getRanking(type)` 对非白名单 `type`
  抛 `IllegalArgumentException`，由 `HomeService.safeBlock` 兜为该区块 null，不新增顶层错误码。

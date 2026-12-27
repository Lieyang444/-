# Capability: home — 首页/发现（已生效行为）

> 合流自 archive/2026-12-24-add-home-feed、archive/2026-12-25-add-community-engagement（R5 三计数）、
> archive/2026-12-26-add-attraction-relations（R5 末键 `attractions`；关联表与写面归 guides R10，
> 本模块只有读投影）、archive/2026-12-27-cache-spot-ranking-with-redis（R3 S3.2 改两级缓存 + S3.6）
> 与 archive/2026-12-27-refine-ranking-cache-ttl-and-eviction（R3 S3.2 五分钟 TTL / SpotService 回源 / evict）。
> 测试锚点：backend HomeFeedTest / HomeCacheTest / RankingCacheServiceTest / SpotServiceTest /
> RankingCacheEvictionTest / HomeStaleTest / SchemaMigrationTest ＋
> guides 侧 AttractionRelationsTest（`attractions` 键内容口径）+ frontend tests/home.test.ts、tests/copy.test.ts、tests/markdown.test.ts。
> 契约背景：A1–A6、architecture v2（SSR+ISR、BFF 同源）、guides spec（`page_view_stats`/
> `scene_cards`/`attractions` 只读）、account spec（CTA 登录浮层）。长度按 Unicode 码点计。
> 本模块纯读为主 + 一个 admin 写端点；判定顺序：限流(429) → MALFORMED → UNKNOWN_FIELD → 业务。
> 生成输入：产品草案「模块一：首页/发现（P0）」（2026-12-24）。草案与落地事实的差异逐条
> 登记为"草案口径裁决"条款（S2.6 / S3.5 / S4.4 / §3.1），不设独立对照表。

## 1. 模块边界

**In Scope：** ①`GET /api/v1/home/sections` 聚合读（四区块、故障隔离） ②编辑推荐位
（`recommend_slots` 建表 + admin 整组替换） ③热门景点榜（`page_view_stats` 7 日 SUM + 小时级缓存）
④热帖流 + `GET /api/v1/posts/{id}` 只读详情（`posts` 最小建表 + 种子） ⑤CTA/场景卡入口路由契约
⑥区块曝光与点击埋点契约。
**Out of Scope：** 个性化/协同过滤、搜索联想、无限下拉（固定 Top N）、Push/邮件、多语言内容版本、
评论与帖子 UGC 写路径（社区 P1）、A/B 实验。
**依赖：** guides（PV 数据、published 内容）；account（仅 CTA 前端浮层交互）；revise-stack-nextjs
（ISR/SSR）。**被依赖：** 无（MVP §7：首页可最后联调）。

## 2. 核心场景

### R1 聚合读 `GET /api/v1/home/sections`（无参数；游客可匿名）

- **S1.1 正常**：200，响应固定四键 `{editorPicks, hotAttractions, hotPosts, sceneEntries}`，
  每区块 `{items: [...], generatedAt}`；为 SSR 单次往返设计（Next RSC 直读 `BACKEND_API_BASE`）。
- **S1.2 故障隔离**：任区块数据源异常（DB 子查询失败等）→ 该区块整体 `null`（其余照常返回，
  HTTP 仍 200）+ 服务端 WARN 日志带 traceId。前端规则：`null` 与 `items:[]` 一律**区块整体隐藏**
  （MVP F1"不显示空态"），禁渲染空骨架。
- **S1.3 无参数**：任何 query 参数 → 400 `UNKNOWN_FIELD`（field=参数名）；响应禁未知字段（A1）。
- **S1.4 限流**：匿名按 IP 60 req/min → 429 `RATE_LIMITED` + `Retry-After`（防聚合端点被刷穿
  DB；正常 ISR 流量下不可能触发）。

### R2 编辑推荐位（editorPicks）

- **S2.1 读装配**：`recommend_slots.active=1` 按 `sortOrder ASC`（≤6 条）→ join 目标
  （targetType guide→attraction 详情投影 / card→场景卡投影）；目标已非 published → **读时跳过**
  （软引用降级，同 qa S3.3 思路，不回填不改表）。
- **S2.2 空态**：active 0 条（或全部被跳过）→ `items:[]`，前端隐藏整个 Banner 区块。
- **S2.3 admin 整组替换**：`GET /api/v1/admin/recommend-slots` 返回当前 active 组；
  `PATCH /api/v1/admin/recommend-slots` body `{items:[{targetType, targetId}]}`（≤6）——
  **单资源 upsert 整组替换**（禁 PUT 公约的 PATCH 形态）：数组序即 `sortOrder`（1 起）；
  提交集外的旧 active 置 0；同 target 重复 → 400 `VALIDATION_FAILED`（field=items）；
  target 不存在或非 published → 400 + `fieldErrors` 定位到下标。天然幂等：同 body 重放结果相同。
- **S2.4 operator 门**：两 admin 端点 `sub ∈ ADMIN_USER_IDS`，否则 403 `FORBIDDEN`
  （guides 同款的唯一 403 场景）。
- **S2.5 生效时限**：PATCH 成功后主动 evict 本区块缓存 → 前台 ≤5 分钟可见（声明：本区块读缓存
  TTL 300s，取 MVP"发布 ≤1min"的放宽口径，因非内容主链路）。
- **S2.6 草案口径裁决**：草案 F1"admin 接口设置 `recommended=1`"落地为本表 `active=1 + sortOrder`
  （S2.3 整组替换语义天然覆盖"勾选置顶+指定顺序"，无单独布尔开关列）；"3–6 个"为运营指引，
  服务端仅硬约束 ≤6、不设下限（0 条 → S2.2 整块隐藏，恰与 F1 后半句"无推荐位数据时区块整体
  隐藏"闭合）；槽位仅 `guide|card`——**posts 不进推荐位**（草案 §1.4 关系行"→ attractions/posts"
  与同节表定义 `target_type(guide|card)` 自相矛盾，采表定义；guide 目标投影景点公开视图，同 S2.1）。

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

### R4 热帖流（hotPosts）

- **S4.1 排序**：`status != 'offline'` 按 `replyCount DESC, publishedAt DESC` LIMIT 10；
  投影 `{postId, title, excerpt, replyCount, publishedAt}`（excerpt=正文前 160 码点+省略号，
  服务端截断按码点，A1）。缓存 TTL 3600s（种子内容为主，随榜同策略）。
- **S4.2 replyCount 口径（声明）**：本期为种子导入静态值；评论体系（社区 P1）上线后改由
  comments 实时计数，字段名不变。
- **S4.3 点击路由**：前端跳 `/posts/{id}` 静态详情页（数据走 R5）。
- **S4.4 种子登记（草案 F3"运营预置"）**：≥10 条 Q&A 走 `db/seed/V6__seed_posts.sql`
  （main profile dev 库专属通道，与 guides `V4__seed_content.sql` 同法）；test profile
  钉回仅 migration，接口测试自种插行，排序/下线过滤断言不依赖 dev 库内容。

### R5 帖子只读详情 `GET /api/v1/posts/{id}`

- **S5.1 正常**：`status ∈ {open, resolved}` 的种子帖 → 200
  `{id, title, bodyMd, cardSlug?, publishedAt, replyCount, authorType, commentCount, upCount, downCount, attractions}`
  （Markdown 渲染在前端，转义规则同 guides 详情页）。
  末三个键自 `add-community-engagement` 起存在，均为**实时聚合**：`commentCount` = 该帖顶层
  （`parentCommentId IS NULL`）且未软删的评论数；`upCount`/`downCount` = `post_votes` 按
  `value` 分组的行数。三者匿名可算（不含任何"我的状态"），我的状态走
  `GET /api/v1/posts/{id}/engagement`（community R10 S10.4）。
  末键 `attractions` 自 `add-attraction-relations` 起存在：`[{slug, nameEn, cityCode}]` =
  经 `attraction_posts`（guides R10，V18）与该帖关联且 **published** 的景点（draft/offline
  景点零泄露，运营私有态不外泄），按挂链时间 `createdAt DESC, slug ASC` 决胜、LIMIT 10，
  恒为数组（无关联 `[]`，guides S2.6 数组口径同款）；生效时限随本端点既有
  `s-maxage=60`（≤60s，接受项登记——景点侧无缓存即时，帖侧不值得另开失效通道）。
- **S5.2 防探测**：`offline`、不存在、非法 id 形状 → 404 `POST_NOT_FOUND` 三者字节一致
  （不泄露"存在但下线"）。评论/投票/收藏各端点复用这三态，不新造码。
  （`attractions` 键加入后本条继续成立：404 路径不触该键。）
- **S5.3 定位声明**：本端点是"社区 P1 前静态详情页"的临时数据源（MVP F3 括号条款）；
  社区 P1 change 接管后由其帖子接口替代，本端点届时开 change 下线。
- **S5.4 `replyCount` 与 `commentCount` 的口径并存（裁决）**：`replyCount` 是 V5/V6 交付的**静态种子值**，
  热帖榜（R4）`ORDER BY replyCount DESC` 继续用它，本 change 不改列、不回填、不改排序；
  `commentCount` 是真实评论数。种子帖没有真实评论，故两者必然不等（例如 `replyCount=88` 而
  `commentCount=0`），这是已裁决的表现而非缺陷。若将来要让排序吃真实值，另立 change。

### R6 场景卡入口与 CTA（sceneEntries）

- **S6.1 固定 6 位**：`scenarioTag` 固定展示序 `[payment, transit, booking, medical, refund, dining]`
  （guides 枚举去掉 `other`）；每 tag 取该 tag 下 **published** 卡（多张取 `publishedAt` 最新；
  无卡 → 跳过该 tile，**不占空位不造假**）。投影 `{scenarioTag, slug, title}`。TTL 300s。
- **S6.2 路由契约**：hero CTA → `/ask`（未登录点击先拉起登录浮层，成功后携带进入——qa/account
  衔接在前端，服务端无状态）；tile → `/cards/{slug}`（guides 已实现页）。hero 文案取自 copy
  字典（en 值即草案 F4 原文 "Stuck in China? Ask now"；zh/en 同键，键名实施时定，A-内容
  键集测试覆盖）。
- **S6.3 埋点**（A5 白名单追加）：`home_section_view`（区块首次入视口，每页每区块 1 次，
  props `{section}`）；`home_cta_click`（props `{ctaType: hero|scene, scenarioTag?, targetSlug?}`）。
  MVP F4"CTA 曝光与点击"由这两事件闭合。

### R7 全局约束

- **S7.1** 错误封套/traceId/camelCase/未知字段拒绝（S1.3、S2.3）全部沿用全局公约。
- **S7.2** admin 写限流 30/min/operator（guides 同款）；PATCH body ≤8KB（超限 413 `PAYLOAD_TOO_LARGE`）。
- **S7.3** 本模块全部公开读端点响应头 `Cache-Control: public, max-age=0, s-maxage=60`
  （与 Next ISR 60s 双层对齐；BFF 透传）。

## 3. 数据结构

### 3.1 表（Flyway `V5__home.sql`；utf8mb4_0900_ai_ci）

> 号位顺延裁决：原拟 `V4__home.sql` 已被 `db/seed/V4__seed_content.sql` 占用（main profile
> `locations: classpath:db/migration,classpath:db/seed` 共享 Flyway 版本空间），与 guides
> V2→V3 顺延同判例；种子热帖取下一号 `db/seed/V6__seed_posts.sql`（S4.4）。

```sql
-- recommend_slots: id CHAR(36) PK; targetType ENUM('guide','card') NOT NULL;
--   targetId CHAR(36) NOT NULL; sortOrder TINYINT UNSIGNED NOT NULL;
--   active TINYINT(1) NOT NULL DEFAULT 1; createdAt/updatedAt DATETIME(3);
--   UNIQUE KEY uq_target (targetType, targetId);        -- 一 target 一槽位
--   KEY idx_active (active, sortOrder)
--   -- 应用层不变量：active=1 行数 ≤6 且 sortOrder 无重复（PATCH 整组替换天然满足）
-- posts: id CHAR(36) PK; title VARCHAR(200) NOT NULL; bodyMd MEDIUMTEXT NOT NULL;
--   cityCode VARCHAR(16) NULL → cities.code; cardId CHAR(36) NULL → scene_cards.id;
--   userId CHAR(36) NULL → users.id;                    -- editor 种子可空
--   authorType ENUM('user','editor') NOT NULL DEFAULT 'editor';
--   status ENUM('open','resolved','offline') NOT NULL DEFAULT 'open';
--   replyCount INT UNSIGNED NOT NULL DEFAULT 0;         -- 种子静态值（S4.2）
--   publishedAt DATETIME(3) NOT NULL; createdAt/updatedAt DATETIME(3);
--   KEY idx_hot (status, replyCount, publishedAt)
```

`page_view_stats`/`page_view_visitors`/`doc_embeddings` 均已由 guides `V3__content.sql` 建表
（"首个写入者建表"判例；草案 §1.4 所列"新增统计表"`page_view_stats` 实为已在库）——本 change
对三者零 DDL，只读 `page_view_stats`，且只消费 `targetType='attraction'`（裁决见 S3.5）。

### 3.2 榜单聚合 SQL（唯一被频率断言的查询）

```sql
SELECT s.targetId, a.slug, a.nameEn, a.cityCode, SUM(s.pv) AS pv7
FROM page_view_stats s JOIN attractions a ON a.id = s.targetId AND a.status='published'
WHERE s.targetType='attraction' AND s.date >= UTC_DATE() - INTERVAL 6 DAY
GROUP BY s.targetId, a.slug, a.nameEn, a.cityCode
ORDER BY pv7 DESC, a.nameEn ASC LIMIT 10;   -- 走 uk_target_day 前缀 + date 范围（guides A8：EXPLAIN 无全表扫）
```

### 3.3 错误码

| code | HTTP | 场景 |
|---|---|---|
| `RATE_LIMITED` | 429 | S1.4（Retry-After 必带） |
| `UNKNOWN_FIELD` / `VALIDATION_FAILED` | 400 | S1.3 / S2.3 |
| `FORBIDDEN` | 403 | S2.4（本模块唯一 403；community R8 评论软删另有作者门） |
| `POST_NOT_FOUND` | 404 | S5.2（三态字节一致） |
| `PAYLOAD_TOO_LARGE` | 413 | S7.2 |

### 3.4 响应 schema 示例（节选）

```json
{"editorPicks":{"generatedAt":"…","items":[{"targetType":"guide","attractionId":"0193…","slug":"forbidden-city","nameEn":"Forbidden City","cityCode":"CN-BJ"}]},
 "hotAttractions":{"generatedAt":"…","items":[{"attractionId":"0193…","slug":"…","nameEn":"…","cityCode":"…"}]},
 "hotPosts":{"generatedAt":"…","items":[{"postId":"0193…","title":"…","excerpt":"…","replyCount":12,"publishedAt":"…"}]},
 "sceneEntries":{"generatedAt":"…","items":[{"scenarioTag":"payment","slug":"fix-alipay-card-binding","title":"…"}]}}
```

故障区块示意：`"hotPosts": null`（键保留、值为 null，前端隐藏区块）。

## 4. 验收（归档时全绿）

- [x] **A-场景**：§2 R1–R7 每个 S ≥1 条自动化用例，`sh scripts/check.sh` 全绿（HomeFeedTest 20 + HomeCacheTest + HomeStaleTest，全量 128/128）。
- [x] **A-性能**：`/home/sections` 预热后 100 采样（1.05s 间隔，全 200 无 429）P95=4.2ms ≤300ms。**灰带登记**：本机无 Chrome，Lighthouse mobile-4G LCP 报告转人工实测（curl 基线 p50 3.4ms/max 4.6ms；首页为服务端出帧纯文本区块，无图片阻塞源）。
- [x] **A-缓存**：并发 100 请求聚合 SQL 恰 1 次（HomeCacheTest @MockitoBean 计数器）；serve-stale（HomeStaleTest：TTL 到期 200 供旧值、刷新失败保旧值+60s 冷却）。
- [x] **A-故障隔离**：榜单 loader 抛异常 → 200 且 `hotAttractions:null` 其余完整（HomeCacheTest）；前端 `sectionItems` 对 `null`/`[]` 均判隐（单测 + dev curl HTML 零像素复证）。
- [x] **A-冷启动**：dev 库备份→清 `page_view_stats`→重启 → `hotAttractions.items:[]`、前端榜单 h2 零像素无 500 → 还原 7 行（tasks 4.2）。
- [x] **A-推荐位**：重放字节一致（s2_3）；第 7 项/重复 target → 400 field=items；非 published → 400+fieldErrors 定位下标（s2_3_locates）；PATCH evict 即时可见（s2_5）；anon 401/非 operator 403（s2_4）。
- [x] **A-防探测**：`POST_NOT_FOUND` 三态封套字节一致（s5_2）。
- [x] **A-入口**：6 tile 固定序（API+HTML 双证）；dining 3 张下架 → 5 tile 无空位（演练+单测）；hero 匿名决策→浮层→onAuthed→/ask 由 heroClickPlan/AuthModal 编排单测覆盖（浏览器 E2E 按已登记纪律未自动执行，`/ask` 页本体归 #18）；两埋点 props 逐字断言（home.test.ts）。
- [x] **A-内容**：V6 12 条 Q&A，dev Top10 实测 88→18 精确序、同分对 publishedAt DESC；zh 键集==en 键集（copy 测试）。
- [x] **A-对照**：check.sh RESULT: PASS；spec↔TS↔DTO 三方对照逐键闭合（tasks 4.2）。


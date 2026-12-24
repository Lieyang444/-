# Spec Delta: guides — 景点攻略 + 场景卡 + RAG 索引（ADDED）

> 继承：A1–A6、architecture v2 §3/§4.2（公开 GET 走 permitAll，RSC 匿名直连）。
> 正文 Markdown **原样存储、前端渲染时转义**（与 todo 备注同约）；输入仅 strip 控制字符。
> 长度上限一律按 Unicode 码点计。

## 1. 模块边界

**In Scope：** ①攻略列表（city+tag 筛选） ②攻略详情四区块 ③场景卡详情 ④stale 判定
⑤admin CRUD（cities/tags/attractions/guides/scene_cards） ⑥状态机+发布闸门+修订日志
⑦RAG 索引管道（outbox→切块→嵌入→原子换版） ⑧PV 异步记录（visitor 日去重）。
**Out of Scope：** UGC 投稿、内嵌地图（外链代替）、评分评论、版本回滚 UI、POI 爬虫、
卡片多语言、过期自动下架、富文本编辑器。
**依赖：** account（operator=JWT sub ∈ `ADMIN_USER_IDS`）；embedding 配置（`AI_EMBED_MODEL`，
未配置时索引管道积压不阻塞发布）。**被依赖：** add-ai-assistant（语料）、add-home-feed（榜单/推荐）、
account（cities FK 闭环）。

## 2. 核心场景（判定顺序全局：429 → MALFORMED → UNKNOWN_FIELD → 404 存在性 → 业务校验）

### R1 攻略列表 `GET /api/v1/attractions?city=&tag=&cursor=`

- **S1.1 正常**：WHEN 匿名请求 `city=CN-BJ&tag=history`，THEN 200 `{items:[{slug,nameEn,cityCode,coverUrl,ticketPriceNote,publishedAt,stale}],nextCursor}`，≤20/页，仅 `status=published`，按 `publishedAt DESC, id DESC` 稳定排序。
- **S1.2 无筛选**：city/tag 均缺省 → 全站 published 最新列表（首页"更多攻略"用）。
- **S1.3 空结果**：合法 city 无匹配 → 200 `{items:[],nextCursor:null}`（前端渲染"去问 AI"空态）；**不报 404**。
- **S1.4 未知筛选值**：`city=XX-YY` 或 tag slug 不存在 → 400 `VALIDATION_FAILED` + `fieldErrors.code ∈ {CITY_UNKNOWN, TAG_UNKNOWN}`（输入错误与合法空结果分流——裁决记录）。
- **S1.5 游标**：cursor 篡改/跨筛选条件复用/过期（15min）→ 400 `INVALID_CURSOR`（游标机制同 todo spec 3.4：HMAC+条件绑定）。
- **S1.6 draft/offline 不可见**：任何筛选都不返回非 published 项。
- **S1.7 公开标签字典**（3.2 筛选条结构推导，4.2 三方对照回写）：`GET /api/v1/tags` 匿名 200 `{items:[{id,name,slug}]}`；静态查询未挂公开读限流桶（tasks 2.2 登记为接受项）。

### R2 攻略详情 `GET /api/v1/attractions/{slug}`

- **S2.1 正常**：200 四区块聚合：`{attraction:{nameEn,nameZh,cityCode,addressEn,lat,lng,openHours,ticketPriceNote,coverUrl}, guide:{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}, publishedAt}`。
- **S2.2 防探测字节一致**：slug 不存在 与 存在但 draft/offline → 404 `ATTRACTION_NOT_FOUND` **字节一致**（运营私有态对外零泄露）。
- **S2.3 PV 异步**：200 响应后异步 upsert `page_view_stats(targetType=attraction)`；PV 写失败只记日志，**不影响响应**；响应中不含 pv 字段（防刷榜窥探）。
- **S2.4 stale 服务端判定**：`stale = (today − lastVerifiedAt) > 90 天`；UI 文案由前端按 A1 取词典，服务端只给布尔。
- **S2.5 slug 非法**：不匹配 `^[a-z0-9]+(-[a-z0-9]+)*$` → 404（与不存在同形状，不报 400 泄露规则）。
- **S2.6 JSON 数组列 NULL 归一**（4.2 三方对照发现，登记）：`docsRequired`/`checklist` 写侧允许缺省落 DB NULL（R6 校验只管形状不管必填），但公开读 `guide.docsRequired`/`guide.checklist` 须归一为 `[]`——前端详情页直接 `.length` 解引用，null 出参会打穿"字符串数组"契约致 500。VARCHAR 可空标量（passportChannelNote/paymentNote/addressEn/lat/lng）与 openHours **维持 null 原样**（前端已 `?? []`/可选链兜底），仅这两个数组列归一。

### R3 场景卡 `GET /api/v1/scene-cards/{slug}`

- **S3.1 正常**：200 `{slug,title,scenarioTag,bodyMd,sourceLinks,lastVerifiedAt,stale}`；仅 published；未发布/不存在 → 404 `CARD_NOT_FOUND` 字节一致。
- **S3.2 PV**：`targetType=card`，规则同 S2.3。

### R4 PV 统计（写侧契约；聚合读归 home）

- **S4.1 日去重**：同一 visitor（登录=userId；匿名=SHA256(ip+UTCday+服务端 salt)）对同一 target 同日重复浏览，`page_view_stats.pv` 只 +1 一次。
- **S4.2 匿名不落原始 IP**：只存 hash，salt 走 env；原始 IP 不落库（隐私声明）。

### R5 admin CRUD `/api/v1/admin/*`（operator 门先行）

- **S5.1 非 operator**：任何 admin 端点，JWT 有效但 `sub ∉ ADMIN_USER_IDS` → 403 `FORBIDDEN`；无 token → 401 `AUTH_REQUIRED`。
- **S5.2 创建景点**：合法 body → 201 含 `id`+`slug`；slug 重复 → 409 `SLUG_TAKEN`（admin 看真话，与公开侧防探测不冲突）。
- **S5.3 攻略 1:1**：每个 attraction 仅一份生效 guide；对已有 guide 的景点再创建 → 409 `GUIDE_STATE_CONFLICT`；编辑走 PATCH。
- **S5.4 状态机**：`draft→published`（过闸门）、`published→offline`、`offline→published`（重上架，重过闸门+重新索引）；其余迁移（published→draft 等）→ 409 `GUIDE_STATE_CONFLICT`。
- **S5.5 发布闸门**：转 published 时强制：`bodyMd` 非空、`sourceLinks` ≥1 条且全部 https URL、`lastVerifiedAt ≤ today`、`lastVerifiedAt` 缺省时自动置为当天（MVP F5）。不过 → 400 `PUBLISH_GATE_FAILED` + fieldErrors 指明缺失项。
- **S5.6 发布快照**：每次成功转 published，追加 `guide_revision_log(id, guideId, snapshotJson, publishedBy, createdAt)`——append-only，无回滚 UI。
- **S5.7 已发布内容再 PATCH**：允许（内容热修），成功后**同步触发重索引**（S7.1），状态保持 published。
- **S5.8 未知 id**：admin GET/PATCH → 404（admin 侧无泄露顾虑，统一 NOT_FOUND 码）。

### R6 字段校验矩阵（admin 写；违者 400 VALIDATION_FAILED + fieldErrors）

| 字段 | 约束 |
|---|---|
| slug | `^[a-z0-9]+(-[a-z0-9]+)*$`，≤96，全局 UNIQUE（attractions 与 scene_cards 各自表内） |
| nameEn/nameZh | 1–120 码点；card title 1–120 |
| bodyMd | 发布必填；≤20,000 码点；strip 控制字符后原样存储 |
| cityCode | `^[A-Z]{2}-[A-Z]{2}$` 且存在于 cities.active |
| lat / lng | `-90..90` / `-180..180`，DECIMAL(9,6)，缺省允许（NULL）；越界 `fieldErrors.code=INVALID_GEO` |
| openHours | JSON 数组 `[{day:"Mon",open:"08:30",close:"17:00"}]` ≤7 项，时间 `HH:mm` |
| docsRequired / checklist | 字符串数组 ≤10 / ≤15 项，每项 ≤200 码点 |
| sourceLinks | `[{title≤80,url}]` 1–5 条，`https://` 前缀 |
| passportChannelNote / paymentNote / ticketPriceNote | ≤500 / ≤500 / ≤200 码点 |
| lastVerifiedAt | `YYYY-MM-DD`，≤ today（未来拒绝） |
| scenarioTag | 枚举：payment/transit/booking/medical/refund/dining/other |
| admin JSON body 总体积 | ≤64KB → 413（全局契约） |

### R7 RAG 索引管道

- **S7.1 发布/更新触发**：转 published 或 published 内容 PATCH 的**同事务**写 `index_outbox`
  （sourceType,sourceId,op=UPSERT,version++）；消费者异步执行：Markdown 切块（目标 800 码点、
  重叠 100、按标题边界优先）→ `AI_EMBED_MODEL` 嵌入 → 按 `(sourceType,sourceId,newVersion)` 整批写入 → 提交点后删除旧 version 行（**按文档原子换版**，检索任意时刻只见一个版本）。
- **S7.2 下线触发**：同事务 op=DELETE；消费者删除该文档全部向量行。
- **S7.3 嵌入失败**：单文档退避重试（1m/5m/15m/1h/6h）5 次后进死信（outbox 标记 FAILED+error 日志告警）；**攻略公开读全程不受影响**（内容可用性优先于索引新鲜度——裁决记录）。
- **S7.4 无 embedding 配置**：outbox 积压不报错、不阻塞发布；配置就绪后自动排空。
- **S7.5 一致性验收口径**：本地环境发布→问答侧可检索 ≤60s；下线→引用不可达（旧答案 citations 软链接仍可见，跳转载 404，归 qa spec 处理）。

### R8 全局防线

- admin 写 30 次/min/operator；公开读 120 次/min/IP（游客无 token 时按 IP）；超限 429+`Retry-After`。
- 5xx 统一封套脱敏；PV/embedding 异常永不升级为 5xx。

## 3. 数据结构（MySQL 8.4，utf8mb4_0900_ai_ci；列驼峰）

```sql
cities:            code CHAR(6) PK, nameEn VARCHAR(60), nameZh VARCHAR(60), active TINYINT(1) DEFAULT 1
tags:              id CHAR(36) PK, name VARCHAR(40), slug VARCHAR(48) UNIQUE
attractions:       id CHAR(36) PK, nameEn VARCHAR(120) NOT NULL, nameZh VARCHAR(120) NULL,
                   slug VARCHAR(96) NOT NULL UNIQUE, cityCode CHAR(6) NOT NULL FK→cities,
                   addressEn VARCHAR(255), lat DECIMAL(9,6) NULL, lng DECIMAL(9,6) NULL,
                   openHours JSON NULL, ticketPriceNote VARCHAR(200), coverUrl VARCHAR(500),
                   status ENUM('draft','published','offline') NOT NULL DEFAULT 'draft',   -- 景点下架≠删攻略,联动见 S7.2
                   createdAt DATETIME(3), updatedAt DATETIME(3)
attraction_guides: id CHAR(36) PK, attractionId CHAR(36) NOT NULL UNIQUE FK→attractions,   -- 1:1
                   bodyMd MEDIUMTEXT NOT NULL, requiresBooking TINYINT(1) NOT NULL DEFAULT 0,
                   passportChannelNote VARCHAR(500), docsRequired JSON, paymentNote VARCHAR(500),
                   checklist JSON, sourceLinks JSON NOT NULL, lastVerifiedAt DATE NOT NULL,
                   status ENUM('draft','published','offline') NOT NULL DEFAULT 'draft',
                   publishedAt DATETIME(3) NULL, createdAt DATETIME(3), updatedAt DATETIME(3)
                   KEY idx_browse (status, publishedAt, id)          -- 列表分页主路径
attraction_tags:   attractionId CHAR(36) FK, tagId CHAR(36) FK, PRIMARY KEY(attractionId, tagId), KEY idx_tag(tagId)
scene_cards:       id CHAR(36) PK, slug VARCHAR(96) UNIQUE, title VARCHAR(120), bodyMd MEDIUMTEXT,
                   scenarioTag ENUM('payment','transit','booking','medical','refund','dining','other') NOT NULL,
                   sourceLinks JSON NOT NULL, lastVerifiedAt DATE NOT NULL,
                   status ENUM('draft','published','offline') DEFAULT 'draft', publishedAt DATETIME(3),
                   createdAt DATETIME(3), updatedAt DATETIME(3)
guide_revision_log: id BIGINT AUTO_INCREMENT PK, guideId CHAR(36) NOT NULL, snapshotJson JSON NOT NULL,
                   publishedBy CHAR(36) NOT NULL, createdAt DATETIME(3)          -- append-only
page_view_stats:   id BIGINT AUTO_INCREMENT PK, targetType ENUM('attraction','card','post') NOT NULL,
                   targetId CHAR(36) NOT NULL, date DATE NOT NULL, pv INT UNSIGNED NOT NULL DEFAULT 1,
                   UNIQUE KEY uk_target_day (targetType, targetId, date)          -- 榜单唯一数据源(home 读)
                   -- 裁决：MVP 草图的 'guide' 并入 'attraction'（guide 1:1，详情即景点页，S2.3）；
                   -- 'card' 为 S3.2 场景卡 PV；'post' 预留给社区 P1，本期无写入方。
index_outbox:      id BIGINT AUTO_INCREMENT PK, sourceType ENUM('guide','card') NOT NULL,
                   sourceId CHAR(36) NOT NULL, op ENUM('UPSERT','DELETE') NOT NULL, version INT UNSIGNED NOT NULL,
                   status ENUM('PENDING','DONE','FAILED') NOT NULL DEFAULT 'PENDING',
                   attempts TINYINT UNSIGNED NOT NULL DEFAULT 0, lastError VARCHAR(500), updatedAt DATETIME(3),
                   KEY idx_pending (status, id)
```

新增错误码：`ATTRACTION_NOT_FOUND / CARD_NOT_FOUND`（均 404）、`TAG_UNKNOWN / PUBLISH_GATE_FAILED /
INVALID_GEO`（400，经 fieldErrors.code）、`GUIDE_STATE_CONFLICT / SLUG_TAKEN`（409）、
`INVALID_CURSOR`（400，复用 todo 定义）。

## 4. 验收标准

- [x] A1 S1–S8 每条场景同名接口测试 1:1 全绿（映射表贴 PR） — 证据 2026-12-24：映射表见 tasks 1.2/2.3（GuidesQuery/GuideCursor/GuidesPv/AdminGuides/Index*/Chunker/R8ContentRateLimit 19 类）；check.sh 104/104
- [x] A2 防探测：S2.2 与 S3.1 两组 404 响应体字节一致（白名单头 Date/X-Trace-Id 之外） — 证据：s2_2_probeProtectionByteIdentical（draft/offline/非法 slug 三态 == 不存在字节一致）、s3_1_cardReadAndProbeProtection
- [x] A3 状态机矩阵：全部 9 种迁移组合断言（3 合法 + 6 拒绝），非法零写入 — 证据：AdminGuidesTest R6 三矩阵（3 资源 × 9 组合，非法迁移后行指纹不变）
- [x] A4 发布闸门：缺 bodyMd / 缺 sourceLinks / lastVerifiedAt 未来日 三例均 400 且 fieldErrors 定位准确 — 证据：s5_5 三例 + 3.3 浏览器 E2E 前端预检同款（钮禁用+逐条 alert）
- [x] A5 RAG 一致性：发布→问答侧引用可达 ≤60s；下线→新检索不再命中 ≤60s；换版期间并发检索只见单一版本（集成测试双读断言） — 证据：IndexPipelineTest 5/5（单一 indexVersion 双读、S7.2 删向量不误伤）+ RealtimeTest ≤60s 实测秒级。登记：问答侧引用可达在 add-ai-assistant 验收闭环（本 change 交付到"可检索"层）
- [x] A6 嵌入宕机：mock embedding 5xx，攻略公开读 P95 不受影响；重试 5 次后 outbox=FAILED 且告警日志含 traceId — 证据：S7.3 真 HTTP 桩连败 5 次→FAILED 死信全程公开读 200；死信日志 MDC traceId 代码走查留证
- [x] A7 PV 去重：同 visitor 同日刷 10 次 pv=1；跨 UTC 日 +1；匿名行不含原始 IP — 证据：GuidesPvTest 3/3（visitorHash 64hex）
- [x] A8 性能（预热后单并发各 100 采样）：详情 P95 ≤ 60ms、列表 P95 ≤ 100ms（含游标）；首页侧依赖的 `page_view_stats` 7 日聚合查询 EXPLAIN 走 `uk_target_day`/日期索引无全表扫 — 实测 2026-12-24（dev 库，0.55s 节奏零 429）：详情 p50=4.8/p95=5.7/max=12.8ms；列表 p50=4.5/p95=5.6/max=29.7ms；EXPLAIN type=ref key=uk_target_day rows=5
- [x] A9 种子内容达标：8 城、≥30 篇攻略、≥20 张场景卡全 published 且过闸门；check.sh 全绿；三方对照评审记录归档 — 证据：tasks 4.1（34/34 攻略、22 卡、outbox×56=A9 积压口径）；check.sh PASS 104/104；三方对照+修复记录在 tasks 4.2

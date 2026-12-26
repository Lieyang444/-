# Design: add-attraction-relations（批准期对齐，2026-12-26）

## 方案概述

一张复合主键行表 `attraction_posts` 承载景点↔帖子多对多（V18 同文件顺带 `attractions.description`
加列），写面复用 R9 图集的 admin 整组替换判例（GET/PUT `/admin/attractions/{id}/posts`），
读面双向各加一键：景点详情 `relatedPosts`、帖子详情 `attractions`。列表排序取
`sort=publishedAt|nameEn` 白名单，nameEn 走 offset 分页（community R13 S13.5/S13.6 判例），
缺省路径 SQL 与游标逐字节不动。全笔后端 only，前端零改动。

## D1 关联表形：复合 PK + 每景点位内 sortOrder

```sql
CREATE TABLE attraction_posts (
  attractionId CHAR(36) NOT NULL,            -- FK→attractions
  postId       CHAR(36) NOT NULL,            -- FK→posts
  sortOrder    SMALLINT NOT NULL,            -- 景点侧运营序（0..n-1，整组替换重排）
  createdAt    DATETIME(3) NOT NULL,         -- 挂链时间（帖侧投影排序键）
  PRIMARY KEY (attractionId, postId),
  KEY idx_ap_attr_order (attractionId, sortOrder),
  KEY idx_ap_post (postId)
);
ALTER TABLE attractions ADD description VARCHAR(300) NULL;
```
- 复合 PK 天然钉"同一对 (景点,帖) 只一行"，无需代理 id——整组替换后**行级字节收敛**
  （比 R9 图集更强：图集 id 每次重生成，这里连 id 都不存在）。
- FK 指向 `posts`（V5 home 建表）——跨能力表引用有先例（home R3 join attractions、
  community 全家 join posts）；guides 迁移引用 home 表不引入新依赖方向（读依赖早已存在）。
- `idx_ap_post` 供帖侧投影反查；`idx_ap_attr_order` 供景点侧有序读。

## D2 写面：admin 整组替换（R9 判例移植）

`GET/PUT /api/v1/admin/attractions/{id}/posts`，body `{items:[{postId}]}`（0–10 条，空数组=清空）。
- GET 回显 `{items:[{postId,title,sortOrder}]}`（admin 看真话，带 title 方便运营核对）。
- PUT 单事务全删全插，sortOrder 按数组序重排 0..n-1；同 body 连发两次 → 表内行级一致（幂等）。
- 判定顺序自上而下（沿用 admin 面全局判例"存在性先于业务校验"，R9 S9.3 同款）：
  `401/403（operator 门）→ 413（64KB）→ MALFORMED_REQUEST → UNKNOWN_FIELD（顶层白名单仅 items）
  → 404 NOT_FOUND（景点不存在，S5.8 统一码）→ 条目校验（一次报全）→ 落库`。
- 条目矩阵：`items>10` → `TOO_MANY_POSTS`；`postId` 不存在于 posts 表 → `POST_UNKNOWN`
  （非法 uuid 形状同码——查无即未知，不新开码）；组内重复 → `DUPLICATE_POST_ID`；元素非对象 → 400。
- **offline 帖允许挂链**（裁决登记）：写面只查存在性不查 status。理由：offline 是运营临时态，
  挂链≠曝光，公开可见性由读面谓词单源裁决；帖下线不级联清链，重新上线关联自动复现。

## D3 读面：双向投影，谓词单源

- **景点详情（guides R2）**：聚合末键 `relatedPosts:[{id,title,publishedAt}]`——
  仅 `status<>'offline'` 的帖（与 community PostsFeed R12 / home R5 的公开可见集**同一谓词**，
  单源口径），按 `sortOrder` 升序、≤10 条；无关联恒 `[]`（S2.6 数组口径延伸）。
  admin 面 PUT 后详情即时生效（无缓存层，S2.8 同保障）。
- **帖子详情（home R5）**：末键 `attractions:[{slug,nameEn,cityCode}]`——仅 join **published**
  景点（draft/offline 景点零泄露，S5.2 字节一致不破：404 路径根本不触新键），
  按挂链时间 `createdAt DESC, slug ASC` 决胜、LIMIT 10（帖可被多景点挂，展示位封顶）。
  生效时限随 R5 既有 `s-maxage=60`（≤60s，登记为接受项；景点侧无缓存即时）。
- 列表投影（S1.1）**零改动**：卡片不带 description/relatedPosts（列表页无这两个信息位）。

## D4 description：纯加列，写 admin 读详情

`VARCHAR(300) NULL`。admin 创建/PATCH 接受（≤300 码点，strip 控制字符同全局约，可空；
PATCH 可空标量语义随既有 `paymentNote` 同款）。公开详情 `attraction` 块在 `nameZh` 后原样输出
（可空标量 NULL 原样，S2.6 口径，前端可选链兜底）。不进列表、不进 RAG 语料（bodyMd 才是语料）。

## D5 排序：sort 白名单两取值，nameEn 走 offset（community R13 移植）

`GET /api/v1/attractions?...&sort=&page=&size=`：
- `sort` 缺省或 `publishedAt` → **缺省路径 SQL 一字不改**（含游标 HMAC 绑定 (city,tag)，
  在途游标不作废、CursorService 零改动）；此时 `page`/`size` 出现 → 400 `VALIDATION_FAILED`
  （field=参数名，双分页机制禁并存）。
- `sort=nameEn` → `ORDER BY a.nameEn ASC, g.id ASC`（决胜键钉确定序）；**offset 分页**
  `page`（≥1，缺省 1）× `size`（1–20，缺省 20），越界值 400 `VALIDATION_FAILED` field=对应参数；
  `nextCursor:null` 恒挂（R13 S13.6 同判）；`page` 越过末尾 → 200 空 items（S1.3 精神）。
- `sort=nameEn` + `cursor` 组合 → 400 `INVALID_CURSOR` 同判词同码（R13 S13.5：游标位置只在
  默认排序下有效）。非法 `sort` 值（含空串）→ 400 `VALIDATION_FAILED` field=sort（不回落默认、
  不 500，R13 S13.7）。
- **不做 keyset 的原因（登记）**：CursorService 五段 payload 第三段是 datetime 毫秒，字符串键
  要塞进去就得动共享游标基建与黄金串口径——为 34 行的表不值得；offset 的页漂移风险 community
  已裁决接受，同判例。聚合排序（pv/rating/favorite）归 change 2，届时同样落 offset 路径。

## D6 错误码：零新增顶层码

全部走 400 `VALIDATION_FAILED`/`INVALID_CURSOR` + `fieldErrors`；条目码
`TOO_MANY_POSTS / POST_UNKNOWN / DUPLICATE_POST_ID` 是 fieldErrors.code 族
（与 `TOO_MANY_IMAGES`/`CITY_UNKNOWN` 同族，不入 error-codes.md 顶层表）。
`error-codes.md` 本次零变更——9.1 只做确认。

## D7 限流：零新增桶

admin GET/PUT 吃既有 `/admin/**` 30/min/operator（R8）；列表/详情/帖详情吃公开读 120/min/IP。
关联读聚合内一查（PK 前缀 ≤10 行）、写 admin 门内，无新刷量面。

## D8 号位：V18 迁移 + V19 种子

`db/migration` 与 `db/seed` 共享 Flyway 版本空间（号位顺延判例）：V17（图集种子）是现最大号 →
迁移取 **V18**（建表 + 加列同一文件），种子取 **V19**（`db/seed/V19__seed_attraction_relations.sql`：
34 篇 description 人工短句 + V6 种子帖 ↔ 对应景点互挂，V10/V17 同法、不写解析器；
**撇号必须 `''` 转义**——V17 事故登记，Xi'an 三连）。test profile 钉回仅 migration，
种子不进测试库；SchemaMigrationTest 版本清单 + "18"。

## D9 后端 only 裁决

前端零改动：API 响应多出的键对现行前端不可见（DTO 逐键取用，白名单门只管后端出参）；
详情页 relatedPosts 区块、AdminConsole 关联编辑器、description 输入框、列表 sort 控件
全部另立前端小改（add-community-engagement 后端 only → add-post-engagement-ui 先例）。

## D10 压测豁免

景点侧读 = `idx_ap_attr_order` 前缀等值 ≤10 行常数查询；帖侧读 = `idx_ap_post` 反查
（运营互挂，实际每帖 ≤ 个位数行）；写面在 admin 门内、单事务 ≤20 行 DELETE+INSERT。
无新查询模式、无热路径放大（对照 D9@add-attraction-images 同判）。

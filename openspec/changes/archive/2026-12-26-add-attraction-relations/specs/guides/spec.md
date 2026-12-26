# Spec Delta: guides

> **ADDED R10**（景点↔帖子关联）+ **ADDED R11**（列表可选排序）+ **MODIFIED R2**（聚合加
> `description`/`relatedPosts`）+ **MODIFIED R6**（校验矩阵加 description 行与关联 PUT 行）。
> 其余条款零改动；裁决依据 design.md D1–D10。

## ADDED Requirements

### Requirement: R10 景点↔帖子关联 `/api/v1/admin/attractions/{id}/posts`（operator 门先行）

系统 SHALL 以复合主键行表 `attraction_posts` 承载景点↔帖子多对多关联，写面仅景点侧
整组替换语义（design D1/D2），帖侧只读投影（R2 S2.9 / home R5 S5.1）。

#### Scenario: S10.1 GET 回显
- **WHEN** operator `GET /api/v1/admin/attractions/{id}/posts`
- **THEN** 200 `{items:[{postId,title,sortOrder}]}`，sortOrder 升序；无挂链 `items:[]`
  （admin 面带 `title` 供运营核对，公开面不回显 postId 之外的帖字段全集）

#### Scenario: S10.2 PUT 整组替换（design D2）
- **WHEN** `PUT` body `{items:[{postId}]}`（0–10 条；空数组=清空；客户端不传 sortOrder）
- **THEN** 200 回显落库结果（服务端按数组序重排 `sortOrder=0..n-1`）；单事务全删全插；
  连发同一 body 两次 → 表内**行级字节一致**（复合 PK 无代理 id，收敛强于 R9 的集合收敛）

#### Scenario: S10.3 判定顺序
- **WHEN** 各类非法请求
- **THEN** 自上而下：`401 AUTH_REQUIRED / 403 FORBIDDEN → 413 PAYLOAD_TOO_LARGE（64KB）
  → 400 MALFORMED_REQUEST → 400 UNKNOWN_FIELD（顶层白名单仅 items）→ 404 NOT_FOUND
  （景点不存在，S5.8 统一码，存在性先于业务校验=admin 面全局判例）
  → 400 VALIDATION_FAILED`（条目级全量一次报）

#### Scenario: S10.4 条目校验矩阵（400 VALIDATION_FAILED + fieldErrors）
- **WHEN** body 条目违例
- **THEN** `items>10` → `fieldErrors.code=TOO_MANY_POSTS`；`postId` 不存在于 posts 表
  （含非法 uuid 形状——查无即未知，不新开码）→ `POST_UNKNOWN`；同 body 内 `postId` 重复 →
  `DUPLICATE_POST_ID`；元素非对象 → 400；多违例并存一次报全。
  **offline 帖允许挂链**（design D2 裁决）：写面只查存在性不查 status，公开可见性由读面
  谓词单源裁决，帖下线不级联清链

#### Scenario: S10.5 零新增防线
- **WHEN** 本端点被调用
- **THEN** 限流吃既有 `/admin/**` 30/min/operator 桶（R8），无新桶；顶层错误码零新增
  （条目码是 fieldErrors.code 族，非顶层码）

### Requirement: R11 景点列表可选排序：最新发布 / 名称升序

系统 SHALL 为 `GET /api/v1/attractions` 提供 `sort` 查询参数，取值恰两个：`publishedAt`
（缺省，R1 S1.1 现状序）与 `nameEn`（`a.nameEn ASC, g.id ASC` 确定序）。`sort` 取其余值
（含空串）SHALL 返回 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（既有码复用，
不回落默认、不 500；community R13 S13.7 同判）。分页机制按排序分轨（design D5）：
游标位置 SHALL 只在默认排序下有效；`sort=nameEn` SHALL 用 offset 分页
（`page`≥1 缺省 1、`size`1–20 缺省 20，越界 400 `VALIDATION_FAILED` field=对应参数，
越过末尾 → 200 空 items）且 `nextCursor` 恒 `null`。

#### Scenario: S11.1 缺省路径逐字节不变
- **WHEN** 不带 `sort` 或以 `sort=publishedAt` 请求任意一页（含携带部署前签出的游标）
- **THEN** 与 R1 S1.1/S1.5 现状逐字节一致（SQL 一字不改、游标 HMAC 绑定仍 (city,tag)、
  在途游标不作废）；此时出现 `page`/`size` 参数 → 400 `VALIDATION_FAILED` field=参数名
  （双分页机制禁并存）

#### Scenario: S11.2 sort=nameEn：名称升序 + offset 分页
- **WHEN** 数据集含名称跨字母段的景点，请求 `sort=nameEn&size=2&page=2`
- **THEN** 200 按 `nameEn ASC, id ASC` 全序的第 3–4 位，`nextCursor:null`；游标不签出即不消费

#### Scenario: S11.3 聚合排序与游标的组合拒绝
- **WHEN** `GET /api/v1/attractions?sort=nameEn&cursor={c}`（`{c}` 为任意合法游标，
  含默认排序签出的）
- **THEN** 400 `INVALID_CURSOR` 同判词同码（S1.5 口径，不给"忽略 cursor 当第一页"的
  伪装空间）；`sort` 缺省时同一游标照常可用

#### Scenario: S11.4 非法 sort 值是校验错误
- **WHEN** 依次请求 `sort=pv`、`sort=`（空串）、`sort=nameEn desc`
- **THEN** 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（`pv`/`rating`/`favorite`
  属 change 2 未开区间，现值集恰 {publishedAt, nameEn}，登记）

## MODIFIED Requirements

### Requirement: R2 攻略详情 `GET /api/v1/attractions/{slug}`

- **S2.1 正常**：200 聚合：`{attraction:{nameEn,nameZh,description,cityCode,addressEn,lat,lng,openHours,transport,ticketPriceNote,coverUrl,images}, guide:{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}, publishedAt, relatedPosts}`；`images=[{url,alt}]` 按 sortOrder 升序，公开面不回显 `id/sortOrder`（design D4@images）。`description` 为短导语（VARCHAR(300) NULL，V18，R6），可空原样；`relatedPosts` 见 S2.9。
- **S2.2 防探测字节一致**：slug 不存在 与 存在但 draft/offline → 404 `ATTRACTION_NOT_FOUND` **字节一致**（运营私有态对外零泄露；图集/关联键加入后本条继续成立——draft 景点的图集与挂链不出现在任何公开面）。
- **S2.3 PV 异步**：200 响应后异步 upsert `page_view_stats(targetType=attraction)`；PV 写失败只记日志，**不影响响应**；响应中不含 pv 字段（防刷榜窥探）。
- **S2.4 stale 服务端判定**：`stale = (today − lastVerifiedAt) > 90 天`（90 整不算）；UI 文案由前端按 A1 取词典，服务端只给布尔。
- **S2.5 slug 非法**：不匹配 `^[a-z0-9]+(-[a-z0-9]+)*$` → 404（与不存在同形状，不报 400 泄露规则）。
- **S2.6 JSON 数组列 NULL 归一**：`docsRequired`/`checklist`/`transport` 写侧允许缺省落 DB NULL（R6 校验只管形状不管必填），公开读归一为 `[]`（前端 `.length` 直读，"数组"契约）；`images`/`relatedPosts` 同口径恒为数组（无行 `[]`，无 NULL 中间态）。VARCHAR 可空标量（passportChannelNote/paymentNote/addressEn/lat/lng/description）与 openHours 维持 null 原样（前端可选链兜底）。admin 视图不归一（null=未配置的编辑语义，前端 `?? []`）。
- **S2.7 交通结构化**：`transport` 为景点表结构化列，形状 `[{mode,line,station,note}]`，`mode ∈ {metro,bus,ferry,train,taxi,walk,other}`；详情页「Getting there」区块直读该列渲染表格，**禁止从 `bodyMd` 解析交通**（正文的「Getting in」段仍是 RAG 语料，二者互不派生）。`transport` 为空数组 → 前端整块不渲染（不出现空表、不做正文回退）。基础信息行同时输出 `lat`/`lng`（各 6 位小数）与两个纯静态动作：复制 `addressEn`、`https://uri.amap.com/marker?position=<lng>,<lat>` 外链；两者在对应字段缺失时不渲染，且站内不引地图 SDK/key。
- **S2.8 图集读面**：`images` 按 `sortOrder` 升序、`alt` 可空原样透传（兜底文案归前端，design D8@images）；整组替换 PUT 后详情**即时生效**（无缓存层）。
- **S2.9 关联帖读面**：`relatedPosts=[{id,title,publishedAt}]` = 经 `attraction_posts` 挂链且 `status<>'offline'` 的帖（**帖公开可见集单源谓词**，与 community PostsFeed R12 / home R5 同一判据），按关联行 `sortOrder` 升序、≤10 条（写面上限 R10）；整组替换 PUT 后**即时生效**（S2.8 同保障）；无缓存层。offline 帖的行留存但不出现（design D2）。

### Requirement: R6 字段校验矩阵（admin 写；违者 400 VALIDATION_FAILED + fieldErrors）

| 字段 | 约束 |
|---|---|
| slug | `^[a-z0-9]+(-[a-z0-9]+)*$`，≤96，全局 UNIQUE（attractions 与 scene_cards 各自表内） |
| nameEn/nameZh | 1–120 码点；card title 1–120 |
| description | ≤300 码点，可缺省（NULL）；strip 控制字符后原样存储；PATCH 可空标量语义随 paymentNote 同款（V18，D4） |
| bodyMd | 发布必填；≤20,000 码点；strip 控制字符后原样存储 |
| cityCode | `^[A-Z]{2}-[A-Z]{2}$` 且存在于 cities.active |
| lat / lng | `-90..90` / `-180..180`，DECIMAL(9,6)，缺省允许（NULL）；越界 `fieldErrors.code=INVALID_GEO` |
| openHours | JSON 数组 `[{day:"Mon",open:"08:30",close:"17:00"}]` ≤7 项，时间 `HH:mm` |
| transport | JSON 数组 `[{mode,line,station,note}]` ≤6 项；`mode` 必须落在 S2.7 枚举内（否则 `fieldErrors.field=transport`）；`line`/`station` ≤80 码点、`note` ≤200 码点、均可缺省；元素非对象 → 400；缺省允许（NULL，公开读 `[]`） |
| docsRequired / checklist | 字符串数组 ≤10 / ≤15 项，每项 ≤200 码点 |
| sourceLinks | `[{title≤80,url}]` 写侧 0–5 条、发布闸门 ≥1，`https://` 前缀 |
| passportChannelNote / paymentNote / ticketPriceNote | ≤500 / ≤500 / ≤200 码点 |
| lastVerifiedAt | `YYYY-MM-DD`，≤ today（未来拒绝）；缺省自动置当天发生在**创建**（见 R5 S5.5 括注） |
| scenarioTag | 枚举：payment/transit/booking/medical/refund/dining/other |
| attraction images（R9 PUT） | `items` ≤10 项（超出 `fieldErrors.code=TOO_MANY_IMAGES`）；`url` `^https://` 前缀（违则 `INVALID_IMAGE_URL`）且 ≤500 码点；`alt` ≤200 码点可缺省；组内重复 `url` → `DUPLICATE_IMAGE_URL`；元素非对象 → 400；多违例一次报全 |
| attraction posts 关联（R10 PUT） | `items` ≤10 项（超出 `fieldErrors.code=TOO_MANY_POSTS`）；`postId` 须存在于 posts 表（否则 `POST_UNKNOWN`；offline 帖**允许**挂链，D2 裁决）；组内重复 `postId` → `DUPLICATE_POST_ID`；元素非对象 → 400；多违例一次报全 |
| admin JSON body 总体积 | ≤64KB → 413 `PAYLOAD_TOO_LARGE`（依赖 Content-Length；chunked 可绕，MVP 接受） |

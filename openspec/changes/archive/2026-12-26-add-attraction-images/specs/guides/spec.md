# Spec Delta: guides（add-attraction-images）

## ADDED Requirements

### Requirement: R9 景点图集管理 `/api/v1/admin/attractions/{id}/images`（operator 门先行）

系统 SHALL 以行表 `attraction_images` 承载景点图集，写面仅整组替换语义。

#### Scenario: S9.1 GET 回显
- **WHEN** operator `GET /api/v1/admin/attractions/{id}/images`
- **THEN** 200 `{items:[{id,url,alt,sortOrder}]}`，sortOrder 升序；无图 `items:[]`

#### Scenario: S9.2 PUT 整组替换（design D3）
- **WHEN** `PUT` body `{items:[{url, alt?}]}`（0–10 条；空数组=清空；客户端不传 sortOrder/id）
- **THEN** 200 回显落库结果（服务端生成 `id`、按数组序重排 `sortOrder=0..n-1`）；
  单事务全删全插；连发同一 body 两次 → 表内恒一组、`url/alt/sortOrder` 字节一致
  （幂等指**集合**收敛；`id` 每次重新生成，非复用位——全删全插语义的直接推论）

#### Scenario: S9.3 判定顺序
- **WHEN** 各类非法请求
- **THEN** 自上而下：`401 AUTH_REQUIRED / 403 FORBIDDEN → 413 PAYLOAD_TOO_LARGE（64KB）
  → 400 MALFORMED_REQUEST → 400 UNKNOWN_FIELD（顶层白名单仅 items）→ 404 NOT_FOUND
  （景点不存在，S5.8 统一码，存在性先于业务校验=admin 面全局判例）
  → 400 VALIDATION_FAILED`（条目级全量一次报）

#### Scenario: S9.4 条目校验矩阵（400 VALIDATION_FAILED + fieldErrors）
- **WHEN** body 条目违例
- **THEN** `items>10` → `fieldErrors.code=TOO_MANY_IMAGES`；`url` 非 `^https://` 前缀 →
  `INVALID_IMAGE_URL`；`url`>500 码点、`alt`>200 码点、`alt` 非字符串 → 无专码长度/类型条
  （与既有字段越限同格式）；同 body 内 `url` 重复 → `DUPLICATE_IMAGE_URL`；
  元素非对象 → 400；多违例并存一次报全

#### Scenario: S9.5 零新增防线
- **WHEN** 本端点被调用
- **THEN** 限流吃既有 `/admin/**` 30/min/operator 桶（R8），无新桶；顶层错误码零新增
  （条目码是 fieldErrors.code 族，非顶层码）

## MODIFIED Requirements

> 写与 specs/ 中**同名** Requirement 的修改后全文（整块替换）。

### Requirement: R2 攻略详情 `GET /api/v1/attractions/{slug}`

- **S2.1 正常**：200 四区块聚合：`{attraction:{nameEn,nameZh,cityCode,addressEn,lat,lng,openHours,transport,ticketPriceNote,coverUrl,images}, guide:{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}, publishedAt}`；`images=[{url,alt}]` 按 sortOrder 升序，公开面不回显 `id/sortOrder`（design D4）。
- **S2.2 防探测字节一致**：slug 不存在 与 存在但 draft/offline → 404 `ATTRACTION_NOT_FOUND` **字节一致**（运营私有态对外零泄露；图集键加入后本条继续成立——draft 景点的图集不出现在任何公开面）。
- **S2.3 PV 异步**：200 响应后异步 upsert `page_view_stats(targetType=attraction)`；PV 写失败只记日志，**不影响响应**；响应中不含 pv 字段（防刷榜窥探）。
- **S2.4 stale 服务端判定**：`stale = (today − lastVerifiedAt) > 90 天`（90 整不算）；UI 文案由前端按 A1 取词典，服务端只给布尔。
- **S2.5 slug 非法**：不匹配 `^[a-z0-9]+(-[a-z0-9]+)*$` → 404（与不存在同形状，不报 400 泄露规则）。
- **S2.6 JSON 数组列 NULL 归一**：`docsRequired`/`checklist`/`transport` 写侧允许缺省落 DB NULL（R6 校验只管形状不管必填），公开读归一为 `[]`（前端 `.length` 直读，"数组"契约）；`images` 同口径恒为数组（无图 `[]`，无 NULL 中间态）。VARCHAR 可空标量（passportChannelNote/paymentNote/addressEn/lat/lng）与 openHours 维持 null 原样（前端可选链兜底）。admin 视图不归一（null=未配置的编辑语义，前端 `?? []`）。
- **S2.7 交通结构化**：`transport` 为景点表结构化列，形状 `[{mode,line,station,note}]`，`mode ∈ {metro,bus,ferry,train,taxi,walk,other}`；详情页「Getting there」区块直读该列渲染表格，**禁止从 `bodyMd` 解析交通**（正文的「Getting in」段仍是 RAG 语料，二者互不派生）。`transport` 为空数组 → 前端整块不渲染（不出现空表、不做正文回退）。基础信息行同时输出 `lat`/`lng`（各 6 位小数）与两个纯静态动作：复制 `addressEn`、`https://uri.amap.com/marker?position=<lng>,<lat>` 外链；两者在对应字段缺失时不渲染，且站内不引地图 SDK/key。
- **S2.8 图集读面**：`images` 按 `sortOrder` 升序、`alt` 可空原样透传（兜底文案归前端，design D8）；整组替换 PUT 后详情**即时生效**（无缓存层）。

### Requirement: R6 字段校验矩阵（admin 写；违者 400 VALIDATION_FAILED + fieldErrors）

| 字段 | 约束 |
|---|---|
| slug | `^[a-z0-9]+(-[a-z0-9]+)*$`，≤96，全局 UNIQUE（attractions 与 scene_cards 各自表内） |
| nameEn/nameZh | 1–120 码点；card title 1–120 |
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
| admin JSON body 总体积 | ≤64KB → 413 `PAYLOAD_TOO_LARGE`（依赖 Content-Length；chunked 可绕，MVP 接受） |

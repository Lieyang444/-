# Spec Delta: guides（improve-guide-practical-info）

> 归档时整块替换 `openspec/specs/guides/spec.md` 中的同名 Requirement。缺口出处见
> `openspec/drafts/attraction-guides/spec.md` D17/D18/D19。

## MODIFIED Requirements

### Requirement: R2 攻略详情 `GET /api/v1/attractions/{slug}`

- **S2.1 正常**：200 四区块聚合：`{attraction:{nameEn,nameZh,cityCode,addressEn,lat,lng,openHours,transport,ticketPriceNote,coverUrl}, guide:{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}, publishedAt}`。
- **S2.2 防探测字节一致**：slug 不存在 与 存在但 draft/offline → 404 `ATTRACTION_NOT_FOUND` **字节一致**（运营私有态对外零泄露）。
- **S2.3 PV 异步**：200 响应后异步 upsert `page_view_stats(targetType=attraction)`；PV 写失败只记日志，**不影响响应**；响应中不含 pv 字段（防刷榜窥探）。
- **S2.4 stale 服务端判定**：`stale = (today − lastVerifiedAt) > 90 天`（90 整不算）；UI 文案由前端按 A1 取词典，服务端只给布尔。
- **S2.5 slug 非法**：不匹配 `^[a-z0-9]+(-[a-z0-9]+)*$` → 404（与不存在同形状，不报 400 泄露规则）。
- **S2.6 JSON 数组列 NULL 归一**：`docsRequired`/`checklist`/`transport` 写侧允许缺省落 DB NULL（R6 校验只管形状不管必填），公开读归一为 `[]`（前端 `.length` 直读，"数组"契约）。VARCHAR 可空标量（passportChannelNote/paymentNote/addressEn/lat/lng）与 openHours 维持 null 原样（前端可选链兜底）。admin 视图不归一（null=未配置的编辑语义，前端 `?? []`）。
- **S2.7 交通结构化（新增）**：`transport` 为景点表结构化列，形状 `[{mode,line,station,note}]`，`mode ∈ {metro,bus,ferry,train,taxi,walk,other}`；详情页「Getting there」区块直读该列渲染表格，**禁止从 `bodyMd` 解析交通**（正文的「Getting in」段仍是 RAG 语料，二者互不派生）。`transport` 为空数组 → 前端整块不渲染（不出现空表、不做正文回退）。基础信息行同时输出 `lat`/`lng`（各 6 位小数）与两个纯静态动作：复制 `addressEn`、`https://uri.amap.com/marker?position=<lng>,<lat>` 外链；两者在对应字段缺失时不渲染，且站内不引地图 SDK/key。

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
| admin JSON body 总体积 | ≤64KB → 413 `PAYLOAD_TOO_LARGE`（依赖 Content-Length；chunked 可绕，MVP 接受） |

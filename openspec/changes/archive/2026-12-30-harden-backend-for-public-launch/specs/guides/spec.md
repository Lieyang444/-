# Delta: guides

## MODIFIED Requirements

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
| attractions coverUrl | 可缺省（NULL）；非空必须 `^https://` 前缀（违则 `INVALID_IMAGE_URL`）且 ≤500 码点（与 R9 images `url`、公开面 avatarUrl 同口径；`javascript:`/`data:` 不得落库） |
| passportChannelNote / paymentNote / ticketPriceNote | ≤500 / ≤500 / ≤200 码点 |
| lastVerifiedAt | `YYYY-MM-DD`，≤ today（未来拒绝）；缺省自动置当天发生在**创建**（见 R5 S5.5 括注） |
| scenarioTag | 枚举：payment/transit/booking/medical/refund/dining/other |
| attraction images（R9 PUT） | `items` ≤10 项（超出 `fieldErrors.code=TOO_MANY_IMAGES`）；`url` `^https://` 前缀（违则 `INVALID_IMAGE_URL`）且 ≤500 码点；`alt` ≤200 码点可缺省；组内重复 `url` → `DUPLICATE_IMAGE_URL`；元素非对象 → 400；多违例一次报全 |
| attraction posts 关联（R10 PUT） | `items` ≤10 项（超出 `fieldErrors.code=TOO_MANY_POSTS`）；`postId` 须存在于 posts 表（否则 `POST_UNKNOWN`；offline 帖**允许**挂链，D2 裁决）；组内重复 `postId` → `DUPLICATE_POST_ID`；元素非对象 → 400；多违例一次报全 |
| admin JSON body 总体积 | ≤64KB → 413 `PAYLOAD_TOO_LARGE`；chunked 缺口已闭合——由全局 JSON 闸（security-hardening R4）以 Content-Length + 流式计数两段判定，admin 面自身 8KB（recommend-slots）等业务闸维持原判据 |

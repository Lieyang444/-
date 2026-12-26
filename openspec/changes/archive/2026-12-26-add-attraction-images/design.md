# Design: add-attraction-images（批准期对齐，2026-12-26）

## D1 存储形态：URL 行表，非 LONGBLOB、非 JSON 列

`attraction_images` 每行一条 `url VARCHAR(500)`（与 `attractions.coverUrl` 同宽同例）。
- 非 JSON 列：图集要独立写面（不触发攻略 PATCH 的 64KB 体积闸与重索引），行表天然隔离；
  且 `UNIQUE(attractionId,url)` 组内去重只有行表能钉。
- 非 LONGBLOB：见 D2。

## D2 不复用 qa 图片通道

`ChatImageService` 链路 = 大小→magic→解码→**vision 提取**→送审→LONGBLOB 落库，
"无裸存图通道"（vision 未配置一律 502，`qa` spec S5 域内裁决）。内容图集没有
vision 语义需求，硬套会把 admin 写面绑死在 LLM 可用性上。一期外链 URL、零文件面；
真上传/对象存储等外部条件就绪后另立 change 再议（隐私/审核面届时一并裁决）。

## D3 写面：PUT 整组替换 + 服务端重排 + 判定顺序

`PUT /api/v1/admin/attractions/{id}/images`，body `{items:[{url, alt?}]}`（0–10 条，
空数组=清空）。客户端不传 sortOrder——服务端按数组序写 0..n-1，杜绝空洞/并列/插队语义，
与 home recommend-slots 整组替换先例同构；单事务全删全插，天然幂等。
判定顺序自上而下（沿用 admin 面全局判例"存在性先于业务校验"，
`AdminContentService.patchAttraction` 行注取证；413/MALFORMED/UNKNOWN_FIELD 是
AdminGateInterceptor＋控制器分诊，恒在前）：
`401/403（operator 门）→ 413（64KB）→ MALFORMED_REQUEST → UNKNOWN_FIELD（顶层白名单 items）
→ 404（景点不存在，S5.8 统一 NOT_FOUND 码）→ 条目校验（全量一次报：TOO_MANY_IMAGES /
INVALID_IMAGE_URL / url、alt 越限 / DUPLICATE_IMAGE_URL / 元素非对象）→ 落库`。

## D4 公开读投影只在详情聚合

`attraction` 块尾（`coverUrl` 之后）加 `images: [{url, alt}]`——公开面不回显
`id/sortOrder`（运营位身份不外泄）。列表（S1.1）与 home 四区块投影**零改动**。
`images` 恒为数组（无图 `[]`），NULL 无中间态（S2.6 数组列口径延伸）。

## D5 错误码：零新增顶层码

全部走 400 `VALIDATION_FAILED` + `fieldErrors`；条目码
`TOO_MANY_IMAGES / INVALID_IMAGE_URL / DUPLICATE_IMAGE_URL` 是 fieldErrors.code
（与 `CITY_UNKNOWN`/`INVALID_GEO` 同族，不入 error-codes.md 顶层表）。
`error-codes.md` 本次零变更——9.1 只做确认。

## D6 限流：零新增桶

admin PUT 吃既有 `/admin/**` 30/min/operator（R8）；详情读吃公开读 120/min/IP。
图集无独立刷量面（读聚合内一查、写 admin 门内）。

## D7 号位：V16 迁移 + V17 种子

`db/migration` 与 `db/seed` 共享 Flyway 版本空间（guides/home 号位顺延判例）：
V15 已被 todo 占用 → 迁移取 V16；种子取 V17（`db/seed/V17__seed_attraction_images.sql`，
每景点 2–4 张异角度 picsum，人工整理、不写解析器——V10 transport 回填同法）。
test profile 钉回仅 migration，种子不进测试库。

## D8 前端落点

- 详情页：`images` 非空才渲染图集区块（横滑 strip，原生 `img loading="lazy"`，
  与 Getting there 同等待遇——零新增埋点、无 lightbox、不引 SDK）；`alt` 空兜底
  `nameEn`；url 复用封面同一 `^https://` 正则闸（脏数据前端免疫）。
- AdminConsole：景点表单加"图集"节（行编辑 url+alt、增删、行序即 sortOrder），
  保存成功后串一个 PUT images（与攻略保存分离，职责单一）。
- 纯函数落 `lib`（过滤非法行 + alt 兜底），vitest 钉死；copy 双语键 `guide.gallery.*`。

## D9 免压测裁决

读面：详情每请求新增一条 `WHERE attractionId=? ORDER BY sortOrder` 走
`idx_img_attr_order` 前缀等值 + ≤10 行；写面在 admin 门内。无新查询模式、
无热路径放大，压测豁免（对照 todo 1 万行量级论证——此处单景点常数行）。

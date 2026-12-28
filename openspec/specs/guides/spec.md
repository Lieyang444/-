# Capability: guides — 景点攻略 + 场景卡 + RAG 索引（已生效行为）

> 合流自 archive/2026-12-24-add-attraction-guides（骨架 + R1–R8）；R9 与 S2.8 合流自
> archive/2026-12-26-add-attraction-images；R2（S2.1/S2.2/S2.6 扩写 + 新增 S2.9）、R6、
> R10、R11 合流自 archive/2026-12-26-add-attraction-relations（R1 游标轨与 R11 offset 轨
> 分轨、home R5 末键 `attractions` 同源该 change）；R1 S1.1 与 R2 S2.1 的 `tags` 投影
> 合流自 archive/2026-12-27-connect-spots-to-backend（V22 景点参与面另见 specs/spots R8/R9）。
> 测试锚点：backend GuidesQueryTest / GuideCursorTest / GuidesSortTest / GuidesPvTest / AdminGuidesTest / AttractionImagesTest / AttractionRelationsTest / IndexPipelineTest / IndexRealtimeTest / ChunkerTest / R8ContentRateLimitTest / SchemaMigrationTest + frontend tests/guides-bff.test.ts、tests/markdown.test.ts、tests/gallery.test.ts、tests/copy.test.ts。
> 契约背景：docs/architecture.md v2 §3（封套/驼峰/ISO8601 毫秒/未知字段拒绝）与 §4.2（公开 GET permitAll，RSC 匿名直连）。正文 Markdown **原样存储、前端渲染时转义**（与 todo 备注同约）；输入仅 strip 控制字符（豁免 `\n`/`\t`，`\r` 剥除归一 LF）；长度上限一律按 Unicode 码点计。

## 模块边界

**覆盖：** ①攻略列表（city+tag 筛选） ②攻略详情四区块 ③场景卡详情 ④stale 判定
⑤admin CRUD（cities/tags/attractions/guides/scene_cards） ⑥状态机+发布闸门+修订日志
⑦RAG 索引管道（outbox→按 sourceType 装配→切块→嵌入→原子换版；语料四类
{guide,card,attraction,article}，R7） ⑧PV 异步记录（visitor 日去重）
⑨景点图集（`attraction_images` 行表：admin GET/PUT 整组替换 + 详情 images 读面，R9）
⑩景点↔帖子关联（`attraction_posts` 复合 PK 行表：admin GET/PUT 整组替换 + 详情 relatedPosts
与 home 帖详情 attractions 双读面，R10）⑪列表可选排序（`sort` 白名单两值 + 分页按排序分轨，
R11）⑫RAG 索引运维面（`GET /api/v1/admin/index/health` 观测 + `POST /api/v1/admin/index/reindex`
重建触发，R12——复用 outbox 路径，零新表零新错误码零新限流桶）。
**明确不做（本期）：** UGC 投稿、内嵌地图（外链代替）、评分评论、版本回滚 UI、POI 爬虫、
卡片多语言、过期自动下架、富文本编辑器、行前 checklist 的 AI 生成（`checklist` 由运营手填，
发布闸门不校验其非空，无"生成待确认"中间态——2026-12-25 校准产品草案 §2.1 第 2 项，见
`drafts/attraction-guides/spec.md` D4）。
**依赖现状：** operator = JWT sub ∈ `ADMIN_USER_IDS`（env 逗号分隔，拦截器每请求读 Environment，轮换免重启；空白名单=全员 403 安全默认）；embedding 未配置时索引管道积压不阻塞发布，但积压量/最老积压时长/当前版本与维度经 R12 健康面可见
（S7.4：不报错不等于看不见）。**被依赖：** qa（问答语料四类 {guide,card,attraction,article}，
`specs/qa` R3 引用面口径）、add-home-feed（榜单/推荐读 `page_view_stats`）。

## Requirements

> 判定顺序全局固定：限流 429 → MALFORMED_REQUEST → UNKNOWN_FIELD → 404 存在性 → 业务校验。

### Requirement: R1 攻略列表 `GET /api/v1/attractions?city=&tag=&cursor=`

- **S1.1 正常**：200 `{items:[{slug,nameEn,cityCode,tags,coverUrl,ticketPriceNote,publishedAt,stale}],nextCursor}`，≤20/页，仅 `status=published`，按 `publishedAt DESC, id DESC` 稳定排序；`tags` 为按 `t.slug` 升序的真实标签数组，列表按当前页 slug 一次批量查询（零 N+1，connect-spots-to-backend）。
- **S1.2 无筛选**：city/tag 均缺省 → 全站 published 最新列表（首页"更多攻略"用）。
- **S1.3 空结果**：合法 city 无匹配 → 200 `{items:[],nextCursor:null}`（前端渲染"去问 AI"空态）；**不报 404**。
- **S1.4 未知筛选值**：`city=XX-YY` 或 tag slug 不存在 → 400 `VALIDATION_FAILED` + `fieldErrors.code ∈ {CITY_UNKNOWN, TAG_UNKNOWN}`（输入错误与合法空结果分流——裁决记录）。
- **S1.5 游标**：cursor 篡改/跨筛选条件复用/过期（15min）→ 400 `INVALID_CURSOR`（游标机制同 todo spec 3.4：HMAC+条件绑定）。
- **S1.6 draft/offline 不可见**：任何筛选都不返回非 published 项。
- **S1.7 公开标签字典**：`GET /api/v1/tags` 匿名 200 `{items:[{id,name,slug}]}`；静态查询未挂公开读限流桶（登记为接受项）。

### Requirement: R2 攻略详情 `GET /api/v1/attractions/{slug}`

- **S2.1 正常**：200 聚合：`{attraction:{nameEn,nameZh,description,cityCode,tags,addressEn,lat,lng,openHours,transport,ticketPriceNote,coverUrl,images}, guide:{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}, publishedAt, relatedPosts}`；`images=[{url,alt}]` 按 sortOrder 升序，公开面不回显 `id/sortOrder`（design D4@images）；`tags` 按 `t.slug` 升序（与 S1.1 同源，connect-spots-to-backend）。`description` 为短导语（VARCHAR(300) NULL，V18，R6），可空原样；`relatedPosts` 见 S2.9。
- **S2.2 防探测字节一致**：slug 不存在 与 存在但 draft/offline → 404 `ATTRACTION_NOT_FOUND` **字节一致**（运营私有态对外零泄露；图集/关联键加入后本条继续成立——draft 景点的图集与挂链不出现在任何公开面）。
- **S2.3 PV 异步**：200 响应后异步 upsert `page_view_stats(targetType=attraction)`；PV 写失败只记日志，**不影响响应**；响应中不含 pv 字段（防刷榜窥探）。
- **S2.4 stale 服务端判定**：`stale = (today − lastVerifiedAt) > 90 天`（90 整不算）；UI 文案由前端按 A1 取词典，服务端只给布尔。
- **S2.5 slug 非法**：不匹配 `^[a-z0-9]+(-[a-z0-9]+)*$` → 404（与不存在同形状，不报 400 泄露规则）。
- **S2.6 JSON 数组列 NULL 归一**：`docsRequired`/`checklist`/`transport` 写侧允许缺省落 DB NULL（R6 校验只管形状不管必填），公开读归一为 `[]`（前端 `.length` 直读，"数组"契约）；`images`/`relatedPosts` 同口径恒为数组（无行 `[]`，无 NULL 中间态）。VARCHAR 可空标量（passportChannelNote/paymentNote/addressEn/lat/lng/description）与 openHours 维持 null 原样（前端可选链兜底）。admin 视图不归一（null=未配置的编辑语义，前端 `?? []`）。
- **S2.7 交通结构化**：`transport` 为景点表结构化列，形状 `[{mode,line,station,note}]`，`mode ∈ {metro,bus,ferry,train,taxi,walk,other}`；详情页「Getting there」区块直读该列渲染表格，**禁止从 `bodyMd` 解析交通**（正文的「Getting in」段仍是 RAG 语料，二者互不派生）。`transport` 为空数组 → 前端整块不渲染（不出现空表、不做正文回退）。基础信息行同时输出 `lat`/`lng`（各 6 位小数）与两个纯静态动作：复制 `addressEn`、`https://uri.amap.com/marker?position=<lng>,<lat>` 外链；两者在对应字段缺失时不渲染，且站内不引地图 SDK/key。
- **S2.8 图集读面**：`images` 按 `sortOrder` 升序、`alt` 可空原样透传（兜底文案归前端，design D8@images）；整组替换 PUT 后详情**即时生效**（无缓存层）。
- **S2.9 关联帖读面**：`relatedPosts=[{id,title,publishedAt}]` = 经 `attraction_posts` 挂链且 `status<>'offline'` 的帖（**帖公开可见集单源谓词**，与 community PostsFeed R12 / home R5 同一判据），按关联行 `sortOrder` 升序、≤10 条（写面上限 R10）；整组替换 PUT 后**即时生效**（S2.8 同保障）；无缓存层。offline 帖的行留存但不出现（design D2）。

### Requirement: R3 场景卡 `GET /api/v1/scene-cards/{slug}`

- **S3.1 正常**：200 `{slug,title,scenarioTag,bodyMd,sourceLinks,lastVerifiedAt,stale}`；仅 published；未发布/不存在 → 404 `CARD_NOT_FOUND` 字节一致。
- **S3.2 PV**：`targetType=card`，规则同 S2.3。

### Requirement: R4 PV 统计（写侧契约；聚合读归 home）

- **S4.1 日去重**：同一 visitor（登录=userId；匿名=SHA256(ip+UTCday+服务端 salt)）对同一 target 同日重复浏览，`page_view_stats.pv` 只 +1 一次（存在性键 `page_view_visitors(targetType,targetId,date,visitorHash)`）。
- **S4.2 匿名不落原始 IP**：只存 hash，salt 走 env；原始 IP 不落库（隐私声明）。

### Requirement: R5 admin CRUD `/api/v1/admin/*`（operator 门先行）

- **S5.1 非 operator**：任何 admin 端点，JWT 有效但 `sub ∉ ADMIN_USER_IDS` → 403 `FORBIDDEN`；无 token → 401 `AUTH_REQUIRED`。
- **S5.2 创建景点**：合法 body → 201 含 `id`+`slug`（实现多回 `status:"draft"`，登记）；slug 重复 → 409 `SLUG_TAKEN`（admin 看真话，与公开侧防探测不冲突）。
- **S5.3 攻略 1:1**：每个 attraction 仅一份生效 guide；对已有 guide 的景点再创建 → 409 `GUIDE_STATE_CONFLICT`；编辑走 PATCH。
- **S5.4 状态机**：`draft→published`（过闸门）、`published→offline`、`offline→published`（重上架，重过闸门+重新索引）；其余迁移 → 409 `GUIDE_STATE_CONFLICT`（三资源共用）。
- **S5.5 发布闸门**：转 published 时强制：`bodyMd` 非空、`sourceLinks` ≥1 条且全部 https URL、`lastVerifiedAt ≤ today`（列 NOT NULL；**缺省自动置当天发生在创建时**，发布只校验不刷新——见草案 D20）。不过 → 400 `PUBLISH_GATE_FAILED` + fieldErrors。写侧允许 `sourceLinks:[]` 存草稿（≥1 仅发布判——裁决记录）。
- **S5.6 发布快照**：成功转 published 追加 `guide_revision_log`（append-only，无回滚 UI）。
- **S5.7 已发布内容再 PATCH**：允许（热修），成功后同事务触发重索引（S7.1，outbox version+1），状态保持 published。
- **S5.8 未知 id**：admin GET/PATCH → 404（统一 NOT_FOUND 码）。
- **列表端点（3.3 控制台结构推导）**：`GET /api/v1/admin/attractions`、`GET /api/v1/admin/scene-cards` 单页 ≤50、updatedAt 倒序、无游标、全状态可见、不携正文。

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

### Requirement: R7 RAG 索引管道

- **S7.1 发布/更新触发**：转 published 或 published 内容 PATCH 的**同事务**写 `index_outbox`
  （sourceType∈{guide,card,attraction,article}，op=UPSERT，version++）；景点与文章本轮纳入触发面：
  `attractions` 的 publish／（已 published 态）PATCH／offline 三处 SHALL 入队（此前该三处**零入队**，
  景点侧从未产生过 outbox 行），`articles` 的 create(published)／update(进出 published 或正文改动)／
  delete SHALL 入队；`draft` 态内容 SHALL NOT 产生任何 outbox 行（与 `specs/articles` 的 draft
  存在性零泄漏同口径，索引 SHALL NOT 成为该口径的旁路）。入队口径两处同源，SHALL NOT 复制两套
  `COALESCE(MAX(version),0)+1` SQL。消费者异步：按 sourceType 装配正文文本（guide/card 取 `bodyMd`，
  attraction 取事实卡文本见 S7.6，article 取标题+正文见 S7.7）→ Markdown 切块（目标 800 码点、
  重叠 100、标题边界优先，emoji 码点不劈叉）→ 嵌入 → 按 `(sourceType,sourceId,newVersion)` 整批写入
  （每行 SHALL 落 `dimension`=该向量长度）→ 提交点后删旧 version 行（**按文档原子换版**，
  检索只见单一版本）。
- **S7.2 下线触发**：同事务 op=DELETE；消费者删除该文档全部向量行。**装配结果为空文本 SHALL 等价于
  op=DELETE**（删旧行、不写新行、outbox 置 DONE）：UPSERT 遇空装配若只置 DONE 而不删旧行，
  旧版本向量会继续可检索，形成"内容已空/已下架却仍被引用"——比答不出更伤。
  `articles` 为硬删表（`specs/articles` DELETE 端点真删行），故"源行消失"在本文是正常态而非数据事故，
  SHALL NOT 一律按死信处理。
- **S7.3 嵌入失败**：单文档退避重试（1m/5m/15m/1h/6h）5 次后进死信（outbox=FAILED+error 日志含 MDC
  traceId）；**攻略公开读全程不受影响**（内容可用性优先于索引新鲜度——裁决记录）。
- **S7.4 无 embedding 配置**：outbox 积压不报错、不阻塞发布；配置就绪后自动排空（drainBatch）。
  **"不报错"SHALL NOT 等于"看不见"**：积压量、最老积压时长、失败数、当前索引版本与维度
  SHALL 经 R12 健康面可见。机理登记：`drainBatch()` 未配置时直接 `return 0`（不置状态、不计数），
  因此"配错变量名"这类事故在零观测面下与"什么都没发生"完全同形——本条是 S7.4 的成立前提而非附带说明。
- **S7.5 一致性口径**：本地环境发布→消费侧可检索 ≤60s（实测秒级）；问答侧引用可达闭环归
  add-ai-assistant。
- **S7.6 景点事实卡装配**：`attraction` 的语料 SHALL 为由 `attractions` 结构化字段派生的**事实卡文本**，
  口径固定为：字段序固定（名称 → 城市 → 开放时间 → 到达方式 → 票价 → 短导语 → 地址），每字段渲染为
  一行 `字段名: 值`，**NULL/空字段整行跳过**（实测覆盖非 100%：published 35 个中 `ticketPriceNote`
  35/35、`transport` 34/35、`description` 34/35、`openHours` 24/35）；`openHours`
  （`[{day,open,close}]` ≤7）与 `transport`（`[{mode,line,station,note}]` ≤6）SHALL 展开为可读行而非
  JSON 字面量；SHALL NOT 拼接任何 `bodyMd`（攻略正文由 `guide` 语料承载，两者不重叠）。
  同景点的事实卡与该景点的攻略是**不同 sourceType**，`uq_chunk` 含 `sourceType` ⇒ 互不覆盖、
  互不去重，允许在同一答案里同时被引用（一条给"怎么逛"、一条给"几点开门"）。
  **裁决沿革登记**：`drafts/attraction-guides/spec.md` D6 原裁「景点本体不入索引，会产出噪声 chunk」，
  其动机（异构字段直切成块确实产噪声）保留，但其立论前提（景点行只有名称+空壳字段）已被上组覆盖率
  实测推翻；本条的回应是**改装配口径而非推翻结论**——渲染为自含语义的行式事实卡后，单个 chunk 内
  不再混装异构字段。
- **S7.7 文章装配**：`article` 的语料 SHALL 为 `articles.title` 一行 + `articles.content` 原文
  （`content` 即 Markdown 源，MEDIUMTEXT），SHALL NOT 剥离 Markdown 标记（与 guide/card 同口径：
  索引存原文、渲染侧转义）；仅 `status='published'` 可入索引，`draft` SHALL NOT 产生 outbox 行，
  `draft→published` 入 UPSERT、`published→draft` 入 DELETE。
  UGC 面（`posts`/`comments`/`article_comments`）SHALL NOT 入索引——A4 上线闸门（审核未接线不得公开
  部署 UGC，`specs/community` R 末与 `specs/articles` A4），且"进索引"等于给审核面开旁路：
  命中 chunk 会原样进 prompt 并被复述进答案。
- **S7.8 维度一致性**：`doc_embeddings` SHALL 落 `dimension SMALLINT UNSIGNED NOT NULL`
  （=该行向量长度，写入时取，禁止事后推断）；同一 `(sourceType,sourceId,indexVersion)` 批次内维度
  SHALL 一致；换 embedding 模型后旧行 SHALL NOT 与新查询向量混算——消费侧守卫见 `specs/qa` R3 S3.1
  （不等长 SHALL 判为"未发生检索"而非算出分数）；运维侧 SHALL 经 R12 看到当前维度并触发 S7.9 重灌。
- **S7.9 全量重建**：SHALL 经 R12 的 reindex 端点触发，且 SHALL 复用本 Requirement 的 outbox 路径
  （退避、死信、原子换版、`LIMIT`/轮询限速），SHALL NOT 另起第二条索引写入路径（批量脚本或独立任务）。

### Requirement: R8 全局防线

- admin 写 30 次/min/operator（桶仅挂 `/admin/**`）；公开读 120 次/min/IP；超限 429 `RATE_LIMITED`+`Retry-After`。
- 5xx 统一封套脱敏；PV/embedding 异常永不升级为 5xx。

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

### Requirement: R12 RAG 索引运维面

系统 SHALL 提供 operator 专属的索引健康读面与重建触发面，使 R7 S7.4 的"不报错"不再等于"看不见"。

- **S12.1 健康读面**：`GET /api/v1/admin/index/health` → 200
  `{configured, indexVersion, dimension, documents, chunks, outbox:{pending,done,failed,
  oldestPendingSeconds,maxAttempts}, lastError}`。`configured` 取嵌入端点判据（`model` + `base-url`
  齐备，同 S7.4）；`indexVersion` 取当前单一索引版本；`documents`/`chunks` 取该版本下的文档数与 chunk
  数；`dimension` 为该版本内一致的向量维度，**库内维度不一致时 SHALL 报 `null`** 并在 `lastError`
  位置给出 `mixed-dimension` 标记串；`lastError` 取最近一条 FAILED 行的 `lastError`（无则 `null`，
  原样 ≤500 码点）。**未配置或空库 SHALL 返回 200 带 `null`/0 计数，SHALL NOT 返回 5xx**
  （观测面不得因"没料"而失败，与 R8「PV/embedding 异常永不升级为 5xx」同源）。
- **S12.2 全量重建**：`POST /api/v1/admin/index/reindex` → 200 `{enqueued, configured}`。
  SHALL 对当前全部可索引文档（published 的 guides/cards/attractions + published 的 articles）
  按 S7.1 入队 UPSERT；SHALL NOT 引入第二套批量嵌入路径（D7 口径）；SHALL 幂等——已存在
  `PENDING`/`FAILED` 行的文档 SHALL NOT 重复入队（连续两次调用第二次的 `enqueued` SHALL 为 0，
  避免重复计费）；`configured=false` 时 SHALL 照常入队（S7.4 排空语义）并在响应体如实报
  `configured:false`，SHALL NOT 为此新增 4xx 错误码（"补配后自动排空"是既有正确行为，不是错误）。
- **S12.3 门禁与限流**：两端点 SHALL 落在 `/api/v1/admin/**` 的 operator 门（`ADMIN_USER_IDS`）内，
  匿名 401、非 operator 403；SHALL 复用 R8 既有 admin 桶（30 次/min/operator），
  SHALL NOT 新增限流桶、SHALL NOT 新增顶层错误码。
- **S12.4 观测零扰动**：本 Requirement SHALL NOT 改变 `ai_query_log`、PV 记录、`index_*` 既有日志
  语义，SHALL NOT 改变 S7.3 的退避档位与死信判据。

## 数据结构（MySQL 8.4，utf8mb4_0900_ai_ci；列驼峰）

迁移：`V3__content.sql`（cities/tags/attractions/attraction_guides/attraction_tags/scene_cards/guide_revision_log/page_view_stats/page_view_visitors/index_outbox/doc_embeddings）+ `V4__seed_content.sql`（仅 main profile `db/seed` 通道；test profile 钉回仅 migration）。表形状见归档 change §3（逐字一致，另 `page_view_visitors` 为 PV 去重存在性键、`doc_embeddings` 形状取 ai-assistant spec §3.1 首写提前建）。
增量：`V9__transport.sql`（`attractions.transport JSON NULL`，纯加列，S2.7）+ `db/seed/V10__seed_transport.sql`（34 篇正文「Getting in」人工整理的结构化回填，仅 dev `db/seed` 通道）。**号位裁决**：回填必须排在加列之后——Flyway 按版本号排序且 `db/migration` 与 `db/seed` 共享版本空间（同 home spec 的号位顺延判例），故取 10 号而非改写 V4 的 INSERT。
关联：`V18__attraction_relations.sql`（`attraction_posts`：**复合 PK `PRIMARY KEY(attractionId,postId)`**（无代理 id——D1 行表裁决，同一帖在同一景点下不可能两行，去重是结构性的而非校验性的）、`sortOrder SMALLINT NOT NULL`、`createdAt DATETIME(3)`；`idx_ap_attr_order(attractionId,sortOrder)`（景点侧读，R2 S2.9）+ `idx_ap_post(postId)`（帖侧反查，home R5）；双向 FK →attractions/posts）＋ 同迁移 `ALTER TABLE attractions ADD description VARCHAR(300) NULL`（纯加列，R2 S2.1 / R6）+ `db/seed/V19__seed_attraction_relations.sql`（34 篇 description 人工短句 + V6 种子帖 ↔ 对应景点互挂，仅 dev `db/seed` 通道，V10/V17 同法；**撇号必须 `''` 转义**——V17 事故登记）。
图集：`V16__attraction_images.sql`（`attraction_images`：`id CHAR(36)` PK、`attractionId CHAR(36) NOT NULL` FK→attractions、`url VARCHAR(500) NOT NULL`、`alt VARCHAR(200) NULL`、`sortOrder SMALLINT NOT NULL`、`createdAt DATETIME(3)`；`uk_img_attr_url(attractionId,url)` + `idx_img_attr_order(attractionId,sortOrder)`，R9/D1 行表裁决）+ `db/seed/V17__seed_attraction_images.sql`（34 景点 × 3 张 picsum 异角度 = 102 行，alt 人工整理含 `''` 撇号转义，仅 dev `db/seed` 通道，V10 同法）。
景点参与面：`V22__attraction_engagement.sql`（`attraction_comments` + `attraction_favorites`，真 FK→attractions/users、复合 PK、软删与审核位；S1.1/S2.1 的 `tags` 投影复用本能力既有的 `attraction_tags` 表，端点与判定见 specs/spots R8/R9）。
RAG 语料面：`V26__rag_knowledge_base.sql`（`index_outbox.sourceType` 与 `doc_embeddings.sourceType` 两处 `MODIFY COLUMN … ENUM('guide','card','attraction','article')`——旧 2 值域的严格超集，既有行零影响、零回填；`doc_embeddings ADD COLUMN dimension SMALLINT UNSIGNED NOT NULL`，S7.8 维度守卫的数据面）＋ 观测/重建面 `AdminIndexController`（R12，零新表零新错误码零新限流桶）。**上线次序**：装配分支（`IndexConsumer.bodyOf` 的 attraction/article case）必须晚于本迁移——先上代码会被 ENUM 判 1265 Data truncated。

## 验收（归档时全绿）

- [x] A1–A9 全部达成 — 证据与实测数字（含 A8 性能 P95、三方对照修复记录）见 archive/2026-12-24-add-attraction-guides/{specs/guides/spec.md, tasks.md}
- [x] S2.7 交通结构化（F4 补齐，MVP 模块二）— 证据见 archive/2026-12-25-improve-guide-practical-info/tasks.md：`SchemaMigrationTest`+`GuidesQueryTest`+`AdminGuidesTest` 35/35、种子 34/34 篇 published 带 `transport`（门槛 ≥25）、`sh scripts/check.sh` RESULT: PASS
- [x] R9/S2.8 景点图集（add-attraction-images，2026-12-26）— 证据见 archive/2026-12-26-add-attraction-images/tasks.md：`AttractionImagesTest` 6/6（门/整组替换/判定顺序/校验矩阵/读面投影/draft 防探测）＋ `SchemaMigrationTest` V16 表形 ＋ 白名单键集（GET/PUT `items`→`{id,url,alt,sortOrder}`）＋ OpenAPI 快照 ＋ 后端全量 389 绿 ＋ 前端 `gallery.test.ts` 5例/241 全绿 ＋ V17 种子 dev 库 102 行/34 景点 ＋ 活体取证（admin PUT→详情投影仅{url,alt}→前端渲染 lazy+alt 兜底→违例 INVALID_IMAGE_URL/TOO_MANY_IMAGES→复原）＋ `sh scripts/check.sh` RESULT: PASS
- [x] R10/R11/S2.9 + R6 description（add-attraction-relations，2026-12-26）— 证据见 archive/2026-12-26-add-attraction-relations/tasks.md：`AttractionRelationsTest` 11/11（写面门+GET/PUT 整组替换+判定顺序 413→MALFORMED→UNKNOWN_FIELD→404→条目、校验矩阵 TOO_MANY_POSTS/POST_UNKNOWN/DUPLICATE_POST_ID、offline 可挂链、relatedPosts 投影、description 标量、draft 防探测、帖侧 attractions 投影、三态 404 字节一致）＋ `GuidesSortTest` 8/8（缺省轨零漂移、offset 参数缺省轨 400、nameEn 定序+决胜位、筛选共存、页参越界、跨轨游标 INVALID_CURSOR、非法 sort 值集）＋ `SchemaMigrationTest` V18 表形/加列 ＋ 白名单键集（详情四键 / attraction 十二键 / relatedPosts 三键 / admin posts `{items}`×三键 / 帖详情十一键）＋ OpenAPI 快照重生成（162 行纯新增：新路径 + `sort/page/size`）＋ 后端全量 405 绿 ＋ V19 种子 dev 库 34/34 description ＋ 活体取证（V18/V19 首启→PUT 三帖→详情 relatedPosts 滤 offline→帖详情 attractions 滤 draft→违例五连→双轨排序→复原 12 行）＋ `sh scripts/check.sh` RESULT: PASS
- [x] R1 S1.1 / R2 S2.1 `tags` 投影（connect-spots-to-backend，2026-12-27）— 证据见 archive/2026-12-27-connect-spots-to-backend/tasks.md：`GuidesQueryTest` 批量投影与键集断言 ＋ `ResponseShapeWhitelistTest`/`AttractionRelationsTest` 键序钉位（列表卡片 8 键、详情 attraction 13 键，`tags` 紧随 `cityCode`）＋ OpenAPI 快照结构化差集（既有操作/状态码 0 丢失）＋ 后端全量 `mvn test` 绿 ＋ `sh scripts/check.sh` RESULT: PASS
- [x] R7 语料面扩张（S7.1/S7.2/S7.4/S7.6/S7.7/S7.8/S7.9）+ R12 索引运维面（expand-rag-knowledge-base，2026-12-28）— 证据见 archive/2026-12-28-expand-rag-knowledge-base/tasks.md：`SchemaMigrationTest` V26 枚举加宽+`dimension` 列 ＋ `ArticleIndexTest`/`IndexPipelineTest`（景点事实卡装配、文章装配、空装配≡DELETE、四类入队点）＋ `IndexAdminHealthTest`（health 七键/outbox 五键、未配置与空库 200、reindex 连点 `enqueued:0`、匿名 401/非 operator 403）＋ `ResponseShapeWhitelistTest` 键集 + OpenAPI 快照结构化差集（op 100→102、既有 op 零改动）＋ 活体探针（health `200` 七键 + `pending:57`/`oldestPendingSeconds:358250`、reindex 1st `enqueued:35` 2nd `enqueued:0`、探针数据已清净）＋ `sh scripts/check.sh` RESULT: PASS（518 例 0 失败）。**S7.9 的真实排空与阈值观察待 `AI_EMBED_*` 具备后执行**（登记于该 tasks §7，未造数）

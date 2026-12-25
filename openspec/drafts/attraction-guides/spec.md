# Spec 草案: 模块二 景点攻略（详情页 / Before You Go / 城市标签浏览 / 实用信息卡 / 内容管理 / RAG 语料）

> **状态：2026-12-25 apply 定稿（同日二次审计补 D17–D20）**——产品草案（`MVP模块规格说明.md` §2）逐条比对现行实现后的对齐规格，
> §3 裁决 D1–D15 **全部为"维持现行契约"**，故本次 apply **零代码/零端点/零字段改动**（已实现功能不重复实现）；
> apply 只做了三处文档校准：`docs/architecture.md` 技术选型行与 `openspec/project.md` 技术栈表去掉
> "MySQL 原生 VECTOR / Spring AI"的未落地口径、`specs/guides/spec.md` 不做清单补登"checklist 的 AI 生成"。
> **D17–D19 是本轮 F4 复验查出的确认缺口**（交通未结构化、实用信息未成表格、坐标与高德外链未落地），
> 不在本稿里就地实现，立 `changes/improve-guide-practical-info/` 后批准实施，
> **2026-12-25 已实现并归档 `changes/archive/2026-12-25-improve-guide-practical-info/`（D17–D19 闭合，F4 达成）**；
> **D20 是对首轮审计的纠错**（`lastVerifiedAt` 缺省置当天其实已在创建路径实现，只是不在发布路径）。
> 不新开事实源：已生效行为的唯一事实源仍是 `openspec/specs/guides/spec.md`（R1–R8），
> 本稿把模块二草案逐条落到现行契约上，并把草案与落地的差异固化为 §3 的**草案口径裁决**（含理由），
> 供后续扩展评审直接引用。
> **依据**：`openspec/specs/guides/spec.md`、归档 `changes/archive/2026-12-24-add-attraction-guides/`、
> 迁移 `backend/src/main/resources/db/migration/V3__content.sql` ＋ 种子 `db/seed/V4__seed_content.sql`、
> 检索实现 `backend/.../qa/RagSearchService.java`、前端 `src/app/attractions/*`、`src/app/cards/[slug]`、
> `src/app/admin`、`src/app/api/bff/attractions/route.ts`、`src/components/{GuideList,FilterBar,SourceLinks}.tsx`。
> **原则**：已实现并可运行的能力不重新设计、不重复实现；本稿零代码改动。推翻 §3 任一裁决须按
> `openspec/AGENTS.md` 另立 change（proposal → spec delta → tasks → review → apply → archive）。

## 1. 设计讨论摘要

### 1.1 从页面/调用方推导数据面

| 界面 | 取数通道 | 缓存语义 | 对应契约 |
|---|---|---|---|
| `/attractions?city=&tag=`（列表首屏） | RSC `serverFetch` → `GET /api/v1/attractions` | `force-dynamic`（列表不 ISR：游标＋新鲜排序） | guides R1 |
| `/attractions` 的「加载更多」 | BFF `GET /api/bff/attractions?cursor=` → 同源转发 | 不缓存（游标 15min 有效） | guides S1.1/S1.5 |
| `/attractions/{slug}`（详情四区块） | RSC 裸 `fetch(next.revalidate)` → `GET /api/v1/attractions/{slug}` | ISR 60s（公开可缓存；`serverFetch` 的 no-store 会废掉 ISR，故此处刻意不用） | guides R2/R3 |
| `/cards/{slug}`（场景卡） | 同上 → `GET /api/v1/scene-cards/{slug}` | ISR 60s | guides R3 |
| `/admin`（内容台） | BFF 通配 `GET\|POST\|PATCH /api/bff/admin/*` → `/api/v1/admin/*` | 不缓存；operator 门 | guides R5/R6 |
| AI 助手引用（下游） | 读 `doc_embeddings`（应用层 cosine） | 按 `indexVersion` 单版本可见 | guides R7 ＋ qa spec |

> 定位一致性：草案"攻略是 AI 助手 RAG 的核心语料"由 §1.1 末行闭环——**索引写入侧归 guides（outbox），
> 检索与引用侧归 qa**，两侧不共享进程内缓存，跨模块唯一契约面是 `index_outbox` / `doc_embeddings` 两张表。

### 1.2 接口清单（模块二范围）

| 方法 | 后端路径（BFF 对应） | 请求 | 成功响应 | 关键错误 |
|---|---|---|---|---|
| `GET` | `/api/v1/attractions?city=&tag=&cursor=`（`/api/bff/attractions`） | 三个可选 query，无 body | 200 `{items:[{slug,nameEn,cityCode,coverUrl,ticketPriceNote,publishedAt,stale}],nextCursor}` ≤20/页 | 400 `VALIDATION_FAILED`(`fieldErrors.code∈{CITY_UNKNOWN,TAG_UNKNOWN}`)、400 `INVALID_CURSOR`、429 `RATE_LIMITED` |
| `GET` | `/api/v1/tags`（公开字典） | 无 | 200 `{items:[{id,name,slug}]}` | — |
| `GET` | `/api/v1/attractions/{slug}` | 路径 slug | 200 `{attraction{…}, guide{…}, publishedAt}` 四区块聚合 | 404 `ATTRACTION_NOT_FOUND`（不存在/draft/offline/非法 slug 四态字节一致）、429 |
| `GET` | `/api/v1/scene-cards/{slug}` | 路径 slug | 200 `{slug,title,scenarioTag,bodyMd,sourceLinks,lastVerifiedAt,stale}` | 404 `CARD_NOT_FOUND`（字节一致） |
| `POST` | `/api/v1/admin/attractions` | 景点字段（见 §1.3） | 201 含 `id`+`slug`（另回 `status:"draft"`） | 400 `VALIDATION_FAILED`/`UNKNOWN_FIELD`、409 `SLUG_TAKEN`、403 `FORBIDDEN`、413 |
| `POST` | `/api/v1/admin/attractions/{id}/guide` | 攻略字段 | 201 | 409 `GUIDE_STATE_CONFLICT`（1:1 已有生效攻略） |
| `PATCH` | `/api/v1/admin/{attractions\|guides\|scene-cards\|cities\|tags}/{id}` | 局部字段 ＋ 状态迁移 | 200 最新视图 | 400 `PUBLISH_GATE_FAILED`、409 `GUIDE_STATE_CONFLICT`、404 `NOT_FOUND` |
| `GET` | `/api/v1/admin/{attractions\|scene-cards}` | 单页 ≤50、`updatedAt` 倒序 | 200 全状态可见、不携正文 | 401/403 |
| 写侧异步 | `page_view_stats`/`page_view_visitors`、`index_outbox`/`doc_embeddings` | 无对外端点 | — | 永不升级为对读者的 5xx |

### 1.3 字段约束（服务端权威；完整矩阵见 guides R6）

| 字段 | 约束 | 失败 |
|---|---|---|
| `slug` | `^[a-z0-9]+(-[a-z0-9]+)*$`，≤96，表内 UNIQUE | 400 `VALIDATION_FAILED` / 写侧重复 409 `SLUG_TAKEN` |
| `cityCode` | `^[A-Z]{2}-[A-Z]{2}$` 且存在于 `cities.active`（预置 8 城） | 400 + `fieldErrors.code=CITY_UNKNOWN` |
| `tag`（筛选） | `tags.slug` 存在 | 400 + `fieldErrors.code=TAG_UNKNOWN` |
| `bodyMd` | ≤20,000 码点；strip 控制字符后**原样存储**，转义在前端渲染（`markdown.test.ts` 7 例） | 400；发布时为空 → 400 `PUBLISH_GATE_FAILED` |
| `openHours` | JSON `[{day:"Mon",open:"08:30",close:"17:00"}]` ≤7 项，`HH:mm` | 400 `VALIDATION_FAILED` |
| `lat`/`lng` | `-90..90` / `-180..180`（DECIMAL(9,6)），允许 NULL | 越界 `fieldErrors.code=INVALID_GEO` |
| `docsRequired`/`checklist` | 字符串数组 ≤10 / ≤15 项，每项 ≤200 码点；写侧可缺省落 NULL | 400；公开读归一为 `[]`（S2.6） |
| `sourceLinks` | `[{title≤80,url}]` 写侧 0–5 条、**发布闸门 ≥1 且全部 `https://`** | 发布缺项 → 400 `PUBLISH_GATE_FAILED` |
| `lastVerifiedAt` | `YYYY-MM-DD`，≤ today | 未来日期 400；发布缺省自动置当天（F5） |
| `stale` | 服务端只给布尔：`(today − lastVerifiedAt) > 90 天`（整 90 天不算） | 文案由前端 A1 词典取，服务端不发文案 |
| admin body | ≤64KB | 413 `PAYLOAD_TOO_LARGE` |

### 1.4 错误处理策略

1. **全局判定顺序（固定）**：`429 限流 → 400 MALFORMED_REQUEST → 400 UNKNOWN_FIELD → 404 存在性 → 业务校验`。
2. **统一封套**：`{code,message,fieldErrors?[{field,message,code?}],traceId?}`；调用方只依赖 HTTP status ＋ `code`，
   永不解析 `message`（A1）。全站码表见 `specs/error-codes.md`。
3. **防探测优先**：公开侧对"不存在 / 私有态 / 非法形状"三态返回**字节一致**的 404；admin 侧相反——
   `SLUG_TAKEN`、`GUIDE_STATE_CONFLICT` 讲真话（运营需要可定位的错误）。
4. **可下载性优先**：PV 写入与 embedding 失败一律只记日志（含 MDC `traceId`），
   **永不影响读者拿到 200**；无 embedding 配置时 outbox 积压不报错（S7.4）。
5. **限流**：admin 写 30 次/min/operator（桶仅挂 `/admin/**`）；公开读 120 次/min/IP；429 必带 `Retry-After`。

## 2. Requirements（草案，可验收行为）

> 逐条对应模块二 F1–F5 ＋ 全局 RAG 验收；Scenario 的 WHEN/THEN 与现行实现一致，可直接映射到测试锚点（§4）。

### Requirement: A1 城市/标签浏览（草案 F3）
系统 SHALL 提供 `GET /api/v1/attractions` 的游标分页列表，仅返回 `status=published`，
按 `publishedAt DESC, id DESC` 稳定排序，≤20/页，`stale` 随项返回。

#### Scenario: A1.1 正常筛选
- **WHEN** `GET /api/v1/attractions?city=CN-BJ&tag=landmarks`
- **THEN** 200，仅该城市该标签下 published 项、≤20 条、`nextCursor` 为不透明游标（HMAC ＋ 筛选条件绑定）

#### Scenario: A1.2 无筛选与空结果
- **WHEN** city/tag 皆缺省；或合法 city 下无匹配攻略
- **THEN** 分别返回全站 published 最新列表；200 `{items:[],nextCursor:null}`（**不报 404**），
  前端渲染"去问 AI"空态；列表页首屏 RSC 遇筛选 400 时同样降级为空态而非 5xx

#### Scenario: A1.3 非法筛选值与游标
- **WHEN** `city=XX-YY`（不在 `cities.active`）、tag slug 不存在；或 cursor 被篡改/跨筛选条件复用/超过 15min
- **THEN** 400 `VALIDATION_FAILED`＋`fieldErrors.code=CITY_UNKNOWN|TAG_UNKNOWN`；游标问题 400 `INVALID_CURSOR`
  （输入错误与合法空结果分流——见 §3 D2）

#### Scenario: A1.4 私有态零泄露
- **WHEN** 任何筛选组合
- **THEN** `draft`/`offline` 项永不出现在列表；`GET /api/v1/tags` 匿名可读取字典

### Requirement: A2 详情页四区块与 PV（草案 F1）
系统 SHALL 以单次请求返回详情页四区块（基础信息 / 正文 / Before You Go / 实用信息），
并在响应之后异步记录 PV。

#### Scenario: A2.1 正常渲染
- **WHEN** `GET /api/v1/attractions/{slug}` 指向 published 攻略
- **THEN** 200 聚合体含 `attraction{nameEn,nameZh,cityCode,addressEn,lat,lng,openHours,ticketPriceNote,coverUrl}`
  ＋ `guide{bodyMd,requiresBooking,passportChannelNote,docsRequired,paymentNote,checklist,sourceLinks,lastVerifiedAt,stale}`
  ＋ `publishedAt`；四区块由前端从同一响应切分，无二次请求

#### Scenario: A2.2 三态 404 同形
- **WHEN** slug 不存在、攻略为 draft/offline、或 slug 不匹配合法形状
- **THEN** 404 `ATTRACTION_NOT_FOUND` **三者字节一致**（不泄露"存在但私有"）；Next 侧转 `notFound()` 出 404 页

#### Scenario: A2.3 PV 异步与去重
- **WHEN** 同一访客当日重复打开同一详情页（登录=userId；匿名=SHA256(ip+UTCday+服务端 salt)）
- **THEN** `page_view_stats.pv` 当日只 +1；PV 写失败只记日志、响应不受影响；响应体零 pv 字段；原始 IP 不落库

### Requirement: A3 Before You Go（草案 F2）
系统 SHALL 以结构化字段而非正文解析提供行前信息，并对过期内容给出可判定信号。

#### Scenario: A3.1 预约渠道显著展示
- **WHEN** 攻略 `requiresBooking=true`
- **THEN** 响应携带 `requiresBooking/passportChannelNote/docsRequired/paymentNote`，
  前端把预约渠道（渠道名＋英文步骤）置于正文之前的独立区块；`docsRequired/checklist` 公开读恒为数组（NULL 归一 `[]`）

#### Scenario: A3.2 90 天新鲜度提示
- **WHEN** `lastVerifiedAt` 距今 >90 天（整 90 天不算）
- **THEN** 响应 `guide.stale=true`，详情页展示 "This info may be outdated" 提示条（文案取 A1 词典，服务端只给布尔）

#### Scenario: A3.3 checklist 的数据来源（差异见 §3 D4）
- **WHEN** 运营保存或发布攻略
- **THEN** `checklist` 取 admin 提交的字符串数组（≤15 项、每项 ≤200 码点），发布闸门**不**校验其非空；
  本期无"AI 生成 checklist"端点，也不存在生成后待确认的中间态

### Requirement: A4 实用信息卡（草案 F4）
系统 SHALL 让开放时间/票价/交通/证件/支付来自景点与攻略表的**结构化列**，禁止从正文解析。
交通到达方式原为本条缺口（D17/D18：`attractions` 无交通列、地铁线/站名只写在 `bodyMd` 的「Getting in」段、
渲染为 `<ul>`/`<p>` 而非表格），**2026-12-25 由 `changes/archive/2026-12-25-improve-guide-practical-info/` 闭合**：
新增 `attractions.transport` JSON 列（`V9`）＋ 详情页「Getting there」与开放时间两张 `<table>` ＋ admin 编辑面板。

#### Scenario: A4.1 结构化渲染（现行）
- **WHEN** 详情页渲染
- **THEN** `openHours`（≤7 项 `HH:mm`）、`ticketPriceNote`、`paymentNote`、`passportChannelNote` 直读列值；
  可空标量维持 null 并由前端可选链兜底；`sourceLinks` 仅渲染 `https://` 外链（外链代替内嵌地图）

#### Scenario: A4.2 交通与坐标（已生效，2026-12-25 归档）
- **WHEN** 游客想在详情页直接读到"坐几号线到哪一站"或复制坐标/打开高德网页版
- **THEN** 「Getting there」表逐条给出 `mode`/`line`/`station`/`note`（`transport` 为空数组则整块不渲染，
  **不回退正文**）；基础信息行给出 `lat`/`lng`（各 6 位小数）＋复制地址＋`https://uri.amap.com/marker?position=<lng>,<lat>`
  纯静态外链（`rel="noopener noreferrer"`，不引 SDK/key）。契约见 `specs/guides/spec.md` R2 S2.7 ＋ R6 `transport` 行

### Requirement: A5 内容管理与发布闸门（草案 F5）
系统 SHALL 以 operator 门 ＋ 状态机 ＋ 发布闸门约束内容生产，并对已发布内容允许热修且自动重建索引。

#### Scenario: A5.1 门先行
- **WHEN** 无 token / token 有效但 `sub ∉ ADMIN_USER_IDS` 访问任何 admin 端点
- **THEN** 401 `AUTH_REQUIRED` / 403 `FORBIDDEN`；空白名单＝全员 403（安全默认），白名单经 env 轮换免重启

#### Scenario: A5.2 草稿→发布
- **WHEN** 运营点发布且 `bodyMd` 非空、`sourceLinks≥1` 且全 https、`lastVerifiedAt≤today`（缺省自动置当天）
- **THEN** 状态转 `published`，追加 `guide_revision_log`（append-only，无回滚 UI），同事务写 `index_outbox`；
  前台可见性 ≤60s（详情 ISR 60s），索引侧可检索 ≤60s（实测秒级）

#### Scenario: A5.3 闸门不过
- **WHEN** 缺来源链接 / 正文为空 / `lastVerifiedAt` 是未来日期
- **THEN** 前端预检直接禁用发布钮并逐条提示；绕过前端的提交 400 `PUBLISH_GATE_FAILED`＋`fieldErrors` 定位字段
  （双层：草案"按钮禁用"之外，服务端恒兜底）

#### Scenario: A5.4 状态机与 1:1
- **WHEN** 非法迁移（如 `draft→offline`）或对已有生效攻略的景点再建 guide
- **THEN** 409 `GUIDE_STATE_CONFLICT`；合法迁移仅 `draft→published`、`published→offline`、`offline→published`（重上架重过闸门＋重索引）

#### Scenario: A5.5 已发布热修
- **WHEN** 对 published 内容 PATCH
- **THEN** 允许并保持 published，成功后同事务 `index_outbox` version++（检索侧只见单一新版本）

### Requirement: A6 RAG 语料一致性（草案全局验收）
系统 SHALL 在发布/更新/下线的**同事务**内登记索引意图，由消费者异步完成切块→嵌入→原子换版。

#### Scenario: A6.1 发布/更新重向量化
- **WHEN** 内容转 published 或 published 内容被 PATCH
- **THEN** 同事务写 `index_outbox(sourceType∈{guide,card}, op=UPSERT, version++)`；
  消费者按 Markdown 边界切块（目标 800 码点、重叠 100、不劈叉 emoji）→ 嵌入 → 按新 version 整批写入 → 提交点后删旧 version

#### Scenario: A6.2 下线同步移除
- **WHEN** 内容转 offline
- **THEN** 同事务 op=DELETE，消费者删除该文档全部向量行；检索侧不再命中

#### Scenario: A6.3 嵌入失败与未配置
- **WHEN** 嵌入端点失败或 `AI_EMBED_*` 未配置
- **THEN** 单文档退避重试（1m/5m/15m/1h/6h）5 次后进死信（outbox=`FAILED`＋`traceId` 日志）；
  未配置时 outbox 积压不报错、不阻塞发布，配置就绪自动排空；攻略公开读全程不受影响

## 3. 与已生效实现核对及草案口径裁决

**已生效、无需重做**：模块二 F1–F5 与全局 RAG 验收全部落地（`specs/guides/spec.md` R1–R8），
后端接口测试＋前端 vitest 全绿，且 3.3 已做过一次浏览器全链验收（注册运营→建景点→建首篇攻略→发布→DB/outbox 复核）。

**草案口径裁决（2026-12-25，D1–D20 逐条固化；D1–D15 维持现行实现、D16 文档校准、D17–D19 为确认缺口并已立项、D20 为审计纠错）**：

| # | 草案口径 | 落地口径 | 裁决与理由 |
|---|---|---|---|
| D1 | 列表"分页列表（默认 20/页）" | **游标分页**：`cursor` = HMAC 签名＋筛选条件绑定＋15min 有效，≤20/页 | 深翻页与新鲜排序下 offset 会漂移/双读；游标把"页"绑死在条件快照上（`INVALID_CURSOR`）。页码 UI 不做——列表是"加载更多"形态 |
| D2 | 示例 `?city=beijing&tag=history` | 参数取 `city=CN-BJ`（`cities.code`）与 `tag=<tags.slug>`；**非法值 400 而非空列表** | 输入拼错与"确实没有内容"必须分流：前者是可修错误（`CITY_UNKNOWN/TAG_UNKNOWN`），后者是引导去问 AI 的空态。草案示例值需在运营文案/外链中按字典改写 |
| D3 | 标签"历史/自然/美食/亲子…" | 种子为 10 个**英文**标签：landmarks/temples/palaces/museums/parks/oldtown/family/art/views/shopping | 全站英文站定位（"plain English"）；"亲子"→`family` 已覆盖，"美食""历史"未单设——标签是 `tags` 表数据，运营可经 admin CRUD 追加，零代码改动 |
| D4 | "AI 生成的行前 checklist（运营确认后可发布）" | `checklist` 为 admin 手填字符串数组；**无 AI 生成端点、无待确认中间态、发布闸门不校验其非空** | 草案未给模型/成本/审核链路与 SLA；把它做进发布闸门会在无兜底时阻塞内容生产。要做须另立 change（生成→草稿→运营确认→发布三态），并同步 R6 约束与闸门规则 |
| D5 | "MySQL 8.4 原生 VECTOR ＋ Spring AI VectorStore 适配，Milvus/pgvector 二选一" | 同库 `doc_embeddings`：`embedding` 为 **JSON 列**，相似度在应用层 `RagSearchService.cosine` 逐候选计算（单位化向量点积）；无新中间件 | "不引新中间件"这一硬约束已达成；`VECTOR` 列类型＋ANN 索引未用。延迟有护栏：`VectorSearchBenchmarkTest` 以 400 chunk／40 文档（每文档 10 chunk，同 guides 切块口径）做 K=5 线性扫描，断言 P95 < 50ms（裁决目标 <10ms，取 5 倍共享机余量）。34 篇量级远未触顶；规模化时另立 change 换索引方案，检索契约不变 |
| D6 | "攻略发布/更新触发重新向量化" | `sourceType∈{guide,card}`；**景点本身不入索引**；发布与热修同事务 version++；下线 DELETE | 语料正文只存在于 guide/card；景点行只有结构化字段，入索引会产出噪声 chunk |
| D7 | 一致性目标"发布 ≤1min 可见"＋向量同步 | 索引侧 ≤60s（实测秒级）；详情 ISR 60s、列表不缓存；无 embedding 时积压不阻塞发布（dev 实测 outbox 存量 PENDING 不报错） | 前台"可见"与"可被 AI 检索"是两个口径，已分别闭合到 ≤60s；索引新鲜度让位于内容可用性（S7.4 裁决） |
| D8 | "slug 不存在返回 404 页" | 不存在 / draft / offline / 非法形状 **四态 404 字节一致** | 草案只要求 404；实装更严（防探测），不改变前端行为（`notFound()`） |
| D9 | "PV 事件写入 `page_view_stats`" | 异步 upsert ＋ 访客日去重（`page_view_visitors`）＋ 匿名只存哈希、原始 IP 不落库；响应不回 pv 字段 | 草案未定义去重与隐私口径；不做日去重则首页热榜可被单人刷穿，不回 pv 则防刷榜窥探 |
| D10 | 表列 snake_case；`attractions`/`attraction_guides` 列集 | 全站**驼峰列**（architecture §3）；实体与草案一致，另增 `updatedAt`；guide 与景点 1:1 由服务层 409 保证；`guide_revision_log` append-only、无回滚 UI（同草案） | 命名是全站公约；1:1 用应用层判定＋测试锚定，比 DB 约束更可读 |
| D11 | 预置城市 8–10 个 | 预置 8 城：CN-BJ/CN-SH/CN-XA/CN-CD/CN-CQ/CN-HZ/CN-GZ/CN-SZ（V3 建齐，`cities.active`） | 首页 ticker 与导航共用同一 8 城；扩城是数据操作（admin CRUD） |
| D12 | 种子"约 30–50 篇" | 34 篇 published 攻略（8 城全覆盖）＋ ≥20 张场景卡，全过发布闸门；来源取可公开核验条目 | 落在草案区间内；种子只进 dev/main profile 通道，test profile 钉回仅 migration（测试自种，断言不依赖 dev 内容） |
| D13 | 模块二不含场景卡 | `scene_cards` 与攻略共用状态机/闸门/索引/PV/CRUD | 草案 §2.1 未列，实装复用同一内容管道成本最低；入口与榜单契约归 `specs/home` R6 |
| D14 | "缺失来源链接时发布按钮禁用" | 前端预检禁用＋逐条提示，**且**服务端 `PUBLISH_GATE_FAILED` 兜底 | 双层不变：闸门是唯一权威，按钮禁用只是体验优化（3.3 实测两层各自生效） |
| D15 | ">90 天展示 outdated 提示" | `stale` 服务端布尔（整 90 天不算过期），文案前端取词典 | 阈值单点判定，避免多端各算各的；文案与 i18n 归 A1 |
| D16 | 文档同步 | **已闭合（2026-12-25 apply）** | `docs/architecture.md` 技术选型行与 `openspec/project.md` 技术栈表原写"MySQL 8.4 原生 VECTOR + Spring AI VectorStore"，与实装不符 → 校准为"同库 JSON 列 ＋ 应用层 cosine、RAG 客户端自研未引 Spring AI"；同文目录树的 `ai/` 包改为实存的 `embed/`＋`qa/`，`AI_*` 环境变量行同步去掉"Spring AI 接入"；`openspec/specs/qa/spec.md` S3.1 由"一期 SimpleVectorStore"改为"JSON 列 ＋ `RagSearchService.cosine`"（仅措辞，行为不变）；`project.md` 测试框架行由 TBD 补齐（JUnit5 ＋ vitest ＋ Playwright，E2E 不入自动门禁）；`specs/guides/spec.md` 不做清单补登"checklist 的 AI 生成"（D4） |
| D17 | §2.1 第 4 项"交通到达方式（地铁线/站名英文）…纯结构化文本"＋ F4"数据来自结构化字段而非正文解析" | **已闭合（2026-12-25 归档）**：`attractions.transport JSON NULL`（`V9__transport.sql`，形状 `[{mode,line,station,note}]`）进 R2 S2.1 DTO，NULL 归一 `[]`（S2.6/S2.7）；详情页「Getting there」表格直读该列 | 原为**确认缺口**（R2 的 DTO 从未承诺该字段，属"草案有、契约无"，不是回归）。按裁决走结构化列而**不走正文解析**：正文解析会随措辞漂移，且会把同一信息重复喂进 RAG chunk 制造自引用——正文「Getting in」段原样保留，34 篇种子人工回填（`db/seed/V10__seed_transport.sql`）。证据见 `changes/archive/2026-12-25-improve-guide-practical-info/tasks.md` |
| D18 | F4"交通/时间/票价按结构化表格展示" | **已闭合（2026-12-25 归档）**：开放时间 `<ul>`→`<table>`（Day/Open/Close）、交通新增四列表格；admin 补 `openHours`＋`transport` 编辑面板（含形状预检）。票价仍维持 `VARCHAR(200)` 单行 | 数据侧与展示侧同时收口。票价单行是**有意保留的非目标**：多票种票价表要先定数据模型（成人/学生/夜场），超出本期且会让 `ticketPriceNote ≤200` 的既有契约破版 |
| D19 | §2.1 第 1 项基础信息含坐标 ＋ Out-of-Scope"内嵌地图以复制地址＋打开高德网页版外链代替" | **已闭合（2026-12-25 归档）**：详情页输出 `lat`/`lng`（各 6 位小数）＋「Copy address」（`CopyAddress.tsx`）＋`https://uri.amap.com/marker?position=<lng>,<lat>` 纯静态外链；坐标缺失则整块不渲染 | 未引地图 SDK／key，守住 Out-of-Scope；`SourceLinks.tsx` 的复制语义未动，新增独立组件避免把"来源链接"与"地址"两件事混在一个组件里 |
| D20 | F5"发布时 `last_verified_at` 默认置为当天" | **已实现，但落点在创建而非发布**：`POST /admin/guides` 缺省即落当天（`AdminContentService.java:235`），发布闸门只校验"非空且不晚于今天"（`:344-347`），列 `NOT NULL` 使"缺失"不可达 | 维持现行：默认发生在草稿创建，发布不再改写日期——发布时改写会覆盖运营手填的真实核实日。本条同时是**纠错登记**：只读 `publishGate` 会误判成"未实现"（2026-12-25 首轮审计即误判，现纠正） |

**Out of Scope 对齐**：草案排除项（UGC 投稿、内嵌地图→外链代替、评分评论、版本回滚 UI、POI 爬虫）与实装一致；
实装另登记本期不做：卡片多语言、过期自动下架、富文本编辑器。

## 4. 验收映射（草案验收 → 测试锚点）

| 草案验收 | 现行实现条款 | 测试锚点 |
|---|---|---|
| F1 详情页四区块 + 404 + PV | R2（S2.1/S2.2/S2.3）、R4 | `GuidesQueryTest`、`GuidesPvTest`、`SchemaMigrationTest`；SSR HTML 断言（归档 tasks 3.1） |
| F2 Before You Go ＋ 90 天提示 | R2 S2.4/S2.6、R6 | `GuidesQueryTest`、前端 `copy.test.ts` |
| F3 城市/标签浏览 ＋ 空态 | R1（S1.1–S1.7） | `GuideCursorTest`、前端 `guides-bff.test.ts` |
| F4 实用信息结构化 | R2 S2.1/S2.7、R6 | **已达成（2026-12-25）**：时间/票价/证件/支付结构化 ＋ 交通 `transport` 列并进 DTO；详情页两张 `<table>`，admin 可编辑（`GuidesQueryTest` s2_7、`AdminGuidesTest` r6、`markdown.test.ts`）。票价按 D18 有意维持单行 |
| F5 内容管理/闸门/≤1min | R5（S5.1–S5.8）、R7 S7.5 | `AdminGuidesTest`、`IndexPipelineRealtimeTest`；3.3 浏览器全链验收记录 |
| 全局 RAG 一致性 | R7（S7.1–S7.5） | `IndexPipelineTest`、`IndexChunkerTest`、`IndexPipelineRealtimeTest`、`VectorSearchBenchmarkTest`（D5 延迟护栏） |
| 全局防线 | R8 | `R8ContentRateLimitTest` |

> 本稿是**对齐与裁决记录**，不改变任何已生效行为；若需推翻 D1–D20 中任一条（尤其是 D4 AI checklist、
> D5 向量存储、D3 标签体系），按 `openspec/AGENTS.md` 立 change 后实施，禁止直接改 `specs/guides/spec.md`。
> 例外是 D17–D19：它们是缺口而非裁决，已由 `changes/archive/2026-12-25-improve-guide-practical-info/` 实现并合入
> `specs/guides/spec.md`（R2 S2.7 ＋ R6 `transport` 行），故本稿的 A4/A4.2 与 §3 的 D17–D19 已随之更新为已生效口径。

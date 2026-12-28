# Spec Delta: guides

> 归档时同轮手工同步 `openspec/specs/guides/spec.md` §模块边界：覆盖新增 ⑬（来源采集与
> 候选事实采纳，R13/R14），并把 §明确不做 里的「POI 爬虫」改写为「在线 POI 爬虫（运行时抓取）
> 仍不做；离线合规采集 + 人工逐字段采纳由 R13/R14 管辖」。§依赖现状 补一句
> 「采集作业在运行时之外，后端零爬虫/零浏览器/零向量库客户端依赖」。

## ADDED Requirements

### Requirement: R13 来源采集与候选事实表（离线作业产出，永不直接落业务表）

系统 SHALL 提供 operator 专属的候选事实导入面，使任何外部来源的景点事实先进入
`attraction_facts` 候选态（`pending`），并 SHALL NOT 存在任何把候选值直接写入
`attractions`/`attraction_guides` 的自动通路（无触发器、无导入即覆盖、无自动发布）。

- **S13.1 导入形状与体积**：`POST /api/v1/admin/attractions/facts/import`，body
  `{facts:[{attractionId?, sourceKind, sourceUrl, sourceTitle?, capturedAt, snapshotPath,
  snapshotSha, extractor, fields}]}`，`facts` ≤50 条（超出 400，`fieldErrors.code=TOO_MANY_FACTS`）；
  `sourceKind ∈ {official,ota,manual}`（否则 `fieldErrors.code=UNKNOWN_FIELD`）；
  `sourceUrl` 必须 `https://` 前缀且 ≤500 码点；`capturedAt` 为 ISO8601 毫秒 UTC 且 `≤ now`；
  `snapshotSha` 为 64 位小写十六进制；`extractor` ≤60 码点。总体积仍受 R6「admin JSON body ≤64KB
  → 413 `PAYLOAD_TOO_LARGE`」管辖（**证据文本不进 body**，只进仓库快照文件，故正常作业不触 413）。
- **S13.2 证据子串门（反幻觉）**：`fields` 的每个键 SHALL 落
  `{value, evidence}` 两键；`evidence` ≤200 码点且 SHALL 是 `snapshotPath` 指向的快照正文的
  **子串**（服务端按 Unicode 码点做包含判定）。快照文件缺失、或正文 sha256 与 `snapshotSha`
  不符 → 400 `VALIDATION_FAILED` + `fieldErrors.field="snapshotSha"`。任一条候选核验失败
  SHALL 使**整批**在同一事务内零写入并一次报全所有违例（与 R6「多违例一次报全」同口径）。
- **S13.3 值形状复用既有校验，不另立一套**：`fields[k].value` SHALL 经 `specs/guides` **R6 字段
  校验矩阵同一条规则**校验（`nameEn`/`nameZh` 1–120 码点、`description` ≤300、
  `ticketPriceNote` ≤200、`addressEn` ≤255、`openHours` JSON ≤7 项 `{day,open,close}` 且 `HH:mm`、
  `rating` `0.0–9.9`、`sourceLinks` `[{title≤80,url}]` 0–5 条 `https://`）。
  `fields` 的键 SHALL ⊆ 该白名单；出现 `lat`/`lng`/`coverUrl` 或任何表外键 → 400
  `UNKNOWN_FIELD`（坐标与图片明确排除在采集面外：A6 与 D3）。
- **S13.4 幂等＝快照内容寻址**：`attraction_facts.snapshotSha` 上 UNIQUE；重复导入同一快照
  SHALL 返回 200 `{inserted:0, skipped:<条数>, configured 无关}` 且**不报 409**（重跑不是错误）；
  同一来源页内容变化 ⇒ sha 变化 ⇒ 产生新候选行，历史候选 SHALL NOT 被覆盖。
- **S13.5 合规元数据不可缺**：`robots.txt` 快照与作业清单 SHALL 落 `docs/collect/`
  （每次作业开始时重新取源站 `robots.txt`）；被 robots 禁止的 URL（源站实测含
  `Disallow: /*?*`、`/ajax`、`/ajaxnew`、`/search/*` 等）SHALL NOT 被访问，SHALL NOT
  以改写 UA / 伪造 Referer / 调用未公开接口的方式规避。此类页 SHALL 以"该来源不产出候选"收口，
  **SHALL NOT 由模型补齐缺失字段**。
- **S13.6 鉴权与判定序**：非 operator → 403 `FORBIDDEN`；无 token → 401 `AUTH_REQUIRED`；
  判定序恒 `429（复用既有 admin 限流桶，零新桶）→ MALFORMED_REQUEST → UNKNOWN_FIELD → 字段校验`
  （与 R5 S5.1、R6 同形）。
- **S13.7 候选零外泄**：`attraction_facts` 的任何内容 SHALL NOT 出现在任何公开读面
  （`/api/v1/attractions*`、`/api/v1/search`、qa 引用面）；候选文本含未发布事实，
  公开面可见即泄露。

### Requirement: R14 候选采纳：逐字段白名单、出处落库、零自动发布

系统 SHALL 提供 operator 采纳/驳回面；采纳 SHALL 只按操作者**逐字段点名**的白名单写入既有列，
SHALL NOT 改变任何景点的 `status`，SHALL NOT 触发发布，且 SHALL 在同一事务内把采集出处
落到 `attraction_guides`，使 `specs/guides` R5 S5.5 发布闸门与 R2 S2.4 `stale` 判定直接消费它。

- **S14.1 逐字段采纳**：`POST /api/v1/admin/attractions/facts/{id}/accept`，body
  `{apply:[字段名], lastVerifiedAt:"YYYY-MM-DD"}`；`apply` 元素 ⊆ S13.3 白名单；
  `apply:[]` → 400 `VALIDATION_FAILED`（空数组必为误用，绝不解释为"整行覆盖"）；
  `apply` 内含候选里不存在的字段 → 400 `VALIDATION_FAILED` + `fieldErrors.field=<字段>`。
- **S14.2 零自动发布**：accept SHALL NOT 修改 `attractions.status` /
  `attraction_guides.status`，SHALL NOT 调用发布闸门，SHALL NOT 写 `publishedAt`；
  采纳后景点仍是它原来的状态。测试 SHALL 断言采纳前后 `status` 与 `publishedAt` 逐字节相同。
- **S14.3 未对齐候选拒绝采纳**：候选 `attractionId` 为 `NULL`（新景点候选）时 accept SHALL
  400 `VALIDATION_FAILED` + `fieldErrors.code=FACT_NOT_MATCHED`；系统 SHALL NOT 按名称模糊
  匹配自动对齐，SHALL NOT 由来源标题生成 `slug`（实体对齐是人工动作）。
- **S14.4 出处与复核时间**：`apply` 含 `sourceLinks` 时 SHALL 以 `{title: sourceTitle|host,
  url: sourceUrl}` 追加进 `attraction_guides.sourceLinks`（仍受 0–5 条与 `https://` 约束，
  越界 400）；`lastVerifiedAt` SHALL 取 body 值且 `≤ today`（R6 同律，未来日期 400）。
  二者使"这条票价谁确认的、什么时候"可回答，且直接喂 R5 S5.5 与 R2 S2.4。
- **S14.5 索引复用零新路径**：accept 成功后 SHALL 按 **R7 S7.1** 对该景点入 `index_outbox`
  （UPSERT，版本 +1），SHALL NOT 引入第二套批量嵌入路径（与 R12 S12.2 同裁）；
  嵌入端点未配置时业务写 SHALL 成功、积压 SHALL 经 R12 健康面可见（S7.4「不报错≠看不见」）。
  采纳写入 SHALL NOT 记 PV、SHALL NOT 写 `ai_query_log`。
- **S14.6 终态与幂等**：已 `accepted`/`rejected` 的候选再次裁决 → 409 `FACT_STATE_CONFLICT`；
  未知 `{id}` → 404 `NOT_FOUND`（与 R5 S5.8 同形）；`reject` body `{reason}` ≤200 码点。
- **S14.7 单事务**：accept 内所有列写入 + `lastVerifiedAt` + outbox 入队 SHALL 单事务；
  任一字段在写侧被拒（越界/形状）→ 全部回滚，`attractions` 与 `attraction_guides` 零部分写入。
- **S14.8 评分需先获准**：`rating` SHALL NOT 出现在 `apply` 白名单，除非 `docs/collect/README.md`
  登记了用户对"第三方评分覆盖人工种子分"的明确准用（该列被 `specs/spots` R10 排行榜
  `type=rating` 直接消费，口径变更影响他人）；未准用而提交 `rating` → 400 `UNKNOWN_FIELD`。

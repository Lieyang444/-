# Tasks: add-attraction-guides

> TDD；接口测试与 spec §2 场景 1:1 命名。种子内容（8 城、30+ 攻略、20–30 场景卡）是验收前置。

## 1. 后端 — 数据与公开读

- [x] 1.1 迁移：`cities/tags/attractions/attraction_guides/scene_cards/attraction_tags/guide_revision_log/page_view_stats`（Flyway V2__content.sql） — 验证 2026-12-24：SchemaMigrationTest 5/5 绿（空库重放；attractions.slug UNIQUE、guide 1:1 uk、uk_target_day、FK→cities 均断言）。命名登记：V2 已被 trip_profiles 占用→顺延 **V3__content.sql**；同文件完成 **cityCode FK 闭环**（trip_profiles 加 fk_tp_city+脏值洗除，account V2 注释预告的切换点兑现；TripProfileService 白名单常量退役改查库，7/7 仍绿）。裁决登记：`doc_embeddings` ai-assistant spec 说"归本 change 建"，但本变更消费者是首写方——按 page_view_stats 首写建表判例提前到 V3（形状逐字取 ai-assistant spec §3.1，embedding JSON）；test profile 关 validate-on-migrate（每 JVM clean→migrate 即重建，dev/prod 校验不受影响）
- [x] 1.2 接口测试全套（S1–S8 全场景，含防探测字节一致、分页游标复用） — 验证 2026-12-24 收口：S1–S6（GuidesQuery 9 + GuideCursor 4 + GuidesPv 3 + AdminGuides 12，R6 三矩阵）+ S7（Index 3 类 11 例）+ R8 限流/载荷（R8ContentRateLimit 2 例 + 413）全绿；红→实现→绿纪律全程执行。全量 101/101（18 类）
- [x] 1.3 实现：详情 GET（四区块+stale 判定+异步 PV 去重写）与列表 GET（city/tag/游标 20/页） — 验证 2026-12-24：S1.1–S1.6、S2.1–S2.5 绿（GuidesQueryTest 9/9，含游标翻页/条件绑定/防探测字节一致/stale 90 整边界）；游标过期分支在 GuideCursorTest 单测 4/4。踩坑登记：keyset 参数勿用 setTimestamp（JVM 默认时区↔connectionTimeZone 换算与 LocalDateTime 写路径不对称，第二页清空即此症），绑 LocalDateTime 原样墙钟
- [x] 1.4 实现：场景卡 GET + 卡片 stale — 验证 2026-12-24：s3_1 绿（200 全字段、draft/不存在 404 CARD_NOT_FOUND 字节一致）
- [x] 1.5 PV 去重：visitorHash（登录=userId；匿名=SHA256(ip+day+salt)） — 验证 2026-12-24：GuidesPvTest 3/3（匿名刷 10 次 pv=1、登录/匿名双 visitor 各 +1、跨 UTC 日独立行、visitorHash 64hex 无原始 IP）。结构登记：spec 未列但推导必需——`page_view_visitors` (target,date,visitor) 存在性键落 V3（uk_target_day 只能管"每 target 每天一行"，管不了"每 visitor 只 +1"）

## 2. 后端 — 运营写与索引

- [x] 2.1 operator 门：`ADMIN_USER_IDS` 白名单拦截器 + 403 FORBIDDEN 用例 — 验证 2026-12-24：s5_1 绿（7 条 admin 路径 × 无 token→401 AUTH_REQUIRED、合法 JWT 空白名单→403 FORBIDDEN、CSV 多运营白名单→200）。实现：AdminGateInterceptor 每请求读 Environment（白名单轮换免重启）；结构登记：拦截器只对已映射路由生效，故 s5_1 断言的全部路径均有真实 handler
- [x] 2.2 admin CRUD + 状态机 + 发布闸门 + slug 唯一 + 校验矩阵（S6 全表） — 验证 2026-12-24：AdminGuidesTest 12/12 绿（s5_2–s5_8 + R6 三矩阵；9 组合状态机含非法迁移零写入断言、发布快照 s5_6 bodyMd/publishedBy/publishedAt、热修 outbox version 1→2）。裁决登记：① 409 GUIDE_STATE_CONFLICT 三资源共用；② sourceLinks ≥1 仅发布闸门判，写侧允许空数组存草稿；③ lastVerifiedAt 缺省=当天入库（列 NOT NULL，兑现 MVP F5 自动置当日）；④ "strip 控制字符"豁免 `\n`/`\t`（否则"Markdown 原样存储"不可满足），`\r` 剥除归一 LF。增补（3.3 控制台结构推导，先红 adminListShowsAllStatuses→绿）：`GET /admin/attractions` 与 `GET /admin/scene-cards` 单页 ≤50、updatedAt 倒序、无游标、全状态可见、不携正文（S5 未列列表端点，控制台"列表"字样的最小兑现；分页留待需要时推导）。同款推导：`GET /api/v1/tags` 公开标签字典（publicTagsForFilterChips 先红后绿，SecurityConfig GET 放行名单同步；低成本静态查询未挂公开读限流桶，登记为接受项）
- [x] 2.3 outbox + 索引消费者：切块/嵌入/按文档原子换版、下线删向量、失败退避重试 5 次→死信 — 验证 2026-12-24：IndexPipelineTest 5/5（S7.1 发布入队→块数一致批量嵌入→DONE+向量；热修换版后**只见单一 indexVersion**；S7.2 下线删向量不误伤他文档；S7.3 桩 5xx 连败 5 次 PENDING/attempts 递增→第 6 次 FAILED 死信，**全程公开读 200 无恙**；S7.4 未配置 drainBatch=0 行不动不计数，补配一 tick 排空且终态=最新版）+ RealtimeTest 真调度 ≤60s 达标（实测秒级）+ ChunkerTest 5/5（800cp 目标/100 重叠/标题边界/emoji 码点无劈叉）。嵌入端=测试内嵌 HttpServer 桩（真 HTTP，零 mock 框架）。裁决登记：① 退避等待以 attempts 档对照 updatedAt 推导（spec 表无 nextAttemptAt 列，免迁移）；② "重试 5 次"=初始 1+退避重试 5，attempts>5→FAILED；③ 重叠只作用于超长节内部滑窗，标题对齐边界不叠；④ AI_EMBED_BASE_URL/API_KEY 为"能调通"推导必需登记项；⑤ 死信告警日志含 MDC traceId（A6），测试断言状态/lastError，日志形状以代码走查留证
- [x] 2.4 限流/体积：admin 写 30/min、JSON ≤64KB → 413 — 验证 2026-12-24：R8ContentRateLimitTest 2/2（admin 桶覆盖 2/分→第 3 次 429+RATE_LIMITED+Retry-After∈[1,60]+**auth-write=30 未耗尽证明拦自 admin 桶**，同用户非 admin 写 204 证明桶仅挂 /admin/**；匿名 4 次公开读→429）；413 由 r6_taxonomyAndPayloadCap（70KB→PAYLOAD_TOO_LARGE）断言。灰带登记：生产 adminWrite 与 authWrite 同 30/min，第 31 次写信封相同不可分辨（测试以覆盖值排除）；413 依赖 Content-Length（chunked 可绕，MVP 接受）

## 3. 前端（Next）

- [ ] 3.1 `/attractions/[slug]`（SSR+ISR 60s，四区块，Markdown 渲染转义，stale 提示条，外链复制） — 验证：build + 快照测试；draft slug 命中 Next 404 页
- [ ] 3.2 `/attractions` 城市/标签筛选 + 游标加载更多 + 空态引导去 AI 提问 — 验证：typecheck + vitest
- [ ] 3.3 `/cards/[slug]` + `/admin` 最小表单（列表/编辑/发布/下线，闸门前端预检+服务端兜底） — 验证：E2E 发布一条含图攻略
- [ ] 3.4 字典 key 全量 + 埋点 3 事件 — 验证：copy 测试绿（zh 键集==en 键集）

## 4. 内容与收口

- [x] 4.1 种子数据：8 城 + ≥30 篇攻略 + ≥20 张场景卡（AI 初稿+人工核验+lastVerifiedAt+sourceLinks） — 验证：admin 列表全 published
  - 证据：`db/seed/V4__seed_content.sql`（tags×10、attractions×34 全 published、guides×34 全 published[预约制 4 篇（故宫/迪士尼/兵马俑/熊猫基地）含 passport 通道注记；zuocang/xixi 2 篇 lastVerifiedAt=2026-09-15（>90d 阈值）演示 stale 横幅]、scene_cards×22 全 published[payment5/transit5/booking2/medical2/refund1/dining3/other4，hospital-registration=2026-09-02 演示 stale]、attraction_tags×62、index_outbox PENDING×56=A9 积压口径）。种子隔离：main flyway.locations=db/migration+db/seed，test 钉回仅 migration → 复跑全套 103/103 且 myfirstproject_test 内容表 0 行。启动实测 Flyway "Successfully applied 2 migrations... now at version v4"；开发库直查 guides/cards not-published=0；/api/v1/tags、/attractions?city=CN-HZ、/attractions/west-lake 带种子 200。
- [ ] 4.2 check.sh 全绿；spec↔TS↔DTO 三方对照；RAG 一致性冒烟（发布→问答引用可达） — 验证：证据附 PR

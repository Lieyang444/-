# specs/ — 系统当前行为的事实源

- 每个能力（capability）一个子目录：`<capability>/spec.md`。
- 内容只描述**已经生效的行为**（归档时由 change deltas 合入），不写愿望。
- 格式规范见 `openspec/AGENTS.md` 的 "Spec 格式"。

## 当前 capabilities

| Capability | 文件 | 最近更新 |
|---|---|---|
| auth | `auth/spec.md` | 2026-12-27（合流自 add-account-profile、add-auth-security-and-status、add-auth-pages、add-account-security、add-credential-epoch-gate：ADDED R13 凭据代次闸门 ＋ MODIFIED R11「全端下线」改写为两件可判定事项） |
| api-contract | `api-contract/spec.md` | 2026-12-27（新建自 add-openapi-contract：R1–R4（响应字段白名单的门在 R3/S3.3，不在快照）；合流自 harden-token-relay-and-status-declaration：**ADDED R5** 文档申报的 2xx 状态码 SHALL 与运行时可返回值一致（204 无 content / 无条件 201 / 条件端点双申报 200+201 / 可达业务 4xx 引 `$ref: ApiError`，4xx 灰带只做 register 409）＋ **ADDED R6** 不存在全站成功封套（扁平成功体不构成违规，封套化须先改所有声明成功体的能力 spec）；合流自 close-spec-coverage-gaps：**MODIFIED R6 S6.2** 登记封套化提案的可执行门禁（`templates/proposal.md` + `scripts/check.sh` 第 3 节）） |
| articles | `articles/spec.md` | 2026-12-26（**新建能力**，新建自 add-article-engagement：R1–R8（R1 为五个 CRUD 端点的既有事实回写）＋ V20 三表 `article_comments`/`article_votes`/`article_favorites`（FK 全 RESTRICT、票与收藏走复合 PK）＋ 评论/回复/投票/收藏/我的状态九端点 ＋ 读面由九键扩为十二键（写回显恒九键）＋ 三把独立限流桶；零新增顶层错误码（只补 `error-codes.md` 两条产生方列），`Paging` 自 `community` 提为 `common`） |
| bff-credentials | `bff-credentials/spec.md` | 2026-12-27（合流自 revise-stack-nextjs；合流自 harden-token-relay-and-status-declaration：**MODIFIED「浏览器 JS 全程不可见 token」**（任意深度提取＋单一实现、2xx 按摘到的枚数三分、非 2xx 透传前也剥离、错位一律 502 `UPSTREAM_SHAPE_MISMATCH`）＋ **MODIFIED「at 失效静默刷新（单飞）」**（刷新侧共用同一份提取；契约错位不得伪装成 401 `TOKEN_INVALID`，清 Cookie 条件不再只挂 401）） |
| community | `community/spec.md` | 2026-12-26（合流自 add-community-placeholder、add-community-engagement、add-post-engagement-ui、add-post-list-stats-pagination 与 add-post-list-sorting：R1–R5 ＋ MODIFIED R4 ＋ ADDED R6–R10 评论/投票/收藏/我的状态 ＋ ADDED R11 详情页参与面交互（MODIFIED R3 收紧"只读"范围） ＋ ADDED R12 `GET /api/v1/posts` 列表读面（游标/offset 双分页 + 三实时计数，游标机制提 `common/CursorService`） ＋ ADDED R13 列表可选排序 `sort=publishedAt(缺省)|upCount|commentCount`（聚合排序只 offset、游标限默认排序，MODIFIED R12 两处）；F2 详情复用 home R5 `/posts/{id}`） |
| guides | `guides/spec.md` | 2026-12-27（合流自 add-attraction-guides、improve-guide-practical-info、add-attraction-images、add-attraction-relations 与 connect-spots-to-backend：R2 S2.7 交通结构化 ＋ R6 `transport` 行 ＋ ADDED R9 景点图集（整组替换 GET/PUT，V16 行表）+ MODIFIED R2（新增 S2.8 图集读面、S2.1/S2.2/S2.6 补 images）+ R6 images 行 ＋ **ADDED R10 景点↔帖子关联（`attraction_posts` 复合 PK 行表 V18，整组替换 GET/PUT）＋ ADDED R11 列表可选排序 `sort=publishedAt(缺省)|nameEn`（游标限默认排序、nameEn 轨走 offset）＋ MODIFIED R2（新增 S2.9 `relatedPosts`、S2.1 加 `attraction.description`）＋ R6 description 行与关联 PUT 行** ＋ **MODIFIED R1 S1.1 / R2 S2.1 补 `tags` 按 `t.slug` 升序投影（列表批量零 N+1）＋ V22 迁移登记**） |
| home | `home/spec.md` | 2026-12-27（合流自 add-home-feed、add-community-engagement、add-attraction-relations、cache-spot-ranking-with-redis 与 refine-ranking-cache-ttl-and-eviction：MODIFIED R5 详情 +`commentCount`/`upCount`/`downCount` ＋ S5.4 `replyCount` 口径裁决 ＋ **MODIFIED R5 末键 `attractions:[{slug,nameEn,cityCode}]`（published-only 读投影，写面与关联表归 guides R10）** ＋ **MODIFIED R3 S3.2/S3.6 热门景点榜五分钟两级缓存：`RankingCacheService` 方法 1 先读 `spot:ranking:{type}`，命中零 MySQL、miss 调 `SpotService` 查库并写回 TTL 300s，方法 2 `evict` 在 admin 景点变更时删 key，Redis 异常 fail-open，无 `pv7` 外泄**） |
| qa | `qa/spec.md` | 2026-12-28（合流自 add-ai-assistant；close-spec-coverage-gaps **MODIFIED R5 S5.2**：过期图片孤儿整行删除、被历史消息引用者清空 BLOB+visionDescription 保留 FK 壳行；upgrade-ai-chat-window **ADDED R9**（S9.1 滚动跟随判据入 `lib/chat.ts`、S9.2 停止生成只改前端呈现＋`ai_answer_stop`、S9.3 `?session=` 深链、S9.4 可达性/A1 水合/单一 CSS Module 窄屏折叠）＋ **MODIFIED R1 S1.1**（`done` 帧增布尔 `contextTruncated`）＋ **MODIFIED R2**（新增 S2.6 窗口裁剪可见化、S2.7 `DELETE /api/v1/chat/sessions/{id}` 204 单事务先删子表、零级联、非本人与不存在同形 404）＋ §3.2 帧 schema 与 §1 Out of Scope（删「对话删除」留「对话导出」）同轮手工同步，§3.4 埋点补 `ai_answer_stop`） |
| spots | `spots/spec.md` | 2026-12-27（**新建能力**，新建自 add-mock-spot-list：R1–R4 列表页 mock 先行＋6/6/3 无限滚动；合流自 add-mock-spot-detail：**MODIFIED R1** 扩展 `Spot` 图集 `images` 与基础信息字段 ＋ **ADDED R5** `/spots/[id]` 两列详情与基础信息 `<dl>` ＋ **ADDED R6** 多图轮播循环/键盘 ＋ **ADDED R7** 评论与收藏组件可选 adapter 复用；合流自 connect-spots-to-backend：**MODIFIED R1–R5/R7 整块替换**为真实后端 DTO（去 `rating`/`mockSpots`、真实 10 标签、`publishedAt-desc|name-asc`、V22 景点参与面与 `tracking="spot"`）＋ **ADDED R8** V22 景点参与面五端点 ＋ **ADDED R9** BFF 五组登记与契约门；合流自 add-spot-ranking-page-and-api：**MODIFIED R1**（澄清 V23 `rating` 为真列且仅排行榜消费）＋ **ADDED R10** 公开 `GET /api/spots/ranking` 三榜端点与 V23/V24 ＋ **ADDED R11** `/spots/ranking` 三 Tab 页面与前三金银铜高亮；现 **11 Requirement / 24 Scenario**，与 `specs/guides`（`/attractions`）并存） |
| todo | `todo/spec.md` | 2026-12-26（新建自 add-todo-list：R1–R6 ＋ V15 ＋ D1 `/api/v1` 前缀 / D2 游标复用 `CursorService` / D3 UUIDv7+小写形状校验 三处落点更正入正文；错误码六新增并轨三既有行见 `error-codes.md`） |
| users | `users/spec.md` | 2026-12-28（合流自 polish-profile-page-ux：**MODIFIED R4** 整块替换＋新增 **S4.3**——`/profile` 未登录／加载失败分态与重试、字段级校验（`aria-invalid`＋`maxLength` 40/300/500）、日期窗口用常驻提示而非原生 `min/max`、假清空占位项 `disabled`、两表单共用一套样式与页面级 `<main>`；后端与 BFF 零改动）；2026-12-27（**新建能力**，新建自 add-user-module：R1–R4 ＋ V25 `users` 三加列与 `user_interest_tags`/`notifications`/`dm_conversations`/`dm_messages` 四表 ＋ 个人中心三端点、通知四端点与九个互动钩子、站内信五端点 ＋ 12 条 BFF 1:1 与 `/profile`·`/notifications`·`/messages` 三页面；两把独立私信限流桶；`error-codes.md` 新增 `NOTIFICATION_NOT_FOUND`/`CONVERSATION_NOT_FOUND` 两码与 `USER_UNKNOWN` 附加码） |

另：全站错误码登记表见 `error-codes.md`（architecture.md §3.4）。

## 草案/对齐稿（drafts/，非事实源）

| 草案 | 文件 | 对齐对象 |
|---|---|---|
| Auth 注册/登录/Token 验证的调用方视角 API 速查 | `../drafts/auth-api/spec.md` | `auth/spec.md` R1–R13 ＋ `bff-credentials/spec.md`（已定稿，开放问题全部闭合） |
| 模块二「景点攻略」产品草案逐条对齐 ＋ 草案口径裁决 D1–D20 | `../drafts/attraction-guides/spec.md` | `guides/spec.md` R1–R8（含 RAG 索引侧，检索/引用侧见 `qa/spec.md`）（已 apply 定稿：D1–D15 维持现行契约、零代码改动，D16 文档校准已闭合；D17–D19 为 F4 确认缺口 → **2026-12-25 经 `../changes/archive/2026-12-25-improve-guide-practical-info/` 实现并闭合**，本稿 A4/A4.2 已改为已生效口径；D20 为审计纠错） |
| 模块四「AI 助手」产品草案逐条对齐 ＋ 草案口径裁决 D1–D10 | `../drafts/ai-assistant/spec.md` | `qa/spec.md` R1–R8 ＋ `guides/spec.md` R7（草案 F1–F5 与横切安全全部已生效，D1–D10 维持现行契约、零代码改动） |

> `drafts/` 只放"草案→现行实现"的对齐与裁决记录；改行为一律走 `changes/`。

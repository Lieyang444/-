# error-codes.md — 全站错误码登记表（归档时汇入，architecture.md §3.4）

> 只登记**已生效**（代码已实现并可返回）的 code；spec 里声明但未实现的登记在所属 change，归档时移入本表。

| Code | HTTP | 产生方 | 语义 | 来源 change |
|---|---|---|---|---|
| `AUTH_REQUIRED` | 401 | 后端认证入口点；后端 Cookie 拒收过滤器；BFF（缺凭据/刷新失败/透传） | 未认证或凭据不可用，需登录 | add-project-scaffold（后端）/ revise-stack-nextjs（BFF+过滤器） |
| `BFF_CLIENT_REQUIRED` | 403 | BFF 写门；后端写门开关（REQUIRE_BFF_CLIENT=true 时） | 写请求缺 `x-bff-client: 1`（疑似非客户端发起） | revise-stack-nextjs |
| `UPSTREAM_UNREACHABLE` | 502 | BFF | 后端进程不可达（网络/宕机） | revise-stack-nextjs |
| `UPSTREAM_SHAPE_MISMATCH` | 502 | BFF（令牌边界 fail-closed：签发侧与静默刷新侧同源判定） | 上游回 2xx 但会话载荷形状不符契约——双令牌只摘到一枚、体不是可解析 JSON 对象、或递归搜索越限（形状未知）。**SHALL NOT** 伪造 401 `TOKEN_INVALID` 报成"会话过期"；透出体不落令牌、双 Cookie 一并清空（specs/bff-credentials） | harden-token-relay-and-status-declaration |
| `EMAIL_TAKEN` | 409 | 后端 register | 规范化后 email 已存在（S1.2；fieldErrors.field=email） | add-account-profile |
| `INVALID_CREDENTIALS` | 401 | 后端 login；后端 password/change | 凭据错误；email 不存在与密码错两路径响应体字节一致（S2.2）；`deleted` 亦复用此同形（S9.3）；改密时旧密码不符返回**同一份**字节，不另立码（S11.2） | add-account-profile / add-auth-security-and-status / add-account-security |
| `ACCOUNT_LOCKED` | 423 | 后端 auth 状态闸门；BFF 透传 | 账户处于 `locked`，认证与受保护访问暂不可用（S9.2） | add-auth-security-and-status |
| `EMAIL_UNVERIFIED` | 403 | 后端 auth 状态闸门；BFF 透传 | 账户处于 `email_unverified`，需完成邮箱验证（S9.4） | add-auth-security-and-status |
| `TOKEN_INVALID` | 401 | 后端 refresh；后端 access 代次闸门（`JwtAuthFilter`） | token 类型错配或 rt 过期（S3.3/S3.4）；access 的 `iat` 落在该账户 `passwordChangedAt` 之前或同刻（R13 改密即刻作废既有 access，S13.1）——复用同一码与消息，不另立凭据作废码 | add-account-profile / add-credential-epoch-gate |
| `REFRESH_REUSED` | 401 | 后端 refresh；BFF（透传） | rt 重放/已吊销，触发族吊销（S3.2/S3.5） | add-account-profile |
| `VALIDATION_FAILED` | 400 | 后端各写入口；后端 `GET /api/v1/search`（查询串闸） | 字段业务校验失败，fieldErrors 指明字段（S1.3/S1.4/S6.4/S6.5/S6.6）；读面唯一例外：`q` 缺省/纯空白或超 200 codepoint 时 field=`q`，同一码同一文案，不另立查询码（add-semantic-search R5） | add-account-profile / add-semantic-search |
| `MALFORMED_REQUEST` | 400 | 后端全局异常处理 | body 非合法 JSON 封套 | add-account-profile |
| `UNKNOWN_FIELD` | 400 | 后端全局字段白名单 | body 含未登记字段（全局契约，S1.5/S6.7） | add-account-profile |
| `RATE_LIMITED` | 429 | 后端限流器（注册 IP/登录全局尝试 300/min + IP 失败 10/15min + email 失败 5/15min/已认证读写桶/home 匿名聚合 IP 60/min/验证邮件发送 userId 5\*15min/验证核销 IP 30/min/contentReadLimiter 公开读/comment-per-min userId 10/engagement-per-min userId 60/todo-write-per-min userId 30/todo-read-per-min userId 120/search-per-min 10（已认证键 `u:<sub>`、匿名键 `ip:<clientIp>`）/ai-assist-per-min userId 20） | 超限，附 `Retry-After`（S1.6/S2.4/R7；home S1.4；R12 S12.6；community R6/R9/R10 写面；todo 读写双桶；景点参与面复用读/评论/收藏三桶；搜索专属桶判于 `q` 校验之前，匿名与已认证各得独立预算，不可换 IP 绕开 `u:sub` 预算）。登录三面预算判定序为全局→IP→email→Argon2，全局桶计全部尝试、IP 桶只计失败，两新桶复用本码同形。`clientIp` 口径以容器（RemoteIpValve / `TRUSTED_PROXIES`）判定的连接源地址为准，XFF 仅在受信代理链下采信；跨实例 Redis 桶表另案（业务层 H-2 全量收口与桶表自净已由 security-hardening R2/R3 落地） | add-account-profile / add-home-feed / add-account-security / add-community-engagement / add-todo-list / connect-spots-to-backend / add-semantic-search / harden-backend-for-public-launch |
| `METHOD_NOT_ALLOWED` | 405 | 后端路由 | 方法不提供（如 trip-profile 禁 PUT） | add-account-profile |
| `NOT_FOUND` | 404 | 后端路由 | 路由不存在 | add-account-profile |
| `FORBIDDEN` | 403 | 后端 AdminGateInterceptor；后端 articles 归属门；后端评论软删作者门；后端景点评论软删作者门 | JWT 有效但 sub ∉ `ADMIN_USER_IDS`（空白名单=全员 403 安全默认，S5.1）；articles PUT/DELETE 时 sub ≠ authorId（已认证但非作者，spec 后端 CRUD R3）；DELETE 评论时非作者（R8；含景点评论） | add-attraction-guides / spec-backend-crud / add-community-engagement / connect-spots-to-backend |
| `ATTRACTION_NOT_FOUND` | 404 | 后端公开读；景点参与面七端点（engagement/favorite 两面/comments 两面/replies） | slug 不存在与 draft/offline 字节一致（S2.2/S2.5 防探测；参与面同形，connect-spots-to-backend S8.3） | add-attraction-guides / connect-spots-to-backend |
| `CARD_NOT_FOUND` | 404 | 后端公开读 | 场景卡未发布/不存在/非法 slug 字节一致（S3.1） | add-attraction-guides |
| `INVALID_CURSOR` | 400 | 后端列表游标（机制已收口 `common/CursorService`：guides 列表、qa 会话/消息、帖子列表 R12 共用同一份 HMAC 游标） | cursor 篡改/非规范 base64url 编码/跨条件复用/过期（S1.5；复用 todo spec 3.4 定义；R12 S12.6 四成因同一码同一文案，不区分成因）；聚合排序 × 游标组合拒绝（R13 S13.5：游标只在默认排序有效，用法错误不降级 offset，判词经 `CursorService.invalidCursor()` 单源）；todo 列表游标本 change 落地同一机制（绑定 userId+`todo`+排序键，15min TTL，四成因字节同判、无降级重试） | add-attraction-guides / add-post-list-stats-pagination / add-post-list-sorting / add-todo-list |
| `SLUG_TAKEN` | 409 | 后端 admin 创建 | slug 表内 UNIQUE 冲突（S5.2，admin 看真话） | add-attraction-guides |
| `GUIDE_STATE_CONFLICT` | 409 | 后端 admin 状态机 | 非法迁移（9 组合矩阵）或 guide 1:1 冲突（S5.3/S5.4，三资源共用） | add-attraction-guides |
| `PUBLISH_GATE_FAILED` | 400 | 后端发布闸门 | 缺 bodyMd/外链<1 或非 https/核验日期未来（S5.5+fieldErrors） | add-attraction-guides |
| `PAYLOAD_TOO_LARGE` | 413 | 后端体积闸；全局 JSON 请求体闸 | `/api/v1/**` 写方法 + `application/json*` 请求体 >64KB 统一拒（推荐 slots PATCH 8KB 更严预算仍优先）；`MaxBodyFilter` 走 Content-Length 快速路 + 流式计数兜底，chunked（无 CL）缺口已关闭，溢出在该读即中止且先于认证/参数绑定/Argon2（判定序在 401/429 之后，遵循既有归档判定序）；multipart 上传不受本闸；推荐 slots PATCH 8KB UTF-8 字节闸（S7.2）；todo 创建/PATCH 与景点评论 POST 64KB UTF-8 字节闸，判定先于 JSON 解析（add-todo-list D9 / connect-spots-to-backend 并入本码，不另立） | add-attraction-guides / add-home-feed / add-todo-list / connect-spots-to-backend / harden-backend-for-public-launch |
| `POST_NOT_FOUND` | 404 | 后端公开读 | 帖子不存在/offline/非法 id 三态响应字节一致（S5.2 防探测） | add-home-feed |
| `MODERATION_REJECTED` | 400 | 后端 ask 输入审；上传提取文送审 | 审核一票否决零生成（R7；上传路径文案归旅行口径） | add-ai-assistant |
| `INVALID_IMAGE` | 400 | 后端上传 | 文件缺失/空、magic 非 PNG/JPEG 或流不可解码（服务端只认 magic，声明 mime 无效，R5.1） | add-ai-assistant |
| `SESSION_NOT_FOUND` | 404 | 后端 ask 会话归属；sessions/messages 读 | 非本人/不存在同形防探测（S1.5） | add-ai-assistant |
| `MESSAGE_NOT_FOUND` | 404 | 后端 feedback | 非 assistant/非本人/不存在三路径同形（S6.3；DB CHECK `ck_cm_feedback_only_assistant` 的 API 面） | add-ai-assistant |
| `IMAGE_NOT_FOUND` | 404 | 后端 ask 挂图校验 | 非本人或 `expiresAt` 过期同形（S5.2，TTL 30d） | add-ai-assistant |
| `ASK_IN_PROGRESS` | 409 | 后端 AskLocks | 同会话并发提问，不排队不打断（R1.4） | add-ai-assistant |
| `FEEDBACK_LOCKED` | 409 | 后端 feedback | 重复提交（S6.2 一次性；`UPDATE…WHERE solvedStatus IS NULL` 0 行守卫） | add-ai-assistant |
| `IMAGE_TOO_LARGE` | 413 | 后端上传体积闸；全局 multipart 兜底；图片解码头部维度预算 | 图片 >10MB（R5.1；与 admin 64KB `PAYLOAD_TOO_LARGE` 分码分口径）；或头部声明任一边 >10,000 / 总像素 >40,000,000（在 `ImageIO.read` 全量解码前只读 IHDR/SOF 判定，挡解压炸弹，harden-backend-for-public-launch M-6/D6） | add-ai-assistant / harden-backend-for-public-launch |
| `ASK_RATE_LIMITED` | 429 | 后端 ask 桶（10/min/用户） | 超限附 `Retry-After`（R8.1；阈值 Bean 创建期冻结，见 change 登记） | add-ai-assistant |
| `ASK_QUOTA_EXCEEDED` | 429 | 后端日配额（100/day，UTC 日切） | 超限附 `Retry-After`=距日切秒数（R8.2；判于分钟限流之后） | add-ai-assistant |
| `LLM_UNAVAILABLE` | 502 | 后端上传（vision 故障/未配置 fail-closed）；后端 ai/assist（非流式腿供应商非 2xx/未配置/响应不可解析） | 无裸存图通道，提不了即拒（S5.3；流式面同码走 SSE error 帧，见注）；assist 侧超时另有 `LLM_TIMEOUT`（同一 502，超时≠不可达），解析段失败在对话侧按"无工具素材"降级、不放大成 5xx（specs/qa R10 S10.6） | add-ai-assistant / add-ai-writing-and-attraction-tools |
| `MODERATION_UNAVAILABLE` | 503 | 后端 ai/assist 输入与输出审（fail-closed：审不了就不产出） | 审核供应商不可用时 assist 直接 503 且**零生成调用**、响应体不回显任何生成物（specs/articles R9 S9.4/S9.5）；同一码在 `/api/v1/ask` 走 SSE 流内 `error{code}` 帧而非 HTTP 封套（见下方注），两面同源同判据 | add-ai-writing-and-attraction-tools |
| `VERIFICATION_INVALID` | 400 | 后端 email-verification/verify；BFF 透传 | 过期/已消费/不存在（含形态不合法）三类同形，不透露属于哪一类（R12 S12.4）；前端文案键 `auth.err.VERIFICATION_INVALID` | add-account-security |
| `ARTICLE_NOT_FOUND` | 404 | 后端 articles 公开读 / 更新 / 删除；参与面七端点（GET+POST `/articles/{id}/comments`、PUT+DELETE `/articles/{id}/vote`、POST+DELETE `/articles/{id}/favorite`、GET `/articles/{id}/engagement`） | 公开读时 draft 与不存在字节同形（防探测，同 home S5.2 机理）；写侧仅"资源不存在"取此码，非作者取 403 `FORBIDDEN`；参与面判定序为限流→体解析→门（与 posts 实序同形，门先于字段校验），三态字节同形（add-article-engagement R1）。`GET /article-comments/{id}/replies` 与 `DELETE /article-comments/{id}` 刻意不过文章门（回复轨独立可读、软删按评论自身裁决），故不产此码 | spec-backend-crud |
| `COMMENT_NOT_FOUND` | 404 | 后端 DELETE `/api/v1/comments/{id}`；DELETE `/api/v1/article-comments/{id}`；DELETE `/api/v1/attraction-comments/{id}` | 不存在、非法 id 形状、已软删三态同形（R8；软删只打 `deletedAt`，不物理删行）；articles 与景点侧同判词同状态码，码本身不新增（add-article-engagement R4 / connect-spots-to-backend R8） | add-community-engagement / connect-spots-to-backend |
| `INVALID_TODO_ID` | 400 | 后端 todo 三面（单查/PATCH/DELETE 的 id 形状闸） | id 非小写十六进制 UUID 形态即拒（大写/重排/补长一律拒，D3 口径），先于归属判定、三面同一判词；形态错是客户端错误，不复用 404 防探测面 | add-todo-list |
| `TODO_NOT_FOUND` | 404 | 后端 todo 单查/PATCH/DELETE | 不存在与他人资源字节一致（防探测），固定判词不回显 id（D9）；DELETE 幂等面同此码 | add-todo-list |
| `VERSION_CONFLICT` | 409 | 后端 todo PATCH 乐观锁 | 提交 version ≠ 当前值，响应附 `data.current` 服务端快照（恰 7 键，无 userId）供核对重试；白名单字段全等当前值的幂等更新不触发本码、不涨 version（D12） | add-todo-list |
| `NO_UPDATES` | 400 | 后端 todo PATCH | body 合法但 title/notes/done 一个都没有（`{}`、`{"version":0}`）；判定在 409 之后——坏 version + 空更新时 409 赢（D10 顺序钉） | add-todo-list |
| `IMMUTABLE_FIELD` | 400 | 后端 todo PATCH | body 含 `id`/`createdAt`/`userId` 任一（fieldErrors 指明字段）；判定在 UNKNOWN_FIELD 之前（D10） | add-todo-list |
| `QUOTA_EXCEEDED` | 409 | 后端 todo 创建配额闸 | 单用户 todo 总数达 5000（校验通过之后、INSERT 之前判定；无队列无软删回收额度） | add-todo-list |
| `NOTIFICATION_NOT_FOUND` | 404 | 后端 POST `/api/v1/notifications/{id}/read` | 他人通知、不存在、非法 id 形状三态字节一致（防探测）；本人已读重复调为 204 幂等 | add-user-module |
| `CONVERSATION_NOT_FOUND` | 404 | 后端 `/api/v1/dm/conversations/{id}/messages` GET/POST 与 `.../read` POST | 非会话参与方、未知、非法 id 形状三态字节一致（防探测） | add-user-module |
| `FACT_STATE_CONFLICT` | 409 | 后端 admin facts accept/reject | 已 `accepted`/`rejected` 的候选再次裁决（终态不可复决，R14 S14.6）；未知 `{id}` 取 404 `NOT_FOUND`（与 R5 S5.8 同形，不另立候选专属 404） | add-attraction-fact-collection |

> **SSE 流内侧码（add-ai-assistant，非 HTTP 封套）**：`/api/v1/ask` 响应恒 200 SSE，流内以
> `error{code}`/`moderated{reasonCode}` 帧表达——`LLM_UNAVAILABLE`（供应商不可达/未配置）、
> `LLM_TIMEOUT`（超预算截断前先发 `truncated` 归因）、`MODERATION_UNAVAILABLE`（审核 fail-closed，
> R7.3）；`done.finishReason` 集合=`answered|fallback|off_topic|moderated|truncated`；
> `moderated.reasonCode`=`OUTPUT_MODERATED`。帧解析=`frontend/src/lib/ask.ts`，码→文案=`frontend/src/lib/copy/{en,zh}.ts` 的 `auth.err.*` 键。
>
> `fieldErrors[].code` 附加码：`CITY_UNKNOWN`（trip-profile cityCode 与 attractions 列表筛选共用）、`TAG_UNKNOWN`（列表筛选 tag 不存在，add-user-module 个人中心兴趣标签同码复用）、`INVALID_GEO`（lat/lng 越界）、`USER_UNKNOWN`（私信创建会话时 recipientId 不存在，add-user-module）、`FACT_NOT_MATCHED`（候选事实未对齐景点、或对齐的景点/guide 行已不存在，field=`attractionId`，add-attraction-fact-collection S14.3——采集面**刻意不按名称模糊匹配自动对齐**，故这是"人工还没做完这一步"而非路由不存在，取 400 内附加码而非 404）——均在 400 `VALIDATION_FAILED` 内；`TARGET_NOT_FOUND`/`TARGET_NOT_PUBLISHED`（recommend-slots PATCH 目标校验，field=`items[i].targetId`，add-home-feed S2.3）。

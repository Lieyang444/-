# changes/ — 进行中的变更

- 一个变更一个目录（kebab-case、动词开头）：`add-home-feed/`、`refactor-auth/`…
- 从 `templates/` 复制四个文件起步；模板用法见 `openspec/AGENTS.md`。
- 规则：一次只推进一个 change；未获用户批准不进入实现；完成即移入 `archive/`。

## 进行中

- `add-todo-list/` — Todo 单用户私有待办清单（spec v2 已并入评审修订，待批准；与 MVP 的关系待用户裁决）
- `add-post-list-sorting/` — 帖子列表可选排序（需求清单第 3 条的落地：`GET /api/v1/posts` 加
  `sort=publishedAt(缺省)|upCount|commentCount`，方向恒 DESC、破平位恒 `publishedAt DESC, id DESC`；
  排序基数=展示值=详情计数同一谓词常量单源，聚合走派生表 **零迁移零物化列**；**游标限默认排序**，
  聚合排序 × 游标 → 400 `INVALID_CURSOR` 不降级、聚合排序只 offset 且 `nextCursor` 恒 `null`；
  非法 sort 走 `VALIDATION_FAILED field=sort`；缺省路径 SQL 与游标绑定槽一字不改、在途游标不作废；
  **零迁移、零新错误码、零新配置、零新依赖，响应形状零漂移**——契约门只应多看见 `sort` 一个参数）
  **提案态待批准**

> 后续项（`add-post-list-stats-pagination` 取证登记，未成文为 change）：**articles 的参与面**。
> 需求原文把三个计数挂在 `PostListResponse`（即 `/api/v1/articles` 列表）上，但
> `comments`/`post_votes`/`post_favorites` 的 `postId` 外键**全部指向 `posts`**（V13/V14 DDL 取证），
> 对 `articles` 计数恒为 0——挂上去就是三个装饰性的 0。要让它有意义须先建 articles 版参与面表
> （`article_comments`/`article_votes`/`article_favorites` 或把 `postId` 换成多态 owner）+ 三套读写
> 端点 + 前端详情页参与面组件，是一个完整 change 的量，用户已裁决分期：本期只做 `posts` 列表。

> `add-todo-list` 为**提案态**（未获批准）。R 号位现状：auth 的 R10 已随 `add-auth-pages` 归档占用、
> R11·R12 已随 `add-account-security` 归档占用；`api-contract` 是**新能力**、自带 R1–R4，
> 已随其 change 归档落地，不与其他 change 撞号；`community` 同为**新能力**、自带 R1–R5，
> 已随 `add-community-placeholder` 归档落地，R6–R10 已随 `add-community-engagement` 归档占用、
> **R11** 已随 `add-post-engagement-ui` 归档占用、**R12** 已随 `add-post-list-stats-pagination`
> 归档占用、**R13** 由进行中的 `add-post-list-sorting` 拟占用（批准后生效）
> （号位与该能力内已有条款无关，跨能力不撞号）。

> 后续项（本会话取证登记，未成文为 change）：`at`/`rt` 的 Cookie `Path` 是否放宽到 `/`。
> 现状（`Path=/api/bff` 与 `/api/bff/auth`）意味着**页面路由在服务端看不到会话**，受保护页面的
> 会话裁决只能落在客户端（已钉进 `specs/auth` R10）。若将来需要服务端重定向/Edge 校验，
> 须另立 change 改 `specs/bff-credentials` 并重做 CSRF 三方对照——取证与推演见
> `archive/2026-12-25-add-auth-pages/design.md`。

> 后续项（`add-auth-pages` 浏览器运行登记，未成文为 change）：`useState(detectLocale)` 的水合首帧隐患。
> `AuthForm` 已改为首帧恒取 `FALLBACK`、挂载后再升级语言；同一写法还散在另外 14 个客户端组件里
> （`AccountWidget`·`AuthModal`·`HeroCta` 是点击后才挂载、不出 SSR 文本，属安全；`GuideList`·`FilterBar`·
> `ProfileForm`·`AskPanel` 等随页面 SSR 出帧，zh 浏览器上 SSR 文本与首帧失配 → React 重建子树并连带
> 丢掉事件绑定，就是"表单点不动"那条机理）。正解是统一收一个 `useLocale()`，但要逐个甄别
> "是否出 SSR 文本"，属跨模块重构 → 另立 change，本会话不动手。

> 后续项（`add-openapi-contract` 裁决登记，未成文为 change）：从 OpenAPI **生成前端类型**。
> 用户在 2026-12-25 的范围裁决里未选该层，故该 change 只出文档与契约快照。真要收敛时，收益点是
> `frontend/src/lib/api.ts` 的 `ApiErrorBody` 与 `frontend/src/server/bff.ts` 的路由登记表——两处都是
> 后端形状的手写镜像，假登出就是这类"形状知识只存在人脑里"翻的车；代价是要先想清楚非 JSON-RPC
> 形状（SSE `/api/v1/ask`、BFF 的 Cookie 边界）怎么落类型，别混进同一次改动。

> 另：`drafts/` 下两份对齐稿（`auth-api`、`attraction-guides`）已 apply 定稿，不占"进行中"位；
> 改行为一律另立 change（登记项见 `openspec/specs/README.md` 的草案表）。

## 已归档

（命名按 AGENTS.md：`archive/YYYY-MM-DD-<change-id>/`）

- `archive/2026-12-26-add-post-list-stats-pagination/` — 帖子列表读面 `GET /api/v1/posts`（匿名公开读，**零迁移、零新错误码、零新配置、零新依赖**：只出 `status<>'offline'`、排序恒 `publishedAt DESC, id DESC` 全序；项七键 `postId/title/excerpt/publishedAt/commentCount/upCount/favoriteCount`（实时聚合、无值为 0，不含静态 `replyCount`/`downCount`/`bodyMd`）+ 容器五键 `{list,total,page,size,nextCursor}`；游标/offset 双分页共用一个形状（游标模式响应 `page=null` 自声明；`cursor`+`page` 同给以 cursor 为准）；`size` 缺省 20、本端点钳 100 而既有三分页仍 50；三计数按本页 `postId IN + GROUP BY` 批量聚合补 0（S12.9 禁逐行发 SQL）；`contentReadLimiter` 同桶 + `Cache-Control: public, max-age=0, s-maxage=60` 接受 60s 陈旧）+ **游标机制收敛**：guides/qa 两份逐字重复的 HMAC 游标提到 `common/CursorService`（黄金串**逐字节相同**、在途游标不作废，guides/qa 用例一字不改全绿）+ 前端 BFF `GET /api/bff/posts`（`auth:false`、查询串含游标字符**原样透传**）与 `lib/posts.ts` 的 `postsFeedQuery`/`fetchPostsFeed`（2026-12-26 完成：`check.sh` **`RESULT: PASS`**（后端全量 **320 跑/0 败/5 skip** + tsc + vitest；新增 `CursorServiceTest` 6/`PagingTest` 3/`FeedAggregateTest` 4/`PostsFeedTest` 8、前端 `posts-feed-bff` 8/`posts.test` 15）+ 契约门白名单钉项七键/容器五键 + 快照 paths/operations 各 +1 + 活体取证五项经 :3000 BFF（游标续页与 `?page=2` 逐位同序且与首页零交集、篡改游标 400 `INVALID_CURSOR`、`size=500` 实回 100 一页拉全 12 条到底 `nextCursor=null`、游客 200、**非零三计数对照**：临时账号 1 评论+1👍+1 收藏 → 列表 `1/1/1` 与详情一致，测试账号五表按外键序删净）；行为已合入 `specs/community` **ADDED R12（S12.1–S12.12）**，`error-codes.md` 的 `INVALID_CURSOR` 补三面共用适用面。**实现期更正**：springdoc 按**类简名**建模型，`PostsFeedResponse.{Page,Data}` 与 `CommentResponse` 同名内嵌类在 `/v3/api-docs` 撞名合并，把评论两处 + 本列表**三方文档形全错**（运行时序列化无恙，只有契约门能咬到）→ `@Schema(name=…)` 钉为 `PostsFeedPage/PostsFeedData/PostsFeedItem` 后差集收敛。design 期两处偏离需求原词的裁决（排序键 `publishedAt` 非 `createdAt`；计数沿用 `commentCount/upCount/favoriteCount`）与 `fetchPostsFeed` 拆纯函数偏离均见该目录 tasks/proposal）
- `archive/2026-12-25-add-post-engagement-ui/` — 帖子详情页参与面**前端**（`VoteButtons` `👍 upCount | 👎 downCount` 已投侧 `aria-pressed` 高亮、`BookmarkButton` lucide-react `Bookmark`/`BookmarkCheck` 填充切换、`CommentSection`/`CommentForm` 顶层分页"加载更多"+ 回复按需展开 + 以服务端回包追加 + 作者可删）+ 可测逻辑收进 `src/lib/engagement.ts`（`beginVote/commitVote/rejectVote`、`beginFavorite/commitFavorite/rejectFavorite`、`appendPage/hasMore/removeComment`、`engagementErrorKey`）+ **6 条 BFF 登记**（`posts/[id]/{vote,favorite,engagement,comments}`、`comments/[id]`、`comments/[id]/replies`，零业务）+ 新依赖 `lucide-react`。**后端与 DB 零改动**，三计数直接消费 home R5 详情响应（`page.tsx` 注释钉住 `replyCount`=V6 静态列 vs `commentCount`=V14 实时聚合）（2026-12-25 完成：`sh scripts/check.sh` **`RESULT: PASS`**（backend mvn test + frontend tsc + vitest，新增 `tests/engagement.test.ts` 37 例与 `tests/engagement-bff.test.ts` 23 例）+ dev 库浏览器活体取证（游客点 👍 → `/login?next=%2Fposts%2F…` 且**零写请求**；登录后 up→down 单次 PUT 改票→同侧再点 `PUT,PUT,DELETE→204`；收藏 `POST 201 → DELETE 204`；发评论→回复→删顶层（DB 行保留 `deletedAt` 软删）；21 条顶层评论首屏 20 条 + "加载更多"追加第 21 条后入口消失，他人评论无删除入口；CDP `offline` 断网后 MutationObserver 记下 `0/false → 1/pressed/disabled → 0/false + 「出了点问题，什么都没改。」`、Network 记 `ERR_INTERNET_DISCONNECTED`，两次失败均**未**发 `post_vote` 埋点，取证数据与测试账号已清理、dev 服务已停）；行为已合入 `specs/community` **ADDED R11 + MODIFIED R3**（R11 备注钉住 A4 上线闸门：内容审核未接线不得公开生产部署，须另立 `add-content-moderation`），埋点 5 事件登记入 `docs/tracking-events.md`、`harness/env.md` 回填前端依赖行。**实现期偏离**：新增 `PostEngagement` 客户端岛统一取一次会话与 `engagement`（避免三组件各打 `me`、两组件各打 `engagement` 烧 60/min 共桶）；S11.11 的 429 活体演练未做（需先烧满写额度），由 BFF 登记的 `retry-after` 穿透测试 + `engagementErrorKey` 单测覆盖；vitest 无 DOM 环境故 JSX 层不入自动门禁（design D2））
- `archive/2026-12-25-add-community-engagement/` — 帖子详情页三个后端参与面（评论：`parentCommentId` 可空即顶层/回复、顶层分页 + 回复分页、作者软删 `deletedAt`、三态同形帖子门；投票：`PUT/DELETE /posts/{id}/vote` 一人一票、赞踩互斥同 upsert、撤回幂等；收藏：`POST/DELETE /posts/{id}/favorite` 幂等 + `GET /users/me/favorites` 按 `favoritedAt DESC` 且 `total` 与列表同 JOIN 剔除 offline + `GET /posts/{id}/engagement` 我的状态）+ **V14 ALTER `comments`**（加 `parentCommentId`/`deletedAt` + 自引用 FK 与 `idx_comment_parent`，原七列零变化）+ `post_votes`/`post_favorites` 复合 PK 关系表（`@IdClass` 不继承 `BaseEntity`）+ 两把 userId 桶（`comment-per-min=10`、`engagement-per-min=60` 共盖 vote/favorite）+ `specs/home` R5 详情恰增 `commentCount`/`upCount`/`downCount`（`replyCount` 保持 V6 静态种子值，热帖榜零变化）。**本期后端 only**，前端 `posts/[id]` 与 BFF 接线不在范围内（2026-12-25 完成：21/21 任务逐项 TDD 红→绿；`check.sh` **`RESULT: PASS`**（backend 全量 mvn test + frontend tsc + vitest）+ 契约门 `ResponseShapeWhitelistTest` 精确键集与 `contract.snapshot.json` 重生成（paths=47 operations=60，逐条人工核对 anonymous GET 无 security、Bearer 写面与个人读均有 `bearerAccessJwt`）+ dev 库活体取证（Flyway v13→v14、`information_schema` 逐列/索引/FK 与 `ddl-auto=update` 零额外列；curl 顶层评论→回复→顶层分页→软删后回复仍可读→投票 up→down 仅一行→撤回→收藏 201/200 仅一行→我的列表→详情 `replyCount=88` 而 `commentCount=0`/`downCount=1`，演练数据已清理）；行为已合入 `specs/community` MODIFIED R4 + ADDED R6–R10 与 `specs/home` MODIFIED R5，`COMMENT_NOT_FOUND` 等汇入 `error-codes.md`。**实现期更正**：Connector/J 默认 `CLIENT_FOUND_ROWS` 使 `ON DUPLICATE KEY UPDATE` 空操作撞键仍报 affected-rows=1，故收藏的 201/200 改由 EXISTS 预读裁决、复合 PK 仍守住"只有一行"（见 design.md D3 补注）；测试 `FavoriteTest` 下线帖时间线更正为"先收着、后下线"）
- `archive/2026-12-25-add-community-placeholder/` — 旅游社区 P1 占位层（`/community` 公开落地页 + 本期唯一新端点 `POST /api/v1/community/waitlist`（公开写：进 `SecurityConfig.PERMIT_ALL` 全方法 + 自带 IP 桶 `waitlist-per-min=10`；去重事实源为 DB 唯一索引 `uq_waitlist_email`，`existsByEmail` 仅快路径、捕 `DuplicateKeyException` 归幂等，首次 201/重复 200 且 `data` 只有 `alreadyOnList`、不回显邮箱）+ **V13** 预建 `community_waitlist`/`comments`/`post_tags`（后两张本期无读写方，`comments` 按扁平建不预加 `parentId`，使下期免 `ALTER`）+ BFF `auth:false, write:true` 转发让游客留邮箱 + `WaitlistForm` 幂等提示与 `community_waitlist_join` 埋点 + `AskPanel` 转帖按钮仍 `disabled` 仅引导到 `/community`）（2026-12-25 完成：TDD 红态实跑取证（`SchemaMigrationTest` 12 跑 2 败→12/12、waitlist 8 跑 7 败〔401〕→8/8）+ 全量 `mvn test` **268 跑 0 败 5 skip** + `check.sh` **`RESULT: PASS`** + vitest **134 passed**/tsc 干净 + 活体取证（dev Flyway 到 v13、`ddl-auto=update` 未补出 spec 外列、`hotPosts` 10 条 V6 种子 → `/posts/{seedId}` 200、游客经 :3000 BFF 首提 201/再提 200 且表内仅 1 行存值为后端归一邮箱、缺 `x-bff-client` 在 BFF 即 403）；行为已合入**新能力 `specs/community`** R1–R5，埋点登记入 `docs/tracking-events.md`（随本 change 新建）。**复用未重建**：`posts`(V5)、12 条 V6 种子、`GET /api/v1/posts/{id}`(home R5)、`posts/[id]` 只读页；F2 详情路径为 `/posts/{id}` 而非草案的 `/community/{post_id}`。**自检修掉**：`WaitlistForm` 成功分支漏 `setBusy(false)` 会让按钮永停 joining）

- `archive/2026-12-25-add-account-security/` — 改密 + 邮箱验证（R11 `POST /password/change`：旧密码校验复用 Argon2 + dummy 时间抹平、401 与登录侧**逐字节同形**、与 login 同爆破桶（键=email）、成功 204 并吊销全部 refresh 族，BFF `sessionEndOnSuccess` 清双 Cookie 且 401 不触发刷新重放；R12 `email_verifications`（**V11**，DB 只存 SHA-256 摘要、TTL 30min 一次性）+ send（幂等，三结果一律 204，桶=userId 5/15min）/ verify（匿名可达，三类无效同形 400 `VERIFICATION_INVALID`，桶=IP 30/min）+ `EMAIL_VERIFICATION_REQUIRED` 默认 false（true 时注册 201 **不签 token**、重复邮箱仍 409 不做探测 oracle）+ `MailSender` 双通道（默认日志通道、SMTP 有 `spring.mail.host` 才启用）+ 前端 `/settings/password`·`/verify-email`·`AccountWidget` 未验证提示条）（2026-12-25 完成：`check.sh` **`RESULT: PASS`**（backend mvn **246 tests** + tsc + vitest **105 passed**）+ 活体演练**两轮**经 :3000 BFF curl 取证（false 轮：send→日志取链接→verify→改密→旧凭据 401→新凭据 200→改密前 rt 重放 401 `REFRESH_REUSED`；true 轮：注册无 token→login 403→自动发信链接→verify→login 闭环）；行为已合入 specs/auth **ADDED R11/R12 + R9 S9.7 裁决更新**，`VERIFICATION_INVALID` 汇入 error-codes.md。**实现期裁决**：`JwtAuthFilter` 对 `email_unverified`×send 的唯一豁免（否则"重发"结构性点不动，已回写 S12.5）；4.3 判据由"send 探针"更正为 `me` 自身 403（send 非只读，探针会真发信烧额度）。已知限制：required=true 下链接丢失无自救路径（属找回密码，非目标）；springdoc 把 204 handler 记成 200 的既有灰带登记为后续项）

- `archive/2026-12-25-add-openapi-contract/` — 后端接口面机器可读化（springdoc **3.3.1** ↔ Boot 4.2.1 实测定论：`mvn -B test` 203 全绿、不退版本；`/v3/api-docs(.yaml)` + Swagger UI 匿名可达；文档如实描述**后端自身**的 `bearerAccessJwt` 凭据 / 23 个写 operation 的 required `x-bff-client` / SSE 与错误封套形状；`SPRINGDOC_ENABLED` 一键关闭后三条路径 404）（2026-12-25 完成：契约套件 **18/18 绿**（快照 2 + 形状 9 + 开关 2 + 键集 5）、`sh scripts/check.sh` **`RESULT: PASS`**、全量 **221 tests / 0 failures / 5 skipped**；快照基线 `paths=34 operations=41` 与源码 41 个 mapping 注解逐一对上，人工审阅后提交。行为已合入新能力 **`specs/api-contract`** R1–R4。**实现期更正**：原设想的"响应 DTO 多一个字段 → 快照红"经实证不成立（37/41 handler 返 `Map`，springdoc 推不出字段 schema，快照看不见字段）→ 字段级门改为 `ResponseShapeWhitelistTest` 精确键集（新场景 **S3.3**），并顺手把文档里 `type: string` 的 JSON 请求体、`*/*` 媒体类型、SSE 200 挂 JSON、`StreamingResponseBody` 孤儿组件四处失真校正为线上实况；0.2/4.1 取证改在测试 JVM 内 `RANDOM_PORT` 完成，未重启被用户停用的服务进程）
- `archive/2026-12-25-add-auth-pages/` — Auth 独立路由页（`/login`·`/register` 可深链、SSR 首屏出表单 + `next` 回跳的 open-redirect 白名单 + 表单实现收敛为单一 `AuthForm`（浮层变薄壳）+ `AccountWidget` 未登录态改真实链接 + `tests/e2e/auth.spec.ts` 9 例）（2026-12-25 完成：`check.sh` `RESULT: PASS`（backend mvn test + frontend tsc + vitest 79/79）+ 活体 curl 取证（匿名 `/login?next=/profile` 200 出表单、四种非法 `next` 均 200 无 `location:` 且 DOM 内 `next` 恒收敛为 `/`）；行为已合入 specs/auth **R10**（S10.1–S10.7）。**实现期更正**：会话裁决由提案所写"服务端 RSC"改为"客户端经 BFF 结算"——`at`/`rt` 的 `Path` 只覆盖 `/api/bff*`，页面路由收不到凭据；证据与推演见其 `design.md` 首节。9.1 浏览器 E2E 按项目纪律留用户执行）
- `archive/2026-12-25-improve-guide-practical-info/` — 景点攻略实用信息补齐（MVP 模块二 F4 收口：`attractions.transport` JSON 列（`V9`）+ 详情页 Getting there/开放时间两张表 + 坐标/复制地址/高德外链 + admin `openHours`·`transport` 编辑面板 + 34 篇种子人工回填（`db/seed/V10`））（2026-12-25 完成：后端 35/35 定向绿 + `check.sh` PASS + dev 库 v10 实测 DTO 带值；行为已合入 specs/guides（R2 S2.7 ＋ R6 `transport` 行），闭合 `drafts/attraction-guides/spec.md` D17–D19。9.2 浏览器走查按项目纪律留用户执行）
- `archive/2026-12-24-add-auth-security-and-status/` — auth 响应安全边界（禁 `password_hash`/`salt`/`verification_code`）+ 用户四态 200/423/401/403 状态机（2026-12-24 完成：后端全量测试 + 前端 74/74 + check.sh PASS；R7 修改、R8/R9 合入 specs/auth，2 新码汇入 error-codes.md）
- `archive/2026-12-24-add-project-scaffold/` — 前后端分离骨架（2026-12-24 完成：双包编译/测试/构建全绿 + 冒烟 200/401）
- `archive/2026-12-24-revise-stack-nextjs/` — 技术栈基座修订（2026-12-24 完成：Next.js 16 + BFF 契约测试 15/15 + 后端凭据策略测试 9/9 + check.sh 全绿 + 双服务冒烟 9 项；CORS 默认关闭落地；行为已合入 specs/bff-credentials）
- `archive/2026-12-24-add-account-profile/` — 邮箱+密码注册登录（JWT/BFF）+ Trip 档案（2026-12-24 完成：后端 59/59 + vitest 24/24 + check.sh PASS + 浏览器 E2E 全链路 + A6 性能达标；行为已合入 specs/auth，13 错误码汇入 error-codes.md）
- `archive/2026-12-24-add-attraction-guides/` — 景点攻略 + 场景卡 + RAG 索引管道（2026-12-24 完成：后端 104/104 + vitest 36/36 + check.sh PASS + curl/DB 演练全绿（含 A8 实测/三方对照）；行为已合入 specs/guides，10 错误码汇入 error-codes.md）
- `archive/2026-12-24-add-home-feed/` — 首页/发现（聚合读故障隔离/榜单缓存/推荐位/入口埋点）（2026-12-24 完成：后端 128/128 + vitest 49/49 + check.sh PASS + curl/DB 演练全绿（含 P95 3组对照/破坏性演练）；行为已合入 specs/home，POST_NOT_FOUND 等汇入 error-codes.md）
- `archive/2026-12-24-add-ai-assistant/` — AI 助手（SSE 问答主链路 + RAG 引用卡 + 兜底双轨 + 审核 fail-closed + 图片/反馈 + 配额）（2026-12-24 完成：check.sh PASS（54s）+ spec↔TS↔DTO 三方对照逐字节 + 评测集离线门控 `-Dqa.eval=on` 四份报告入 `docs/eval/`（不进 CI）+ 北极星 8 指标 SQL 脚本化；行为已合入 specs/qa，11 qa 码 + 流内侧码脚注汇入 error-codes.md。注：proposal 写的"Spring AI"落地时为自研 OpenAI 兼容客户端，见 `drafts/attraction-guides/spec.md` D5）

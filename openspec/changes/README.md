# changes/ — 进行中的变更

- 一个变更一个目录（kebab-case、动词开头）：`add-home-feed/`、`refactor-auth/`…
- 从 `templates/` 复制四个文件起步；模板用法见 `openspec/AGENTS.md`。
- 规则：一次只推进一个 change；未获用户批准不进入实现；完成即移入 `archive/`。

## 进行中

- `add-todo-list/` — Todo 单用户私有待办清单（spec v2 已并入评审修订，待批准；与 MVP 的关系待用户裁决）
- `add-community-engagement/` — 帖子详情页三个后端参与面：评论（`parentCommentId` 可空即顶层/回复、顶层分页 + 回复分页、作者软删除）、投票（`PUT/DELETE /posts/{id}/vote`，一人一票、赞踩互斥、实时聚合不在 `posts` 加列）、收藏（`POST/DELETE /posts/{id}/favorite` 幂等 + `GET /users/me/favorites` 分页并剔除 offline）。**提案态，待批准**。含 **V14 ALTER `comments`**（加 `parentCommentId`/`deletedAt` + 自引用 FK 与回复索引）→ 归档 spec `community` R4 的"下期无需 ALTER"承诺由本 change 的 MODIFIED R4 更正；`specs/home` R5 详情响应 +`commentCount`/`upCount`/`downCount`（`replyCount` 保持 V6 静态种子值，热帖榜排序零变化）。**本期后端 only**，前端 `posts/[id]` 与 BFF 接线不在范围内

> `add-todo-list` 仍为**提案态**（未获批准）。R 号位现状：auth 的 R10 已随 `add-auth-pages` 归档占用、
> R11·R12 已随 `add-account-security` 归档占用；`api-contract` 是**新能力**、自带 R1–R4，
> 已随其 change 归档落地，不与其他 change 撞号；`community` 同为**新能力**、自带 R1–R5，
> 已随 `add-community-placeholder` 归档落地（号位与该能力内已有条款无关，跨能力不撞号）。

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

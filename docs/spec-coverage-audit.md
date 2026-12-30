# Spec ↔ Code 全量覆盖审计（2026-12-29 全量重审 · 2026-12-30 随 articles R9/R10 与 harden-backend-for-public-launch 全量合入扩至 13 能力 868 条）

> 对照 `openspec/specs/*/spec.md` 逐条核对 `backend/`、`frontend/` 实现；路径缩写见文末，行号均为 **2026-12-30 现行号**
> （2026-12-30 先因 `add-summary-and-inline-writing-hints` 改动 9 个被引用文件重取 **48 处**锚点，
> 再因 `harden-backend-for-public-launch` 改动 31 个被引用主源码/测试文件按 difflib 行映射机械平移 **184 处**锚点，
> 同日恢复 tasks 1.2 又再平移 **100 处**锚点；两轮平移前后所指首行内容逐字相同、0 语义漂移；
> 范围与复校见文末「与上一版的差异与锚点勘误」最后几条）。
> **统计：868 条 ／✅ 868 ／❌ 0（清单 §1–§13）**——2026-12-29 全量重审时的 4 条 ❌ 已于同日由 `close-audit-gaps-2026-12-29` 全部闭环（见下节）；2026-12-30 由 `add-summary-and-inline-writing-hints` 合入 articles R9/R10 后 801→811，再由 `harden-backend-for-public-launch` 合入 6 份既有能力 delta 与新建 `security-hardening` R1–R8（R2/R3 原随 tasks 1.2 暂缓，同日「继续」后恢复并全量合入）⇒ 811 → **868**（§2 +2、§4 +6、§5 +2、§7 +1、§12 +4、新增 §13 42 条；§9 仅改口径不增条）。868 与清单十三项的 spec 机械计数逐能力相等：显式 `- **WHEN**`/`- **THEN**` 行 **714**
> （WHEN 354 + THEN 360，含 §13 的 21+21）＋ 散文式 `- **Sx.y**` 条目 **134**（`guides` 56／`home` 30／`qa` 48）
> ＋ `guides` 复合条目展开 **20**（R6 校验矩阵 17 个表行、R8 全局防线 2 个 bullet、R5 列表端点 1 个 bullet）。
> 另有 10 条 `AND` 补充行（全在 `todo` 节）不计入条数，故清单共 878 行。
> **口径限定（仍留另案）**：`openspec/specs/` 下现有 **14** 个能力；第 14 个 `quality-gates`（**8** 条，2026-12-29 由 `add-jacoco-coverage-gate` 新建）仍**不在本清单里**——本清单"逐能力相等"只覆盖 §1–§13，`specs/` 的全量机械计数实为 **876** 条。给一个描述"门什么时候红"的非产品能力定取证方式（断言对象是 `scripts/check.sh` 与 `pom.xml` 而非端点/页面）需另定口径。
> 与上一版（`91f9cd3`，2026-12-27：10 能力 666 条，✅666／❌0）的差额 **+135** 全部来自新增规格，不是重算口径变了：
> 补入当时未入册的 `users`（22 条）与 `search`（42 条）；覆盖此后合入的 `articles` R9（+18）、
> `qa` R9/R10 与 R3 改写（+14）、`guides` R7/R12/R13/R14（+39）。其余条目全部重开锚点复验：旧版 23 处锚点失效或
> 行号位移已就地更正（15 处机械校验判失效 + 8 处行号位移），本轮草稿另写坏 2 处、由同一把机械尺抓回
> （详见文末「与上一版的差异与锚点勘误」）。
> **判定**：✅ = 代码实现存在且满足该条（可附测试锚点；实现存在但无专门自动化测试仍计 ✅，备注「无单测」）；
> ❌ = 实现缺失、只做文档/注释声称、或与规格相互矛盾（含字面量与规格不符）。
> **本轮两条括注口径**：「无 DOM 单测」——`frontend/vitest.config.ts` 为 node 环境、无 jsdom，
> 组件渲染层只能以 `src/lib/*.ts` 纯函数 + 测试内源码断言取证；「凭据面待执行」——本机
> `AI_CHAT_*`/`AI_EMBED_*`/`AI_MODERATION_*` 实测各 **0** 枚（恒未配置），按代码面判定，不把外部供应商效果当作已验收。
> **取证口径**：清单 §1–§13 内 **2387 处锚点（展开 4124 个行号区间）**全部机械校验
> （路径存在 + 末行号 ≤ 文件行数）⇒ **0 缺文件、0 越界**；尺子只计「反引号内含 `B/`｜`BT/`｜`F/`｜`FT/`
> 或仓库相对路径（含 `/`）+ `:行号[区间]`，逗号续行的 `:NN,MM` 逐段计」的锚点；不含 `` `:NN` `` 短形式与节内注记示例。
> 该数值为 2026-12-30 合入后以 Python 复测；此前文中的 1779／2191 等读数属旧统计范围，条数与 ✅／❌ 判定不受影响。
> 统一门 `sh scripts/check.sh` → **`RESULT: PASS`**（2026-12-30 归档前复跑；后端 surefire 693 tests /
> 0 failures / 0 errors / 6 skipped + jacoco 覆盖率门过，前端 `tsc --noEmit` 与 vitest 均过）。

## 本轮 4 条 ❌ 的闭环记录（`close-audit-gaps-2026-12-29`，2026-12-29）

| # | 能力 | 条目 | 修法与证据 |
|---|---|---|---|
| 1 | `articles` | R9 S9.6 THEN | **改代码向规格对齐**：`B/qa/AssistService.java:78` 改传 `"u:" + userId`（原传裸 `sub`，与 `openspec/specs/articles/spec.md:313` 及 `B/config/RateLimitConfig.java:74` 注释矛盾）；RED→GREEN 用例 `BT/qa/AssistContractTest.java:429-446`。阈值/响应/`Retry-After` 均未动 ⇒ 用户可观测行为不变 |
| 2 | `guides` | R7 S7.3 | **补齐发射面**：`B/guides/index/IndexConsumer.java:148-151` 的死信 `log.error` 追加 `traceId={}`（取 `MDC.get("traceId")`）；用例 `BT/guides/index/IndexPipelineTest.java:373-399` 挂 logback ListAppender 断言 ERROR 行含 UUIDv7 形状 traceId（RED→GREEN）。未采纳"给 `application.yml` 加 `logging.pattern`"——那会改所有日志行的形状，且控制台渲染是 Spring Boot 自身契约、CI 里断不到 |
| 3 | `search` | R2 S2.2 THEN | **改规格算例**：`openspec/specs/search/spec.md:46-47` 改「仅命中 1 个二元组 ⇒ `keywordScore = 1/3 < 0.5`」（原「命中 2 个 ⇒ 2/3 < 0.5」不成立，2/3≈0.667 ≥ `KEYWORD_MIN`）；实现与测试零改动——留着原例会把下一个实现者引向"提高门槛"的错误修法 |
| 4 | `users` | R4 S4.3 THEN | **改规格按事实分派**：`openspec/specs/users/spec.md:83` 改「空昵称得 `form.err.required`、301 码点简介与 `http://` 头像 URL 各得 `form.err.field`」，与同 Requirement 正文「专用键优先」一致（`polish-profile-page-ux` 2.3 的既定行为）；`F/lib/userModule.ts:163` 与 `FT/user-module.test.ts:59` 零改动 |

> 四条的取证位置见对应节（§4 R9 S9.6、§7 R7 S7.3、§12 R2 S2.2、§11 R4 S4.3）。第 3、4 条以 > `## MODIFIED Requirements` 整块 delta 提案（`openspec/changes/archive/2026-12-29-close-audit-gaps-2026-12-29/`），> 并已就地合入 `openspec/specs/{search,users}/spec.md`；第 1、2 条 spec 零改动，是实现向规格对齐。
## 原 5 条 ❌ 的闭合记录（`close-spec-coverage-gaps`，2026-12-27）

| # | Capability | 条目 | 修复与证据 |
|---|---|---|---|
| 1 | `api-contract` | R6 S6.2 WHEN | `openspec/changes/templates/proposal.md` 加封套化必填提示；`scripts/check.sh` 第 3 节可执行闸门 + 合成正反提案验证，`specs/api-contract` R6 S6.2 登记门禁 |
| 2 | `api-contract` | R6 S6.2 THEN | 同上：提案未列 `specs/<capability>` + Scenario 编号并含对应整块 delta 时 `[FAIL]` 驳回 |
| 3 | `articles` | R3 S3.4 THEN | `B/post/ArticleCommentService.java` 加父评论存在性/形状门 → 404 `COMMENT_NOT_FOUND`；`BT/post/ArticleCommentTest.java` 红→绿，软删父体回复仍 200 |
| 4 | `qa` | R5 S5.2 | `B/qa/ChatImageService.java` 过期孤儿整行删除、被引用过期行清空 `body`+`visionDescription`；`BT/qa/ChatImageTest.java` 红→绿；`specs/qa` R5 S5.2 同口径修订 |
| 5 | `spots` | R8 S8.3 THEN | `B/spotengagement/AttractionEngagementService.java` 校验 `parentId` 所属景点 → 跨景点/不存在/非法形状 404 `COMMENT_NOT_FOUND`；`BT/spotengagement/AttractionCommentTest.java` 红→绿 |

> **2026-12-29 复验**：五处修复全部仍在位，现行锚点为 §1 R6 S6.2（`scripts/check.sh:45-61`、
> `openspec/changes/templates/proposal.md:22-24`）、§4 R3 S3.4（`B/post/ArticleCommentService.java:80,94-96`
> ＋`BT/post/ArticleCommentTest.java:232-266,291-299`）、§9 R5 S5.2（`B/qa/ChatImageService.java:107-122`）、
> §10 R8 S8.3（`B/spotengagement/AttractionEngagementService.java:44-53` 及回复面门）。

## 架构文档 §6「支撑件」对账记录（2026-12-30，纯登记）

> 来源是外部产品架构文档 §6（P0 横切支撑件：§6.1 账户与档案、§6.2 场景卡），**不是** `openspec/specs/` 下的规格文件。
> 本节只把 §6 的每条 In Scope 承诺指到本文档既有 ✅ 条目或直接锚点，并登记口径差异与 Out-of-Scope 的**缺席取证**。
> 结论：§6 未提出任何本仓缺失的能力 ⇒ **不改统计**（新增条目 0、判定变更 0，仍为 801 条 ／✅ 801 ／❌ 0），
> 也不据它改 spec 正文。锚点全部复用本文档已机械校验过的现行行号；本段自身 **32 处锚点**（24 处 `B/`｜`F/`
> 前缀锚点 + 8 处全路径文件锚点）已按文末「复核方法」第 3 步复校 ⇒ **0 缺文件、0 越界**；因不属 §1–§12 清单，
> 不计入头部的 1734／2146。

### §6.1 账户与档案（In Scope 三项全部在册）

| §6.1 承诺 | 本仓落点 |
|---|---|
| 邮箱注册／登录（JWT） | §3 `auth` R1 S1.1（`B/auth/AuthService.java:67-96`、`B/auth/EmailNormalizer.java:20-23`）、R2 S2.4 登录失败限流（`B/auth/AuthService.java:104-107,116,121,130`） |
| Trip 档案四字段（城市／入境日期／证件类型／支付配置状态） | §3 `auth` R6 S6.2（`B/profile/TripProfileController.java:42-65`、`B/profile/TripProfileService.java:94-107`）；表 `backend/src/main/resources/db/migration/V2__trip_profiles.sql:4-14`——恰四列 + PK `userId` 1:1 `users` |
| AI 会话历史列表 | §9 `qa` R2 S2.4 sessions／messages 游标分页 20／页（`B/qa/ChatHistoryService.java:29,44-103,127-145`、`B/qa/ChatController.java:49-64`） |
| 依赖关系：AI 助手与会话强依赖账号；首页与攻略游客可匿名 | 匿名可读面＝§7 `guides` R8「公开读匿名放行」＋§8 `home` R1 S1.4 匿名按 IP 限流（`B/home/HomeService.java:56-62`）；需登录面统一 401 `AUTH_REQUIRED`＝§3 `auth` R5 S5.2（`B/config/SecurityConfig.java:145-149`） |

**Out-of-Scope 缺席取证**：`oauth`／`phone`／`subscription` 三词在 `backend/src/main/java` 与
`backend/src/main/resources/db` 全库大小写不敏感 grep 命中 **0** ⇒ 确无手机号登录、第三方 OAuth、订阅与额度扣费；
会话侧只有 `refresh_tokens` 一族族级吊销（`backend/src/main/resources/db/migration/V1__auth.sql:13-26`），无按设备维度的会话治理。

**口径差异（登记不改判定）**：① §6 实体写 snake_case（`password_hash`、`city_code`），本仓 DDL 全库统一 camelCase
——上面两个建表锚点里即 `passwordHash`（`backend/src/main/resources/db/migration/V1__auth.sql:3-11`）与
`cityCode`／`entryDate`／`docType`／`paymentSetupStatus`；② `users` 是 §6 列集的**超集**——
`backend/src/main/resources/db/migration/V11__email_verification.sql:19` 加 `emailVerifiedAt`、
`backend/src/main/resources/db/migration/V25__user_module.sql:5-18` 加 `nickname`／`bio`／`avatarUrl`
（见 §11 `users` R1 S1.1），且**无 `role` 列**：admin 权限不落用户表字段，由 §7 `guides` R5 S5.1 的 operator 门
（`B/config/AdminGateInterceptor.java:37-48`）判定。

### §6.2 场景卡（In Scope 五项全部在册）

| §6.2 承诺 | 本仓落点 |
|---|---|
| `scene_cards` 建表（八列） | `backend/src/main/resources/db/migration/V3__content.sql:81-96`——§6 八列齐全且为超集（多 `publishedAt`／`createdAt`／`updatedAt`），`lastVerifiedAt`＋`sourceLinks` JSON 即 §6 定义的「核验时点＋来源链接」 |
| admin CRUD | 端点面 `B/guides/AdminContentController.java:137-165`（list／create／detail／PATCH／publish／offline 六个）；状态机三资源共用含 card（`B/guides/AdminContentService.java:480-511`）、发布闸门三项（`B/guides/AdminContentService.java:359-374`）、published 态热修＋同事务 outbox 重索引（`B/guides/AdminContentService.java:273-314,104-161`）——登记于 §7 `guides` R5 S5.1／S5.4／S5.5／S5.7 |
| 种子 20–30 张 | `backend/src/main/resources/db/seed/V4__seed_content.sql:100-101`：**22 张全 `published`**，其中 `hospital-registration-foreigners` 故意 stale（`:116`）。诚实边界：「AI 初稿＋人工核验」是生产流程、不落库，仓库只能证张数与状态 |
| 接入 AI 助手向量语料 | 种子以 PENDING 积压入队：`backend/src/main/resources/db/seed/V4__seed_content.sql:166-167`（`'card'` UPSERT 入 `index_outbox`）；citations 次级回落 card ≤3 见 §9 `qa` R4 S4.1（`B/qa/CitationComposer.java:22-38`、`B/qa/AskService.java:590`）；关键词腿 `B/search/SearchService.java:125`（`case "card"`，见 §12 `search`） |
| 场景标签页 `/cards/{slug}` | 公开读面 §7 `guides` R3 S3.1 场景卡七键仅 published、未发布与不存在 404 `CARD_NOT_FOUND` 字节一致（`B/guides/GuidesService.java:428-450,463-465`）；页面 `F/app/cards/[slug]/page.tsx:42`；首页 tile 入口 §8 `home` R6 S6.2 |

**Out-of-Scope 缺席取证**：① **卡内多语言版本**——上面那段建表里只有 `title`／`bodyMd` 单份英文正文，
全表无语言／locale 列；② **卡过期自动下架**——全仓 `@Scheduled` 仅两处（`B/guides/index/IndexConsumer.java:58`、
`B/qa/ChatImageService.java:107`），`scene_cards` 的 `offline` 写者仅 admin 状态机一处
（`B/guides/AdminContentService.java:508`）⇒ 无任何定时下架任务；§6 括注的「仅提示条」由服务端 stale 布尔
（§7 `guides` R2 S2.4：`B/guides/GuidesService.java:455-457`）＋前端提示条（`F/app/cards/[slug]/page.tsx:42`）承担；
③ **UGC 投稿卡**——`scene_cards` 写者只有 admin 面与种子，无用户投稿端点。

---

## 1 `api-contract`（32 条：✅ 32 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 以 OpenAPI 3 暴露接口面
- ✅ R1 S1.1 WHEN 无凭据请求 `GET /v3/api-docs` | `B/config/SecurityConfig.java:61-62`；`B/config/OpenApiConfig.java:83-98`；`BT/contract/OpenApiContractTest.java:39-44`
- ✅ R1 S1.1 THEN 200 JSON，paths 覆盖各能力端点且带请求/响应 schema；yaml 与 swagger-ui 同源（快照实测 80 paths / 107 ops）| `BT/contract/OpenApiContractTest.java:56-62,66-70,46-51`；`backend/src/test/resources/openapi/contract.snapshot.json`
- ✅ R1 S1.2 WHEN 新增 controller 端点不改任何文档配置 | `B/config/OpenApiConfig.java:34-36,102-123`
- ✅ R1 S1.2 THEN paths 自动出现该端点，不存在第二份清单 | `B/config/OpenApiConfig.java:109-120`；`BT/contract/OpenApiContractSnapshotTest.java:49-54,135-151`

### R2 如实描述凭据、写门与流式形状
- ✅ R2 S2.1 WHEN 按文档声明头构造 POST `/api/v1/auth/login` | `B/config/OpenApiConfig.java:247-259`；`B/config/CredentialPolicyFilter.java:50-54`
- ✅ R2 S2.1 THEN 过写门进业务；去头重放则 403 BFF_CLIENT_REQUIRED（dev 默认关该门已如实写进声明）| `BT/contract/OpenApiContractTest.java:105-123`；`B/config/OpenApiConfig.java:256-257`；`BT/contract/OpenApiDisabledTest.java:43-52`
- ✅ R2 S2.2 WHEN 检查 `components.securitySchemes` | `B/config/OpenApiConfig.java:60,92-97`
- ✅ R2 S2.2 THEN 仅 bearer，无 cookie/apiKey；Cookie 无 Authorization 仍 401 | `BT/contract/OpenApiContractTest.java:82-91`；`B/config/CredentialPolicyFilter.java:45-48`；`BT/contract/OpenApiContractTest.java:74-78`
- ✅ R2 S2.3 WHEN 查看 `paths["/api/v1/ask"].post.responses` | `B/qa/AskController.java:29-36`；`B/config/OpenApiConfig.java:267-278`
- ✅ R2 S2.3 THEN 200 content 仅 `text/event-stream` 且指向 specs/qa；错误分支挂统一封套 | `BT/contract/OpenApiContractTest.java:127-145,149-161`

### R3 快照测试守住整体漂移
- ✅ R3 S3.1 WHEN 增删端点/状态码或改凭据、写门、封套引用未更新快照 | `BT/contract/OpenApiContractSnapshotTest.java:49-75,135-151`
- ✅ R3 S3.1 THEN 报新增/消失/变化差集并失败，check.sh 后端段连带 FAIL | `BT/contract/OpenApiContractSnapshotTest.java:68-74`；`scripts/check.sh:66-72`
- ✅ R3 S3.2 WHEN 不同端口 / 不同 `info.version` 下跑契约测试 | `BT/contract/OpenApiContractSnapshotTest.java:79-86`；`backend/src/main/resources/application.yml:114-121`
- ✅ R3 S3.2 THEN 规范化丢弃 `servers` 与 `info.version`，仍绿 | `BT/contract/OpenApiContractSnapshotTest.java:91-104`
- ✅ R3 S3.3 WHEN 响应多放一个字段而未更新键集断言 | `BT/contract/ResponseShapeWhitelistTest.java:124-126,128-145`
- ✅ R3 S3.3 THEN `containsExactly` 精确键集测试失败；快照对此不报红（Map 导出自由对象）| `BT/contract/ResponseShapeWhitelistTest.java:136-143`；`B/config/OpenApiConfig.java:297-300,325-327`

### R4 一键关闭且不透露存在
- ✅ R4 S4.1 WHEN `SPRINGDOC_ENABLED=false` 请求三条文档路径 | `backend/src/main/resources/application.yml:58-66`；`BT/contract/OpenApiDisabledTest.java:22,29-33`；登记 `.env.example:14-16`、`harness/env.md:26`
- ✅ R4 S4.1 THEN 三者 404（非 401/403），health 200、受保护端点仍 401 | `BT/contract/OpenApiDisabledTest.java:30-38`
- ✅ R4 S4.2 WHEN 关文档后按 R2 形状调用登录面写端点 | `BT/contract/OpenApiDisabledTest.java:22,41-52`（该用例以 register 落点，与 login 同走 `CredentialPolicyFilter` 写门）
- ✅ R4 S4.2 THEN 带 `x-bff-client: 1` 正常进业务，不带仍 403 BFF_CLIENT_REQUIRED | `B/config/CredentialPolicyFilter.java:50-54`；`BT/contract/OpenApiDisabledTest.java:44-51`

### R5 状态码申报与运行时一致
- ✅ R5 S5.1 WHEN 校验带 `@ResponseStatus`/显式 `@ApiResponse` 的 operation | `B/auth/AuthController.java:80-82,132-133`；`B/post/PostController.java:69-74,86-89`
- ✅ R5 S5.1 THEN 申报 2xx 覆盖运行时全部 2xx；204 不含 content；快照 201×16、204×19（非 0）| `BT/contract/OpenApiContractTest.java:168-181,184-197`
- ✅ R5 S5.2 WHEN 查看条件 201 端点（收藏 toggle 与 waitlist）| `B/community/FavoriteController.java:42-53`；`B/post/ArticleFavoriteController.java:40-49`；`B/community/WaitlistController.java:47-55`
- ✅ R5 S5.2 THEN 三处 responses 同时含 `200` 与 `201` 两键（由首发+重放真实调用取得）| `BT/contract/OpenApiContractTest.java:218-254`
- ✅ R5 S5.3 WHEN 查看 `POST /api/v1/auth/register` 的 responses | `B/auth/AuthController.java:80-82`；`B/config/OpenApiConfig.java:343-361`
- ✅ R5 S5.3 THEN 含 `409` 且 `$ref` 指向 `ApiError`，申报不改变运行时行为 | `BT/contract/OpenApiContractTest.java:261-274`
- ✅ R5 S5.4 WHEN 给 handler 加 `@ResponseStatus(NO_CONTENT/CREATED)` | `B/auth/AuthController.java:82,91,133,151`；`B/post/PostController.java:70,74,86,89`
- ✅ R5 S5.4 THEN 实际状态码与响应体不变，既有断言无需改动（无逐字节前后对比单测）| `BT/contract/OpenApiContractTest.java:182-211`

### R6 成功体按能力各自成文
- ✅ R6 S6.1 WHEN 以 login 成功体为例核对契约 | `B/auth/AuthController.java:94-99,279-293`
- ✅ R6 S6.1 THEN 与 `specs/auth` S2.1 形状一致即合规，无全站封套判红条款 | `BT/contract/ResponseShapeWhitelistTest.java:128-145`；`openspec/changes/README.md:169-173`
- ✅ R6 S6.2 WHEN 有人提出把成功体包成统一封套 | `scripts/check.sh:45-61`；`openspec/changes/templates/proposal.md:22-24`
- ✅ R6 S6.2 THEN 未先列 `specs/<capability>` + Scenario 编号并含整块 delta 即 `[FAIL]` 驳回 | `scripts/check.sh:46-60`

> 复核 COUNT：条=32 ✅=32 ❌=0

---

## 2 `bff-credentials`（40 条：✅ 40 / ❌ 0，显式 WHEN/THEN 逐行）

> spec 无 R#/S# 编号，下文序号按 Requirement/Scenario 出现顺序（与旧审计编号一致）；Scenario 内的 `**AND**` 行并入其 THEN 一并取证，不单独计数（故 19 WHEN + 19 THEN = 38）。

### R1 浏览器 JS 全程不可见 token
- ✅ R1 S1 WHEN 登录成功（上游返回双 token）| `F/server/bff.ts:300-313`；`F/app/api/bff/auth/login/route.ts:6-8`
- ✅ R1 S1 THEN 响应体无双 token，Set-Cookie 恰两条且属性逐项匹配（含生产加 Secure）| `F/server/bff.ts:38-42`；`F/lib/cookies.ts:11-21`；`F/server/backend.ts:9`；`FT/bff.test.ts:44-71`
- ✅ R1 S2 WHEN 上游 401 `INVALID_CREDENTIALS` | `F/server/bff.ts:322-327`
- ✅ R1 S2 THEN 封套原样透传且零 Set-Cookie | `F/server/bff.ts:297,299,322-327`；`FT/bff.test.ts:73-83`
- ✅ R1 S3 WHEN 双令牌嵌在下一层而 BFF 未同步改动 | `F/server/bff.ts:61-82,84-93,300-302`
- ✅ R1 S3 THEN 双 Cookie 照常落位，透出体任意深度不含双令牌键（非字符串值也照删）| `F/server/bff.ts:72-81,310-313`；`FT/bff.test.ts:456-464,467-486`
- ✅ R1 S4 WHEN 2xx 只摘到一枚令牌，或体非 JSON 对象／递归越限 | `F/server/bff.ts:51-52,300-302,305,309-320`
- ✅ R1 S4 THEN 502 `UPSTREAM_SHAPE_MISMATCH`、不透体、无签发 Cookie 且既有双 Cookie 清为 Max-Age=0 | `F/server/bff.ts:107-115,305,308,320`；`FT/bff.test.ts:487-501,514-522`
- ✅ R1 S5 WHEN `EMAIL_VERIFICATION_REQUIRED=true`，register 201 且双 token 键整个缺席 | `F/server/bff.ts:315-318`
- ✅ R1 S5 THEN 201 与体原样透传、零 Set-Cookie、不返回 502 | `FT/bff.test.ts:503-512`

### R2 BFF 到后端只走 Header 凭据
- ✅ R2 S1 WHEN BFF 转发携带浏览器 Cookie 的登录请求 | `F/server/bff.ts:219-239`
- ✅ R2 S1 THEN 上游请求含 `x-bff-client: 1` 且无 `cookie` 头 | `F/server/bff.ts:220,223,230-238`；`FT/bff.test.ts:44-56`

### R3 at 失效静默刷新（单飞）
- ✅ R3 S1 WHEN 上游对 at 返回 401 且持有 rt | `F/server/bff.ts:130-157,252-264`
- ✅ R3 S1 THEN refresh 恰 1 次 + 重放 1 次，客户端得重放结果与新双 Cookie | `FT/bff.test.ts:133-146,148-157`
- ✅ R3 S2 WHEN 上游对 refresh 返回 401 `REFRESH_REUSED` | `F/server/bff.ts:141-144,257-258`
- ✅ R3 S2 THEN 透传 `REFRESH_REUSED` 且双 Cookie 清为 Max-Age=0 | `FT/bff.test.ts:159-174`
- ✅ R3 S3 WHEN refresh 返回 200 但只摘一枚／体非 JSON 对象／递归越限 | `F/server/bff.ts:49-52,145-152`
- ✅ R3 S3 THEN 502 `UPSTREAM_SHAPE_MISMATCH` 而非 401、清双 Cookie、AND 静默刷新路径不重放；且登录态文案不被引导成「请重新登录」（`UPSTREAM_SHAPE_MISMATCH` 未登记文案→回落 generic）| `F/server/bff.ts:107-115,145-152`；`F/lib/session.ts:24-26`；`F/lib/copy/en.ts:30-34`；`FT/bff.test.ts:524-543`；`FT/account.test.ts:24-26`
- ✅ R3 S4 WHEN refresh 返回 200 且双令牌齐全但嵌在下一层 | `F/server/bff.ts:84-93,147-151`
- ✅ R3 S4 THEN 不算错位：照常轮换双 Cookie 并重放（用新 at），AND 与 tokenIssue 同一份实现 | `F/server/bff.ts:148,261-262`；`FT/bff.test.ts:545-563`

### R4 BFF 写门
- ✅ R4 S1 WHEN `POST /api/bff/auth/login` 未带 `x-bff-client` | `F/server/bff.ts:172-177`
- ✅ R4 S1 THEN 403 `BFF_CLIENT_REQUIRED` 且上游零调用 | `FT/bff.test.ts:86-95`
- ✅ R4 S2 WHEN 前端发起无 body 的 POST（logout 正是这形状）| `F/lib/api.ts:43-49`；`F/components/AccountWidget.tsx:55-57`
- ✅ R4 S2 THEN 按方法恒带头并过门清双 Cookie；失败时挂件回读会话（AND WT-AUTH-08 反例已按方法判定消除）| `F/lib/api.ts:43-49,53-61`；`F/components/AccountWidget.tsx:57-63`；`FT/api.test.ts:37-42`；`FT/bff.test.ts:222-231`（挂件回读分支无 DOM 单测）

### R5 错误语义透传
- ✅ R5 S1 WHEN 上游返回 429 且带 `Retry-After: 30` | `F/server/bff.ts:159-168,295-296`
- ✅ R5 S1 THEN 客户端收到 429 + `Retry-After` + 原封套 | `F/server/bff.ts:328`；`FT/bff.test.ts:105-121`

### R6 SSE 透传不缓冲
- ✅ R6 S1 WHEN 上游按 chunk 依次发 meta 与 delta 帧 | `F/server/bff.ts:210-217,284-292`
- ✅ R6 S1 THEN 同源同序两帧，头含 `no-transform` 与 `x-accel-buffering: no` | `F/server/bff.ts:287-288,291`；`FT/bff.test.ts:195-220`

### R7 logout 无条件终结会话
- ✅ R7 S1 WHEN 携死 at + 活 rt 调用 logout | `F/server/bff.ts:252-255`
- ✅ R7 S1 THEN 上游收到 `Bearer rt` 调用，客户端得 204 与双清 Cookie | `B/auth/AuthController.java:133-153`；`F/server/bff.ts:266-273`；`FT/bff.test.ts:222-231`（仅覆盖正常登出，无死 at+活 rt 专门单测）

### R8 后端拒收 Cookie 形态凭据
- ✅ R8 S1 WHEN `GET /api/v1/health` 携带任意 Cookie 头 | `B/config/CredentialPolicyFilter.java:37-48`；`B/config/SecurityConfig.java:160-167`
- ✅ R8 S1 THEN 401 且 body 为 `AUTH_REQUIRED` 封套（permitAll 端点亦不豁免）| `BT/config/CredentialPolicyFilterTest.java:20-25,34-39`

### R9 后端 x-bff-client 校验开关
- ✅ R9 S1 WHEN `REQUIRE_BFF_CLIENT=true` 且 POST 无 `x-bff-client` 头 | `B/config/CredentialPolicyFilter.java:50-54`；`backend/src/main/resources/application.yml:72`
- ✅ R9 S1 THEN 403 `BFF_CLIENT_REQUIRED`（安全方法不受影响，Cookie 规则优先）| `BT/config/CredentialPolicyWriteGateTest.java:14-18,29-38`
- ✅ R9 S2 WHEN 开关开启且写请求经 BFF 转发 | `F/server/bff.ts:223`
- ✅ R9 S2 THEN 携带该头过门，落入正常认证判定 | `BT/config/CredentialPolicyWriteGateTest.java:21-26`
- ✅ R9 S3 WHEN 以 `prod` profile 启动且未显式设置 `REQUIRE_BFF_CLIENT` | `backend/src/main/resources/application-prod.yml:32`；`BT/config/ProdConfigGuardTest.java:187-194`
- ✅ R9 S3 THEN 写门默认生效（裸写 403 BFF_CLIENT_REQUIRED），不依赖"别忘了设环境变量" | `B/config/CredentialPolicyFilter.java:49-54`；`backend/src/main/resources/application-prod.yml:32`

### R10 CORS 默认关闭
- ✅ R10 S1 WHEN 未设 `CORS_ALLOWED_ORIGIN` 时发起跨源预检 | `B/config/SecurityConfig.java:118-131`；`backend/src/main/resources/application.yml:70`
- ✅ R10 S1 THEN 响应不含 `Access-Control-Allow-*`（且开启时也不开 credentials）| `B/config/SecurityConfig.java:125-130,166-175`（无跨源预检头单测）

> 复核 COUNT：条=40 ✅=40 ❌=0

---

## 3 `auth`（126 条：✅ 126 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 注册 `POST /api/v1/auth/register`
- ✅ R1 S1.1 WHEN 提交未注册 email + 合规 password | `B/auth/AuthService.java:73-102`；`B/auth/EmailNormalizer.java:20-23`；`BT/auth/AuthRegisterTest.java:20`
- ✅ R1 S1.1 THEN 201 `{user,accessToken,refreshToken}`，响应体无 passwordHash | `B/auth/AuthController.java:89-91,279-293`
- ✅ R1 S1.2 WHEN 规范化后 email 已存在（含大小写/首尾空白差异）| `B/auth/EmailNormalizer.java:20-23`；`BT/auth/AuthRegisterTest.java:42`
- ✅ R1 S1.2 THEN 409 `EMAIL_TAKEN` + `fieldErrors[{field:"email"}]` | `B/auth/AuthService.java:300-303`
- ✅ R1 S1.3 WHEN 格式不匹配 `^[^\s@]+@[^\s@]+\.[^\s@]+$` 或长度 >254 | `B/auth/EmailNormalizer.java:14,26-28`；`BT/auth/AuthRegisterTest.java:53`
- ✅ R1 S1.3 THEN 400 `VALIDATION_FAILED`（field=email）| `B/auth/AuthService.java:254-263,276-279`
- ✅ R1 S1.4 WHEN 长度 <8 或 >72 个 Unicode 码点 | `B/auth/AuthService.java:285-293`；`BT/auth/AuthRegisterTest.java:67`
- ✅ R1 S1.4 THEN 400（field=password）；不强制复杂度、明文永不入日志 | `B/auth/AuthService.java:268,276-279`；`B/common/LogRedactor.java:27-33`
- ✅ R1 S1.5 WHEN body 含 `userId`/`role` 等未登记字段 | `B/auth/AuthController.java:43,252-256`；`BT/auth/AuthRegisterTest.java:81`
- ✅ R1 S1.5 THEN 400 `UNKNOWN_FIELD`（全局契约，越权注入由设计拒绝）| `B/auth/AuthController.java:255`
- ✅ R1 S1.6 WHEN 同 IP 注册 >10 次/小时 | `B/auth/AuthController.java:84-87,300-302`；`BT/auth/AuthRegisterTest.java:97`
- ✅ R1 S1.6 THEN 429 `RATE_LIMITED` + `Retry-After`；垃圾体同 429（判定序前置）| `B/auth/AuthController.java:84-88`；`B/common/GlobalExceptionHandler.java:54-59`

### R2 登录 `POST /api/v1/auth/login`
- ✅ R2 S2.1 THEN 200 `{user,accessToken,refreshToken}` | `B/auth/AuthController.java:94-100,279-293`；`BT/auth/AuthLoginTest.java:31`
- ✅ R2 S2.2 WHEN email 不存在 或 password 错误 | `B/auth/AuthService.java:131-142`；`BT/auth/AuthLoginTest.java:49`
- ✅ R2 S2.2 THEN 两个 401 `INVALID_CREDENTIALS` 字节一致；dummy Argon2 抹平时间 | `B/auth/AuthService.java:115,117,122,286-289`；`B/auth/PasswordHasher.java:30-41`
- ✅ R2 S2.3 WHEN `Alice@X.com` 以注册时 `alice@x.com` 的密码登录 | `B/auth/EmailNormalizer.java:20-23`；`BT/auth/AuthLoginTest.java:62`
- ✅ R2 S2.3 THEN 登录成功（规范化匹配）| `B/auth/AuthService.java:103,109`
- ✅ R2 S2.4 WHEN 同一 email 累计 5 次失败/15min | `B/auth/AuthService.java:104-107,116,121,130`；`BT/auth/AuthLoginTest.java:71`
- ✅ R2 S2.4 THEN 其后该 email 一律 429 + `Retry-After`；一次成功登录清零计数 | `B/auth/AuthService.java:104-107,130`
- ✅ R2 S2.5 THEN 限流判定先于凭据校验（429 不泄露"密码其实对了"）| `B/auth/AuthService.java:104-107 先于 114-123`；`BT/auth/AuthLoginTest.java:94`
- ✅ R2 S2.6 WHEN 已持有效会话再次登录成功 | `BT/auth/AuthLoginTest.java:106`
- ✅ R2 S2.6 THEN 产生新 refresh 族，旧族不受影响（多设备并行）| `B/auth/AuthService.java:261-271`

### R3 刷新 `POST /api/v1/auth/refresh`
- ✅ R3 S3.1 THEN 200 新双 token；旧 jti 立即 revoked，新 refresh 同 familyId 续族 | `B/auth/AuthController.java:108-127`；`B/auth/AuthService.java:163-178`；`BT/auth/AuthRefreshTest.java:35`
- ✅ R3 S3.2 WHEN 携带已使用/已吊销的 jti | `B/auth/AuthService.java:164-171`；`BT/auth/AuthRefreshTest.java:53`
- ✅ R3 S3.2 THEN 401 `REFRESH_REUSED`，该 family 全部未过期 refresh 吊销 | `B/auth/AuthService.java:166-171`
- ✅ R3 S3.3 WHEN accessToken 打 refresh 端点 | `B/auth/AuthController.java:116`；`BT/auth/AuthRefreshTest.java:68`
- ✅ R3 S3.3 THEN 401 `TOKEN_INVALID`（typ 校验）| `B/auth/JwtService.java:109-111`；`B/auth/AuthController.java:117-119`
- ✅ R3 S3.4 WHEN refresh token 30d 自然到期 | `B/auth/JwtService.java:32,113-115`；`BT/auth/AuthRefreshTest.java:85`
- ✅ R3 S3.4 THEN 401 `TOKEN_INVALID`；客户端清态跳登录 | `B/auth/AuthController.java:117-119`；`F/server/bff.ts:111-113`
- ✅ R3 S3.5 WHEN 同一 rt 并发双发 | `BT/auth/AuthRefreshTest.java:101`
- ✅ R3 S3.5 THEN 恰一个 200、另一个走 S3.2（UPDATE…revokedAt IS NULL affected-rows 裁决）| `B/auth/AuthService.java:163-178`

### R4 登出 `POST /api/v1/auth/logout`
- ✅ R4 S4.1 THEN 204，且该用户全部 refresh 族吊销 | `B/auth/AuthController.java:133-153`；`B/auth/AuthService.java:181-183`；`BT/auth/AuthLogoutMeTest.java:38`
- ✅ R4 S4.2 WHEN 无凭据/凭据已失效 | `BT/auth/AuthLogoutMeTest.java:55`
- ✅ R4 S4.2 THEN 仍 204（no-op）；登出永不因"未登录"报错 | `B/auth/AuthController.java:152`

### R5 当前用户 `GET /api/v1/auth/me`
- ✅ R5 S5.1 THEN 200 `{id,email,createdAt}`（归属取自 JWT sub）| `B/auth/AuthController.java:156-164`；`BT/auth/AuthLogoutMeTest.java:65`
- ✅ R5 S5.2 WHEN 凭据缺失/过期/typ=refresh | `B/auth/JwtAuthFilter.java:48,91-93`；`BT/auth/AuthLogoutMeTest.java:80`
- ✅ R5 S5.2 THEN 401 `AUTH_REQUIRED`（不细分原因；统一触发 BFF 静默刷新）| `B/config/SecurityConfig.java:148-152`；`F/server/bff.ts:196-203`

### R6 Trip 档案 `GET|PATCH /api/v1/users/me/trip-profile`
- ✅ R6 S6.1 THEN 200 `{exists:false,…全 null}`，不用 404 | `B/profile/TripProfileService.java:48-61`；`BT/profile/TripProfileTest.java:34`
- ✅ R6 S6.2 WHEN 合法四字段 upsert 建档 | `B/profile/TripProfileController.java:42-65`；`BT/profile/TripProfileTest.java:51`
- ✅ R6 S6.2 THEN 200 全字段 + `updatedAt`；PUT → 405 | `B/profile/TripProfileService.java:94-107`；`B/common/GlobalExceptionHandler.java:69-73`
- ✅ R6 S6.3 WHEN PATCH 仅提交部分字段 | `B/profile/TripProfileController.java:67-77`；`BT/profile/TripProfileTest.java:73`
- ✅ R6 S6.3 THEN 其余保留原值（缺 key/显式 null 均不触碰）| `B/profile/TripProfileService.java:88-92`
- ✅ R6 S6.4 WHEN cityCode 不在 cities 表（DB 预检 + FK 兜底）| `B/profile/TripProfileService.java:112-119`；`BT/profile/TripProfileTest.java:92`
- ✅ R6 S6.4 THEN 400 `VALIDATION_FAILED` + `fieldErrors[{field:"cityCode",code:"CITY_UNKNOWN"}]` | `B/profile/TripProfileService.java:117,150-154`
- ✅ R6 S6.5 WHEN 非 `YYYY-MM-DD` 或越出 [今−90d, 今+365d]（UTC 闭区间）| `B/profile/TripProfileController.java:79-93`；`BT/profile/TripProfileTest.java:107`
- ✅ R6 S6.5 THEN 400（field=entryDate）| `B/profile/TripProfileService.java:120-124,150-154`
- ✅ R6 S6.6 WHEN docType/paymentSetupStatus 越出枚举白名单 | `B/profile/TripProfileService.java:37-38,126-130`；`BT/profile/TripProfileTest.java:124`
- ✅ R6 S6.6 THEN 400（各归其字段）| `B/profile/TripProfileService.java:127,130,150-154`
- ✅ R6 S6.7 WHEN body 出现 userId | `B/profile/TripProfileController.java:54-59`；`BT/profile/TripProfileTest.java:139`
- ✅ R6 S6.7 THEN 400 `UNKNOWN_FIELD`（跨用户改期由设计不可达）| `B/profile/TripProfileController.java:56`

### R7 全局防线
- ✅ R7 读写桶 WHEN 已认证读/写超桶（写 30/min、读 120/min）| `B/auth/JwtAuthFilter.java:53-59`；`BT/auth/R7AuthRateLimitTest.java:28,41`
- ✅ R7 读写桶 THEN 429 + `Retry-After` | `B/auth/JwtAuthFilter.java:105-110`
- ✅ R7 Cookie 凭据 WHEN 携带 Cookie 凭据而无 Authorization Header | `B/config/CredentialPolicyFilter.java:45-49`；`BT/config/CredentialPolicyFilterTest.java:20-23`
- ✅ R7 Cookie 凭据 THEN 401（统一错误封套）| `B/config/CredentialPolicyFilter.java:47,66-70`

### R8 响应安全边界
- ✅ R8 S8.1 WHEN register 201 / login 200 / refresh 200 成功响应 | `B/auth/AuthController.java:89-91,122-125,279-293`；`BT/auth/AuthResponseBoundaryTest.java:68`
- ✅ R8 S8.1 THEN 仅含已登记键，递归扫描零命中禁用集合 | `B/auth/AuthController.java:280-294`；`BT/auth/AuthResponseBoundaryTest.java:36-65`
- ✅ R8 S8.2 WHEN auth 端点 400/401/403/409/423/429 或未捕获异常 5xx | `B/common/GlobalExceptionHandler.java:30-52,90-100`；`BT/auth/AuthResponseBoundaryTest.java:83-101`
- ✅ R8 S8.2 THEN 错误封套递归零命中；5xx 仅 `{code:"INTERNAL",固定文案,traceId}` | `B/common/GlobalExceptionHandler.java:90-100`
- ✅ R8 S8.3 WHEN 内部持久化对象经任意序列化路径进入响应 | `B/auth/AuthController.java:280-294`；`B/profile/TripProfileService.java:48-72`
- ✅ R8 S8.3 THEN 白名单显式构造先于反射；禁用名变体与 `$argon2id$` 串不出现 | `BT/auth/AuthResponseBoundaryTest.java:36-65`
- ✅ R8 S8.4 WHEN 认证失败/DB 异常/限流触发日志输出 | `B/common/LogRedactor.java:27-33`
- ✅ R8 S8.4 THEN 日志/栈无禁用字段、明文密码、编码哈希、盐值、验证码 | `B/common/GlobalExceptionHandler.java:95-96`；`BT/auth/AuthResponseBoundaryTest.java:117`

### R9 用户状态机与 HTTP 响应码映射
- ✅ R9 S9.1 WHEN active 正确凭据登录 / 有效 access 调 me | `B/auth/AuthStatusGate.java:60-68`；`BT/auth/AuthStatusStateMachineTest.java:38`
- ✅ R9 S9.1 THEN 按既有契约 200，不引入额外字段或延迟语义 | `B/auth/AuthController.java:155-163,279-293`
- ✅ R9 S9.2 WHEN locked 凭据通过后登录，或持有效 token 访问 | `B/auth/AuthService.java:144-148`；`BT/auth/AuthStatusStateMachineTest.java:50`
- ✅ R9 S9.2 THEN 423 `ACCOUNT_LOCKED`，不签发任何新 token | `B/auth/AuthStatusGate.java:63-64`
- ✅ R9 S9.3 WHEN deleted 用户密码正确登录，或其 token 到达 refresh/me/受保护端点 | `B/auth/AuthStatusGate.java:67`；`BT/auth/AuthStatusStateMachineTest.java:74`
- ✅ R9 S9.3 THEN 一律 401；login 与 S2.2 字节一致，不泄露注销事实 | `B/auth/AuthService.java:125-129,286-289`
- ✅ R9 S9.4 WHEN email_unverified 凭据通过后登录，或持有效 token 访问 | `B/auth/AuthStatusGate.java:65-66`；`BT/auth/AuthStatusStateMachineTest.java:97`
- ✅ R9 S9.4 THEN 403 `EMAIL_UNVERIFIED` 不签发 token；BFF 对 403 不触发刷新 | `B/auth/JwtAuthFilter.java:62-77`；`F/server/bff.ts:252`
- ✅ R9 S9.5 WHEN 非 active 账户提交错误密码，或请求已触发 429/400 前置闸门 | `BT/auth/AuthStatusStateMachineTest.java:116`
- ✅ R9 S9.5 THEN 429 先于状态；入口 400 与凭据校验先于状态；错密码恒 401 | `B/auth/AuthService.java:104-107,120-129`
- ✅ R9 S9.6 WHEN 签发 token 后账户状态迁移为 locked/deleted/email_unverified | `B/auth/AuthStatusGate.java:49-58`；`BT/auth/AuthStatusStateMachineTest.java:143`
- ✅ R9 S9.6 THEN 到期前按 DB 最新状态返回 423/401/403，不按签发快照 | `B/auth/AuthStatusGate.java:51,60-68`；`B/auth/JwtAuthFilter.java:62-77`
- ✅ R9 S9.7 WHEN 写入或迁移 `users.status` | `backend/src/main/resources/db/migration/V8__auth_status.sql:4-7`；`BT/auth/AuthStatusStateMachineTest.java:161`
- ✅ R9 S9.7 THEN 仅四态枚举，非法/空值 DB+应用层双拒；注册默认 active | `B/auth/UserStatus.java:21-28`；`B/auth/AuthService.java:83`

### R10 Auth 页面路由与会话重定向
- ✅ R10 S10.1 WHEN 匿名浏览器 GET `/login?next=/profile` | `F/app/login/page.tsx:12-20`；`FT/e2e/auth.spec.ts:123-134`（无 DOM 单测）
- ✅ R10 S10.1 THEN 200 首帧 HTML 即含邮箱/密码框；首帧语言恒取默认 en | `F/components/AuthPageShell.tsx:18-29`；`F/components/AuthForm.tsx:43-47,99-105`；`F/lib/copy.ts:11-17`（无 DOM 单测）
- ✅ R10 S10.2 WHEN 持有效会话打开 `/login?next=/ask` 或 `/register` | `F/components/AuthForm.tsx:57-68`；`FT/e2e/auth.spec.ts:177-183`（无 DOM 单测）
- ✅ R10 S10.2 THEN 经 `/api/bff/auth/me` 结算后跳合法 next 或 `/`，无额外签发 | `F/lib/session.ts:14-21`；`F/server/bff.ts:196-203`（无 DOM 单测）
- ✅ R10 S10.3 WHEN 匿名浏览器打开 `/profile` | `F/app/profile/page.tsx:10-16`；`FT/e2e/auth.spec.ts:136-144`（无 DOM 单测）
- ✅ R10 S10.3 THEN 客户端结算跳 `/login?next=/profile`；登录后落回 `/profile` | `F/components/ProfileForm.tsx:53-65`；`FT/e2e/auth.spec.ts:216-223`（无 DOM 单测）
- ✅ R10 S10.4 WHEN next 为 `//evil.com`、`/\…`、绝对 URL、`javascript:` | `F/lib/next.ts:11-20`；`FT/next.test.ts:20-41`
- ✅ R10 S10.4 THEN 判为无 next 回落 `/`；跳转目标恒为单个 `/` 开头路径 | `F/app/login/page.tsx:19`；`F/app/register/page.tsx:12`；`FT/e2e/auth.spec.ts:185-204`（无 DOM 单测）
- ✅ R10 S10.5 WHEN 页面提交命中后端 4xx 错误码 | `F/components/AuthForm.tsx:70-93`；`FT/e2e/auth.spec.ts:146-158`（无 DOM 单测）
- ✅ R10 S10.5 THEN 按 `auth.err.<code>` 出文案、未登记回落 generic；停原页 next 不变 | `F/lib/session.ts:24-27`；`F/lib/copy/en.ts:25-34`（无 DOM 单测）
- ✅ R10 S10.6 WHEN 同一用户在 hero 浮层与 `/login` 页分别登录 | `F/components/AuthModal.tsx:29-42`；`FT/e2e/auth.spec.ts:160-166`（无 DOM 单测）
- ✅ R10 S10.6 THEN 埋点 `auth_login_success` 与 Cookie 结果一致；提交逻辑仅一处 | `F/components/AuthForm.tsx:80,70-93`；`F/server/bff.ts:38-42`（无 DOM 单测）
- ✅ R10 S10.7 WHEN 运行 `FT/e2e/auth.spec.ts` 注册→档案→登出→深链重登全链路 | `FT/e2e/auth.spec.ts:34-223`（E2E 不入 check.sh，交用户手动执行）
- ✅ R10 S10.7 THEN 各步断言成立；上游不可达时 skip 而非假断言 | `FT/e2e/auth.spec.ts:37-39,124-222`

### R11 修改密码 `POST /api/v1/auth/password/change`
- ✅ R11 S11.1 WHEN active 有效 access 提交正确旧密码与合规新密码 | `B/auth/AuthController.java:172-180`；`BT/auth/PasswordChangeTest.java:66`
- ✅ R11 S11.1 THEN 204、全族吊销、写 `passwordChangedAt`；旧 access 401、新密码可登录 | `B/auth/AuthService.java:229-258`；`B/auth/JwtAuthFilter.java:85-89`
- ✅ R11 S11.2 WHEN 提交的 `currentPassword` 与库中不符 | `B/auth/AuthService.java:237-245`；`BT/auth/PasswordChangeTest.java:98`
- ✅ R11 S11.2 THEN 401 与登录 401 同形；不泄露状态；哈希与代次均不变 | `B/auth/AuthService.java:223-226,286-289`
- ✅ R11 S11.3 WHEN 新密码长 7/73、缺失，或与旧密码相同 | `B/auth/AuthService.java:228-230,266-274`；`BT/auth/PasswordChangeTest.java:121`
- ✅ R11 S11.3 THEN 400 `VALIDATION_FAILED` field=password；哈希/代次/会话零变更 | `B/auth/AuthService.java:295-298`
- ✅ R11 S11.4 WHEN body 含第三字段，或 JSON 不可解析 | `B/auth/AuthController.java:46,171-179,242-259`；`BT/auth/PasswordChangeTest.java:142`
- ✅ R11 S11.4 THEN 400 `UNKNOWN_FIELD`/`MALFORMED_REQUEST`，均先于旧密码校验 | `B/auth/AuthController.java:253-257`；`B/common/GlobalExceptionHandler.java:62-66`
- ✅ R11 S11.5 WHEN 同源连续改密提交直到触发 login 桶阈值 | `B/auth/AuthService.java:211-220`；`BT/auth/PasswordChangeTest.java:165`
- ✅ R11 S11.5 THEN 429 `RATE_LIMITED`；判定先于凭据与状态校验 | `B/auth/AuthService.java:216-219`
- ✅ R11 S11.6 WHEN 缺失 access、token 过期，或账户状态非 active | `B/auth/JwtAuthFilter.java:48,62-77,91-93`；`BT/auth/PasswordChangeTest.java:185`
- ✅ R11 S11.6 THEN 沿用 401 两码与 R9 状态映射；不执行任何密码写入 | `B/config/SecurityConfig.java:148-152`；`B/auth/AuthStatusGate.java:60-68`

### R12 邮箱验证
- ✅ R12 S12.1 WHEN active 且 `emailVerifiedAt` 非空的用户调 send | `B/auth/EmailVerificationService.java:73-83`；`BT/auth/EmailVerificationTest.java:77`
- ✅ R12 S12.1 THEN 204，不新增凭据行、不触发发送通道 | `B/auth/EmailVerificationService.java:81-83`
- ✅ R12 S12.2 WHEN 存在未过期未消费 token 时再次调 send | `B/auth/EmailVerificationService.java:84-89`；`BT/auth/EmailVerificationTest.java:90`
- ✅ R12 S12.2 THEN 204；行数不增、不重发、`expiresAt` 不被延长 | `B/auth/EmailVerificationService.java:87-89`
- ✅ R12 S12.3 WHEN 以有效未过期未消费 token 调 verify | `B/auth/AuthController.java:206-221`；`BT/auth/EmailVerificationTest.java:117`
- ✅ R12 S12.3 THEN 迁 `active`、写 `emailVerifiedAt`、token 消费；随后 login 200 | `B/auth/EmailVerificationService.java:123-137`
- ✅ R12 S12.4 WHEN token 已过期、已被消费、或 DB 中不存在 | `B/auth/EmailVerificationService.java:124-132`；`BT/auth/EmailVerificationTest.java:147`
- ✅ R12 S12.4 THEN 三者同形 400 `VERIFICATION_INVALID`；账户状态不变 | `B/auth/EmailVerificationService.java:125,131,151-153`
- ✅ R12 S12.5 WHEN email_unverified 态调 login/refresh/me/受保护端点 | `B/auth/AuthStatusGate.java:65-66`；`BT/auth/EmailVerificationTest.java:171`
- ✅ R12 S12.5 THEN 一律 403 不签发 token；唯一例外 send 放行 204 | `B/auth/JwtAuthFilter.java:62-77`；`BT/auth/EmailVerificationTest.java:203-205,227-229`
- ✅ R12 S12.6 WHEN `EMAIL_VERIFICATION_REQUIRED=false`（默认）注册 | `backend/src/main/resources/application.yml:106-107`；`BT/auth/AuthRegisterTest.java:20`
- ✅ R12 S12.6 THEN 与 S1.1 逐字节一致；既有注册测试零修改全绿 | `B/auth/AuthService.java:77,84-95`
- ✅ R12 S12.7 WHEN 开关置 true 注册后，同一邮箱再次注册 | `BT/auth/EmailVerificationRequiredRegisterTest.java:62-63,88-89`
- ✅ R12 S12.7 THEN 首次 201 无 token、置 email_unverified 并发送一次；二次 409 | `B/auth/AuthService.java:77,84-95`；`F/server/bff.ts:315-319`

### R13 凭据代次闸门
- ✅ R13 S13.1 WHEN 持 access A 改密成功后，再用同一个 A 调 `/auth/me` | `B/auth/JwtAuthFilter.java:85-89`；`BT/auth/PasswordChangeTest.java:245`
- ✅ R13 S13.1 THEN 401 `TOKEN_INVALID` 字节固定封套，不新增顶层错误码 | `B/auth/JwtAuthFilter.java:120-125`；`BT/auth/PasswordChangeTest.java:222-223`
- ✅ R13 S13.2 WHEN 改密后用新密码 login 取得 access B（iat 晚于改密秒）| `BT/auth/PasswordChangeTest.java:267`
- ✅ R13 S13.2 THEN me 返回 200 且 exp 前持续 200，只作废上一代票 | `B/auth/JwtAuthFilter.java:85-86`
- ✅ R13 S13.3 WHEN `passwordChangedAt IS NULL` 账户（V21 存量行同理）访问受保护端点 | `backend/src/main/resources/db/migration/V21__credential_epoch.sql:17-18`；`BT/auth/PasswordChangeTest.java:290`
- ✅ R13 S13.3 THEN NULL 短路不加严，照常裁决 | `B/auth/JwtAuthFilter.java:86`
- ✅ R13 S13.4 WHEN 携带 access 的受保护请求通过闸门 | `BT/auth/AuthStatusGateQueryReuseTest.java:54`
- ✅ R13 S13.4 THEN status 与代次同一条 SQL 取回，DB 往返恰一次不新增 | `B/auth/AuthStatusGate.java:49-58`
- ✅ R13 S13.5 WHEN 改密后用已被判废的旧 access 调 logout | `B/auth/JwtAuthFilter.java:62`；`BT/auth/PasswordChangeTest.java:262-263`
- ✅ R13 S13.5 THEN 仍 204（豁免面与状态闸门相同、不得扩大）| `B/auth/AuthController.java:152`

> 复核 COUNT：条=126 ✅=126 ❌=0

---

## 4 `articles`（118 条：✅ 118 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 文章的读写 CRUD（既有事实回写）
- ✅ R1 S1.1 WHEN 库内 1 published + 1 draft，游客 GET 列表 | `B/post/PostService.java:55-66`；`BT/post/PostCrudTest.java:56-74`
- ✅ R1 S1.1 THEN 200、total=1、项键集为读面十二键、不含 draft id | `B/post/PostReadDTO.java:12-14`；`BT/post/PostCrudTest.java:56-74`
- ✅ R1 S1.2 WHEN 分别 GET draft id / 不存在 uuid / `abc` | `B/post/ArticleAccessGate.java:39-48`；`B/post/PostService.java:82-86`
- ✅ R1 S1.2 THEN 三者字节一致 404 `ARTICLE_NOT_FOUND` | `B/post/ArticleAccessGate.java:51-53`；`BT/post/PostCrudTest.java:104-116`
- ✅ R1 S1.3 WHEN 已登录 POST `{title,content}` | `B/post/PostController.java:69-76`；`B/post/PostService.java:97-115`
- ✅ R1 S1.3 THEN 201、`authorId`=sub、`status`=draft、回显恰九键 | `B/post/PostDTO.java:9-10`；`BT/post/PostCrudTest.java:140-157`
- ✅ R1 S1.4 WHEN body 带 `authorId`；或 body 非合法 JSON 对象 | `B/post/PostController.java:39`；`B/post/PostController.java:96-108`
- ✅ R1 S1.4 THEN 分别 400 `UNKNOWN_FIELD`（field=该字段）/ `MALFORMED_REQUEST` | `BT/post/PostCrudTest.java:160-193`
- ✅ R1 S1.5 WHEN 另一登录用户 PUT 或 DELETE 他人文章 | `B/post/PostService.java:141-143`；`B/post/PostService.java:184-186`
- ✅ R1 S1.5 THEN 403 `FORBIDDEN` 且数据零变化 | `BT/post/PostCrudTest.java:222-242`
- ✅ R1 S1.6 WHEN `size=999` / `page=0` / `page=abc` | `B/post/PostService.java:58-63`；`B/post/PostService.java:202-217`
- ✅ R1 S1.6 THEN 钳 50 / 400 `field=page` / 400 `field=page`，容器仍四键 | `B/post/PageResult.java:6`；`BT/post/PostCrudTest.java:286-310`（`page=0` 无独立用例，与 `size=0` 同走 `value<1`⇒`field=page` 分支）
- ✅ R1 S1.7 WHEN 有 1 评论+1 回复+1 票+1 收藏，作者 DELETE | `B/post/PostService.java:179-191`
- ✅ R1 S1.7 THEN 204、四表该文章行归零、再 GET 详情 404 | `BT/post/PostCrudTest.java:245-277`

### R2 文章评论的发布与回复
- ✅ R2 S2.1 WHEN 已登录 POST `{content}` 到 published 文章 | `B/post/ArticleCommentController.java:60-67`；`B/post/ArticleCommentService.java:55-68`
- ✅ R2 S2.1 THEN 201、`parentCommentId` NULL、`userId`=sub、`verified`=0、投影含 id/articleId | `B/post/ArticleCommentResponse.java:17-20`；`BT/post/ArticleCommentTest.java:86-116`
- ✅ R2 S2.2 WHEN POST 带 `parentCommentId`=顶层评论 id | `B/post/ArticleCommentService.java:59`；`B/post/ArticleCommentService.java:68`
- ✅ R2 S2.2 THEN 201 且落库 `parentCommentId` 等于该 id | `BT/post/ArticleCommentTest.java:86-116`
- ✅ R2 S2.3 WHEN 父体不存在 / 已软删 / 属另一篇文章 | `B/post/ArticleCommentService.java:151-165`；`B/post/ArticleCommentRepository.java:34-36`
- ✅ R2 S2.3 THEN 400 `VALIDATION_FAILED` `field=parentCommentId`，不入库（不用 404） | `BT/post/ArticleCommentTest.java:181-200`
- ✅ R2 S2.4 WHEN content 缺失/空串/全空白/超 2000 码点/非串 | `B/post/ArticleCommentService.java:129-145`；`B/post/ArticleCommentService.java:33`
- ✅ R2 S2.4 THEN 400 `field=content` 且五种都不入库 | `BT/post/ArticleCommentTest.java:119-151`
- ✅ R2 S2.5 WHEN `{id}` 为 draft / 不存在 / 非法形状 | `B/post/ArticleCommentService.java:56`；`B/post/ArticleAccessGate.java:39-53`
- ✅ R2 S2.5 THEN 三态字节一致 404 `ARTICLE_NOT_FOUND`，绝不 `POST_NOT_FOUND` | `BT/post/ArticleCommentTest.java:154-178`
- ✅ R2 S2.6 WHEN 无 Bearer；白名单外字段；body 非 JSON 对象 | `B/post/ArticleCommentController.java:35`；`B/common/BodyFields.java:33-42`；`B/common/BodyFields.java:49-60`
- ✅ R2 S2.6 THEN 分别 401 `AUTH_REQUIRED` / 400 `UNKNOWN_FIELD` / 400 `MALFORMED_REQUEST` | `BT/post/ArticleCommentTest.java:119-151`

### R3 评论查询：按文章查顶层分页、按父查回复分页
- ✅ R3 S3.1 WHEN 2 条顶层（1 条已软删）+3 条回复，GET 顶层列表 | `B/post/ArticleCommentService.java:79-85`；`B/post/ArticleCommentRepository.java:23-24`
- ✅ R3 S3.1 THEN 200，list/total 只计未删顶层，项 `parentCommentId` 均为 null | `BT/post/ArticleCommentTest.java:205-229`
- ✅ R3 S3.2 WHEN 父 X 已软删、其下 2 条未删回复，GET 回复面 | `B/post/ArticleCommentService.java:92-101`；`B/post/ArticleCommentRepository.java:26-27`
- ✅ R3 S3.2 THEN 200、list 长 2、total=2（回复不因父体软删蒸发） | `BT/post/ArticleCommentTest.java:269-288`
- ✅ R3 S3.3 WHEN 游客（无凭据、无 `x-bff-client`）GET 两条读面 | `B/config/SecurityConfig.java:84`；`B/config/SecurityConfig.java:146-147`；`B/post/ArticleCommentController.java:55`
- ✅ R3 S3.3 THEN 两条均 200 而非 401 | `BT/post/ArticleCommentTest.java:215-216`；`BT/post/ArticleRateLimitTest.java:188-189`
- ✅ R3 S3.4 WHEN 顶层面 `{id}` 三态；或回复面 `{id}` 为不存在的评论 | `B/post/ArticleCommentService.java:80`；`B/post/ArticleCommentService.java:94-96`
- ✅ R3 S3.4 THEN 前者三态字节一致 404 `ARTICLE_NOT_FOUND`；后者 404 `COMMENT_NOT_FOUND` | `BT/post/ArticleCommentTest.java:232-266`；`BT/post/ArticleCommentTest.java:291-299`
- ✅ R3 S3.5 WHEN `size=0` / `size=999` / `page=abc` | `B/common/Paging.java:40-59`；`B/common/Paging.java:61-76`
- ✅ R3 S3.5 THEN 非法走 400（field=参数名）、999 钳为 50、容器仍四键 | `B/common/Paging.java:25`；`BT/post/ArticleCommentTest.java:232-266`

### R4 文章评论软删除（仅作者本人）
- ✅ R4 S4.1 WHEN 作者 DELETE 自己的评论 | `B/post/ArticleCommentController.java:79-86`；`B/post/ArticleCommentService.java:104-115`
- ✅ R4 S4.1 THEN 204、行仍在且 `deletedAt` 非空、顶层列表与 commentCount 同步消失 | `BT/post/ArticleCommentTest.java:304-326`
- ✅ R4 S4.2 WHEN 另一登录用户 DELETE 该评论 | `B/post/ArticleCommentService.java:111-113`
- ✅ R4 S4.2 THEN 403 `FORBIDDEN` 且 `deletedAt` 仍为 NULL | `BT/post/ArticleCommentTest.java:329-361`
- ✅ R4 S4.3 WHEN DELETE 不存在 id / 非法形状 / 已软删评论 | `B/post/ArticleCommentService.java:106-110`
- ✅ R4 S4.3 THEN 三者字节一致 404 `COMMENT_NOT_FOUND`（无 410/500） | `BT/post/ArticleCommentTest.java:329-361`
- ✅ R4 S4.4 WHEN 无 Bearer DELETE | `B/config/SecurityConfig.java:84`（只登记两条读面）；`B/config/SecurityConfig.java:147`
- ✅ R4 S4.4 THEN 401 `AUTH_REQUIRED` 且数据零变化 | `BT/post/ArticleCommentTest.java:329-361`

### R5 文章投票：一人一票、赞踩互斥、可撤回
- ✅ R5 S5.1 WHEN 已登录 PUT `{"value":"up"}` | `B/post/ArticleVoteController.java:42-48`；`B/post/ArticleVoteService.java:42-48`
- ✅ R5 S5.1 THEN 200 `{value:"up"}`，复合 PK 下该组合恰一行 | `B/post/ArticleVoteRepository.java:22-27`；`BT/post/ArticleEngagementTest.java:100-133`
- ✅ R5 S5.2 WHEN 同一用户再 PUT `{"value":"down"}` | `B/post/ArticleVoteRepository.java:25`；`B/post/ArticleVoteService.java:45`
- ✅ R5 S5.2 THEN 200 `{value:"down"}`，仍只一行且 `createdAt` 不刷新 | `BT/post/ArticleEngagementTest.java:100-133`
- ✅ R5 S5.3 WHEN DELETE 投票；随后再 DELETE 一次 | `B/post/ArticleVoteService.java:52-56`；`B/post/ArticleVoteRepository.java:29-33`
- ✅ R5 S5.3 THEN 两次均 204，第一次后明细行消失 | `BT/post/ArticleEngagementTest.java:136-154`
- ✅ R5 S5.4 WHEN value 缺失/`maybe`；无 Bearer；体带额外字段 | `B/post/ArticleVoteService.java:68-80`；`B/post/ArticleVoteController.java:31`
- ✅ R5 S5.4 THEN 分别 400 `field=value` / 401 / 400 `UNKNOWN_FIELD`；文章三态同 S2.5 | `BT/post/ArticleEngagementTest.java:157-191`；`BT/post/ArticleEngagementTest.java:297-331`

### R6 文章收藏与我的状态
- ✅ R6 S6.1 WHEN 已登录连续两次 POST favorite | `B/post/ArticleFavoriteController.java:46-53`；`B/post/ArticleFavoriteService.java:38-47`
- ✅ R6 S6.1 THEN 201 `{alreadyFavorited:false}` / 200 `true`，表内仍 1 行（EXISTS 预读裁决） | `B/post/ArticleFavoriteRepository.java:27-32`；`BT/post/ArticleEngagementTest.java:194-218`
- ✅ R6 S6.2 WHEN DELETE 收藏；随后再 DELETE 一次 | `B/post/ArticleFavoriteService.java:50-54`；`B/post/ArticleFavoriteRepository.java:34-38`
- ✅ R6 S6.2 THEN 两次均 204，明细消失且 `favoriteCount` 回落 | `BT/post/ArticleEngagementTest.java:221-238`
- ✅ R6 S6.3 WHEN 甲投 up 并收藏，乙 GET `/engagement` | `B/post/ArticleEngagementService.java:28-33`；`B/post/ArticleEngagementResponse.java:27-29`
- ✅ R6 S6.3 THEN 乙 `{null,false}`、甲 `{"up",true}`，data 恰两键 | `BT/post/ArticleEngagementTest.java:241-277`
- ✅ R6 S6.4 WHEN 游客 GET `/engagement` | `B/config/SecurityConfig.java:66`（清单内无该面）；`B/post/ArticleEngagementController.java:32`
- ✅ R6 S6.4 THEN 401 `AUTH_REQUIRED`（不属公开读） | `BT/post/ArticleEngagementTest.java:280-292`
- ✅ R6 S6.5 WHEN 三面任一 `{id}` 为 draft/不存在/非法形状 | `B/post/ArticleVoteService.java:43`；`B/post/ArticleFavoriteService.java:39`；`B/post/ArticleEngagementService.java:30`
- ✅ R6 S6.5 THEN 三面返回字节一致 404 `ARTICLE_NOT_FOUND` | `BT/post/ArticleEngagementTest.java:297-331`

### R7 列表与详情的三个实时计数
- ✅ R7 S7.1 WHEN 2 顶层（1 软删）+3 回复、3 up+2 down、4 收藏，GET 详情 | `B/post/PostRepository.java:32-44`；`B/post/PostService.java:88-92`
- ✅ R7 S7.1 THEN comment/up/favorite 依口径、回复与 down 不计、无 `downCount` 键 | `BT/post/ArticleEngagementCountsTest.java:94-138`
- ✅ R7 S7.2 WHEN GET 一篇零评论/票/收藏的文章详情 | `B/post/ArticleCount.java:33-36`；`B/post/PostReadDTO.java:16-21`
- ✅ R7 S7.2 THEN 200、十二键齐、三计数为 `0`（非 null、不缺键） | `BT/post/ArticleEngagementCountsTest.java:140-145`
- ✅ R7 S7.3 WHEN 列表含多篇，逐篇 GET 详情 | `B/post/PostService.java:69-76`；`B/post/PostService.java:88-92`
- ✅ R7 S7.3 THEN 每篇在列表项与详情读到的三数两两相等 | `BT/post/ArticleEngagementCountsTest.java:148-179`
- ✅ R7 S7.4 WHEN GET `?page=999`（越页，`list` 为空） | `B/post/PostRepository.java:46-60`；`B/post/PostService.java:68-72`
- ✅ R7 S7.4 THEN 200 + `list` 为 `[]`、容器四键不变，无 `IN ()` 导致的 500 | `BT/post/ArticleEngagementCountsTest.java:181-196`
- ✅ R7 S7.5 WHEN 对已有 5 条评论的文章 PUT 改标题 | `B/post/PostService.java:160-168`；`B/post/PostDTO.java:9-10`
- ✅ R7 S7.5 THEN 回显恰九键（无计数键），随后详情 `commentCount`=5 | `BT/post/ArticleEngagementCountsTest.java:198-220`

### R8 公开读匿名放行与三把独立限流桶
- ✅ R8 S8.1 WHEN 游客 GET 评论列表与回复列表 | `B/config/SecurityConfig.java:84`；`B/config/SecurityConfig.java:146-147`
- ✅ R8 S8.1 THEN 均 200，不因未登记而 401 | `BT/post/ArticleCommentTest.java:215-216`；`BT/post/ArticleRateLimitTest.java:188-189`
- ✅ R8 S8.2 WHEN 同一用户 1 分钟内发第 11 条评论 | `B/post/ArticleCommentController.java:65`；`B/post/ArticleCommentController.java:83`；`B/config/RateLimitConfig.java:163-167`
- ✅ R8 S8.2 THEN 429 `RATE_LIMITED`+`Retry-After`、配额内仍 201、不牵连参与桶 | `B/common/GlobalExceptionHandler.java:54-58`；`BT/post/ArticleRateLimitTest.java:126-149`
- ✅ R8 S8.3 WHEN 1 分钟内第 61 次落在投票/收藏/engagement 任一面 | `B/post/ArticleVoteController.java:45`；`B/post/ArticleFavoriteController.java:49`；`B/post/ArticleEngagementController.java:33`；`B/config/RateLimitConfig.java:169-173`
- ✅ R8 S8.3 THEN 429 且同时发评论仍 201（两桶独立） | `BT/post/ArticleRateLimitTest.java:153-171`
- ✅ R8 S8.4 WHEN 同键 1 分钟内第 121 次落在四条公开读任一面 | `B/post/PostController.java:59`；`B/post/PostController.java:65`；`B/post/ArticleCommentController.java:55`；`B/post/ArticleCommentController.java:75`；`B/config/RateLimitConfig.java:157-161`
- ✅ R8 S8.4 THEN 429，其余三条公开读同键同窗同样 429（同桶证据） | `BT/post/ArticleRateLimitTest.java:175-202`
- ✅ R8 S8.5 WHEN 先把 posts 评论桶打满，再发文章评论 | `B/config/RateLimitConfig.java:153-167`；`B/post/ArticleRateLimitGate.java:29-31`
- ✅ R8 S8.5 THEN 文章评论仍 201（两资源不共用桶，双向皆钉） | `BT/post/ArticleRateLimitTest.java:223-252`
- ✅ R8 S8.6 WHEN 游客 A/B 不同连接源地址各打读桶；登录用户 U 打满 `u:U` | `B/post/ArticleRateLimitGate.java:33-36`；`B/post/ArticleRateLimitGate.java:44-46`
- ✅ R8 S8.6 THEN A 满不影响 B，游客满不影响 U（`ip:` 与 `u:` 互不影响） | `BT/post/ArticleRateLimitTest.java:198-219`

### R9 发帖 AI 写作辅助（建议不落库、人必须在环）
- ✅ R9 S9.1 WHEN 登录用户 POST `{kind:"title",content}`，回 4 条候选（1 条 240 码点） | `B/qa/AssistController.java:37-41`；`B/qa/AssistService.java:131-139`
- ✅ R9 S9.1 THEN 200 键集恰 `{kind,titles}`、≤3 条、每条 ≤200 码点、超限条丢弃不回传 | `B/qa/AssistService.java:241-258`；`B/qa/AssistService.java:43`；`BT/qa/AssistContractTest.java:106-125`
- ✅ R9 S9.2 WHEN 依次请求 title / tags / polish / **summary**（均合法） | `B/qa/AssistService.java:40`（`KINDS` 四值）；`B/qa/AssistService.java:132-139`；`B/qa/AssistResponse.java:16-28`
- ✅ R9 S9.2 THEN 四套键集各自恰好、不按 kind 混合（`summary` 请求不得同时回 `content`）、不带 `id`/`createdAt` | `B/qa/AssistService.java:258`；`B/qa/AssistService.java:275`；`B/qa/AssistService.java:285`；`B/qa/AssistService.java:293-297`（`summaryData` 只回 `{kind,summary}`）；`BT/qa/AssistContractTest.java:533-562`（摘要腿 `550-561`）；`BT/contract/ResponseShapeWhitelistTest.java:898-949`（摘要键集钉 `906-913`）
- ✅ R9 S9.3 WHEN 带 `model` 键 / `kind=tone`（与 `summary` 只差两字符 ⇒ 钉的是精确匹配而非前缀匹配；原反例 `summarize` 随 `summary` 转正而失效）/ `kind` 缺失或 `null` / content 纯空白 / content 8001 码点 | `B/qa/AssistService.java:94-100`；`B/qa/AssistService.java:104-110`；`B/qa/AssistService.java:115-121`；`B/qa/AssistService.java:56`
- ✅ R9 S9.3 THEN 依次 `UNKNOWN_FIELD` / `VALIDATION_FAILED`(kind，其 `message` 逐一点名四个取值含 `summary`) / (content) / (content)，生成调用增量 0；`kind` 缺失或 `null` 与 `tone` 同判 | `BT/qa/AssistContractTest.java:131-203`（`kind` 缺失/`null` 一例在 `170-182`）；`BT/qa/AssistContractTest.java:150-166`（文案含四个取值）；`BT/qa/AssistContractTest.java:268-281`（摘要腿空白与 8001 码点同判）
- ✅ R9 S9.4 WHEN title 候选全 >200 码点；或 polish 产出 >（上限+200）；或 **summary 产出 >200 码点** | `B/qa/AssistService.java:253-257`；`B/qa/AssistService.java:278-284`；`B/qa/AssistService.java:53`；`B/qa/AssistService.java:50`＋`293-296`（`SUMMARY_MAX_CODEPOINTS` 与产出守卫）
- ✅ R9 S9.4 THEN 502 `LLM_UNAVAILABLE`，响应不出现任何生成片段，不返回 200 带超限建议，也不以任何截断代替 502 | `B/qa/AssistService.java:301-305`；`BT/qa/AssistContractTest.java:207-239`；`BT/qa/AssistContractTest.java:246-264`（摘要 >200 码点 ⇒ 502 不截断，同用例另钉恰 200 码点放行）
- ✅ R9 S9.5 WHEN ①输入被拒 ②输入审不可用 ③生成物被拒 ④生成物审不可用 | `B/qa/AssistService.java:125-129`；`B/qa/AssistService.java:142-147`；`B/qa/ModerationService.java:51-81`（凭据面待执行：本机 `AI_MODERATION_*` 恒未配置，判据走真 HTTP 桩）
- ✅ R9 S9.5 THEN ①400 且零生成 ②503 ③400 不回显被裁文本 ④503 且无任何建议键（四种 kind 各自验一遍，`summary` 无豁免） | `B/qa/AssistService.java:160-167`；`B/qa/AssistService.java:176-179`（`suggestionText` 取值链含 `summary` 键——少这一支 `null` 会被拼成字符串送审，等于免审通行证）；`BT/qa/AssistContractTest.java:285-376`，其中 `344-362` 逐 kind 遍历四值
- ✅ R9 S9.6 WHEN 第 21 次调 assist；随后发一篇合法文章；另一场景先打满全局写预算 | `B/qa/AssistService.java:74-80`；`B/config/RateLimitConfig.java:94-98`；`B/auth/JwtAuthFilter.java:53-57`
- ✅ R9 S9.6 THEN 第 21 次 429+`Retry-After`、发文章仍 201、全局写预算满时 assist 亦 429 | 键形已于 2026-12-29（`close-audit-gaps-2026-12-29`）向规格对齐：`B/qa/AssistService.java:78` 传 `"u:" + userId`，与 spec（`openspec/specs/articles/spec.md:313`）和 `B/config/RateLimitConfig.java:87` 注释同时为真；反证用例 `BT/qa/AssistContractTest.java:429-446`（按 `u:<sub>` 打满 20 次 ⇒ assist 429，红→绿），既有两条桶用例 `BT/qa/AssistContractTest.java:392-427` 仍绿。可观测行为不变（桶独立、`sub` 唯一 ⇒ 20/分/用户）；裸键的其余三处（`B/qa/AskService.java:146`、`B/auth/AuthController.java:191`、`B/auth/JwtAuthFilter.java:55`）其 spec 未规定键形 ⇒ 不构成矛盾，登记于该 change 的「已知漂移」。
- ✅ R9 S9.7 WHEN 四种 kind 各成功一次后逐表统计行数（摘要腿也走一遍——它没有表单落点，最容易被顺手存一下） | `B/qa/AssistService.java:353-359`（`AssistService` 内 jdbc 只有这一条 SELECT，零写）
- ✅ R9 S9.7 THEN `articles`/`ai_query_log`/`index_outbox` 行数逐表不变，列表不因调用变化 | `B/qa/AssistService.java:150-151`（审计只走 slf4j）；`BT/qa/AssistContractTest.java:458-478`
- ✅ R9 S9.8 WHEN 3 候选中 1 个不在字典 / 全部不在 / 向 `tags` 新增一行后再问 | `B/qa/AssistService.java:261-276`；`B/qa/AssistService.java:353-363`
- ✅ R9 S9.8 THEN 字典内 2 项按字典拼法回传（≤5）/ 200 空数组不自造 / 新标签可被推荐 | `B/qa/AssistService.java:375`；`BT/qa/AssistContractTest.java:493-531`
- ✅ R9 S9.9 WHEN 用户在 `/articles/create` 点生成，前端收到建议 | `F/components/ArticleForm.tsx:51-55`；`F/components/ArticleForm.tsx:114-131`；`F/lib/ai-assist.ts:110-121`（无 DOM 单测）
- ✅ R9 S9.9 THEN 仅显式采纳写 state、不自动提交、不置 published、提交禁用条件不变 | `F/lib/assist-form.ts:45-56`；`F/lib/assist-form.ts:59-61`；`F/components/ArticleForm.tsx:139-156`；`F/components/ArticleForm.tsx:274`；`FT/assist-form.test.ts:90-118`；`FT/assist-form.test.ts:148-168`（无 DOM 单测）
- ✅ R9 S9.10 WHEN 用户请求 `kind=summary` 拿到 `{kind:"summary",summary:"…"}`，随后点该建议的采纳、改写正文后重新请求 | `F/lib/ai-assist.ts:11`（`AssistKind` 四值）；`F/lib/ai-assist.ts:83-91`（摘要解析支：非串或空白即抛，不给建议区一个假成功）；`F/components/ArticleForm.tsx:33`（`ASSIST_KINDS` 四值 ⇒ 第四 kind 有入口）；`F/components/ArticleForm.tsx:253-260`（摘要只展示、`userSelect: "text"` 可复制，**该支没有采纳按钮**）（无 DOM 单测）
- ✅ R9 S9.10 THEN 摘要只进建议区；`title`/`content`/`coverImage`/`tags` 不因该次请求或该次采纳而改变；重新请求以新正文重生成、不复用上次结果 | `F/lib/assist-form.ts:45-52`（`applySuggestion` 摘要支返回**同一对象引用**，连一次多余重渲染都不产生）；`F/components/ArticleForm.tsx:139-146`（采纳只写 `next` 的 title/content/tags 三格）；`F/components/ArticleForm.tsx:114-119`（`generate` 每次以当前 `title`/`content` 现取现发、无缓存 ⇒ 无从复用旧结果）；`FT/assist-form.test.ts:54-57`；`FT/ai-assist.test.ts:166-172`（摘要原样出、前端不裁剪）（无 DOM 单测）

### R10 写作过程提示层与作者侧开关（零模型调用、零配额、不参与发帖门）
- ✅ R10 S10.1 WHEN 编辑页连续输入 20 次正文触发提示重算，全程不点任何生成按钮；同时机械检查 `F/lib/writing-hints.ts` 的引用面 | `F/lib/writing-hints.ts` 全文（运行时零依赖，只有 `import type { CopyKey }`，编译期即抹除）；`F/components/ArticleForm.tsx:161-165`（提示层只调本地纯函数）；`FT/writing-hints.test.ts:205-226`
- ✅ R10 S10.1 THEN assist 请求增量为 0、两桶计数零变化；该文件不含 `apiFetch`／`fetch(`／`XMLHttpRequest` 任一引用；关闭开关后同样零请求 | `FT/writing-hints.test.ts:208-213`（源码断言：挡"以后有人 import 请求门面"）；`FT/writing-hints.test.ts:215-225`（把 `globalThis.fetch` 换成即调即抛的假件后跑完全部输入，一次都没被打到：挡"绕开 import 直接调"）；`F/components/ArticleForm.tsx:114-115`（关闭态在离网络最近处再挡一道）；`FT/assist-toggle.test.ts:261-265`（关闭态不渲染建议面与提示层）
- ✅ R10 S10.2 WHEN 依次构造：无标题＋正文 80 码点；正文含一个 900 码点的单一块；`tags` 填 6 项；正文含 `TODO`；以及标题齐／正文 600 码点／标签 3 项／无占位符的稿子 | `F/lib/writing-hints.ts:38-57`（四个阈值常量与 `HINT_CODES` 六值域）；`F/lib/writing-hints.ts:69-76`（占位符与分块正则）；`F/lib/writing-hints.ts:86-111`（`writingHints` 纯函数）；`FT/writing-hints.test.ts:32-87`（五种输入逐项命中＋值域封闭＋"无问题⇒空数组"）
- ✅ R10 S10.2 THEN 前四种命中 `noTitle`＋`shortBody`／`longBlock`／`tooManyTags`／`placeholder`，第五种空数组；条数 ≤4 且 `warn` 排在 `info` 前；同一输入两次调用逐项相等 | `FT/writing-hints.test.ts:91-133`（119/120/121 与 800/801、5/6 成对边界，emoji 按码点计；阈值与 assist 的 `MAX_TAGS` 由 `expect(MAX_HINT_TAGS).toBe(MAX_TAGS)` 钉同源）；`FT/writing-hints.test.ts:137-166`（≤4 条、`warn` 恒在前、同输入两次调用逐项相等）；`F/lib/writing-hints.ts:59-67`（`LEVEL` 表：`warn` 只有 `noTitle`/`placeholder`）；`F/lib/copy/en.ts:297-303`＋`F/lib/copy/zh.ts:295-301`（`writingHints.*` 中英同源，字典少一键直接编译不过；`FT/copy.test.ts` 再钉一次键集）
- ✅ R10 S10.3 WHEN 同一份合法草稿在开关**开启**与**关闭**两态各判一次提交门；随后在关闭态填写表单再切回开启态 | `F/lib/assist-form.ts:58-61`（`submitDisabled` 仍是 R1 原式，签名面只有 `{busy, form}`）；`F/lib/assist-form.ts:93-151`（键名常量、默认态、序列化与读写、存储不可用回落）；`F/lib/assist-form.ts:165-177`（`initialPanel`／`toggleAssistPanel`：切换只动 `enabled` 并撤下旧建议）；`F/components/ArticleForm.tsx:152-156`＋`:194-196`（开关的一次状态迁移与其渲染）
- ✅ R10 S10.3 THEN 两态提交门逐次相等；切换不改四字段 state；关闭态不渲染建议区与提示层且旧建议一并撤下；开关选择重新进入编辑页后仍成立 | `FT/assist-toggle.test.ts:170-210`（双向钉：两态各判一次与 R1 原式独立复算对表 ＋ `submitDisabled.length === 2` ＋ 函数体源码不含开关标识符 ＋ R10 每个导出的签名接不到表单）；`FT/assist-toggle.test.ts:127-168`（面板迁移：旧建议撤下、`busy` 一格不动、入参不被改）；`FT/assist-toggle.test.ts:74-125`（默认态、持久化读写、垃圾值回落、存储不可用不抛）；`F/components/ArticleForm.tsx:55`（重进编辑页即再读一次同一存储 ⇒ 持久化的可判定形式）；`F/components/ArticleForm.tsx:274`（提交按钮真值源仍是 `submitDisabled(busy, { title, content, tags })`）
- ✅ R10 S10.4 WHEN 提示层给出 4 条提示（含 `shortBody`、`placeholder`） | `F/lib/writing-hints.ts:26-29`（`Hint` 恰 `{code, level}` 两键 ⇒ 结构上带不走作者正文片段）；`F/components/ArticleForm.tsx:212-223`（提示层走 `role="status"`，与提交错误面 `role="alert"` 分开，提示不抢错误的播报位）
- ✅ R10 S10.4 THEN 所有字段 state 与提示出现前逐字段相等；不因提示自动调用任何 kind 的生成、自动裁剪正文、自动删标签或自动提交；每条提示是 copy 字典键、不内嵌正文片段 | `FT/writing-hints.test.ts:170-201`（两键且不含正文哨兵、入参冻结成语句后运行不被改动、每条提示查得到中英两套文案）；`FT/assist-toggle.test.ts:212-235`（算完提示后表单逐字段相等、提交门仍等于 R1 原式、不产生任何建议与请求）；`F/lib/writing-hints.ts:113-115`（`hintCopyKey(code): CopyKey` 返回模板字面量类型 ⇒ 字典少一键直接编译不过）

### R11 coverImage scheme 白名单与写身码点长度口径
- ✅ R11 S11.1 WHEN 发帖/改帖 body 含 `"coverImage":"javascript:alert(1)"` 或 `"data:text/html,…"` | `B/post/PostService.java:101,132,243-250`；`BT/post/PostCrudTest.java:317-328`
- ✅ R11 S11.1 THEN 400 `VALIDATION_FAILED`（`field=coverImage`），零落库 | `B/post/PostService.java:243-250`；`BT/post/PostCrudTest.java:320`
- ✅ R11 S11.2 WHEN `coverImage` 为 `https://` 前缀且 ≤ 上限，或缺省/空串 | `B/post/PostService.java:243-250`；`BT/post/PostCrudTest.java:326-328`
- ✅ R11 S11.2 THEN 写侧行为与既有一致（201/200，DTO 形状不变） | `BT/post/PostCrudTest.java:326-328`
- ✅ R11 S11.3 WHEN title 由恰好等于上限数量的 emoji（每枚 2 个 UTF-16 code unit）组成 | `B/post/PostService.java:231,252-254,270,288`；`BT/post/PostCrudTest.java:339-343`
- ✅ R11 S11.3 THEN 通过长度校验（码点计数=上限）；再多一枚才 400 | `BT/post/PostCrudTest.java:340,347-352`；`B/post/PostService.java:252-254,270`

> 复核 COUNT：条=118 ✅=118 ❌=0（2026-12-30 随 `add-summary-and-inline-writing-hints` 由 102→112 条，同日随 `harden-backend-for-public-launch` R11 再 +6 条；顺带纠正本节此前遗留的 `✅=101 ❌=1` —— 该节表头与正文在 `close-audit-gaps-2026-12-29` 翻绿后已无 ❌，此行当时漏改）

---

## 5 `community`（136 条：✅ 136 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 社区占位落地页可公开访问（F1）
- ✅ R1 S1.1 WHEN 游客 GET /community | `F/app/community/page.tsx:12-28`；`FT/community.test.ts:28-46`
- ✅ R1 S1.1 THEN 200 含 Coming soon 文案+email 输入+提交控件，不要求登录（无 DOM 单测） | `F/app/community/page.tsx:24-27`；`F/components/WaitlistForm.tsx:58-70`；`F/lib/copy/en.ts:314-319`

### R2 waitlist 邮箱收集并按唯一索引去重（F1）
- ✅ R2 S2.1 WHEN 匿名 POST waitlist 合法邮箱 | `B/community/WaitlistController.java:55-65`
- ✅ R2 S2.1 THEN 201 落库（UTC createdAt）、data 仅 alreadyOnList=false | `B/community/WaitlistService.java:44-49`；`B/community/WaitlistResponse.java:15-16`；`BT/community/WaitlistTest.java:20-33`
- ✅ R2 S2.2 WHEN 再次 POST 同一邮箱 | `B/community/WaitlistService.java:41-43`
- ✅ R2 S2.2 THEN 200 幂等、行数不增、code=OK、alreadyOnList=true、不产生 500 | `B/community/WaitlistController.java:63-64`；`B/community/WaitlistService.java:50-52`；`BT/community/WaitlistTest.java:37`
- ✅ R2 S2.3 WHEN 邮箱格式非法 | `B/community/WaitlistService.java:36-40`
- ✅ R2 S2.3 THEN 400 VALIDATION_FAILED field=email，不入库 | `B/community/WaitlistService.java:38-39`；`BT/community/WaitlistTest.java:61`
- ✅ R2 S2.4 WHEN body 缺 email | `B/community/WaitlistService.java:31-35`
- ✅ R2 S2.4 THEN 400 VALIDATION_FAILED field=email | `BT/community/WaitlistTest.java:49`
- ✅ R2 S2.5 WHEN 带白名单外字段 / body 非 JSON 对象 | `B/community/WaitlistController.java:68-85`
- ✅ R2 S2.5 THEN 分别 400 UNKNOWN_FIELD（field 指该字段）与 MALFORMED_REQUEST | `B/community/WaitlistController.java:73-82`；`BT/community/WaitlistTest.java:73`；`BT/community/WaitlistTest.java:82`
- ✅ R2 S2.6 WHEN 同 IP 一分钟超 waitlist-per-min(10) | `B/config/RateLimitConfig.java:117-121`；`B/community/WaitlistController.java:57-60,87-89`
- ✅ R2 S2.6 THEN 429 RATE_LIMITED+Retry-After，被拒请求不落库 | `B/common/GlobalExceptionHandler.java:54-59`；`BT/community/WaitlistRateLimitTest.java:23`

### R3 种子帖只读详情复用 home，不新建端点（F2）
- ✅ R3 S3.1 WHEN 首页读 hotPosts.items 后进 /posts/{seedId} | `B/home/HomeService.java:146-160`；`F/app/posts/[id]/page.tsx:30-37`
- ✅ R3 S3.1 THEN items ≥10 条五键；详情 200 渲染 title/bodyMd | `B/home/HomeService.java:149-156`；`F/app/posts/[id]/page.tsx:45,56`
- ✅ R3 S3.2 WHEN 详情页渲染完成（三计数+三参与组件） | `F/app/posts/[id]/page.tsx:30-37,57-60`
- ✅ R3 S3.2 THEN 对 /posts/{id} 仍只 1 次请求、形状同 home R5、无编辑删除入口（无 DOM 单测） | `F/app/posts/[id]/page.tsx:31,43-62`；`F/components/PostEngagement.tsx:66-84`

### R4 comments 与 post_tags 结构本期预建（F3）
- ✅ R4 S4.1 WHEN 跑 V13+V14 后读 information_schema | `backend/src/main/resources/db/migration/V13__community.sql:20-41`；`backend/src/main/resources/db/migration/V14__community_engagement.sql:9-13`
- ✅ R4 S4.1 THEN comments 逐列+两索引、post_tags 复合 PK、V13 原七列零变化 | `backend/src/main/resources/db/migration/V14__community_engagement.sql:10-12`；`BT/support/SchemaMigrationTest.java:305-338`；`BT/support/SchemaMigrationTest.java:373-396`

### R5 AI 转帖 CTA 保持置灰并指向 /community
- ✅ R5 S5.1 WHEN 问答结果触发社区 CTA | `F/components/AskPanel.tsx:202-207`；`F/lib/copy/en.ts:230-232`
- ✅ R5 S5.1 THEN 渲染 disabled 按钮+Coming soon+/community 链接，点击无写请求（无 DOM 单测） | `F/components/AskPanel.tsx:458-468`

### R6 评论发布与回复（线程结构）
- ✅ R6 S6.1 WHEN 已登录 POST 顶层评论 | `B/community/CommentController.java:48-56`
- ✅ R6 S6.1 THEN 201、落库 parentCommentId=NULL、userId=JWT sub、verified=0，投影含 id/createdAt | `B/community/CommentService.java:63-69`；`B/community/CommentResponse.java:19-22`；`BT/community/CommentTest.java:57`
- ✅ R6 S6.2 WHEN POST 带 parentCommentId 的回复 | `B/community/CommentService.java:59,68`
- ✅ R6 S6.2 THEN 201 且落库 parent 等于该 id，postId 由路径裁定 | `B/community/CommentService.java:56,65`；`BT/community/CommentTest.java:82`
- ✅ R6 S6.3 WHEN parentCommentId 不存在/已软删/跨帖 | `B/community/CommentRepository.java:59-60`
- ✅ R6 S6.3 THEN 400 VALIDATION_FAILED field=parentCommentId，不入库（不用 404） | `B/community/CommentService.java:166-169`；`BT/community/CommentTest.java:98`
- ✅ R6 S6.4 WHEN content 缺失/空/全空白/超 2000 码点/非串 | `B/community/CommentService.java:134-150`
- ✅ R6 S6.4 THEN 400 VALIDATION_FAILED field=content，不入库 | `B/community/CommentService.java:137-147`；`BT/community/CommentTest.java:248`
- ✅ R6 S6.5 WHEN 路径 id 为 offline/不存在/非法形状 | `B/community/PostAccessGate.java:30-43`
- ✅ R6 S6.5 THEN 三态字节一致 404 POST_NOT_FOUND | `B/community/PostAccessGate.java:45-47`；`BT/community/CommentTest.java:273`
- ✅ R6 S6.6 WHEN 无 Bearer / 带白名单外字段 / body 非对象 | `B/community/CommentController.java:30`；`B/common/BodyFields.java:33-42`
- ✅ R6 S6.6 THEN 分别 401、400 UNKNOWN_FIELD、400 MALFORMED_REQUEST | `B/common/BodyFields.java:28-29,40-51`；`B/common/GlobalExceptionHandler.java:30-52`；`BT/community/CommentTest.java:299`

### R7 评论查询：顶层分页与回复分页
- ✅ R7 S7.1 WHEN 2 顶层（1 已软删）+3 回复，GET 顶层列表 | `B/community/CommentService.java:79-86`
- ✅ R7 S7.1 THEN list 长度 1、total=1、无 parentCommentId 非 null 项 | `B/community/CommentRepository.java:24-25`；`BT/community/CommentTest.java:125`
- ✅ R7 S7.2 WHEN GET /comments/{id}/replies?page=1&size=20 | `B/community/CommentController.java:58-63`
- ✅ R7 S7.2 THEN 未删回复按 createdAt ASC、total 为回复总数 | `B/community/CommentService.java:38,95-96`；`BT/community/CommentTest.java:125`
- ✅ R7 S7.3 WHEN size=0 / size=999 / page=abc | `B/common/Paging.java:38-40,56-71`
- ✅ R7 S7.3 THEN 非法值 400 field=page|size、999 收敛到 50，键集仍 {list,total,page,size} | `B/common/Paging.java:25,46-53`；`B/community/CommentResponse.java:40-54`；`BT/common/PagingTest.java:20,30,38`
- ✅ R7 S7.4 WHEN GET `/api/v1/comments/{不存在或非法形状 id}/replies` | `B/community/CommentService.java:94-97`；`BT/community/CommentTest.java:333,339-344`
- ✅ R7 S7.4 THEN 404 `COMMENT_NOT_FOUND`（不再 200 空页）；父体已软删但行仍在时回复仍 200（R8/S8.4） | `B/community/CommentService.java:95-96`；`BT/community/CommentTest.java:339-350,205-213`

### R8 评论软删除（作者本人，可审计）
- ✅ R8 S8.1 WHEN 作者 DELETE 自己的评论 | `B/community/CommentController.java:65-70`
- ✅ R8 S8.1 THEN 204、行仍在且 deletedAt 非空、顶层列表不再出现 | `B/community/CommentService.java:115`；`BT/community/CommentTest.java:189`
- ✅ R8 S8.2 WHEN 他人 DELETE 该评论 | `B/community/CommentService.java:112-114`
- ✅ R8 S8.2 THEN 403 FORBIDDEN 且该行 deletedAt 仍 NULL | `BT/community/CommentTest.java:218`
- ✅ R8 S8.3 WHEN DELETE 不存在/非法形状/已软删的 id | `B/community/CommentService.java:108-111`
- ✅ R8 S8.3 THEN 三态字节一致 404 COMMENT_NOT_FOUND | `B/community/CommentService.java:110`；`BT/community/CommentTest.java:218`
- ✅ R8 S8.4 WHEN 父体已软删仍 GET 其 replies | `B/community/CommentService.java:88-103`
- ✅ R8 S8.4 THEN 200 返回其未删回复（回复不随父体蒸发） | `B/community/CommentService.java:99-100`；`BT/community/CommentTest.java:125`

### R9 投票：一人一票、赞踩互斥、可撤、实时聚合
- ✅ R9 S9.1 WHEN 已登录 PUT {"value":"up"} | `B/community/VoteController.java:41-47`
- ✅ R9 S9.1 THEN 200 {value:"up"}，(userId,postId) 恰一行 value=up | `B/community/VoteRepository.java:24-29`；`BT/community/VoteTest.java:44`
- ✅ R9 S9.2 WHEN 同一用户再 PUT down | `B/community/VoteService.java:39-46`
- ✅ R9 S9.2 THEN 200 {value:"down"}，仍只一行（不出现 up+down 两行） | `B/community/VoteRepository.java:27`；`BT/community/VoteTest.java:61`；`BT/community/VoteTest.java:104`
- ✅ R9 S9.3 WHEN DELETE 投票后再 DELETE 一次 | `B/community/VoteController.java:49-56`
- ✅ R9 S9.3 THEN 两次均 204，第一次后明细行消失，第二次不报错 | `B/community/VoteService.java:50-53`；`B/community/VoteRepository.java:31-33`；`BT/community/VoteTest.java:85`
- ✅ R9 S9.4 WHEN value 缺失或非 up|down；或无 Bearer | `B/community/VoteService.java:85-97`
- ✅ R9 S9.4 THEN 分别 400 field=value 与 401；帖子三态同 S6.5 | `B/community/VoteService.java:89-94`；`B/community/PostAccessGate.java:35-47`；`BT/community/VoteTest.java:120`；`BT/community/VoteTest.java:152`
- ✅ R9 S9.5 WHEN 多人投 up/1 人投 down 后 GET /posts/{id} | `B/home/PostsController.java:54,82-85`
- ✅ R9 S9.5 THEN upCount/downCount 与 post_votes 明细一致，与 replyCount 无换算 | `B/community/VoteRepository.java:43-46`；`B/community/VoteService.java:63-74`；`BT/home/HomeFeedTest.java:445-484`（口径钉子测试用 2 up+1 down 断言，与 spec 举例的 3 up 同判）；`BT/community/FeedAggregateTest.java:125-145`

### R10 收藏帖子与"我的收藏"列表
- ✅ R10 S10.1 WHEN 已登录用户先 POST 一次、再 POST 同一帖 | `B/community/FavoriteController.java:48-55`
- ✅ R10 S10.1 THEN 分别 201（false）与 200（true），表内该组合仍 1 行 | `B/community/FavoriteController.java:53`；`B/community/FavoriteService.java:50-59`；`B/community/FavoriteRepository.java:30-35`；`BT/community/FavoriteTest.java:53`
- ✅ R10 S10.2 WHEN DELETE 收藏；随后再 DELETE 一次 | `B/community/FavoriteController.java:57-64`
- ✅ R10 S10.2 THEN 两次均 204 | `B/community/FavoriteService.java:62-66`；`B/community/FavoriteRepository.java:38-40`；`BT/community/FavoriteTest.java:74`
- ✅ R10 S10.3 WHEN 收藏 3 帖（1 帖转 offline），GET 我的收藏 page=1&size=20 | `B/community/FavoriteController.java:66-73`
- ✅ R10 S10.3 THEN list 长度 2、total=2（同 JOIN 口径），项内含 favoritedAt | `B/community/FavoriteService.java:28,70-88`（`:72-78` total 同 JOIN）；`BT/community/FavoriteTest.java:91`
- ✅ R10 S10.4 WHEN 已登录用户 GET /posts/{id}/engagement | `B/community/EngagementController.java:22-25`
- ✅ R10 S10.4 THEN 200 {myVote,favorited} 恰反映本人状态；无 Bearer 401 | `B/community/EngagementService.java:25-29`；`BT/community/EngagementTest.java:66`；`BT/community/EngagementTest.java:104`

### R11 详情页参与面交互（投票 / 收藏 / 评论）
- ✅ R11 S11.1 WHEN 已登录用户在 upCount=3/downCount=1 详情页点 👍 | `F/components/PostEngagement.tsx:71-72`；`F/components/VoteButtons.tsx:85-106`（渲染层无 DOM 单测）
- ✅ R11 S11.1 THEN 同帧 up=4 且 aria-pressed，PUT body value=up，post_votes 恰一行 | `F/lib/engagement.ts:93-116`；`F/components/VoteButtons.tsx:47-59`；`F/lib/engagement.ts:238-244`；`B/community/VoteRepository.java:24-29`；`FT/engagement.test.ts:61`（reducer 层，渲染无 DOM 单测）；`BT/community/VoteTest.java:104`
- ✅ R11 S11.2 WHEN 已投 up 的用户接着点 👎 | `F/components/VoteButtons.tsx:41-67`
- ✅ R11 S11.2 THEN 即时 up-1/down+1 高亮移 👎，服务端 upsert 同行，前端不发 DELETE | `F/lib/engagement.ts:83-85`；`F/lib/engagement.ts:93-116`；`B/community/VoteRepository.java:24-29`；`FT/engagement.test.ts:71`；`BT/community/VoteTest.java:61`
- ✅ R11 S11.3 WHEN 已投 up 的用户再点一次 👍 | `F/lib/engagement.ts:83-85`（voteAction 判撤票）
- ✅ R11 S11.3 THEN 即时 up-1 均非按下态，DELETE→204 后保持，无投票行 | `F/components/VoteButtons.tsx:52-59`；`F/lib/engagement.ts:238-244`；`FT/engagement.test.ts:78`；`BT/community/VoteTest.java:85`
- ✅ R11 S11.4 WHEN 写请求以失败落定（不可达/5xx/4xx） | `F/components/VoteButtons.tsx:61-63`（回滚调用）
- ✅ R11 S11.4 THEN 整体回到点击前状态+按 code 文案，回滚中计数不为负 | `F/lib/engagement.ts:125-127`；`F/lib/engagement.ts:74-75`（floored 不为负）；`F/lib/engagement.ts:184-207`；`FT/engagement.test.ts:106`；`FT/engagement.test.ts:85`（钳位）
- ✅ R11 S11.5 WHEN 未登录点 👍/👎/收藏/评论提交 | `F/components/VoteButtons.tsx:43-45`；`F/components/BookmarkButton.tsx:45-72`；`F/components/CommentForm.tsx:45-47`
- ✅ R11 S11.5 THEN 跳 /login?next=/posts/{id}（safeNext 校验），无写请求、计数不变 | `F/lib/engagement.ts:223-224`；`F/lib/next.ts:11`；`F/app/login/page.tsx:10,19`；`FT/engagement.test.ts:227`（路径构造 describe，游客深链 it `:243`）
- ✅ R11 S11.6 WHEN 首次收藏后立刻再点一次 | `F/components/BookmarkButton.tsx:45-72`
- ✅ R11 S11.6 THEN 图标空心/填充切换，201 与 200 同为成功，再点 DELETE→204，恒 ≤1 行 | `F/components/BookmarkButton.tsx:97`（图标切换，无 DOM 单测）；`F/lib/engagement.ts:139-150`；`B/community/FavoriteController.java:48-55`；`B/community/FavoriteRepository.java:30-35`；`FT/engagement.test.ts:129-150`（该段 4 条用例在 130/137/142/146 行）；`BT/community/FavoriteTest.java:53`
- ✅ R11 S11.7 WHEN 25 条顶层评论，打开详情页点一次"加载更多" | `F/components/CommentSection.tsx:61-89`
- ✅ R11 S11.7 THEN 首屏 page=1&size=20 渲染 20 条，点后进 page=2 追加 5 条不重排，到底入口消失 | `F/lib/engagement.ts:212-220`；`F/lib/engagement.ts:160-172`（appendPage 去重/hasMore）；`F/components/CommentSection.tsx:237-241`；`FT/engagement.test.ts:153`；`FT/engagement.test.ts:160`；`FT/engagement.test.ts:168`；`FT/engagement.test.ts:174`（排序 ASC 由服务端 `B/community/CommentRepository.java:24-27` 保证）
- ✅ R11 S11.8 WHEN 某顶层评论有回复而用户尚未点击展开 | `F/components/CommentSection.tsx:190-196`（顶层投影无 replyCount，显示通用「回复」标签而非"查看 3 条回复"计数文案——口径括注）
- ✅ R11 S11.8 THEN 未点击不发回复请求；点击后才请求 replies page=1&size=20 就地展开 | `F/components/CommentSection.tsx:119-139`（toggleThread 仅在点击时取数，无预取；渲染层无 DOM 单测）；`F/lib/engagement.ts:212-220`（repliesPath）
- ✅ R11 S11.9 WHEN 提交 {content} 顶层评论或带 parentCommentId 的回复 | `F/components/CommentForm.tsx:42-77`
- ✅ R11 S11.9 THEN POST→201，把服务端回包那一条追加（不自造 id/createdAt），输入框清空 | `F/lib/engagement.ts:271-279`；`F/components/CommentForm.tsx:57-58`（清空+onCreated 用服务端回包）；`B/community/CommentController.java:48-56`；`FT/engagement.test.ts:325`
- ✅ R11 S11.10 WHEN authorId 等于当前 me.id 才显示删除入口 | `F/lib/engagement.ts:179-181`（canDeleteComment）；`F/components/CommentSection.tsx:197-201`
- ✅ R11 S11.10 THEN DELETE→204 条目即移除；若后端仍 403 则按 code 给文案且不移除 | `F/components/CommentSection.tsx:141-161`；`F/lib/engagement.ts:184-207`；`FT/engagement.test.ts:180`；`FT/engagement.test.ts:186`
- ✅ R11 S11.11 WHEN 写请求命中限流返回 429 RATE_LIMITED | `B/config/RateLimitConfig.java:126-130`（评论 10/min）；`B/config/RateLimitConfig.java:132-136`（vote+favorite 共用 60/min）
- ✅ R11 S11.11 THEN 回滚同 S11.4 并显"慢一点"文案，不显示倒计时秒数 | `F/lib/engagement.ts:187-188`（RATE_LIMITED→rateLimited 键，文案无秒数）；`F/lib/api.ts:19-33`（ApiError 不透出 Retry-After）；`FT/engagement.test.ts:197`
- ✅ R11 S11.12 WHEN 执行 scripts/check.sh | `scripts/check.sh:65-87`
- ✅ R11 S11.12 THEN 三个前端测试文件全绿+typecheck 通过；组件渲染不属自动门禁 | `FT/engagement.test.ts:60`；`FT/engagement-bff.test.ts:64`（六写面）；`FT/copy.test.ts:6-18`（en/zh 键集相等）；vitest 为 node 环境无 DOM，渲染交互由浏览器活体取证（无 DOM 单测）

### R12 帖子列表读面：游标/offset 双分页 + 三个实时计数
- ✅ R12 S12.1 WHEN 未携带任何凭据 GET /api/v1/posts | `B/community/PostsFeedController.java:43-57`；`B/config/SecurityConfig.java:70`（零尾段路径自行登记公开读）
- ✅ R12 S12.1 THEN data 恰五键、page=1、size=20；项恰七键；excerpt 同 160 码点口径 | `B/community/PostsFeedResponse.java:33-43,45-59`；`B/community/PostsFeedService.java:44-45,184-200`；`B/home/HomeService.java:162-177`；`BT/community/PostsFeedTest.java:104`；`BT/contract/ResponseShapeWhitelistTest.java:365-379`
- ✅ R12 S12.2 WHEN 3 顶层(1 软删、1 挂 2 回复)、2 up、1 down、4 收藏后读列表 | `B/community/PostsFeedService.java:184-200`
- ✅ R12 S12.2 THEN commentCount=2、upCount=2、favoriteCount=4；与详情同口径 | `B/community/CommentRepository.java:35,41-43`；`B/community/VoteRepository.java:41,57-59`；`B/community/FavoriteRepository.java:50-57`；`BT/community/FeedAggregateTest.java:96`；`BT/community/FeedAggregateTest.java:125-145`；`BT/community/FeedAggregateTest.java:149`；`BT/community/PostsFeedTest.java:145`
- ✅ R12 S12.3 WHEN 库内 5 帖有 1 帖转 offline，读列表任意一页 | `B/community/PostsFeedService.java:42`（READABLE 谓词）
- ✅ R12 S12.3 THEN list 不含该帖且 total=4 | `B/community/PostsFeedService.java:175-178`；`BT/community/PostsFeedTest.java:178`
- ✅ R12 S12.4 WHEN size=5 取 nextCursor 翻页，与 page=2&size=5 对比 | `B/community/PostsFeedService.java:129-156`（keyset）
- ✅ R12 S12.4 THEN 游标页与 page=2 postId 逐项相同且与首页无交集（publishedAt DESC,id DESC 全序破平） | `B/community/PostsFeedService.java:44-45`（ORDER_BY 含 id 破平位）；`B/common/CursorService.java:50-60`；`BT/community/PostsFeedTest.java:191`（含撞值钉子帖）
- ✅ R12 S12.5 WHEN 游标到末页或某页本就 0 条 | `B/community/PostsFeedService.java:149-155`
- ✅ R12 S12.5 THEN 200、list=[]、nextCursor=null（键在、非空串缺键）、total 真实；不因空页 404 | `B/community/PostsFeedResponse.java:45-59`；`BT/community/PostsFeedTest.java:235`；`BT/contract/ResponseShapeWhitelistTest.java:365-379`（nextCursor null 键在）
- ✅ R12 S12.6 WHEN 签名不符/非规范 base64url/过 15min TTL/跨面游标 | `B/common/CursorService.java:62-97`（`:79-81` 非规范、`:82-85` HMAC+TTL、`:86-89` 绑定槽）
- ✅ R12 S12.6 THEN 四种成因一律 400 INVALID_CURSOR 同文案；不 500、不回退第一页 | `B/common/CursorService.java:119-125`；`BT/common/CursorServiceTest.java:46`；`BT/common/CursorServiceTest.java:54`；`BT/common/CursorServiceTest.java:62`；`BT/common/CursorServiceTest.java:72`；`BT/community/PostsFeedTest.java:253`
- ✅ R12 S12.7 WHEN cursor 与 page 同时给 | `B/community/PostsFeedService.java:113-126`（cursor 优先）
- ✅ R12 S12.7 THEN 按游标取页且响应 page=null，不因参数冗余被拒，total 真实 | `B/community/PostsFeedService.java:149-155`；`BT/community/PostsFeedTest.java:291`
- ✅ R12 S12.8 WHEN 依次请求 size=500、size=0、size=abc、page=0 | `B/community/PostsFeedService.java:32`（MAX=100）；`B/common/Paging.java:48-59`（钳制）
- ✅ R12 S12.8 THEN 500 钳为 100 返 200；后三者 400 field=size/size/page；既有三分页 50 上限不受影响 | `B/common/Paging.java:23-25,46-71`；`BT/common/PagingTest.java:20`；`BT/common/PagingTest.java:30`；`BT/common/PagingTest.java:38`；`BT/community/PostsFeedTest.java:307`
- ✅ R12 S12.9 WHEN 一页返回 100 条 | `B/community/PostsFeedService.java:184-200`（按本页 postId 集合批取）
- ✅ R12 S12.9 THEN 计数逐条正确、无值补 0；WHERE postId IN(…) GROUP BY 各一条聚合 | `B/community/CommentRepository.java:41-43`；`B/community/VoteRepository.java:57-59`；`B/community/FavoriteRepository.java:50-57`；`B/community/PostsFeedService.java:192-199`（orZero 补 0）；`BT/community/FeedAggregateTest.java:166`
- ✅ R12 S12.10 WHEN 同一 IP 打满 contentReadLimiter（120/min，登录键 u:<sub>） | `B/community/PostsFeedController.java:49-53`；`B/config/RateLimitConfig.java:61-65`；`B/community/RateLimitGate.java:16-21`
- ✅ R12 S12.10 THEN 429 RATE_LIMITED+Retry-After；正常响应 Cache-Control public,max-age=0,s-maxage=60 | `B/common/GlobalExceptionHandler.java:54-59`；`B/community/PostsFeedController.java:55`；`FT/posts-feed-bff.test.ts:175`（429 封套穿透）
- ✅ R12 S12.11 WHEN HMAC 游标从 guides/qa 两份重复提到 common/CursorService | `B/common/CursorService.java:50-60`（两不透明绑定槽、payload 五段不变）
- ✅ R12 S12.11 THEN 同一绑定新代码签出与旧实现逐字节相同；guides/qa 既有用例一字不改全绿 | `BT/common/CursorServiceTest.java:85`（byteCompatibleWithOldImplementation）；`BT/common/CursorServiceTest.java:37-72`（原四条往返/过期/绑定/篡改原样搬位）
- ✅ R12 S12.12 WHEN 执行 scripts/check.sh | `scripts/check.sh:65-87`
- ✅ R12 S12.12 THEN PostsFeedTest、CursorServiceTest 全绿；WhitelistTest 钉键集；快照 +1；前端 BFF 用例钉住 | `BT/community/PostsFeedTest.java:104-307`；`BT/common/CursorServiceTest.java:35-95`；`BT/contract/ResponseShapeWhitelistTest.java:365-379`；`BT/contract/OpenApiContractSnapshotTest.java:182-184`；`backend/src/test/resources/openapi/contract.snapshot.json:6015`（paths/operations +1 后登记位）；`FT/posts-feed-bff.test.ts:65`；`FT/posts-feed-bff.test.ts:95`

### R13 帖子列表可选排序：最新发布 / 最多点赞 / 最多评论
- ✅ R13 S13.1 WHEN 不带 sort 或 sort=publishedAt 请求任意一页 | `B/community/PostsFeedService.java:48,72-81`（缺省即 publishedAt 走 R12 默认路径）
- ✅ R13 S13.1 THEN 与 R12 交付形态逐字段一致；R12 既有用例一字不改全绿 | `B/community/PostsFeedService.java:129-156`（默认排序代码未动）；`BT/community/PostsFeedTest.java:104,191,235`（默认序旧用例原样在跑）
- ✅ R13 S13.2 WHEN A(2 up)、B(1 up 较新)、C(无票最新发布)、D(1 up) 请求 sort=upCount | `B/community/PostsFeedService.java:55-58`（SELECT_BY_UP 引用 VoteRepository.VALUE_UP）
- ✅ R13 S13.2 THEN 序 A、B、D、C（同票 publishedAt DESC 破平、无票按 0 沉底）；展示值即排序基数 | `B/community/PostsFeedService.java:58,64-65`（COALESCE+ORDER_BY_UP 破平位）；`BT/community/PostsFeedTest.java:328`
- ✅ R13 S13.3 WHEN 一帖 2 顶层未删、另一帖 1 顶层，请求 sort=commentCount | `B/community/PostsFeedService.java:60-63`（SELECT_BY_COMMENTS）
- ✅ R13 S13.3 THEN 按 2 排在按 1 前；排序聚合与展示聚合引用同一谓词常量 | `B/community/PostsFeedService.java:62`（引用 `B/community/CommentRepository.java:35` TOP_LEVEL_FILTER，无第二份字面量）；`BT/community/PostsFeedTest.java:351`
- ✅ R13 S13.4 WHEN 同一数据集含 1 条 offline 帖，分别以三种 sort 读列表 | `B/community/PostsFeedService.java:42`（WHERE 同一条，排序只换 ORDER BY）
- ✅ R13 S13.4 THEN 三者 list 均不含该帖且 total 同为可读帖数 | `B/community/PostsFeedService.java:175-178`；`BT/community/PostsFeedTest.java:370`
- ✅ R13 S13.5 WHEN sort=upCount 且带任意合法游标 | `B/community/PostsFeedService.java:113-126`（`:118-121` 聚合×游标组合拒绝）
- ✅ R13 S13.5 THEN 400 INVALID_CURSOR 同 S12.6 文案、不降级；sort 缺省时同一游标照常可用，槽不动 | `B/common/CursorService.java:119-125`；`B/community/PostsFeedService.java:38-39`（槽 ("posts","") 不动）；`BT/community/PostsFeedTest.java:385`；`BT/common/CursorServiceTest.java:37`
- ✅ R13 S13.6 WHEN sort=commentCount&page=1&size=5（可读帖明显不止 5 条） | `B/community/PostsFeedService.java:164-172`（loadAggregate）
- ✅ R13 S13.6 THEN 200 且 nextCursor 恒 null（本排序无游标位，非"到底"），page=1、total 真实 | `B/community/PostsFeedService.java:170`（nextCursor 恒 null）；`BT/community/PostsFeedTest.java:411`
- ✅ R13 S13.7 WHEN 依次请求 sort=views、sort=（空串）、sort="upCount desc" | `B/community/PostsFeedService.java:72-89`（parseSort）
- ✅ R13 S13.7 THEN 400 VALIDATION_FAILED field=sort，不回落默认；size/page 分流三排序下一致 | `B/community/PostsFeedService.java:83-88`；`B/common/Paging.java:48-76`；`BT/community/PostsFeedTest.java:426`
- ✅ R13 S13.8 WHEN 聚合排序第 1、2 页之间某第 2 页帖被投出一票 | 榜单语义不承诺跨请求快照一致（spec 即无一致性要求，无代码需对应）
- ✅ R13 S13.8 THEN 该帖 MAY 出现在第 1 页；Cache-Control 与默认排序同口径 | `B/community/PostsFeedController.java:55`（全 sort 同发 s-maxage=60）；`B/community/PostsFeedService.java:129-156`（每请求实时聚合，无物化）
- ✅ R13 S13.9 WHEN 重生成 contract.snapshot.json 并跑 contract.* | `BT/contract/OpenApiContractSnapshotTest.java:182-184`
- ✅ R13 S13.9 THEN 差集仅 /api/v1/posts 新增 sort 参数；WhitelistTest 五键/七键一字不改仍绿 | `backend/src/test/resources/openapi/contract.snapshot.json:6015,6041`（list_6 的 sort 参数登记位）；`BT/contract/ResponseShapeWhitelistTest.java:365-379`
- ✅ R13 S13.10 WHEN 执行 scripts/check.sh | `scripts/check.sh:65-87`
- ✅ R13 S13.10 THEN PostsFeedTest 排序用例、posts.test.ts sort 拼串、posts-feed-bff 透传全绿 | `BT/community/PostsFeedTest.java:328,351,370,385,411,426`；`FT/posts.test.ts:152,169`（缺省不发、显式必发）；`FT/posts.test.ts:216`；`FT/posts-feed-bff.test.ts:125`（sort 查询串原样透传）

> 复核 COUNT：条=136 ✅=136 ❌=0

---

## 6 `todo`（76 条：✅ 76 / ❌ 0，显式 WHEN/THEN 逐行）

> 清单实为 86 行：76 条 WHEN/THEN 计入条数，另有 10 条 `AND` 实现补充行（R1 三条、R2 两条、R4 两条、R6 三条）**不计入条数**。

### R1 创建待办 `POST /api/v1/todos`
- ✅ R1 S1.1 WHEN 已登录 POST `/api/v1/todos` body 仅 `{"title":"买牛奶"}` | `B/todo/TodoController.java:46-54`；`BT/todo/TodoCreateTest.java:72-96`
- ✅ R1 S1.1 THEN 201，data 恰七键、`done=false`、`version=0`、`createdAt==updatedAt` | `B/todo/TodoService.java:94-100`；`B/todo/TodoView.java:15-16`
- ✅ R1 S1.1 AND 新增一行且 `userId` 取令牌 sub（非 body 任何字段） | `B/todo/TodoController.java:49`；`B/todo/TodoService.java:96-98`
- ✅ R1 S1.2 WHEN `{"title":"  买牛奶  "}`（首尾含空白） | `B/todo/TodoService.java:71`；`BT/todo/TodoCreateTest.java:100-115`
- ✅ R1 S1.2 THEN 201，存储与返回的 title 均为 trim 后值 | `B/todo/TodoService.java:98,160-171`；`BT/todo/TodoCreateTest.java:100-115`
- ✅ R1 S1.3 WHEN 缺 title / `""` / `"   "` / trim 后码点 >200 | `B/todo/TodoService.java:68-75,174-177`；`BT/todo/TodoCreateTest.java:119-130,134-147`
- ✅ R1 S1.3 THEN 400 `VALIDATION_FAILED` 且 `fieldErrors` 含 `field:"title"` | `B/todo/TodoService.java:69,73,86-88`
- ✅ R1 S1.3 AND 判定先于 INSERT，不产生任何写入 | `B/todo/TodoService.java:86-98`
- ✅ R1 S1.4 WHEN 类型不符：`title:null`/`title:123`/`notes:123`/`notes:["a"]` | `B/todo/TodoService.java:68,77-78`；`BT/todo/TodoCreateTest.java:151-168`
- ✅ R1 S1.4 THEN 400 `VALIDATION_FAILED` 逐字段列出全部不合规项且不写入 | `B/todo/TodoService.java:64,86-88`
- ✅ R1 S1.5 WHEN `notes` trim 后码点数 >2000 | `B/todo/TodoService.java:80-82`；`BT/todo/TodoCreateTest.java:172-180`
- ✅ R1 S1.5 THEN 400 `VALIDATION_FAILED` 且 `fieldErrors` 含 `field:"notes"` | `B/todo/TodoService.java:81-82,86-88`
- ✅ R1 S1.6 WHEN body 出现 `title`/`notes` 之外字段（`userId`/`done`/`status`） | `B/todo/TodoService.java:63`；`BT/todo/TodoCreateTest.java:184-195`
- ✅ R1 S1.6 THEN 400 `UNKNOWN_FIELD` 指明字段名，不产生写入 | `B/common/BodyFields.java:33-42`
- ✅ R1 S1.7 WHEN body 不是合法 JSON | `B/common/BodyFields.java:25,40-51`；`BT/todo/TodoCreateTest.java:199-208`
- ✅ R1 S1.7 THEN 400 `MALFORMED_REQUEST` | `B/common/BodyFields.java:45,48`；`B/common/GlobalExceptionHandler.java:62-65`
- ✅ R1 S1.8 WHEN 该用户已有 5000 条待办再 POST | `B/todo/TodoService.java:36,89-90`；`BT/todo/TodoCreateTest.java:212-221`
- ✅ R1 S1.8 THEN 409 `QUOTA_EXCEEDED` 且不产生任何写入 | `B/todo/TodoService.java:90-93`
- ✅ R1 S1.8 AND 判定位于校验通过后、INSERT 前（count-then-insert 竞窗为已裁决接受项） | `B/todo/TodoService.java:86-98`

### R2 列表查询 `GET /api/v1/todos`
- ✅ R2 S2.1 WHEN 无参数 GET `/api/v1/todos` | `B/todo/TodoController.java:56-63`；`BT/todo/TodoListTest.java:113-121`
- ✅ R2 S2.1 THEN 200 恰两键 `{items,nextCursor}`、默认 ≤20、`createdAt/id DESC`、仅本人、空态 `[]`/`null` | `B/todo/TodoService.java:103-143`；`B/todo/TodoListPage.java:14-15`；`BT/todo/TodoListTest.java:113,123-149`
- ✅ R2 S2.2 WHEN `?status=active`（或 `done`） | `B/todo/TodoService.java:104-107,123-127`；`BT/todo/TodoListTest.java:166-181`
- ✅ R2 S2.2 THEN items 中 `done` 全为 `false`（`done` 过滤则全为 `true`） | `B/todo/TodoService.java:123-127`
- ✅ R2 S2.3 WHEN 数据不变时携上页 `nextCursor` 再 GET | `B/todo/TodoService.java:128-142`；`BT/todo/TodoListTest.java:212-244`
- ✅ R2 S2.3 THEN 下一页与上页无重复、全集无遗漏，到底 `nextCursor=null` | `B/todo/TodoService.java:130-143`
- ✅ R2 S2.3 AND 签发判据为取 `limit+1` 行探活，容器无总数字段 | `B/todo/TodoService.java:135,137-142`；`B/todo/TodoListPage.java:9-15`
- ✅ R2 S2.4 WHEN `?status=ARCHIVED`（枚举恒小写 `all|active|done`） | `B/todo/TodoService.java:48,104-106`；`BT/todo/TodoListTest.java:183-193`
- ✅ R2 S2.4 THEN 400 `VALIDATION_FAILED` `fieldErrors:[{field:"status"}]` | `B/todo/TodoService.java:105-106,195-198`
- ✅ R2 S2.5 WHEN `limit=0`/`limit=101`/`limit=abc` | `B/todo/TodoService.java:108-118`；`BT/todo/TodoListTest.java:195-210`
- ✅ R2 S2.5 THEN 400 `VALIDATION_FAILED` `field:"limit"`（约束整数 1–100） | `B/todo/TodoService.java:111-117`
- ✅ R2 S2.6 WHEN cursor 解码失败/验签失败/绑定不符/已过期 >15min | `B/common/CursorService.java:39,62-96`；`BT/todo/TodoListTest.java:262-305`
- ✅ R2 S2.6 THEN 400 `INVALID_CURSOR` 四成因逐字节一致（单源判词、不回显游标） | `B/common/CursorService.java:42,123-125`；`BT/todo/TodoListTest.java:262-305`
- ✅ R2 S2.6 AND cursor 为不透明 HMAC 五段 `\u0001` 载荷，`bindA=userId`、`bindB="todo"` | `B/common/CursorService.java:55-60,87-88`；`B/todo/TodoService.java:129,141`
- ✅ R2 S2.7 WHEN A 查列表而库中存在 B 的待办 | `B/todo/TodoService.java:120`；`BT/todo/TodoListTest.java:123-149`
- ✅ R2 S2.7 THEN `items` 不含 B 的数据也不含 B 的任何计数信息 | `B/todo/TodoService.java:119-143`；`B/todo/TodoListPage.java:14-15`

### R3 单条查询 `GET /api/v1/todos/{id}`
- ✅ R3 S3.1 WHEN GET 指向本人待办 | `B/todo/TodoController.java:65-70`；`BT/todo/TodoSingleTest.java:69-82`
- ✅ R3 S3.1 THEN 200 = Todo 对象，恰七键 | `B/todo/TodoService.java:146-148,225-233`；`B/todo/TodoView.java:15-16`
- ✅ R3 S3.2 WHEN `id` 合形状但不存在或属他人 | `B/todo/TodoService.java:227-231`；`BT/todo/TodoSingleTest.java:84-109`
- ✅ R3 S3.2 THEN 均 404 `TODO_NOT_FOUND`，固定判词不回显 id，GET/PATCH/DELETE 三面同构 | `B/todo/TodoService.java:191-193`；`BT/todo/TodoSingleTest.java:84-109`
- ✅ R3 S3.3 WHEN `id` 不合小写 36-hex 形状（`123`/`<script>`/大写） | `B/todo/TodoService.java:39-40,183-188`；`BT/todo/TodoSingleTest.java:111-122`
- ✅ R3 S3.3 THEN 400 `INVALID_TODO_ID`，形状闸先于查库、不复用 404 | `B/todo/TodoService.java:183-188,226`

### R4 编辑待办 `PATCH /api/v1/todos/{id}`
- ✅ R4 S4.1 WHEN PATCH `{"done":true,"version":0}` | `B/todo/TodoController.java:72-78`；`BT/todo/TodoPatchTest.java:82-100`
- ✅ R4 S4.1 THEN 200 `done=true`、`version+1`、`updatedAt` 变新，未提交的 title/notes 原值不变 | `B/todo/TodoService.java:320-330,342-343`
- ✅ R4 S4.2 WHEN 提交字段值与当前全同（含 `notes:null` 对 `null`）且 version 等于当前值 | `B/todo/TodoService.java:323-324`；`BT/todo/TodoPatchTest.java:102-124,126-138`
- ✅ R4 S4.2 THEN 200 = 当前 Todo，`version`/`updatedAt` 均冻结、不视为错误 | `B/todo/TodoService.java:323-326`
- ✅ R4 S4.3 WHEN `{"notes":null,"version":v}` | `B/todo/TodoService.java:275-277,321`；`BT/todo/TodoPatchTest.java:126-138`
- ✅ R4 S4.3 THEN 200 且 `notes` 变为 `null`（缺省才是不修改） | `B/todo/TodoService.java:276-277,321`
- ✅ R4 S4.4 WHEN 携带 version ≠ 服务端当前值（落后或超前） | `B/todo/TodoService.java:311`；`BT/todo/TodoPatchTest.java:140-163,165-175`
- ✅ R4 S4.4 THEN 409 `VERSION_CONFLICT` 且响应附 `data.current` 七键快照，不覆盖写入 | `B/todo/TodoService.java:311-315`；`B/common/GlobalExceptionHandler.java:48-50`；`BT/todo/TodoPatchTest.java:140-163`
- ✅ R4 S4.5 WHEN 两客户端携同一 version 同时 PATCH 同一待办 | `BT/todo/TodoPatchTest.java:177-202`
- ✅ R4 S4.5 THEN 恰一个 200（version+1），另一个 409（成功数==1） | `B/todo/TodoService.java:328-341`；`BT/todo/TodoPatchTest.java:177-202`
- ✅ R4 S4.6 WHEN body 为 `{}` 或只有合法的 `version` 一个字段 | `B/todo/TodoService.java:255-258,316-319`；`BT/todo/TodoPatchTest.java:337-358`
- ✅ R4 S4.6 THEN 400 `NO_UPDATES`，数据与 version 均不变 | `B/todo/TodoService.java:316-319`
- ✅ R4 S4.7 WHEN 带可更新字段却缺 version，或 version 为字符串/小数/负数 | `B/todo/TodoService.java:295-305`；`BT/todo/TodoPatchTest.java:360-375`
- ✅ R4 S4.7 THEN 400 `VALIDATION_FAILED` 且 `fieldErrors` 含 `field:"version"` | `B/todo/TodoService.java:296-309`
- ✅ R4 S4.7 AND `{"version":0}` 走 NO_UPDATES，`{"version":999}` 走 409 优先于 NO_UPDATES | `B/todo/TodoService.java:311-319`；`BT/todo/TodoPatchTest.java:326-335,337-358`
- ✅ R4 S4.8 WHEN title 改成空串/纯空白/trim 后 >200 码点，或 notes >2000 码点 | `B/todo/TodoService.java:264-287`；`BT/todo/TodoPatchTest.java:377-389`
- ✅ R4 S4.8 THEN 400 `VALIDATION_FAILED` 带对应 fieldErrors，`version` 不递增 | `B/todo/TodoService.java:268-271,282-285,306-309`
- ✅ R4 S4.9 WHEN body 含 `id`/`createdAt`/`userId` 任一 | `B/todo/TodoService.java:46,241-247`；`BT/todo/TodoPatchTest.java:284-306`
- ✅ R4 S4.9 THEN 400 `IMMUTABLE_FIELD` 指明字段名，判定排在 UNKNOWN_FIELD 之前 | `B/todo/TodoService.java:241-254`
- ✅ R4 S4.9 AND 白名单（title/notes/done/version）之外的其他字段 → 400 `UNKNOWN_FIELD` | `B/todo/TodoService.java:47,248-254`；`BT/todo/TodoPatchTest.java:284-306`
- ✅ R4 S4.10 WHEN 目标 `id` 不存在，或存在但属他人 | `B/todo/TodoService.java:240`；`BT/todo/TodoPatchTest.java:274-282,391-408`
- ✅ R4 S4.10 THEN 两种情况均 404 `TODO_NOT_FOUND` 且响应完全一致 | `B/todo/TodoService.java:191-193,225-233`；`BT/todo/TodoSingleTest.java:84-109`
- ✅ R4 S4.11 WHEN 路径 `id` 不合小写 36-hex 形状 | `B/todo/TodoService.java:239`；`BT/todo/TodoPatchTest.java:265-272`
- ✅ R4 S4.11 THEN 400 `INVALID_TODO_ID` | `B/todo/TodoService.java:183-188`

### R5 删除待办 `DELETE /api/v1/todos/{id}`
- ✅ R5 S5.1 WHEN DELETE 指向本人待办 | `B/todo/TodoController.java:80-87`；`BT/todo/TodoDeleteTest.java:52-67`
- ✅ R5 S5.1 THEN 204 空体，该行物理删除，随后 GET 同 id 得 404 `TODO_NOT_FOUND` | `B/todo/TodoService.java:150-155`；`BT/todo/TodoDeleteTest.java:52-67`
- ✅ R5 S5.2 WHEN 对同一 id 第二次 DELETE | `BT/todo/TodoDeleteTest.java:69-83`
- ✅ R5 S5.2 THEN 404 `TODO_NOT_FOUND`，不带"已删除"类差异信息 | `B/todo/TodoService.java:152-154,191-193`
- ✅ R5 S5.3 WHEN DELETE 指向他人 id 或任意合形状的不存在 UUID | `BT/todo/TodoDeleteTest.java:85-95`
- ✅ R5 S5.3 THEN 均 404 `TODO_NOT_FOUND`，他人数据不受影响 | `B/todo/TodoService.java:152-154`；`BT/todo/TodoDeleteTest.java:85-95`
- ✅ R5 S5.4 WHEN 路径 `id` 不合小写 36-hex 形状 | `BT/todo/TodoDeleteTest.java:97-106`
- ✅ R5 S5.4 THEN 400 `INVALID_TODO_ID` | `B/todo/TodoService.java:151,183-188`

### R6 全局防线与失败面（B6/B8 + 兜底）
- ✅ R6 S6.1 WHEN 任意写请求 body 夹带 `userId` 字段 | `B/todo/TodoService.java:63,46,241-246`
- ✅ R6 S6.1 THEN 按未知/不可变字段规则 400，归属只从令牌 `sub()` 取 | `B/todo/TodoController.java:49,60,67,74,83`；`BT/todo/TodoCreateTest.java:184-195`；`BT/todo/TodoPatchTest.java:284-306`
- ✅ R6 S6.2 WHEN 同用户 1 分钟内第 31 次写或第 121 次读（桶键 `"u:"+userId`） | `B/todo/TodoController.java:34-44,48-87`；`B/config/RateLimitConfig.java:140-150`；`BT/todo/TodoGuardTest.java:55-79,81-96`
- ✅ R6 S6.2 THEN 429 `RATE_LIMITED` + `Retry-After` 头，窗口滑过后恢复正常 | `B/todo/TodoController.java:89-94`；`B/common/GlobalExceptionHandler.java:54-59`；`BT/todo/TodoGuardTest.java:55-79`
- ✅ R6 S6.2 AND 限流先于 JSON 解析；todo 双桶与 R7 全局读写桶记账隔离、闸门串行叠加 | `B/todo/TodoController.java:50,61,75,84`；`B/config/RateLimitConfig.java:138-150`；`B/auth/JwtAuthFilter.java:53-59`
- ✅ R6 S6.3 WHEN 请求体字节数 >64KB（如 64KB+1 的 notes） | `B/todo/TodoController.java:32,51,76,96-101`；`BT/todo/TodoGuardTest.java:98-113`
- ✅ R6 S6.3 THEN 413 `PAYLOAD_TOO_LARGE`，不进入 JSON 解析 | `B/todo/TodoController.java:96-101`；`BT/todo/TodoPatchTest.java:228-254`
- ✅ R6 S6.3 AND 闸按已到达体的 UTF-8 字节数计，不依赖 Content-Length，分块上传同样兜住 | `B/todo/TodoController.java:97`
- ✅ R6 S6.4 WHEN 任一端点执行时数据库连接失败 | `B/common/GlobalExceptionHandler.java:90-100`（无单测）
- ✅ R6 S6.4 THEN 500 `INTERNAL` + 固定文案 + `traceId` | `B/common/GlobalExceptionHandler.java:92,97-99`（无单测）
- ✅ R6 S6.4 AND 响应不含异常类名/SQL/路径/连接信息，traceId 与脱敏消息只落服务端日志 | `B/common/GlobalExceptionHandler.java:95-99`；`B/common/LogRedactor.java`（无单测）
- ✅ R6 S6.5 WHEN accessToken 过期后调用任意端点 | `B/config/SecurityConfig.java:147-152`；`BT/todo/TodoGuardTest.java:115-129`
- ✅ R6 S6.5 THEN 401 `AUTH_REQUIRED`，前端由 BFF 走 refresh 后重放同一请求 | `F/server/bff.ts:196-203,252-264,131-157`；`FT/bff.test.ts:133-146`

> 复核 COUNT：条=76 ✅=76 ❌=0

---

## 7 `guides`（104 条：✅ 104 / ❌ 0，散文式 S 条目与显式 WHEN/THEN 逐行混合；R6 按校验矩阵逐行、R8 按两个 bullet 逐行、R5 列表端点 spec 无编号记 R5-LIST）

- ✅ R1 S1.1 列表八键≤20/页仅published，publishedAt DESC,id DESC，tags批量零N+1 | `B/guides/GuidesService.java:46-49,110-140,143-155,161-173`；`BT/guides/GuidesQueryTest.java:49,302`
- ✅ R1 S1.2 city/tag均缺省→全站published最新 | `B/guides/GuidesService.java:87-125`（空筛选不加谓词）；`BT/guides/GuidesQueryTest.java:81`
- ✅ R1 S1.3 合法空结果200 items:[]+nextCursor:null不报404，前端"去问AI"空态 | `B/guides/GuidesService.java:136-138`；`F/components/GuideList.tsx:57-66`；`BT/guides/GuidesQueryTest.java:93`
- ✅ R1 S1.4 未知city/tag→400 VALIDATION_FAILED+CITY_UNKNOWN/TAG_UNKNOWN分流 | `B/guides/GuidesService.java:88-102`；`BT/guides/GuidesQueryTest.java:103`
- ✅ R1 S1.5 游标篡改/跨筛选复用/15min过期→400 INVALID_CURSOR（HMAC+绑定） | `B/common/CursorService.java:39,62-97,119`；`BT/guides/GuidesQueryTest.java:117`
- ✅ R1 S1.6 任何筛选不返回非published项 | `B/guides/GuidesService.java:47-50`（LIST_COLUMNS双published谓词）；`BT/guides/GuidesQueryTest.java:145`
- ✅ R1 S1.7 GET /api/v1/tags匿名200三键字典；未挂公开读桶=spec登记接受项 | `B/guides/GuidesController.java:51-55`（该路由无readGate）；`B/guides/GuidesService.java:305-315`；`BT/guides/GuidesQueryTest.java:283`
- ✅ R2 S2.1 详情聚合四区块+images{url,alt}按sortOrder+tags按slug升序 | `B/guides/GuidesService.java:315-387,345-348`；`BT/guides/GuidesQueryTest.java:157`
- ✅ R2 S2.2 不存在与draft/offline的404字节一致（防探测含图集/挂链零泄露） | `B/guides/GuidesService.java:319-328,459-461`；`BT/guides/GuidesQueryTest.java:211`；`BT/guides/AttractionImagesTest.java:255`；`BT/guides/AttractionRelationsTest.java:369`
- ✅ R2 S2.3 PV异步upsert不影响响应，响应无pv字段 | `B/guides/GuidesService.java:389`；`B/guides/PvService.java:46-61`（异常仅log.warn）
- ✅ R2 S2.4 stale=(today−lastVerifiedAt)>90天服务端布尔，UI文案归前端词典 | `B/guides/GuidesService.java:459-461`；F/app/attractions/[slug]/page.tsx:97；`BT/guides/GuidesQueryTest.java:157`
- ✅ R2 S2.5 slug非法→404与不存在同形状不报400 | `B/guides/GuidesService.java:38,316-318`
- ✅ R2 S2.6 docsRequired/checklist/transport NULL→[]公开归一；admin视图不归一 | `B/guides/GuidesService.java:342,358-360,486-489`；`B/guides/AdminContentService.java:196-222`（attractionView原样null）；`BT/guides/GuidesQueryTest.java:226`
- ✅ R2 S2.7 transport结构化列直渲表格，禁bodyMd派生；坐标6位小数+高德外链+复制地址缺失不渲染零SDK | `B/guides/GuidesService.java:346`；`B/guides/AdminContentService.java:742-770`（mode枚举写侧）；F/app/attractions/[slug]/page.tsx:76-78,106-120,145-169；`F/components/CopyAddress.tsx:7-25`；`BT/guides/GuidesQueryTest.java:189`（无DOM单测，前端为源码断言）
- ✅ R2 S2.8 images按sortOrder升序alt原样，PUT后即时生效无缓存层 | `B/guides/GuidesService.java:349-352`；`BT/guides/AttractionImagesTest.java:228`；F/app/attractions/[slug]/page.tsx:125-144；`FT/gallery.test.ts`
- ✅ R2 S2.9 relatedPosts=status<>'offline'按关联sortOrder≤10，PUT即时生效 | `B/guides/GuidesService.java:375-387`；`BT/guides/AttractionRelationsTest.java:302`
- ✅ R3 S3.1 场景卡七键仅published，未发布/不存在404 CARD_NOT_FOUND字节一致 | `B/guides/GuidesService.java:428-450,463-465`；`BT/guides/GuidesQueryTest.java:253`
- ✅ R3 S3.2 卡片PV targetType=card规则同S2.3 | `B/guides/GuidesService.java:452`；`B/guides/PvService.java:46-61`
- ✅ R4 S4.1 同visitor同target同日pv只+1（page_view_visitors存在性键） | `B/guides/PvService.java:46-61`（INSERT IGNORE first>0才+1）；`BT/guides/GuidesPvTest.java:49,65`
- ✅ R4 S4.2 匿名只存SHA256(ip|UTCday|salt)，salt走env原始IP不落库 | `B/guides/PvService.java:40-43,51`；backend/src/main/resources/application.yml:102-104；`BT/guides/GuidesPvTest.java:95`
- ✅ R5 S5.1 非operator 403/无token 401，门挂/api/v1/admin/**全端点 | `B/config/AdminGateInterceptor.java:37-48`；`B/config/AdminGateConfig.java:24-26`；`BT/guides/AdminGuidesTest.java:118`
- ✅ R5 S5.2 创建景点201含id+slug（多回status:draft登记），slug重复409 SLUG_TAKEN | `B/guides/AdminContentService.java:65-101`（:96）；`BT/guides/AdminGuidesTest.java:149`
- ✅ R5 S5.3 每景点仅一份guide，再创建409 GUIDE_STATE_CONFLICT | `B/guides/AdminContentService.java:232,237,262`；`BT/guides/AdminGuidesTest.java:168`
- ✅ R5 S5.4 状态机三资源共用：draft→published/published→offline/offline→published，余409 | `B/guides/AdminContentService.java:164-194,318-356,480-511`；`BT/guides/AdminGuidesTest.java:182`
- ✅ R5 S5.5 发布闸门三项(bodyMd非空/sourceLinks≥1 https/lastVerifiedAt≤today)不过400 PUBLISH_GATE_FAILED | `B/guides/AdminContentService.java:359-374`；`BT/guides/AdminGuidesTest.java:253`
- ✅ R5 S5.6 成功转published追加guide_revision_log append-only | `B/guides/AdminContentService.java:332-338`；`BT/guides/AdminGuidesTest.java:300`
- ✅ R5 S5.7 published态PATCH热修允许，同事务outbox version+1重索引状态保持 | `B/guides/AdminContentService.java:273-314`（:310-312）,104-161（:155-158）；`BT/guides/AdminGuidesTest.java:330`
- ✅ R5 S5.8 admin GET/PATCH未知id→404统一NOT_FOUND码 | `B/guides/AdminContentService.java:621-633,1009`；`BT/guides/AdminGuidesTest.java:349`
- ✅ R5-LIST admin列表单页≤50 updatedAt倒序全状态可见不携正文 | `B/guides/AdminContentService.java:531-566`；`B/guides/AdminContentController.java:57-60`；`BT/guides/AdminGuidesTest.java:372`
- ✅ R6-T1 slug正则+≤96+表内UNIQUE | `B/guides/AdminContentService.java:43,67-69,107-109,398-400`；backend/src/main/resources/db/migration/V3__content.sql:46,94
- ✅ R6-T2 nameEn/nameZh 1–120码点、card title 1–120 | `B/guides/ContentFields.java:29-30`；`B/guides/AdminContentService.java:402`
- ✅ R6-T3 description≤300可NULL，PATCH可空标量语义随paymentNote | `B/guides/ContentFields.java:30`；`B/guides/AdminContentService.java:116`
- ✅ R6-T4 bodyMd发布必填≤20000码点strip控制字符原样存储 | `B/guides/AdminContentService.java:240,276,403,359-374`；`B/guides/ContentFields.java:40-58`（strip口径）
- ✅ R6-T5 cityCode ^[A-Z]{2}-[A-Z]{2}$且存在于cities.active | `B/guides/AdminContentService.java:74-76,117-119`（checkCity写侧）；`BT/guides/AdminGuidesTest.java:430`
- ✅ R6-T6 lat/lng成对±90/±180 DECIMAL(9,6)可缺省，越界INVALID_GEO | `B/guides/AdminContentService.java:694-735`
- ✅ R6-T7 openHours数组≤7项day Mon..Sun时间HH:mm | `B/guides/ContentFields.java:88-110`；`B/guides/AdminContentService.java:737-739`（委派）
- ✅ R6-T8 transport数组≤6项mode枚举line/station≤80 note≤200 | `B/guides/AdminContentService.java:742-770`；`BT/guides/AdminGuidesTest.java:464`
- ✅ R6-T9 docsRequired/checklist字符串数组≤10/≤15每项≤200 | `B/guides/AdminContentService.java:786-802`
- ✅ R6-T10 sourceLinks[{title≤80,url}]0–5条https前缀，闸门≥1 | `B/guides/ContentFields.java:113-134`；`B/guides/AdminContentService.java:359-374`
- ✅ R6-T17 attractions coverUrl 可缺省，非空须 `^https://` 且 ≤500 码点（违则 INVALID_IMAGE_URL） | `B/guides/AdminContentService.java:80,123,662-668`；`BT/guides/AdminGuidesTest.java:623-634`
- ✅ R6-T11 passport/payment/ticketPriceNote≤500/500/200码点 | `B/guides/AdminContentService.java:242-244,281-283`；`B/guides/ContentFields.java:30`
- ✅ R6-T12 lastVerifiedAt YYYY-MM-DD≤today未来拒绝，缺省置当天仅发生在创建 | `B/guides/ContentFields.java:61-85`；`B/guides/AdminContentService.java:258-260`
- ✅ R6-T13 scenarioTag枚举payment/transit/booking/medical/refund/dining/other | `B/guides/AdminContentService.java:48,404-406`
- ✅ R6-T14 images矩阵TOO_MANY_IMAGES/INVALID_IMAGE_URL/长度类型/DUPLICATE一次报全 | `B/guides/AdminContentService.java:858-926`；`BT/guides/AttractionImagesTest.java:186`
- ✅ R6-T15 posts关联TOO_MANY_POSTS/POST_UNKNOWN/DUPLICATE_POST_ID一次报全 | `B/guides/AdminContentService.java:946-998`；`BT/guides/AttractionRelationsTest.java:207`
- ✅ R6-T16 admin body≤64KB超限413 PAYLOAD_TOO_LARGE；chunked 缺口由全局 JSON 闸闭合，8KB 业务闸维持 | `B/config/AdminGateInterceptor.java:56-59`；`B/config/MaxBodyFilter.java:37-40,72-90`；`B/config/SecurityConfig.java:137`；`BT/guides/AdminGuidesTest.java:599`；`BT/config/MaxBodyFilterTest.java:33,45`
- ✅ R7 S7.1 发布/PATCH同事务入队四类零draft行，单源version++，消费原子换版 | `B/common/IndexOutbox.java:30-36`；`B/guides/AdminContentService.java:640-642,155-158,310-312,164-194`；`B/post/PostService.java:117-119,163-167,192-193`；`B/guides/index/IndexConsumer.java:119-144`；`BT/guides/index/IndexPipelineTest.java:288,307`；`BT/guides/AdminGuidesTest.java:222`
- ✅ R7 S7.2 下线同事务DELETE；空装配≡DELETE删旧向量；articles硬删非死信 | `B/guides/index/IndexConsumer.java:102-118`；`BT/guides/index/IndexPipelineTest.java:255,272,328`
- ✅ R7 S7.3 退避1m/5m/15m/1h/6h五次后进死信、公开读不受影响、死信 error 日志含 traceId | 退避与死信：`B/guides/index/IndexConsumer.java:43,74-91,143-157`，MDC 生命周期 `:99,159`；死信消息自带 `traceId={}`（`B/guides/index/IndexConsumer.java:150-153`，取 `MDC.get("traceId")`）——本仓无 logback 配置文件且 `application.yml` 无 `logging.pattern`，默认 pattern 不输出 `%X{traceId}` ⇒ traceId 只能进消息文本才谈得上"含"；用例 `BT/guides/index/IndexPipelineTest.java:373-399`（`s7_3_deadLetterErrorLog_carriesMdcTraceId`）挂 ListAppender 断言 ERROR 行含 UUIDv7 形状 traceId（红→绿）。登记：其余日志行仍不含 traceId，不在本条约束内。
- ✅ R7 S7.4 未配置embed积压不报错不阻塞发布，就绪后自动排空，积压经R12可见 | `B/guides/index/IndexConsumer.java:70-73`；`B/embed/OpenAiEmbeddingClient.java:46-48`（isConfigured=model+base-url）；`B/guides/index/IndexHealthService.java:44-72`；`BT/guides/index/IndexPipelineTest.java:418`（真AI_EMBED_*排空凭据面待执行）
- ✅ R7 S7.5 发布→可检索≤60s（stub embed实测） | `BT/guides/index/IndexPipelineRealtimeTest.java:61`；问答引用闭环spec明归add-ai-assistant（真端点凭据面待执行）
- ✅ R7 S7.6 景点事实卡固定字段序NULL整行跳过JSON展开可读行不拼bodyMd | `B/guides/index/AttractionFactCard.java:1-138`；`B/guides/index/IndexConsumer.java:182-187`；`BT/guides/index/IndexPipelineTest.java:176,214`
- ✅ R7 S7.7 文章=标题行+content原文不剥Markdown，仅published，UGC不入索引 | `B/guides/index/IndexConsumer.java:187-200,107-117`；`BT/guides/index/IndexPipelineTest.java:231`
- ✅ R7 S7.8 dimension写入时取向量长度NOT NULL，混维经R12报null+标记 | `B/guides/index/IndexConsumer.java:119-132`（dimension=vectors.get(i).length）；`B/guides/index/IndexHealthService.java:44-72`；backend/src/main/resources/db/migration/V26__rag_knowledge_base.sql（dimension列）
- ✅ R7 S7.9 全量重建复用outbox路径零第二写入路径 | `B/guides/index/IndexHealthService.java:84-97`（逐文档enqueue复用IndexOutbox）；`B/guides/index/AdminIndexController.java:49-52`；`BT/guides/IndexAdminHealthTest.java:237`（真实排空与阈值观察凭据面待执行，spec验收行已登记）
- ✅ R8-1 admin写30/min/operator仅挂/admin/**+公开读120/min/IP，429+Retry-After | `B/config/AdminGateInterceptor.java:37-59`；`B/config/AdminGateConfig.java:24-26`；backend/src/main/resources/application.yml:76-77；`B/common/GlobalExceptionHandler.java:54-59`；`BT/guides/R8ContentRateLimitTest.java:24,47`
- ✅ R8-2 5xx统一封套脱敏；PV/embed异常永不升级为5xx | `B/common/GlobalExceptionHandler.java:90-100`；`B/guides/PvService.java:58-60`（catch仅log.warn）；`B/guides/index/IndexConsumer.java:145-159`（失败→死信不外抛）；`BT/guides/index/IndexPipelineTest.java:354`
- ✅ R9 S9.1 WHEN operator GET /admin/attractions/{id}/images | `B/guides/AdminContentController.java:90-93`；`B/config/AdminGateInterceptor.java:37-48`
- ✅ R9 S9.1 THEN 200 {items:[{id,url,alt,sortOrder}]}升序无图[] | `B/guides/AdminContentService.java:844-851`；`BT/guides/AttractionImagesTest.java:108`
- ✅ R9 S9.2 WHEN PUT {items:[{url,alt?}]}0–10条空数组清空顶层白名单仅items | `B/guides/AdminContentController.java:32-45,94-98`
- ✅ R9 S9.2 THEN 单事务全删全插sortOrder=0..n-1连发同body集合收敛id重生成 | `B/guides/AdminContentService.java:858-926`；`BT/guides/AttractionImagesTest.java:108`
- ✅ R9 S9.3 WHEN 各类非法请求打images端点 | `B/guides/AdminContentController.java:94-98`
- ✅ R9 S9.3 THEN 401/403→413→MALFORMED→UNKNOWN_FIELD→404→400条目级一次报全 | `B/config/AdminGateInterceptor.java:37-59`；`B/guides/AdminContentController.java:186-204`；`B/guides/AdminContentService.java:858-869`（存在性先行）；`BT/guides/AttractionImagesTest.java:152`
- ✅ R9 S9.4 WHEN body条目违例（超数/前缀/长度/重复/非对象） | `B/guides/AdminContentController.java:94-98`
- ✅ R9 S9.4 THEN TOO_MANY_IMAGES/INVALID_IMAGE_URL/无专码长度类型条/DUPLICATE_IMAGE_URL多违例一次报全 | `B/guides/AdminContentService.java:858-926`；`BT/guides/AttractionImagesTest.java:186`
- ✅ R9 S9.5 WHEN 本端点被调用 | `B/config/AdminGateConfig.java:24-26`（拦截器仅/api/v1/admin/**）
- ✅ R9 S9.5 THEN 吃既有admin桶零新桶零新顶层错误码 | `B/config/AdminGateInterceptor.java:49-59`；`BT/guides/AttractionImagesTest.java:91`
- ✅ R10 S10.1 WHEN operator GET /admin/attractions/{id}/posts | `B/guides/AdminContentController.java:102-105`
- ✅ R10 S10.1 THEN 200 {items:[{postId,title,sortOrder}]}升序无挂链[] | `B/guides/AdminContentService.java:931-939`；`BT/guides/AttractionRelationsTest.java:111`
- ✅ R10 S10.2 WHEN PUT {items:[{postId}]}0–10条空数组清空 | `B/guides/AdminContentController.java:32-45,106-110`
- ✅ R10 S10.2 THEN 单事务全删全插复合PK行级字节一致收敛 | `B/guides/AdminContentService.java:946-998`；backend/src/main/resources/db/migration/V18__attraction_relations.sql（复合PK）；`BT/guides/AttractionRelationsTest.java:140`
- ✅ R10 S10.3 WHEN 各类非法请求打posts端点 | `B/guides/AdminContentController.java:106-110`
- ✅ R10 S10.3 THEN 401/403→413→MALFORMED→UNKNOWN_FIELD→404→400判定序 | `B/config/AdminGateInterceptor.java:37-59`；`B/guides/AdminContentController.java:186-204`；`B/guides/AdminContentService.java:947-959`（存在性先行）；`BT/guides/AttractionRelationsTest.java:175`
- ✅ R10 S10.4 WHEN 条目违例；offline帖允许挂链只查存在性 | `B/guides/AdminContentService.java:946-998`（不查status）
- ✅ R10 S10.4 THEN TOO_MANY_POSTS/POST_UNKNOWN/DUPLICATE_POST_ID一次报全 | `BT/guides/AttractionRelationsTest.java:207,252`
- ✅ R10 S10.5 WHEN 本端点被调用 | `B/config/AdminGateConfig.java:24-26`
- ✅ R10 S10.5 THEN 限流吃既有admin桶零新桶零新顶层码 | `B/config/AdminGateInterceptor.java:49-59`；`BT/guides/AttractionRelationsTest.java:94`
- ✅ R11 S11.1 WHEN 不带sort或sort=publishedAt任意页含在途游标 | `B/guides/GuidesService.java:104-141`；`B/guides/GuidesController.java:31-42`
- ✅ R11 S11.1 THEN 与R1逐字节一致SQL零改，携page/size→400 | `B/guides/GuidesService.java:160`（零改注释）,236-249；`BT/guides/GuidesSortTest.java:87,126`
- ✅ R11 S11.2 WHEN sort=nameEn&size=2&page=2 | `B/guides/GuidesService.java:105,192-217`
- ✅ R11 S11.2 THEN nameEn ASC,g.id ASC确定序offset分页nextCursor恒null越页200空 | `B/guides/GuidesService.java:200-215,256-269`；`BT/guides/GuidesSortTest.java:143,171,185,207`
- ✅ R11 S11.3 WHEN sort=nameEn携带任意合法游标 | `B/guides/GuidesController.java:31-42`（cursor透传）
- ✅ R11 S11.3 THEN 400 INVALID_CURSOR同码同判词不给忽略空间 | `B/guides/GuidesService.java:196-200`；`BT/guides/GuidesSortTest.java:236`
- ✅ R11 S11.4 WHEN sort=pv/空串/nameEn desc | `B/guides/GuidesController.java:37`（sort原样透传）
- ✅ R11 S11.4 THEN 400 VALIDATION_FAILED fieldErrors.field=sort白名单恰两值 | `B/guides/GuidesService.java:221-235`；`BT/guides/GuidesSortTest.java:265`
- ✅ R12 S12.1 health七键+outbox五键混维报null+mixed-dimension未配置空库200不5xx | `B/guides/index/IndexHealthService.java:44-72,120-137`；`B/guides/index/AdminIndexController.java:38-47`；`BT/guides/IndexAdminHealthTest.java:141,162,195,211`
- ✅ R12 S12.2 reindex对四类published入队UPSERT幂等hasPending未配置照常入队configured:false | `B/guides/index/IndexHealthService.java:84-113`；`B/common/IndexOutbox.java:38-43`；`BT/guides/IndexAdminHealthTest.java:237,275`
- ✅ R12 S12.3 两端点落admin operator门401/403复用30/min桶零新码 | `B/config/AdminGateConfig.java:24-26`；`B/config/AdminGateInterceptor.java:37-59`；`BT/guides/IndexAdminHealthTest.java:222`
- ✅ R12 S12.4 观测零扰动：health/reindex仅SELECT+复用enqueue，不触ai_query_log/PV/退避判据（负向约束，无专测断言） | `B/guides/index/IndexHealthService.java:44-97`；`B/guides/index/AdminIndexController.java:38-52`
- ✅ R13 S13.1 import形状facts≤50 TOO_MANY_FACTS sourceKind枚举sourceUrlhttps capturedAt≤now sha64hex | `B/guides/facts/ImportValidator.java:38,46-57,93-119,121-194`；`B/guides/facts/FactsService.java:69-97`；`B/guides/facts/AdminFactsController.java:28,38-41`；`BT/guides/facts/ImportValidatorTest.java:162,192,202,211,223`
- ✅ R13 S13.2 证据子串门evidence≤200码点contains快照，缺失/sha不符报snapshotSha整批零写一次报全 | `B/guides/facts/ImportValidator.java:196-245`（:234子串门）,172-180；`B/guides/facts/SnapshotStore.java:42-56`（root归一/越根empty/原始字节sha256）；`B/guides/facts/FactsService.java:68`（@Transactional整批）；`BT/guides/facts/ImportValidatorTest.java:104,114,123,131,139,148`；`BT/guides/facts/AttractionFactsTest.java:242`
- ✅ R13 S13.3 值形状复用R6同一条实现表外键lat/lng/coverUrl报UNKNOWN_FIELD | `B/guides/facts/ImportValidator.java:41-45,211,247-273`；`B/guides/ContentFields.java:29-134`；`BT/guides/facts/ImportValidatorTest.java:243,270,180`
- ✅ R13 S13.4 snapshotSha UNIQUE内容寻址重导入200 inserted:0 skipped不报409 | backend/src/main/resources/db/migration/V27__attraction_facts.sql:23,34；`B/guides/facts/FactsService.java:75-95`；`BT/guides/facts/AttractionFactsTest.java:230`
- ✅ R13 S13.5 robots快照与作业清单落docs/collect/重取判定禁列不访问不UA伪装不由模型补齐 | docs/collect/run.mjs:113-127,204（robotsAllows/disallowed不发请求）,37,215-217（no-fields 0产出严禁补齐）；docs/collect/README.md:66-72,79-86；docs/collect/robots/you.ctrip.com-20261228.txt；docs/collect/runs/20261228T150303Z.md（运行时在作业面，在线演练已跑离线分支）
- ✅ R13 S13.6 非operator 403无token 401判定序429→MALFORMED→UNKNOWN_FIELD→字段校验 | `B/config/AdminGateInterceptor.java:37-59`；`B/guides/facts/AdminFactsController.java:25-30`；`BT/guides/facts/AttractionFactsTest.java:148,172`
- ✅ R13 S13.7 候选零外泄facts面仅三POST无GET公开读SQL不join attraction_facts | `B/guides/facts/AdminFactsController.java:25-50`（无读端点）；`BT/guides/facts/AttractionFactsTest.java:456`
- ✅ R14 S14.1 accept apply点名白名单[]必400候选缺值fieldErrors.field=字段 | `B/guides/facts/FactsService.java:226-263`；`BT/guides/facts/AttractionFactsTest.java:297,330`
- ✅ R14 S14.2 零自动发布不触status/publishedAt不调闸门采纳后状态逐字节不变 | `B/guides/facts/FactsService.java:203-217`（只写点名列+lastVerifiedAt）；`BT/guides/facts/AttractionFactsTest.java:297`
- ✅ R14 S14.3 attractionId NULL/消失/无guide行→400 FACT_NOT_MATCHED不模糊对齐不生成slug | `B/guides/facts/FactsService.java:166-180`；`BT/guides/facts/AttractionFactsTest.java:372`
- ✅ R14 S14.4 sourceLinks以{title:sourceTitle|host,url}追加仍过0–5/https lastVerifiedAt≤today | `B/guides/facts/FactsService.java:289-311,161-165`；`BT/guides/facts/AttractionFactsTest.java:330`
- ✅ R14 S14.5 采纳后按R7 S7.1入outbox UPSERT复用单源enqueue零PV零ai_query_log积压经R12可见 | `B/guides/facts/FactsService.java:211`；`B/common/IndexOutbox.java:30-36`；`BT/guides/facts/AttractionFactsTest.java:425`
- ✅ R14 S14.6 终态再裁决409 FACT_STATE_CONFLICT未知id 404 NOT_FOUND reject reason≤200 | `B/guides/facts/FactsService.java:156-160,322-342,351-366,385`；`BT/guides/facts/AttractionFactsTest.java:389`
- ✅ R14 S14.7 accept全程@Transactional列写+复核时间+outbox单事务任一拒全回滚 | `B/guides/facts/FactsService.java:153-223`；`BT/guides/facts/AttractionFactsTest.java:242`（同型回滚断言）
- ✅ R14 S14.8 rating不在apply白名单README登记未准用提交rating 400 UNKNOWN_FIELD | `B/guides/facts/ImportValidator.java:44-45`（APPLY_WHITELIST无rating）；`B/guides/facts/FactsService.java:242`；docs/collect/README.md:15-17（未准用登记）；`BT/guides/facts/AttractionFactsTest.java:330`

> 复核 COUNT：条=104 ✅=104 ❌=0

---

## 8 `home`（30 条：✅ 30 / ❌ 0，散文式 S 条目）

- ✅ R1 S1.1 固定四键、每区块 `{items,generatedAt}`、RSC 直读 BACKEND_API_BASE | `B/home/HomeController.java:27-39`；`B/home/HomeService.java:64-75,92-97`；`frontend/src/server/backend.ts:4-7`；`F/app/page.tsx:26-34,66-71`；`BT/home/HomeFeedTest.java:99-120`
- ✅ R1 S1.2 区块异常 → 该键 null + WARN 带 traceId、前端 null/[] 整块隐藏 | `B/home/HomeService.java:82-91`；`F/lib/home.ts:43-46`；`BT/home/HomeCacheTest.java:58-75`；`FT/home.test.ts:18-33`
- ✅ R1 S1.3 任何 query 参数 → 400 `UNKNOWN_FIELD`（field=参数名） | `B/home/HomeController.java:30-36`；`BT/home/HomeFeedTest.java:122-129`
- ✅ R1 S1.4 匿名按 IP 60/min → 429 `RATE_LIMITED` + `Retry-After` | `B/home/HomeService.java:56-62`；`B/config/RateLimitConfig.java:73-78`；`B/common/GlobalExceptionHandler.java:65-70`；`BT/home/HomeFeedTest.java:131-141`
- ✅ R2 S2.1 active=1 按 sortOrder ASC ≤6、目标非 published 读时跳过（双 published） | `B/home/HomeService.java:102-140`；`BT/home/HomeFeedTest.java:151-189`
- ✅ R2 S2.2 active 0 条/全跳过 → `items:[]`，前端隐藏整个 Banner | `B/home/HomeService.java:105,138`；`F/lib/home.ts:43-46`；`F/app/page.tsx:68,111`；`BT/home/HomeFeedTest.java:117`
- ✅ R2 S2.3 GET/PATCH 整组替换 ≤6、1 起 sortOrder、集外置 0、重复/非 published 400 带下标 | `B/home/HomeAdminService.java:41-45,47-134`（61-63 ≤6、90-95 重复→field=items、96-104+136-157 定位下标、116-131 置 0 + 1 起）；`BT/home/HomeFeedTest.java:191-267`
- ✅ R2 S2.4 两 admin 端点 operator 门（sub ∈ ADMIN_USER_IDS，否则 403） | `B/config/AdminGateInterceptor.java:36-48`；`B/home/HomeAdminController.java:28-34`；`BT/home/HomeFeedTest.java:269-279`
- ✅ R2 S2.5 PATCH 成功后主动 evict，读缓存 TTL 300s | `B/home/HomeAdminService.java:132`；`B/home/HomeService.java:77-80`；`B/home/HomeConfig.java:18-21`；`BT/home/HomeFeedTest.java:281-291`
- ✅ R2 S2.6 草案裁决：active+sortOrder 无布尔列、硬约束仅 ≤6 无下限、槽位仅 guide\|card、posts 不进推荐位 | `B/home/HomeAdminService.java:61-63,84-89,116-131`；`backend/src/main/resources/db/migration/V5__home.sql:7-19`（ENUM('guide','card')、无 recommended 列）；`BT/home/HomeFeedTest.java:223-243`
- ✅ R3 S3.1 7 日 UTC SUM、published join、pv7 DESC+nameEn ASC、LIMIT10、投影四键不含 pv | `B/home/HotAttractionsRepository.java:22-29`；`B/home/SpotService.java:32-45`；`BT/home/HomeFeedTest.java:319-333`
- ✅ R3 S3.2 Redis 优先命中零 MySQL、miss 调 SpotService 写回 TTL300、fail-open、evict 删双键、PV 侧不失效 | `B/home/RankingCacheService.java:37-38,47-70,72-82`；`B/home/SpotService.java:10-14`；`B/home/HomeConfig.java:13-16`；`backend/src/test/resources/application-test.yml:34-35`；`BT/home/RankingCacheServiceTest.java:51-97`
- ✅ R3 S3.3 窗口内无 PV 行 → items:[] 不造假、不按创建时间兜底 | `B/home/HotAttractionsRepository.java:22-29`（GROUP BY 空集）；`BT/home/HomeFeedTest.java:334-343`
- ✅ R3 S3.4 "近 7 天"= UTC 日历日闭区间 [今日−6,今日] | `B/home/HotAttractionsRepository.java:26`（`UTC_DATE() - INTERVAL 6 DAY`）；`BT/home/HomeFeedTest.java:303-318`
- ✅ R3 S3.5 四条草案裁决：ENUM('attraction','card','post')、guides 唯一 PV 写者、无定时器、Redis 5min+evict | `backend/src/main/resources/db/migration/V3__content.sql:108-118`；`B/guides/PvService.java:46-56`（唯一写者，home 包零 `INSERT INTO page_view_stats`）；home 包零 `@Scheduled`（已搜：`@Scheduled` 仅命中 `B/guides/index/IndexConsumer.java:59`、`B/qa/ChatImageService.java:157`）；`B/home/RankingCacheService.java:47-83`
- ✅ R3 S3.6 `spot:ranking:heat` 四键/TTL300、命中 0 次 SpotService、admin 变更删键、非白名单 type 抛 IAE 由 safeBlock 兜 null | `B/home/RankingCacheService.java:25,63-69`；`B/home/SpotService.java:26-30`；`B/home/HomeService.java:68-69,82-90`；`BT/home/RankingCacheServiceTest.java:51-62,115-122`；`BT/home/RankingCacheEvictionTest.java:19-20`；`B/guides/AdminContentService.java:99,159,172,192`（dev Redis 活体取证属人工环境环节）
- ✅ R4 S4.1 status<>'offline'、replyCount DESC+publishedAt DESC LIMIT10、160 码点省略号、TTL3600s | `B/home/HomeService.java:145-159,166-176`；`B/home/HomeConfig.java:13-16`；`BT/home/HomeFeedTest.java:345-395`
- ✅ R4 S4.2 replyCount 为种子导入静态值（字段名不变） | `B/home/HomeService.java:149-150`；`backend/src/main/resources/db/migration/V5__home.sql:31`；`backend/src/main/resources/db/seed/V6__seed_posts.sql:5-16`
- ✅ R4 S4.3 前端跳 `/posts/{id}` 静态详情页（数据走 R5） | `F/lib/home.ts:61`；`F/app/page.tsx:161`；`F/app/posts/[id]/page.tsx:30-42`；`FT/home.test.ts:68-75`
- ✅ R4 S4.4 ≥10 条 Q&A 种子 V6（实 12 条）、test profile 钉回仅 migration | `backend/src/main/resources/db/seed/V6__seed_posts.sql:1-16`；`backend/src/test/resources/application-test.yml:13-17`；`backend/src/main/resources/application.yml:35-39`
- ✅ R5 S5.1 11 键、三计数实时聚合、attractions 仅 published 且 createdAt DESC/slug ASC LIMIT10、s-maxage=60 | `B/home/PostsController.java:54-104`（72-84 十一键、88-100 attractions）；`BT/home/HomeFeedTest.java:397-424,444-487`；`BT/guides/AttractionRelationsTest.java:383-413`
- ✅ R5 S5.2 offline/不存在/非法 id 三态 404 `POST_NOT_FOUND` 字节一致，404 路径不触 attractions 键 | `B/home/PostsController.java:62-71,106-113`；`BT/home/HomeFeedTest.java:425-443`；`BT/guides/AttractionRelationsTest.java:413-422`
- ✅ R5 S5.3 定位为"社区 P1 前静态详情页"临时数据源（端点存在且被详情页消费） | `B/home/PostsController.java:26-32,54`；`F/app/posts/[id]/page.tsx:1-4,30-37`（无单测：定位声明类条款，以端点+消费面取证）
- ✅ R5 S5.4 replyCount 静态值继续供热帖排序、commentCount 真实计数并存不回填 | `B/home/HomeService.java:149-150`；`B/home/PostsController.java:79,81-85`；`BT/home/HomeFeedTest.java:444-487`
- ✅ R6 S6.1 固定 6 tag 序、每 tag 最新 published 卡、无卡跳过不占位、三键投影、TTL300s | `B/home/HomeService.java:34-36,180-194`；`B/home/HomeConfig.java:18-21`；`F/lib/home.ts:48-56`；`BT/home/HomeFeedTest.java:488-507`
- ✅ R6 S6.2 hero→/ask（匿名先登录浮层再进入）、tile→/cards/{slug}、hero 文案取 copy 字典 | `F/lib/home.ts:59-66`；`F/components/HeroCta.tsx:18-39`；`F/app/page.tsx:182-185`；`F/lib/copy/en.ts:159`；`F/lib/copy/zh.ts:158`；`FT/home.test.ts:68-80,107-`
- ✅ R6 S6.3 `home_section_view` 首次入视口 1 次（props `{section}`）、`home_cta_click` props 三键 | `F/components/SectionViewTracker.tsx:17-28`；`F/components/CtaLink.tsx:17`；`F/app/page.tsx:182-185`；`F/lib/track.ts:14-16`；`FT/home.test.ts:82-105`
- ✅ R7 S7.1 错误封套/traceId/camelCase/未知字段拒绝沿用全局公约 | `B/common/GlobalExceptionHandler.java:28-52`；`B/home/HomeController.java:30-36`；`B/home/HomeAdminService.java:49-56,75-81`
- ✅ R7 S7.2 admin 写 30/min/operator、PATCH body ≤8KB → 413 `PAYLOAD_TOO_LARGE` | `B/config/AdminGateInterceptor.java:49-59`；`B/config/RateLimitConfig.java:67-71`；`B/home/HomeAdminController.java:20,33-38`；`BT/home/HomeFeedTest.java:292-302`
- ✅ R7 S7.3 公开读 `Cache-Control: public, max-age=0, s-maxage=60` | `B/home/HomeController.java:37`；`B/home/PostsController.java:102`；`BT/home/HomeFeedTest.java:510-520`

> 复核 COUNT：条=30 ✅=30 ❌=0

---

## 9 `qa`（48 条：✅ 48 / ❌ 0，散文式 S 条目）

### R1 问答主链路 `POST /api/v1/ask`（SSE）
- ✅ R1 S1.1 登录发消息→200 SSE，帧序 meta→delta*→citations→done，15s `: ping` | `B/qa/AskController.java:35-59`；`B/qa/AskService.java:260-267`；`B/qa/AskStream.java:34-71`；`BT/qa/AskContractTest.java:92-139`；`FT/ask-sse.test.ts:7-19,38-43`
- ✅ R1 S1.2 <3 或 >2000 码点→SSE 前 400 VALIDATION_FAILED(field=message) | `B/qa/AskService.java:185-192`；`BT/qa/AskContractTest.java:141-154`；`F/lib/chat.ts:11-21`；`FT/chat.test.ts:20-32`
- ✅ R1 S1.3 首 token 前失败发 `error` 后关闭；预算耗尽冲刷+`truncated`；不自动重发 | `B/qa/AskService.java:310-311,324-336`；`BT/qa/AskContractTest.java:195-221`；`FT/ask-sse.test.ts:55-61`；`FT/chat.test.ts:102-196`
- ✅ R1 S1.4 同会话有进行中 ask→409 ASK_IN_PROGRESS，不同会话可并发 | `B/qa/AskService.java:228-231`；`B/qa/AskLocks.java:14-23`；`BT/qa/AskFlowTest.java:97-129`
- ✅ R1 S1.5 sessionId 非本人→404 SESSION_NOT_FOUND（与不存在逐字节同形） | `B/qa/AskService.java:221-227`；`BT/qa/AskContractTest.java:169-193`
- ✅ R1 S1.6 10 次/min→429 ASK_RATE_LIMITED、100 次/UTC 日→429 ASK_QUOTA_EXCEEDED，均带 Retry-After | `B/qa/AskService.java:145-165`；`backend/src/main/resources/application.yml:174`；`BT/qa/AskFlowTest.java:208-221,222-241`

### R2 会话与上下文
- ✅ R2 S2.1 缺 sessionId 隐式建档，title 取首条 message 去换行截 60 码点 | `B/qa/AskService.java:232-248`；`B/qa/PromptBuilder.java:45-50`；`BT/qa/AskFlowTest.java:149-160`
- ✅ R2 S2.2 Prompt 只带最近 10 条，落库全量保留 | `B/qa/PromptBuilder.java:13`；`B/qa/AskService.java:283-285,469-494`；`BT/qa/AskFlowTest.java:161-187`
- ✅ R2 S2.3 同会话后续提问可指代前文（窗口装配带上一轮） | `B/qa/AskService.java:469-494`；`BT/qa/AskFlowTest.java:188-207`；`docs/eval/qa-multiturn.md`（语义判随真实供应商，凭据面待执行）
- ✅ R2 S2.4 sessions/messages 游标分页 20/页；PATCH 仅 title（1–80 码点） | `B/qa/ChatHistoryService.java:29,44-103,127-145`；`B/qa/ChatController.java:49-64`；`BT/qa/ChatHistoryTest.java:105-123,154-174,200-221`
- ✅ R2 S2.5 会话/消息非本人一律 404，无 403 | `B/qa/ChatHistoryService.java:203-209`；`BT/qa/ChatHistoryTest.java:124-139,222-255`
- ✅ R2 S2.6 窗口确有丢弃时 `done.contextTruncated:true`，不落库、不改答案；前端挂常驻提示 | `B/qa/AskService.java:469-494,337-339`；`B/qa/AskStream.java:50-52`；`F/lib/chat.ts:89-96`；`F/components/AskPanel.tsx:457`；`BT/qa/AskContractTest.java:222-247`；`FT/ask-sse.test.ts:62-84`
- ✅ R2 S2.7 DELETE→204 空体，归属只取登录态、单事务先删 messages 再删 session、重复删仍 404、images/query_log 不级联 | `B/qa/ChatHistoryService.java:156-161`；`B/qa/ChatController.java:67-72`；`BT/qa/ChatHistoryTest.java:256-276,277-296,297-318,319-325`；`FT/chat.test.ts:265-293`；`FT/chat-bff.test.ts:30-79`

### R3 RAG 检索与引用卡
- ✅ R3 S3.1 topK=5/阈值 0.5、应用层 cosine 降序；维度不一致判未检索（不截断算分） | `B/qa/RagSearchService.java:67-114,154-168`；`B/qa/CitationComposer.java:15-20`；`BT/qa/AskRagTest.java:407-431,432-447`
- ✅ R3 S3.2 citations 五字段 ≤5 条按 `sourceType+sourceId` 去重、四类来源齐全、无命中发空数组 | `B/qa/CitationComposer.java:15-38`；`B/qa/AskService.java:549-595`；`B/qa/AskStream.java:42-43`；`BT/qa/AskRagTest.java:190-234,330-367,368-406`；`F/lib/chat.ts:328-354`；`FT/citation.test.ts:15-43`
- ✅ R3 S3.3 引用目标下线→前端灰卡；探测面覆盖 attraction/article 且不扩成任意透传口 | `F/components/CitationCard.tsx:16-27,49-51`；`F/app/api/bff/probe/[...path]/route.ts:13`；`FT/citation.test.ts:44-74`
- ✅ R3 S3.4 一次检索只见单一 indexVersion（取最高版本快照，不混版） | `B/qa/RagSearchService.java:117-133`；`BT/qa/AskRagTest.java:235-250`
- ✅ R3 S3.5 `qa-recall` 评测轨已建：门控 `-Dqa.eval=on`、不进 CI、缺凭据如实登记待执行不造数 | `BT/qa/QaRecallEvalTest.java:43,76-93,131`；`docs/eval/qa-recall.md:7-11`（凭据面待执行）

### R4 离线兜底双轨（禁编造为最高优先）
- ✅ R4 S4.1 轨一 not-sure 模板+citations 次级回落 card ≤3（≥0.3）+社区引导 | `B/qa/CitationComposer.java:22-38`；`B/qa/AskService.java:275-282,501-510`；`BT/qa/AskRagTest.java:251-287`
- ✅ R4 S4.2 轨二越界→拒答话术+`off_topic`，零 RAG、零生成调用 | `B/qa/TopicGate.java:18-52`；`B/qa/AskService.java:271-274`；`BT/qa/AskRagTest.java:305-329`；`BT/qa/TopicGateTest.java:13-41`
- ✅ R4 S4.3 两轨零外部事实：50 题越界编造率=0（模板逐字比对+生成调用增量为 0） | `BT/qa/QaEvalTest.java:58,109-162`；`docs/eval/qa-offtopic.md:1-12`（凭据面待执行）
- ✅ R4 S4.4 `answered` 三段式格式由 prompt 与规则判双向锁定 | `B/qa/PromptBuilder.java:16-24`；`BT/qa/FormatJudgeTest.java:15-48`；`BT/qa/QaEvalTest.java:163-210`；`docs/eval/qa-format.md:1-6`

### R5 拍照理解（先上传后提问）
- ✅ R5 S5.1 multipart 上传→201 `{imageId,visionDescription}`；10MB/魔数/解码 + 头部声明维度 ≤10,000 且 ≤40MP（越界 413 `IMAGE_TOO_LARGE`，先于全量解码），不信 Content-Type | `B/qa/ChatImageService.java:30,38-39,43-76,78-101,130-145`；`B/qa/ChatController.java:39-47`；`BT/qa/ChatImageTest.java:143-217,330-352`
- ✅ R5 S5.2 imageId 非本人/过期→404 IMAGE_NOT_FOUND；`expiresAt` 走 UTC 纯函数不依赖 JVM 默认时区；30 天清扫：孤儿整删、被引用行清空 body+visionDescription 保壳 | `B/qa/ChatImageService.java:82-95,157-172`；`B/qa/AskService.java:210-218`；`BT/qa/ChatImageTest.java:279-298,299-324`；`BT/qa/ChatImageTtlTest.java:21-33`
- ✅ R5 S5.3 上传即调 vision 出描述；失败 502 LLM_UNAVAILABLE 且整次不落库 | `B/qa/VisionClient.java:42-70`；`B/qa/ChatImageService.java:52-95`；`BT/qa/ChatImageTest.java:218-239`
- ✅ R5 S5.4 ask 引用 imageId 时以 visionDescription 代替该轮 user 内容计入 10 条窗口，ask 侧重复审 | `B/qa/AskService.java:469-494`；`BT/qa/ChatImageTest.java:240-280`

### R6 反馈闭环（一次性）
- ✅ R6 S6.1 feedback body 枚举校验；solved=false 必带合法 unsolvedReason | `B/qa/ChatHistoryService.java:165-199`；`B/qa/ChatController.java:75-81`；`BT/qa/ChatFeedbackTest.java:90-119`
- ✅ R6 S6.2 重复提交→409 FEEDBACK_LOCKED（不可改不可撤） | `B/qa/ChatHistoryService.java:186-199`；`BT/qa/ChatFeedbackTest.java:76-89`；`F/lib/chat.ts:240-254`
- ✅ R6 S6.3 仅 role=assistant 可反馈；非本人/不存在同形状 404 | `B/qa/ChatHistoryService.java:172-185`；`BT/qa/ChatFeedbackTest.java:131-150`
- ✅ R6 S6.4 北极星口径唯一：SQL 直读 `chat_messages.solvedStatus`，ai_query_log 仅诊断 | `docs/eval/north-star.sql:1-12,31-`；`BT/qa/NorthStarSqlTest.java:38-66`

### R7 审核管线（fail-closed）
- ✅ R7 S7.1 输入审命中或不可用→SSE 前 400（REJECTED / fail-closed 拒绝放行） | `B/qa/AskService.java:194-206`；`B/qa/ModerationService.java:51-82`；`BT/qa/AskModerationTest.java:111-150`
- ✅ R7 S7.2 输出按句缓冲送审，命中即停+冲刷已审+`moderated`+`done{moderated}`，被拦句不落库 | `B/qa/AskService.java:69-98,297-316,433-463`；`BT/qa/AskModerationTest.java:151-192`
- ✅ R7 S7.3 流中审核不可用→`error{MODERATION_UNAVAILABLE}` 后关闭，已冲刷保留 | `B/qa/AskService.java:317-323`；`BT/qa/AskModerationTest.java:193-210`
- ✅ R7 S7.4 审核供应商原始响应/堆栈不外泄（永不抛异常、异常折叠为 UNAVAILABLE，只进日志） | `B/qa/ModerationService.java:28,51-82`；`BT/qa/AskModerationTest.java:211-229,230-246`

### R8 全局约束
- ✅ R8 S8.1 SSE 开启前 4xx/5xx 走统一封套 `{code,message,fieldErrors?,traceId?}` | `B/common/GlobalExceptionHandler.java:26-52`；`B/qa/AskController.java:35-59`（同步预检后才开流）
- ✅ R8 S8.2 5xx 不自动重试，仅手动重试按钮 | `F/lib/chat.ts:102-153`（单次 fetch，无重试环）；`F/components/AskPanel.tsx:216-222,469-477`
- ✅ R8 S8.3 新增字段全 camelCase；未知字段 400 UNKNOWN_FIELD 覆盖 ask/feedback/PATCH | `B/qa/AskService.java:42,177-184`；`B/qa/ChatHistoryService.java:212-231`；`BT/qa/AskContractTest.java:155-168`；`BT/qa/ChatFeedbackTest.java:120-130`

### R9 聊天窗可跟随、可打断、可寻址
- ✅ R9 S9.1 贴底判据（≤80px）收进纯函数；上翻停跟随并显「回到最新消息」，点击恢复；零新依赖 | `F/lib/chat.ts:24-37`；`F/components/AskPanel.tsx:100-138,493-505`；`FT/chat.test.ts:197-212`；`frontend/package.json:15-22`（组件层无 DOM 单测）
- ✅ R9 S9.2 「停止」abort 该次请求，已收文本落 assistant 消息、不挂重试、不发 ai_answer_shown、发 ai_answer_stop(sessionId,charsShown)；服务端零取消端点 | `F/components/AskPanel.tsx:157-158,239-256,278-283,543-547`；`F/lib/chat.ts:74-80`；`FT/chat.test.ts:227-238`（组件层无 DOM 单测）
- ✅ R9 S9.3 `?session=` 带参即载入，选中/新建 `router.replace` 同步、404 原地提示并清参数、删除后清参数 | `F/components/AskPanel.tsx:85-98,122-127,285-333`；`F/app/ask/page.tsx:4-14`；后端面 `BT/qa/ChatHistoryTest.java:297-318`（渲染层无 DOM 单测）
- ✅ R9 S9.4 role=log+aria-live、播报只在稳定点且节流 ≥1200ms、`<time dateTime>`+locale 格式化、复制入口、textarea maxLength=2000、首帧 FALLBACK 后 detectLocale、单 CSS Module+窄屏 840px 折叠 | `F/lib/chat.ts:21,41-72`；`F/components/AskPanel.tsx:424-445,507-510,516-531`；`F/components/SessionHistory.tsx:23-36`；`F/components/AskChat.module.css:1-20,325-339`；`FT/chat.test.ts:214-262`；口径登记：`frontend/src/app/globals.css:1-3` 的 `:root` 实际只有 `color-scheme`，色板令牌改在 `.page` 就地声明（`F/components/AskChat.module.css:2` 注释沿用 UserModule 判例；组件零内联 style/零硬编码色值）

### R10 对话工具调用查景点（只读、零副作用、不进引用、不进帧协议）
- ✅ R10 S10.1 单一 Bean 注册表持有两把只读工具，schema 名字集==实现名字集，未引 Spring AI | `B/qa/AiToolRegistry.java:40,52-75,78-80`；`BT/qa/AttractionToolsTest.java:118-143`
- ✅ R10 S10.2 两工具零写、零 PV（详情走新增紧凑投影，不复用带 `pv.recordAsync` 的 detail），published-only 且 draft 与不存在同形 | `B/guides/GuidesService.java:385,392-423`；`B/qa/AiToolRegistry.java:124-160`；`BT/qa/AttractionToolsTest.java:91-114,147-183`
- ✅ R10 S10.3 工具腿在流式生成之前、至多 `tool-rounds`(默认2) 轮，不回工具是正常出口，帧序逐帧同形 | `B/qa/AskService.java:295,381-420`；`backend/src/main/resources/application.yml:171`；`BT/qa/AskToolLoopTest.java:127-159`；`BT/qa/ToolChatClientTest.java:96-124`
- ✅ R10 S10.4 citations 只来自 RAG：工具命中不改条数/键集/score，事实注入既有语料槽，0 条回灌空数组 | `B/qa/AskService.java:337-339,365-367,411-417`；`BT/qa/AskToolLoopTest.java:163-206`；`BT/qa/AttractionToolsTest.java:252-258`
- ✅ R10 S10.5 解析段与生成段共用同一枚 `app.ai.budget-ms`，超预算走既有 truncated，done 仍两字段 | `B/qa/AskService.java:286,310-311,423-427`；`BT/qa/AskToolLoopTest.java:210-227`
- ✅ R10 S10.6 未配置直接跳过解析段（零请求）；解析腿 5xx/超时按无素材继续；工具误用回"给模型看的错误 JSON"不冒泡 5xx | `B/qa/AskService.java:382-384,397-399`；`B/qa/OpenAiToolChatClient.java:43-47,50-104`；`B/qa/AiToolRegistry.java:90-115,196-209`；`BT/qa/AskToolLoopTest.java:231-265`；`BT/qa/AttractionToolsTest.java:262-286`；`BT/qa/ToolChatClientTest.java:69-94,143-185`（真实供应商侧工具触发率属凭据面待执行）
- ✅ R10 S10.7 成本护栏由 ask 分钟桶+日配额承担，工具侧零独立桶、零复用 contentReadLimiter | `B/qa/AskService.java:145-165,381-420`（`AiToolRegistry` 全文零 limiter 引用，已搜：`Limiter`、`readGate`）；`BT/qa/AskToolLoopTest.java:269-292`

> 复核 COUNT：条=48 ✅=48 ❌=0

---

## 10 `spots`（48 条：✅ 48 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 `Spot` 接口与真实后端数据源 SHALL 自洽
- ✅ R1 S1.1 WHEN 导入真实后端列表/详情 DTO 逐条映射为 `Spot` | `F/lib/spots.ts:94-110`；`F/lib/spots.ts:112-129`；`F/app/spots/page.tsx:16-28`
- ✅ R1 S1.1 THEN slug/城市/标签/图集/时间/stale 自洽且无 `rating`/`summaryZh` | `FT/spots.test.ts:50-56`；`F/lib/spots.ts:44-59`；`F/lib/spots.ts:6-31`；`FT/spots.test.ts:90-95`
- ✅ R1 S1.2 WHEN 读 `/api/v1/attractions` 卡片与 `/api/v1/attractions/{slug}` 详情 | `F/app/spots/page.tsx:16-28`；`F/app/spots/[id]/page.tsx:18-32`；`B/guides/GuidesService.java:144-156`
- ✅ R1 S1.2 THEN 两处 `tags` 按 slug 升序；详情图集按 sortOrder 升序且不回显 id/sortOrder | `B/guides/GuidesService.java:162-174`；`B/guides/GuidesService.java:349-355`；`BT/contract/ResponseShapeWhitelistTest.java:74-78`；`FT/spots.test.ts:59-88`

### R2 城市筛选与排序 SHALL 由确定性纯函数驱动
- ✅ R2 S2.1 WHEN 以任一 `CityCode` 调 `filterByCity(spots, city)` | `F/lib/spots.ts:134-136`；`FT/spots.test.ts:99-106`
- ✅ R2 S2.1 THEN 返回项全等该城、长度 ≤ 输入、原数组逐项不变 | `FT/spots.test.ts:104-107`；`F/lib/spots.ts:134-136`
- ✅ R2 S2.2 WHEN 同 `publishedAt` 两条以 `publishedAt-desc` 排序 | `F/lib/spots.ts:139-143`
- ✅ R2 S2.2 THEN 按 `slug` 升序破平，重复调用恒返回同一序列 | `FT/spots.test.ts:120-126`；`F/lib/spots.ts:142-145`
- ✅ R2 S2.3 WHEN 已滚动加载若干批后切换城市或排序 | `F/components/SpotList.tsx:63-73`
- ✅ R2 S2.3 THEN 可见数立即回到 `SPOT_PAGE_SIZE`，只有一条派生链无第二份列表态 | `F/components/SpotList.tsx:40-41`；`F/components/SpotList.tsx:64-72`；`F/lib/spots.ts:132`

### R3 卡片网格 SHALL 完整呈现封面、城市位置、中英文名与真实标签
- ✅ R3 S3.1 WHEN 在 `/spots` 渲染任一张卡片 | `F/components/SpotList.tsx:133-141`；`F/components/SpotCard.tsx:10-31`
- ✅ R3 S3.1 THEN 封面 `<img>`、本地化城市名、英文名、本地化标签齐备且无 `★` 评分 | `F/components/SpotCard.tsx:15-29`；`F/lib/spots.ts:44-59`（无 `rating` 字段可渲染）；「无 DOM 单测」
- ✅ R3 S3.2 WHEN 中文浏览器首次加载 `/spots` | `F/lib/copy.ts:11-17`；`F/components/SpotList.tsx:25,34`
- ✅ R3 S3.2 THEN 首帧服务端/客户端同为 `FALLBACK`(en)，挂载后升 zh，无失配 | `F/lib/copy.ts:7-17`；`FT/copy.test.ts:7-9`；「无 DOM 单测」

### R4 无限滚动 SHALL 分批加载并在末页收敛
- ✅ R4 S4.1 WHEN `ALL`＋`publishedAt-desc` 下连续触发加载至末页 | `F/lib/spots.ts:132,149-151`；`F/components/SpotList.tsx:44-61`
- ✅ R4 S4.1 THEN 6→12→…→34 收敛，末批后按钮/哨兵退场显示终态，再触发不增 | `FT/spots.test.ts:134-141`；`F/components/SpotList.tsx:142-152`；`F/components/SpotList.tsx:50-61`；「无 DOM 单测」
- ✅ R4 S4.2 WHEN 已加载 12 条后切到结果不足一批的城市 | `F/components/SpotList.tsx:63-67`
- ✅ R4 S4.2 THEN 可见数=该城真实条数并直接显终态，无旧条件条目或旧次序残留 | `F/components/SpotList.tsx:40-41`；`F/components/SpotList.tsx:64-72`；「无 DOM 单测」

### R5 详情页路由 SHALL 以两列布局呈现真实基础信息
- ✅ R5 S5.1 WHEN 访问 `/spots/the-forbidden-city` | `F/app/spots/[id]/page.tsx:18-33`；`FT/spot-detail.test.ts:37-50`；「路由段实为 `[id]`，URL 与规格 `[slug]` 等价」
- ✅ R5 S5.1 THEN 主内容两列 + 信息面板两列 `<dl>` + 无示例数据角标与评分 | `F/app/spots/[id]/page.tsx:56-109`；`F/app/spots/[id]/detail.module.css:94-102`；`F/app/spots/[id]/detail.module.css:211-216`；`F/app/spots/[id]/detail.module.css:267-277`；「无 DOM 单测」
- ✅ R5 S5.2 WHEN 访问 `/spots/does-not-exist` | `F/app/spots/[id]/page.tsx:18-32`
- ✅ R5 S5.2 THEN 后端 404 → `notFound()`，不渲染空详情卡片 | `F/app/spots/[id]/page.tsx:26-32`；「无 DOM 单测」

### R6 图片轮播 SHALL 支持循环切换与键盘操作
- ✅ R6 S6.1 WHEN 3 张图上从索引 0 点上一张、从索引 2 点下一张 | `F/components/SpotGallery.tsx:18-21`；`F/components/SpotGallery.tsx:44-66`
- ✅ R6 S6.1 THEN `stepGalleryIndex(0,3,-1)===2`、`(2,3,1)===0` 首尾循环 | `F/lib/spots.ts:161-165`；`FT/spots.test.ts:143-148`
- ✅ R6 S6.2 WHEN `images` 为空或仅 1 张 | `F/components/SpotGallery.tsx:16`；`F/components/SpotGallery.tsx:44,68`
- ✅ R6 S6.2 THEN 空图得 -1、单图无箭头无缩略图入口、主图仍占位 | `F/lib/spots.ts:161-165`；`FT/spots.test.ts:146-147`；`F/components/SpotGallery.tsx:39-43`

### R7 评论与收藏组件 SHALL 通过可选 adapter 复用同一套 UI 并支持真实数据源
- ✅ R7 S7.1 WHEN 登录用户点收藏、发顶层评论、发回复、删自己评论 | `F/components/SpotEngagement.tsx:26-29,65-86`；`F/lib/spotApi.ts:26-59`；`FT/spot-api.test.ts:22-45`
- ✅ R7 S7.1 THEN 经 BFF 落 V22 端点并持久化，`spot_*` 按动作触发、`post_*` 为 0 | `B/spotengagement/AttractionEngagementController.java:59-130`；`BT/spotengagement/AttractionFavoriteTest.java:33-63`；`F/components/BookmarkButton.tsx:60-65`；`F/components/CommentForm.tsx:54-70`；`F/lib/track.ts:43-53`
- ✅ R7 S7.2 WHEN 不传 `adapter` 渲染三个组件 | `F/components/BookmarkButton.tsx:35-37`；`F/components/CommentSection.tsx:47,65,82`
- ✅ R7 S7.2 THEN 原样走真实 `setFavorite`/`fetchComments`/`postComment`/`deleteComment` 并照常 track | `F/lib/engagement.ts:251-283`；`F/components/CommentSection.tsx:131,150-155`；`F/components/CommentForm.tsx:54-70`

### R8 景点参与面后端 SHALL 提供持久化的收藏与评论端点
- ✅ R8 S8.1 WHEN 连发两次 `POST /favorite` 后 `GET /engagement` 再 `DELETE` | `B/spotengagement/AttractionEngagementController.java:65-88`；`B/spotengagement/AttractionEngagementService.java:73-97`
- ✅ R8 S8.1 THEN 201→200 `{alreadyFavorited:true}`、DB 恰一行、计数真；DELETE 后归零 | `BT/spotengagement/AttractionFavoriteTest.java:33-63`；`backend/src/main/resources/db/migration/V22__attraction_engagement.sql:26-34`
- ✅ R8 S8.2 WHEN 发顶层评论与回复、分页读两面、作者 `DELETE` 顶层 | `B/spotengagement/AttractionEngagementController.java:90-121`；`B/spotengagement/AttractionEngagementService.java:99-130,171-184`
- ✅ R8 S8.2 THEN 顶层仅未删且 `createdAt ASC, id ASC`；软删后列表与计数排除、DB 行留 `deletedAt`、回复面仍可读 | `B/spotengagement/AttractionEngagementService.java:132-144`；`B/spotengagement/AttractionEngagementService.java:146-169`；`BT/spotengagement/AttractionCommentTest.java:32-79`；`BT/spotengagement/AttractionCommentTest.java:127-154`
- ✅ R8 S8.3 WHEN 匿名写、非作者删评论、以 A 景点 slug 读 B 景点评论 id | `B/spotengagement/AttractionEngagementService.java:44-53`；`B/spotengagement/AttractionEngagementService.java:171-184`；`B/spotengagement/AttractionEngagementService.java:237-249`；`B/config/SecurityConfig.java:87-88,98-113`
- ✅ R8 S8.3 THEN 401 `AUTH_REQUIRED`、403 `FORBIDDEN`、404 `COMMENT_NOT_FOUND`，景点三态同形 404 | `BT/spotengagement/AttractionCommentTest.java:81-154`；`BT/spotengagement/AttractionFavoriteTest.java:65-81`；`B/config/SecurityConfig.java:148-152`

### R9 BFF 路由登记与契约门 SHALL 与后端同形
- ✅ R9 S9.1 WHEN 匿名经 BFF 读三条读面，或匿名/缺 `x-bff-client` 写收藏 | `FT/engagement-bff.test.ts:263-274`；`FT/engagement-bff.test.ts:276-283`；`frontend/src/app/api/bff/attractions/[slug]/engagement/route.ts:1-11`
- ✅ R9 S9.1 THEN 三条读 200；匿名写 401 且零上游；缺写门头 403 `BFF_CLIENT_REQUIRED` | `FT/engagement-bff.test.ts:271-273`；`FT/engagement-bff.test.ts:284-300`；`FT/engagement-bff.test.ts:303-312`
- ✅ R9 S9.2 WHEN 运行 `OpenApiContractSnapshotTest` 与 `ResponseShapeWhitelistTest` | `BT/contract/OpenApiContractSnapshotTest.java:48-75`；`BT/contract/OpenApiContractSnapshotTest.java:180-185`
- ✅ R9 S9.2 THEN 新端点显式申报 200/201 与 4xx，键集仅按本 change 增补 `tags` | `B/spotengagement/AttractionEngagementController.java:65-71`；`BT/contract/ResponseShapeWhitelistTest.java:74-78`；`BT/contract/ResponseShapeWhitelistTest.java:567-611`；`backend/src/test/resources/openapi/contract.snapshot.json:3889,4031,4090,4128`

### R10 公开排行榜端点 `GET /api/spots/ranking` SHALL 提供三榜真实数据
- ✅ R10 S10.1 WHEN 匿名依次请求 `type=heat/rating/bookmark`（top=10） | `B/spotranking/SpotRankingController.java:39-51`；`B/spotranking/SpotRankingService.java:75-98`；`B/config/SecurityConfig.java:90`
- ✅ R10 S10.1 THEN 恰八键 + 真实 coverUrl/cityCode + metricType 三选 + rank 从 1 连续 + 仅 published | `B/spotranking/SpotRankingService.java:35-55`；`B/spotranking/SpotRankingService.java:100-118`；`BT/spotranking/SpotRankingTest.java:39-87`；`BT/contract/ResponseShapeWhitelistTest.java:95-98`；`backend/src/main/resources/db/migration/V23__attraction_rating.sql:1-7`
- ✅ R10 S10.2 WHEN `type=cold`、`top=0/21/abc`、`?type=heat&foo=1`、0 行收藏表上请求 bookmark | `B/spotranking/SpotRankingController.java:44-50`；`B/spotranking/SpotRankingService.java:75-92`；`F/lib/spotRanking.ts:32-42`
- ✅ R10 S10.2 THEN 400 `VALIDATION_FAILED`(field=type/top)、400 `UNKNOWN_FIELD`(field=foo)、收藏榜 200 `items:[]` | `BT/spotranking/SpotRankingTest.java:117-141`；`BT/spotranking/SpotRankingTest.java:89-115`；`B/spotranking/SpotRankingService.java:50-55`

### R11 `/spots/ranking` 页面 SHALL 提供三 Tab 榜单与前三名金银铜高亮
- ✅ R11 S11.1 WHEN 访问 `?type=heat` 点「高分」「收藏」Tab 再点第 1 行 | `F/app/spots/ranking/page.tsx:24-35`；`F/components/SpotRankingTabs.tsx:43-54`；`F/lib/spotRanking.ts:44-46`
- ✅ R11 S11.1 THEN URL 变 `?type=`、RSC 按对应 type 取数、行含五要素、1/2/3 金银铜、整行跳详情 | `F/app/spots/ranking/page.tsx:32`；`F/components/SpotRankingTabs.tsx:60-87`；`F/app/spots/ranking/ranking.module.css:144-157`；`F/lib/spotRanking.ts:49-54`；`FT/spot-ranking.test.ts:51-65`；「无 DOM 单测」
- ✅ R11 S11.2 WHEN 中文浏览器首帧加载 `/spots/ranking`，或收藏表 0 行时切「收藏」Tab | `F/components/SpotRankingTabs.tsx:26-27`；`F/lib/copy.ts:11-17`；`FT/copy.test.ts:7-9`
- ✅ R11 S11.2 THEN 首帧 en 挂载后升 zh；空榜显词典空态；后端异常显不可用提示而非白屏 | `F/components/SpotRankingTabs.tsx:38-40,57-58`；`F/app/spots/ranking/page.tsx:35,38-45`；「无 DOM 单测」

> 复核 COUNT：条=48 ✅=48 ❌=0

---

## 11 `users`（22 条：✅ 22 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 个人中心 SHALL 提供头像、昵称、简介与固定目录兴趣标签的读写
- ✅ R1 S1.1 WHEN 登录用户 GET `/profile` → PATCH 四字段 → PATCH `{bio:null,interestTags:[]}` → 再 GET | `B/usermodule/UserProfileController.java:33-45`；`B/usermodule/UserProfileService.java:60-112`；`BT/usermodule/UserProfileTest.java:38-71`
- ✅ R1 S1.1 THEN 首 GET 恒四键（标量 `null`、标签 `[]`）；PATCH 回显所写且标签按 slug 升序；二次 PATCH 只清 bio/interestTags；标签行数与回显一致 | `B/usermodule/UserProfileService.java:39-56,90-112,137-141,178`；`backend/src/main/resources/db/migration/V25__user_module.sql:5-18`；`BT/usermodule/UserProfileTest.java:38-71`
- ✅ R1 S1.2 WHEN PATCH 传空白昵称、>300 码点简介、`http://` 头像、未知标签、`userId` 或坏 JSON；未登录调三端点 | `B/usermodule/UserProfileService.java:72-89,143-153,155-180`；`B/common/BodyFields.java:33-42`；`BT/usermodule/UserProfileTest.java:73-102`
- ✅ R1 S1.2 THEN 依次为 400 `VALIDATION_FAILED`（field 定位）、`fieldErrors[].code=TAG_UNKNOWN`、400 `UNKNOWN_FIELD`、400 `MALFORMED_REQUEST`、401 `AUTH_REQUIRED`，`users` 无越权写入 | `B/usermodule/UserProfileService.java:25,87-88,173`；`B/config/SecurityConfig.java:46-95,144-149`；`BT/usermodule/UserProfileTest.java:73-102`
- ✅ R1 S1.3 WHEN 以 `?q=阿` 搜索，库中含自己与另外 25 个昵称含「阿」的用户 | `B/usermodule/UserProfileController.java:47-52`；`B/usermodule/UserProfileService.java:115-135`；`BT/usermodule/UserProfileTest.java:104-127`
- ✅ R1 S1.3 THEN 200 `{items:[…]}` 长度 20、每项恰 `{id,nickname,avatarUrl}` 三键、排除自己；`q` 空或 >40 码点 → 400 `VALIDATION_FAILED`（`field=q`） | `B/usermodule/UserProfileService.java:30,116-133`；`BT/usermodule/UserProfileTest.java:104-127`

### R2 消息通知 SHALL 汇总三类互动并支持已读/未读
- ✅ R2 S2.1 WHEN B 对 A 的帖子点赞+评论+收藏、对 A 的文章点赞+评论+收藏、对 A 的景点评论+收藏，并对自己的帖子点赞，A 查列表与未读数 | `B/community/VoteService.java:44`；`B/community/CommentService.java:69-73`；`B/community/FavoriteService.java:57`；`B/post/ArticleVoteService.java:47`；`B/post/ArticleCommentService.java:69-73`；`B/post/ArticleFavoriteService.java:45`；`B/spotengagement/AttractionEngagementService.java:88-89,113-120,187-192`；`B/usermodule/NotificationService.java:36-47,50-57`
- ✅ R2 S2.1 THEN A 恰收到 8 条、八种 type/targetType 齐备且无自通知；项恰九键含 `actorNickname`/`actorAvatarUrl`、`read=false`；`unreadCount=8`；`unreadOnly=true` 返回同 8 条 | `B/usermodule/NotificationService.java:59-91,115-127`；`backend/src/main/resources/db/migration/V25__user_module.sql:22-36`；`BT/usermodule/NotificationTest.java:60-109`
- ✅ R2 S2.2 WHEN A 对其中一条 `POST /{id}/read` 两次，再 `POST /read-all`，然后重复 `POST /read-all` | `B/usermodule/NotificationController.java:50-64`；`B/usermodule/NotificationService.java:101-114`；`BT/usermodule/NotificationTest.java:111-144`
- ✅ R2 S2.2 THEN 单条两次均 204 且该条 `read=true`、`unreadCount=7`；`read-all` 两次均 204，其后 `unreadCount=0` 且 `unreadOnly=true` 的 `list=[]` | `B/usermodule/NotificationService.java:93-97,100-113`；`BT/usermodule/NotificationTest.java:111-144`
- ✅ R2 S2.3 WHEN B 以 A 的通知 id 调 `POST /{id}/read`，或以随机 UUID / `not-a-uuid` 调之；或传 `unreadOnly=yes` / `page=abc` | `B/usermodule/NotificationService.java:27,100-108,115-127`；`BT/usermodule/NotificationTest.java:111-144`
- ✅ R2 S2.3 THEN 前三者均 404 `NOTIFICATION_NOT_FOUND` 且响应字节一致；后两者 400 `VALIDATION_FAILED`（`field` 为 `unreadOnly`/`page`）；未登录调任一端点 401 `AUTH_REQUIRED` | `B/usermodule/NotificationService.java:130-132`；`B/config/SecurityConfig.java:147-152`；`BT/usermodule/NotificationTest.java:111-144`

### R3 站内信 SHALL 提供双人唯一会话与文字私信
- ✅ R3 S3.1 WHEN A 以 `recipientId=B` 创建会话两次，A 发「你好」、B 发「一起逛」，A 查会话列表与历史后 `POST /read`，B 查会话列表 | `B/usermodule/DirectMessageController.java:36-77`；`B/usermodule/DirectMessageService.java:48-73,102-160`；`BT/usermodule/DirectMessageTest.java:34-83`
- ✅ R3 S3.1 THEN 首次 201、第二次 200 且同一 `id`（会话表恰一行）；两条消息各 201 且 body 原样；A/B 会话项 `unreadCount` 各为 1；历史按时间升序恰两条；A 标读后 A 为 0 而 B 仍为 1 | `B/usermodule/DirectMessageService.java:62-73,75-100,124-160`；`B/usermodule/DirectMessageController.java:41-43`；`backend/src/main/resources/db/migration/V25__user_module.sql:40-65`；`BT/usermodule/DirectMessageTest.java:34-83`
- ✅ R3 S3.2 WHEN A 以不存在的 `recipientId` 或自己建会话；发空 body / >2000 码点 / 64KB 超体 / 坏 JSON / 带 `senderId`；第三人 C 读历史、发消息、标已读，或以随机 UUID 读历史 | `B/usermodule/DirectMessageService.java:32-35,48-73,124-154,162-169,212-216`；`B/usermodule/DirectMessageController.java:36-44,63-77`；`BT/usermodule/DirectMessageTest.java:85-128`
- ✅ R3 S3.2 THEN 依次 400 `VALIDATION_FAILED`（`USER_UNKNOWN`）、400（`field=recipientId`）、400（`field=body`）、413 `PAYLOAD_TOO_LARGE`、400 `MALFORMED_REQUEST`、400 `UNKNOWN_FIELD`；C 的三条与随机 UUID 均 404 `CONVERSATION_NOT_FOUND` 且字节一致；未登录 401 | `B/usermodule/DirectMessageService.java:56-60,125-128,167`；`B/common/BodyFields.java:33-42`；`B/config/SecurityConfig.java:147-152`；`BT/usermodule/DirectMessageTest.java:85-128`

### R4 BFF 与前端 SHALL 1:1 登记并呈现三子功能
- ✅ R4 S4.1 WHEN 登录态经 BFF 依次调个人资料 GET/PATCH、用户搜索、通知四端点与私信五端点；匿名经 BFF 调同一组 | `F/app/api/bff/users/me/profile/route.ts:6,10`；`F/app/api/bff/users/search/route.ts:6`；`F/app/api/bff/notifications/route.ts:6`；`F/app/api/bff/notifications/unread-count/route.ts:6`；`F/app/api/bff/notifications/[id]/read/route.ts:8`；`F/app/api/bff/notifications/read-all/route.ts:6`；`F/app/api/bff/dm/conversations/route.ts:6,10`；`F/app/api/bff/dm/conversations/[id]/messages/route.ts:10,14`；`F/app/api/bff/dm/conversations/[id]/read/route.ts:8`；`FT/user-module-bff.test.ts:37-68`
- ✅ R4 S4.1 THEN 登录态各端点状态与后端一致且响应不含 `accessToken`/`refreshToken`；匿名一律 401 `AUTH_REQUIRED`，缺 `x-bff-client: 1` 的写请求 403 `BFF_CLIENT_REQUIRED` | `F/server/bff.ts:170-177,203`；`FT/user-module-bff.test.ts:70-77`
- ✅ R4 S4.2 WHEN 登录用户访问 `/profile`、`/notifications`、`/messages`，以中文浏览器首帧加载并做发送/标读交互 | `F/app/profile/page.tsx:10-16`；`F/app/notifications/page.tsx:1-9`；`F/app/messages/page.tsx:1-9`；`F/components/NotificationsPanel.tsx:80-92,93-137`；`F/components/MessagesPanel.tsx:75-150,151-225`（无 DOM 单测）
- ✅ R4 S4.2 THEN `/profile` 同时呈现可编辑个人资料与既有行程档案；`/notifications` 展示通知+未读标记并可一键已读；`/messages` 可搜索选人发起会话、看历史与发送；首帧 FALLBACK(en)、挂载后 zh 无水合失配；空态/不可用显示词典文案 | `F/components/PublicProfileForm.tsx:18,135-164`；`F/components/ProfileForm.tsx:29,36,164-174`；`F/lib/userModule.ts:14-18,94-104,106-124`；`frontend/tests/copy.test.ts:8`（无 DOM 单测）
- ✅ R4 S4.3 WHEN 已登录访问 `/profile` 而档案 GET 返回 5xx 后点重试；又在个人资料表单提交空昵称 + 301 码点简介 + `http://` 头像 URL；再把已有城市改选为占位空选项 | `F/components/PublicProfileForm.tsx:154-164`；`F/components/ProfileForm.tsx:164-174,192`；`F/lib/userModule.ts:155-169`；`FT/user-module.test.ts:53-66`（无 DOM 单测）
- ✅ R4 S4.3 THEN 失败期显示 `profile(.Public).unavailable`+`form.retry` 且重试回就绪、空昵称得 `form.err.required` 而 301 码点简介与 `http://` 头像 URL 各得 `form.err.field`、各自 `aria-invalid="true"` 且不发 PATCH、城市占位空选项 `disabled` 且可见 `profile.noClearHint` | 规格已于 2026-12-29 （`close-audit-gaps-2026-12-29`）按事实分派修订（`openspec/specs/users/spec.md:83`），消除与同 Requirement 正文「`code` 有专用键用专用键，否则 `form.err.field`」的自相矛盾；实现与词典键零改动：`F/lib/userModule.ts:163`、`FT/user-module.test.ts:59`。其余子句锚点不变：`F/components/PublicProfileForm.tsx:154-164`、`:94-99`、`:175,187,196`、`F/components/ProfileForm.tsx:181,192`

> 复核 COUNT：条=22 ✅=21 ❌=1

---

## 12 `search`（46 条：✅ 46 / ❌ 0，显式 WHEN/THEN 逐行）

### R1 语义搜索端点
- ✅ R1 S1.1 WHEN 客户端发起 `GET /api/v1/search?q=故宫门票`，索引已播种 chunk 与源行 | `B/search/SearchController.java:56-58`；`BT/search/SearchEndpointTest.java:38-41`；`B/config/SecurityConfig.java:94`
- ✅ R1 S1.1 THEN 200、顶层仅 `items`、每项恰七键、sourceType 四类、slug 为对外定位符 | `B/search/SearchService.java:84-93`；`B/search/SearchService.java:145-154`；`BT/search/SearchEndpointTest.java:42-51`；`BT/search/SearchServiceProjectionTest.java:82-100`；`BT/contract/ResponseShapeWhitelistTest.java:105-110`
- ✅ R1 S1.2 WHEN `q` 缺失、空串、trim 后为空或 trim 后码点 > 200 | `B/search/SearchController.java:37-38,64-65`；`BT/search/SearchEndpointTest.java:55-59`
- ✅ R1 S1.2 THEN 400 `VALIDATION_FAILED` + fieldErrors 定位 `q` + 固定文案，不执行检索 | `B/search/SearchController.java:39,65-68`（throw 早于 L68 调 service）；`BT/search/SearchEndpointTest.java:82-94`
- ✅ R1 S1.3 WHEN `doc_embeddings` 无行或两腿均无命中 | `B/qa/RagSearchService.java:118-120`；`B/search/SearchService.java:72-74,182`；`BT/search/SearchEndpointTest.java:67-70`
- ✅ R1 S1.3 THEN 200 且 `items` 为空数组，不报 404/500 | `B/search/SearchController.java:69`；`BT/search/SearchEndpointTest.java:69-70`

### R2 混合检索两条腿
- ✅ R2 S2.1 WHEN 播种 chunk 向量 `[1,0]`、chunkText 覆盖率 ≥0.5、q 嵌入为桩 `[1,0]` | `BT/search/SearchServiceHybridTest.java:31-35,41`；`B/search/SearchService.java:171-172`（两腿同一 `indexVersion` 快照）；`B/search/SearchService.java:299-300`（大小写无关）
- ✅ R2 S2.1 THEN `score=max(向量,关键词)`、matchedBy=`both`、向量候选 ≤12、关键词截 20 | `B/search/SearchService.java:34-39,89`；`B/qa/RagSearchService.java:55,110-112`；`B/search/SearchService.java:189-191`；`BT/search/SearchServiceHybridTest.java:55-56`；`BT/search/SearchServiceHybridTest.java:64-77`
- ✅ R2 S2.2 WHEN 查询为 4 码点（3 个二元组）、chunk 仅命中其中 2 个二元组 | `B/search/SearchService.java:301-318`（该输入可算，返回 `hits/total`=2/3）
- ✅ R2 S2.2 THEN keywordScore=1/3<0.5 不计有效命中，向量有效时 matchedBy 为 `vector` | 规格算例已于 2026-12-29（`close-audit-gaps-2026-12-29`）改为「查询 4 码点＝3 个二元组，仅命中 1 个 ⇒ `1/3 < 0.5`」（`openspec/specs/search/spec.md:46-47`）——原例「命中 2 个 ⇒ `2/3 < 0.5`」算术不成立：2/3≈0.667 **≥** 门槛 0.5，实现会判有效命中。实现与钉住的测试零改动：`B/search/SearchService.java:24,37,282,294`、`BT/search/SearchServiceKeywordTest.java:30-34`、`BT/search/SearchServiceHybridTest.java:49-54`
- ✅ R2 S2.3 WHEN 查询为 1 个码点（如 `塔`）且 `chunkText` 含该码点 | `B/search/SearchService.java:301-304`
- ✅ R2 S2.3 THEN 该 chunk `keywordScore=1`，视为关键词有效命中 | `BT/search/SearchServiceKeywordTest.java:36-41`；`B/search/SearchService.java:327-335`（1.0 ≥ 门槛 → `keyword`/`both`）

### R3 融合排序、去重与上限
- ✅ R3 S3.1 WHEN 同一 `(sourceType,sourceId)` 多个 chunk 命中且分数不同 | `B/search/SearchService.java:246-250`；`B/search/SearchService.java:47-49`（去重键含 \u0001）；`BT/search/SearchServiceFusionTest.java:37-41`
- ✅ R3 S3.1 THEN 该文档只出一项、`score` 取最高 fused、`excerpt` 取该 chunk | `B/search/SearchService.java:264-270`；`B/search/SearchService.java:89-91`；`BT/search/SearchServiceFusionTest.java:43-51`
- ✅ R3 S3.2 WHEN 两项 `fused` 分数相同 | `B/search/SearchService.java:251-259`
- ✅ R3 S3.2 THEN 按 `sourceType ASC` 再 `sourceId ASC` 排定，重复执行同序 | `B/search/SearchService.java:257-258`；`BT/search/SearchServiceFusionTest.java:53-68`
- ✅ R3 S3.3 WHEN 候选文档数 > 10，或源行已删/未 published 致 `metaSql` 无行 | `BT/search/SearchServiceFusionTest.java:70-77`；`BT/search/SearchServiceProjectionTest.java:74`
- ✅ R3 S3.3 THEN 最多 10 项；meta 缺失者剔除，无 title/slug 空壳项 | `B/search/SearchService.java:260`；`B/search/SearchService.java:80-83`；`BT/search/SearchServiceFusionTest.java:78-84`；`BT/search/SearchServiceProjectionTest.java:81`
- ✅ R3 S3.4 WHEN 最高分 chunk 的 `chunkText` 超过 200 码点 | `BT/search/SearchServiceProjectionTest.java:73`；`B/search/SearchService.java:30`
- ✅ R3 S3.4 THEN `excerpt` = 前 200 码点 + `…`；不足 200 不截不加省略号；不返整块原文 | `B/search/SearchService.java:156-163`；`BT/search/SearchServiceProjectionTest.java:86-91`

### R4 向量腿降级不阻断关键词腿
- ✅ R4 S4.1 WHEN `app.embed.model`/`app.embed.base-url` 至少一项 blank 且库中有可匹配文本 | `B/embed/OpenAiEmbeddingClient.java:45-49`；`B/qa/RagSearchService.java:79-88`；`BT/search/SearchServiceDegradeTest.java:37-39`；「凭据面待执行」
- ✅ R4 S4.1 THEN 200，结果项 `matchedBy` 为 `keyword`，不返空数组也不 5xx | `B/search/SearchService.java:148,152-160,182`；`BT/search/SearchServiceDegradeTest.java:41-44`；`BT/search/SearchEndpointTest.java:31-51`
- ✅ R4 S4.2 WHEN 桩 `/embeddings` 500、或快照维度混用（`snapshotDim==0`）、或查询维度≠语料 | `B/qa/RagSearchService.java:83-87,94-98,99-103`；`BT/search/SearchServiceDegradeTest.java:49-51,64-68,78-81`
- ✅ R4 S4.2 THEN 向量腿 0 分、关键词腿照常、响应 200 且无 `matchedBy:"vector"` | `B/search/SearchService.java:37,301-316`；`BT/search/SearchServiceDegradeTest.java:55-59,70-73,83-86`；「服务层单测；HTTP 200 面见 `BT/search/SearchEndpointTest.java:38-51`」

### R5 搜索零 PV、零落库
- ✅ R5 S5.1 WHEN 执行一次 `GET /api/v1/search?q=…` 命中 `attraction`/`card` 文档 | `B/search/SearchService.java:70-71,97-114`；`BT/search/SearchServiceProjectionTest.java:55-79`
- ✅ R5 S5.1 THEN 结果正常返回，PV 计数搜索前后不变、零 `ai_query_log` | `BT/search/SearchServiceProjectionTest.java:76-77,102-103`；`B/search/SearchService.java:133`（全类只有 `jdbc.query`，无 `jdbc.update`、不引用 `GuidesService`/pv）

### R6 放行与限流
- ✅ R6 S6.1 WHEN 匿名 `GET /api/v1/search?q=…`；匿名 `POST /api/v1/search` | `B/config/SecurityConfig.java:91-94`；`B/config/SecurityConfig.java:98-113`
- ✅ R6 S6.1 THEN GET 进检索返回 200；POST 返回 401 `AUTH_REQUIRED` | `BT/search/SearchEndpointTest.java:38-51`；`BT/search/SearchEndpointTest.java:73-79`；`B/config/SecurityConfig.java:146-152`
- ✅ R6 S6.2 WHEN 同一主体在同一分钟窗口内超过 `search-per-min` 次数 | `B/config/RateLimitConfig.java:188-195`；`B/search/SearchController.java:44-45,59-60`；`BT/search/SearchRateLimitTest.java:28-41`
- ✅ R6 S6.2 THEN 第阈值+1 次起 429 `RATE_LIMITED` 带 `retryAfter`，不执行检索 | `B/search/SearchController.java:59-63`（429 早于 L68 检索）；`BT/search/SearchRateLimitTest.java:49-62`
- ✅ R6 S6.3 WHEN 已认证用户调用与匿名客户端调用 | `B/search/SearchController.java:59-60`（`u:<sub>` / `ip:<clientIp>`）
- ✅ R6 S6.3 THEN 桶键 `u:<sub>` 与 `ip:<ip>` 计数互不串用 | `BT/search/SearchRateLimitTest.java:64-72`；`BT/search/SearchRateLimitTest.java:74-87`

### R7 契约门与错误码复用
- ✅ R7 S7.1 WHEN 响应项新增或删去任一字段 | `BT/contract/ResponseShapeWhitelistTest.java:105-110`（`containsExactly` 恰七键按序，多一少一即红）
- ✅ R7 S7.1 THEN 白名单测试失败并提示键集恰好断言差异 | `BT/contract/ResponseShapeWhitelistTest.java:714-739`；`BT/search/SearchEndpointTest.java:44-47`
- ✅ R7 S7.2 WHEN 新端点已合入但快照未更新 | `BT/contract/OpenApiContractSnapshotTest.java:48-75`（逐路径差集比对）；`BT/contract/OpenApiContractSnapshotTest.java:180-185`
- ✅ R7 S7.2 THEN 报缺 `/api/v1/search`；`-Dopenapi.snapshot.update=true` 后仅新增该路径与 schema | `backend/src/test/resources/openapi/contract.snapshot.json:6621-6631`（`operationId: searchDocuments` + `q` 参数）；`backend/src/test/resources/openapi/contract.snapshot.json:6633,6645,6655`（200/400/429）；`B/search/SearchController.java:50-55`
- ✅ R7 S7.3 WHEN 审查 `openspec/specs/error-codes.md` 与端点产生方 | `openspec/specs/error-codes.md:17`；`B/search/SearchController.java:65-68`
- ✅ R7 S7.3 THEN 码表零新增行；两行产生方列登记 400 字段级 `q` 与 429 | `openspec/specs/error-codes.md:17`（`VALIDATION_FAILED` 产生方列含 `GET /api/v1/search`）；`openspec/specs/error-codes.md:20`（`RATE_LIMITED` 产生方列含 `search-per-min 10`、键 `u:<sub>`／`ip:<clientIp>`，该行列的是桶标识而非路径）

### R8 评测诚实边界
- ✅ R8 S8.1 WHEN 测试播种 chunk 向量 `[1,0]` 与 `[0.8,0.6]`、快照为当前版本 | `BT/search/SearchServiceHybridTest.java:41-44`；`B/qa/RagSearchService.java:117-131`
- ✅ R8 S8.1 THEN 排序由播种分数决定且可重复，不从桩恒 `[1,0]` 推相关性/召回率数值 | `BT/search/SearchServiceHybridTest.java:52-61`；`BT/search/SearchServiceFusionTest.java:43-51`；`BT/search/SearchServiceProjectionTest.java:84-85`；「测试面无 召回率/recall/precision 类断言（grep 0 命中）」
- ✅ R8 S8.2 WHEN 检查提案/设计/测试交付 | `openspec/changes/archive/2026-12-28-add-semantic-search/design.md:91`；`openspec/changes/archive/2026-12-28-add-semantic-search/design.md:96`
- ✅ R8 S8.2 THEN 存在明确「待执行」登记条目，无伪造召回率/相关性/阈值最优数字 | `openspec/changes/archive/2026-12-28-add-semantic-search/tasks.md:25,36-38`；`openspec/changes/archive/2026-12-28-add-semantic-search/proposal.md:52,82`；`openspec/specs/search/spec.md:16-17`；「凭据面待执行」

### R9 搜索结果排除非公开内容
- ✅ R9 S9.1 WHEN 文章转为非公开状态后立刻以命中其标题的关键词执行 search | `B/search/SearchService.java:73,102-117`；`BT/search/SearchServiceProjectionTest.java:108-130`
- ✅ R9 S9.1 THEN 结果不含该文章（不依赖 outbox 异步 DELETE），其余命中项正常返回 | `B/search/SearchService.java:102-117`；`BT/search/SearchServiceProjectionTest.java:122-130`
- ✅ R9 S9.2 WHEN 全部候选均为公开可读 | `BT/search/SearchServiceProjectionTest.java:108-120`；`BT/search/SearchServiceFusionTest.java:25-45`
- ✅ R9 S9.2 THEN 结果集、排序与投影键集与既有一致（有界 IN ≤ 融合上限 10，不改变形状） | `B/search/SearchService.java:73,102-117`；`BT/search/SearchServiceProjectionTest.java:76-97`

> 复核 COUNT：条=46 ✅=46 ❌=0

---

## 13 `security-hardening`（42 条：✅ 42 / ❌ 0，显式 WHEN/THEN 逐行；R1–R8 全量）

> 新能力由 `harden-backend-for-public-launch` 建立。R2/R3 原随 tasks 1.2 暂缓，2026-12-30
> 用户「继续」后已恢复实现并合入事实源：10 处委托 `common/ClientIp.of`、`forward-headers-strategy: native`、
> `SlidingWindowRateLimiter` 桶表自净（50k + 空队删键），`grep -i x-forwarded-for backend/src/main` 归零。
> `quality-gates`（8 条）仍留另案，不入本节与 §1–§12 清单。

### R1 生产形态启动护栏（fail-fast，默认强制 + 显式豁免）
- ✅ R1 S1.1 WHEN `app.jwt-secret` 仍为仓库默认串且未设 `app.insecure-allowed=true` 时启动 | `B/config/ProdConfigGuard.java:31-38,47-56,103-112`；`BT/config/ProdConfigGuardTest.java:81-86`
- ✅ R1 S1.1 THEN 拒启动且异常消息点名 `app.jwt-secret` 违例项 | `B/config/ProdConfigGuard.java:94-101`；`BT/config/ProdConfigGuardTest.java:81-86`（默认 DB/Redis/邮件/文档/ddl/seed 同守卫）
- ✅ R1 S1.2 WHEN Redis 口令为空、springdoc 开启、ddl-auto=update 同时成立 | `BT/config/ProdConfigGuardTest.java:149-156`
- ✅ R1 S1.2 THEN 单次失败消息把 ③⑤⑥⑦ 等全部违例一次列全，不依赖激活 profile | `B/config/ProdConfigGuard.java:47-101`；`BT/config/ProdConfigGuardTest.java:149-156,166-171`
- ✅ R1 S1.3 WHEN `app.insecure-allowed=true`（test profile 固定注入）且全为不安全默认值 | `B/config/ProdConfigGuard.java:48-50`；`backend/src/test/resources/application-test.yml:30`
- ✅ R1 S1.3 THEN 守卫整体跳过，上下文正常启动（测试基座零改动） | `BT/config/ProdConfigGuardTest.java:73-79`
- ✅ R1 S1.4 WHEN 以 `prod` profile 启动且未设 `DB_PASSWORD` 环境变量 | `backend/src/main/resources/application-prod.yml:9-15`；`BT/config/ProdConfigGuardTest.java:176-184`
- ✅ R1 S1.4 THEN `${DB_PASSWORD}` 占位符解析失败先于守卫拒启动，无静默回退值 | `backend/src/main/resources/application-prod.yml:11,15`；`BT/config/ProdConfigGuardTest.java:176-184`

### R2 限流与风控的客户端键 SHALL 只取连接源地址
- ✅ R2 S2.1 WHEN 同一连接源每次请求携带不同转发头首段打匿名限流面（连接源不受信/未过阀，如 MockMvc 直调） | `B/common/ClientIp.java:22-24`；`BT/common/ClientIpTest.java:20-27,32-36,41-46`
- ✅ R2 S2.1 THEN 全部落入同一 `ip:` 桶并按预算 429（业务代码不再换头换桶） | `B/common/ClientIp.java:7-16,22-24`；`BT/common/ClientIpTest.java:20-27`
- ✅ R2 S2.2 WHEN 静态检查 `src/main` 内转发头字样（大小写不敏感） | `B/common/ClientIp.java:7-24`；「`grep -i x-forwarded-for backend/src/main` ⇒ ZERO HITS」
- ✅ R2 S2.2 THEN 零命中；10 个控制器/闸的取址路径均经 `ClientIp.of`，采信转发地址整体委托容器 native 阀 | `B/common/ClientIp.java:22-24`；`backend/src/main/resources/application.yml:3-6`；`backend/src/main/resources/application-prod.yml:24-28`；`B/auth/AuthController.java:302`；`B/community/PostsFeedController.java:60`；`B/community/WaitlistController.java:88`；`B/guides/GuidesController.java:65`；`B/home/HomeController.java:42`；`B/home/PostsController.java:116`；`B/post/ArticleRateLimitGate.java:45`；`B/search/SearchController.java:74`；`B/spotengagement/AttractionEngagementController.java:146`；`B/spotranking/SpotRankingController.java:56`

### R3 限流桶表自净（防无界增长）
- ✅ R3 S3.1 WHEN 某键打满后静置超过窗口时长再触发一次任意检查 | `B/auth/SlidingWindowRateLimiter.java:77-94`；`BT/auth/SlidingWindowRateLimiterTest.java:28-39`
- ✅ R3 S3.1 THEN 桶表中该键不复存在（空队列连键一起删，桶数回落；观测不建陌生桶） | `B/auth/SlidingWindowRateLimiter.java:43-53,77-100`；`BT/auth/SlidingWindowRateLimiterTest.java:36-50`
- ✅ R3 S3.2 WHEN 以 60,000 个互异键各写一次 | `B/auth/SlidingWindowRateLimiter.java:25-34`；`BT/auth/SlidingWindowRateLimiterTest.java:54-68`
- ✅ R3 S3.2 THEN 桶表大小 ≤50,000，且按插入序逐出最早插入的键 | `B/auth/SlidingWindowRateLimiter.java:25-34,96-101`；`BT/auth/SlidingWindowRateLimiterTest.java:64-67`

### R4 JSON 请求体全局预算
- ✅ R4 S4.1 WHEN 匿名向 `/api/v1/auth/register` POST 66KB JSON body | `B/config/MaxBodyFilter.java:37-40,72-90`；`BT/config/MaxBodyFilterTest.java:32-42`
- ✅ R4 S4.1 THEN 413 `PAYLOAD_TOO_LARGE`，users 零新增、Argon2 未调用（挂安全链 `JwtAuthFilter` 之后，401/429 先于 413） | `B/config/SecurityConfig.java:133-137`；`B/config/MaxBodyFilter.java:80-93,95-140`；`BT/config/MaxBodyFilterTest.java:33-42`
- ✅ R4 S4.2 WHEN 不设 Content-Length、以分块传输发送 >64KB JSON | `B/config/MaxBodyFilter.java:95-140`；`BT/config/MaxBodyFilterTest.java:44-59`
- ✅ R4 S4.2 THEN 同样 413 `PAYLOAD_TOO_LARGE`，计数流越界那一读即中止 | `B/config/MaxBodyFilter.java:116-140`；`BT/config/MaxBodyFilterTest.java:45-59`
- ✅ R4 S4.3 WHEN 既有契约测试全部正常请求（JSON ≤64KB、multipart 上传、GET/DELETE 无体） | `B/config/MaxBodyFilter.java:60-78`；`BT/config/MaxBodyFilterTest.java:61-77`
- ✅ R4 S4.3 THEN 行为与状态码逐次不变；multipart 不受本闸 | `B/config/MaxBodyFilter.java:60-78`；`BT/config/MaxBodyFilterTest.java:62-77`；`BT/contract/OpenApiContractSnapshotTest.java`（35 处 413 申报纯增）

### R5 登录面三面预算
- ✅ R5 S5.1 WHEN 同一连接地址对 12 个不同 email 各尝试一次错误密码 | `B/auth/AuthService.java:110-121,134,140`；`B/config/RateLimitConfig.java:37-46`；`BT/auth/LoginBudgetTest.java:22-38`
- ✅ R5 S5.1 THEN 前 10 次 401 `INVALID_CREDENTIALS`，第 11/12 次 429 `RATE_LIMITED`（email 桶逐邮箱未触顶也拦） | `B/auth/AuthService.java:113-121,134,140`；`BT/auth/LoginBudgetTest.java:23-38`
- ✅ R5 S5.2 WHEN 某 IP 打满失败桶后换另一连接地址对同批 email 尝试 | `BT/auth/LoginBudgetTest.java:40-57`
- ✅ R5 S5.2 THEN 新地址得到完整预算（`ip:` 键规则）；全局桶 300/min 计全部尝试 | `B/auth/AuthService.java:110-121`；`B/config/RateLimitConfig.java:37-46`；`BT/auth/LoginBudgetTest.java:41-57`
- ✅ R5 S5.3 WHEN 全局桶阈值经属性覆盖为 2 后发起第 3 次登录尝试（任意凭据） | `BT/auth/LoginGlobalBudgetTest.java:29-42`
- ✅ R5 S5.3 THEN 429 `RATE_LIMITED`，`@MockitoSpyBean PasswordHasher` 实证未发生 Argon2 校验 | `B/auth/AuthService.java:110-115`；`BT/auth/LoginGlobalBudgetTest.java:30-42`

### R6 分页全局上界与溢出安全
- ✅ R6 S6.1 WHEN 任一共享分页读面请求 `page=10001` | `B/common/Paging.java:27,40-59`；`BT/common/PagingTest.java:56-72`；`BT/common/PagingCeilingTest.java:17-24`
- ✅ R6 S6.1 THEN 400 `VALIDATION_FAILED`（`field=page`），与既有 page 非法同码同形 | `B/common/Paging.java:40-59`；`BT/common/PagingCeilingTest.java:18-24`
- ✅ R6 S6.2 WHEN `page=2147483647`（旧行为 offset int 溢出） | `BT/common/PagingTest.java:56-72`；`BT/common/PagingCeilingTest.java:26-33`
- ✅ R6 S6.2 THEN 400 `VALIDATION_FAILED`（同 S6.1），`Window.offset()` long 化且零 SQL 执行 | `B/common/Paging.java:32-37,40-59`；`B/guides/GuidesService.java:210-216`（nameEn offset 轨同收）；`BT/common/PagingCeilingTest.java:27-33`
- ✅ R6 S6.3 WHEN `page=1..10000` 的既有全部测试请求 | `BT/common/PagingCeilingTest.java:35-40`
- ✅ R6 S6.3 THEN 结果逐次不变（上界本身仍 200 空 items） | `BT/common/PagingCeilingTest.java:36-40`

### R7 图片解码维度预算（解压炸弹护栏）
- ✅ R7 S7.1 WHEN 上传体积远小于 10MB 但 IHDR 声明 10001×10001 的 PNG | `BT/qa/ChatImageTest.java:330-341,343-352`
- ✅ R7 S7.1 THEN 413 `IMAGE_TOO_LARGE`，`ImageReader.getWidth/getHeight` 头部判定先于全量解码、零落库 | `B/qa/ChatImageService.java:38-39,130-145`；`BT/qa/ChatImageTest.java:331-341,344-352`
- ✅ R7 S7.2 WHEN 常规尺寸（≤40MP）jpeg/png | `BT/qa/ChatImageTest.java:143-217`
- ✅ R7 S7.2 THEN 走既有链路（字节/魔数/vision），状态码与形状不变 | `B/qa/ChatImageService.java:43-95,130-145`；`BT/qa/ChatImageTest.java:143-217`

### R8 日志脱敏扩展与栈纪律
- ✅ R8 S8.1 WHEN 对含 `password=`、`email=`、`accessToken=` 的文本执行脱敏 | `B/common/LogRedactor.java:15-23,27-34`；`BT/common/LogRedactorTest.java:33-45`
- ✅ R8 S8.1 THEN 七个新键与原有三键的值均被掩码（含 Bearer 令牌），不回退 | `B/common/LogRedactor.java:15-23`；`BT/common/LogRedactorTest.java:34-45`
- ✅ R8 S8.2 WHEN 触发 RankingCacheService 的 Redis 降级分支并捕获日志 | `B/home/RankingCacheService.java:58-81`；`BT/common/LogRedactorTest.java:47-77`
- ✅ R8 S8.2 THEN 七处改记事件键 + 异常类名或脱敏文本，日志不含任何 `\tat ` 栈行；响应面不变 | `B/home/RankingCacheService.java:61,68,80`；`B/home/BlockCache.java:82`；`B/home/HomeService.java:88`；`B/usermodule/NotificationService.java:46`；`B/guides/index/IndexConsumer.java:143,150-153`；`BT/common/LogRedactorTest.java:48-77`

> 复核 COUNT：条=42 ✅=42 ❌=0

---

## 路径缩写

`B=` `backend/src/main/java/com/myfirstproject/backend/`；
`BT=` `backend/src/test/java/com/myfirstproject/backend/`；
`F=` `frontend/src/`；`FT=` `frontend/tests/`。
其余（`docs/`、`scripts/`、`openspec/`、`harness/`、`backend/src/main/resources/`、`backend/pom.xml`、
`frontend/` 根文件）一律写全仓库相对路径。

## 复核方法（下次照此可复现）

1. 逐能力机械计数 spec 现文件条目，作为该节条数下限：`- **WHEN**`/`- **THEN**` 行、`- **Sx.y**` 散文条目，
   以及矩阵式条目（`guides` R6 校验矩阵按表行、R8 按 bullet、R5 列表端点按 bullet）。本轮 13 能力合计
   868（714 + 134 + 20），与各节实际枚举行数逐节相等（`todo` 另含 10 条 `AND` 补充行，不计入条数）。
2. 每条锚点用 Read/Grep **打开文件复验**语义；只允许更新行号，不允许沿用上一版行号。
3. 收尾对清单 §1–§13 每一处反引号锚点跑机械校验（抽出 `` `path:start-end[,NN]` `` → 展开 `B/BT/F/FT` 前缀 →
   断言文件存在且 `end ≤ wc -l`）：2026-12-30 随 harden-backend-for-public-launch 合入后复测
   **2387 处锚点 / 4124 个行号区间**，0 缺文件、0 越界（口径见文首「取证口径」）。
4. 跑 `sh scripts/check.sh` 记录统一门数值；❌ 条目必须同时给「矛盾点」与「建议修法」。
5. 修完一条 ❌ 后除翻标记外还必须做两件机械事：按本次代码 diff 的 hunk 平移受影响文件的**所有**锚点行号
   （本轮 4 个被改文件共平移 36 处锚点组），再复跑第 3 步确认 0 越界——只翻 ✅ 不移行号，下一次复核就会
   指着错行。

## 与上一版（2026-12-27 · 666 条）的差异与锚点勘误

- 条数 666 → 801 全部来自 spec 增长（`users` +22、`search` +42、`articles` R9 +18、`qa` +14、`guides` +39），
  计数口径未变（1 条 = 1 个 `**WHEN**` 或 `**THEN**` 行；散文式 1 个 `Sx.y` = 1 条）。
- 契约快照数值随端点增长更新：`64 paths / 87 ops` → `80 paths / 107 ops`；`201×15、204×15` → `201×16、204×19`
  （本轮由 `backend/src/test/resources/openapi/contract.snapshot.json` 机械实测）。
- 锚点总量：旧版（HEAD 提交）993 处 / 1281 个行号区间 → 本版清单 1772 处 / 2192 个区间（**宽口径**：含 `` `:NN` ``
  短形式与节内注记）。用本轮这把**窄口径**尺（只计带路径前缀的反引号锚点）复测同一批内容：旧版切片
  **975 处 / 1271 个区间**，本版闭环后 **1734 处 / 2146 个区间**——两组数只差统计范围，不改任何条数与判定。
  用同一把机械尺量旧版，
  今天已失效 **15 处**，本版全部改掉：
  - **14 处前缀错**：旧版把资源文件写成 `B/resources/application.yml:53-61` 这类形式，而 `B/` 展开到 java 包根，
    这些路径不存在 ⇒ 本版一律写全 `backend/src/main/resources/...`（`application.yml`、`V3/V8/V13/V14/V23` 迁移、
    `V6/V24` 种子、`application-test.yml`）。
  - **1 处越界**：`F/lib/engagement.ts:251-285`（该文件现 283 行）⇒ 本版 `251-283`。
- 另有 8 处行号位移（同一行、同一 `Sx.y`，只动行号）：
  - `scripts/check.sh:23-40` → `scripts/check.sh:45-61`（第 3 节「进行中 change 结构合规」闸门）
  - `openspec/changes/templates/proposal.md:20-23` → `openspec/changes/templates/proposal.md:22-24`
  - `B/config/SecurityConfig.java:141-145` / `140-145` → `145-149` / `144-149`
  - `B/config/SecurityConfig.java:111-127` / `119-127`（CORS 段） → `118-131` / `125-130`
  - `F/app/profile/page.tsx:6-8` → `10-16`、`F/components/ProfileForm.tsx:43-53` → `53-65`（auth R10 S10.3）
- 本轮草稿自己写坏、被机械校验当场抓回的 2 处（旧版无此错）：
  - `B/embed/EmbeddingClient.java:46-48` → `B/embed/OpenAiEmbeddingClient.java:46-48`（前者是 23 行接口，
    「model + base-url」判据在实现类）
  - `B/guides/index/IndexPipelineRealtimeTest.java:61` → `BT/guides/index/IndexPipelineRealtimeTest.java:61`
    （测试类前缀写成主源码）
- 格式：§7 `guides` 节旧版锚点为裸文本 `;` 分隔，本版与其余 11 节统一为反引号 + `；`，并展开 `,:NNN` 续行写法；
  上述 2 处草稿错锚点正是在这次统一时才暴露。
- 旧版 5 条 ❌ 已全部闭环（见文首复验表）；本版新查出 4 条 ❌（见文首表），均为「实现与 spec 文本互相矛盾」
  或「spec 自相矛盾」，不是端点/页面缺失。
- **同日闭环（`close-audit-gaps-2026-12-29`）**：上述 4 条已全部翻 ✅（`❌` 归零），两条改代码
  （`B/qa/AssistService.java:78` 键形、`B/guides/index/IndexConsumer.java:148-151` 死信消息带 traceId）、
  两条改规格（`openspec/specs/search/spec.md:46-47` 算例、`openspec/specs/users/spec.md:83` 文案键分派）。
  代码改动使 **36 处**锚点组的行号整体位移（`AssistService.java` 21、`IndexConsumer.java` 5、
  `AssistContractTest.java` 3、`IndexPipelineTest.java` 7），已按 `git diff -U0` 的 hunk 机械平移后复跑
  第 3 步校验 ⇒ 0 缺文件、0 越界；条数口径未变（仍 801 条 / 清单 811 行）。
- 平移这一步本轮自己踩了一次坑，如实登记：第一遍脚本把阈值映射写反（自称"平移 52 组"、实际几乎没动），
  第二遍按 hunk 重跑才真正位移 36 组，同时本轮新写的 ✅ 行里有 3 处现行号被二次平移（`IndexConsumer.java`
  `143-159`/`150-153`、`IndexPipelineTest.java` `415-441`）⇒ 由越界检查（441 > 437 行）当场抓回并改回。
  ⇒ 机械校验的价值恰恰在"自称已改"之后：改完必须复跑同一把尺，且**新写行的现行号要在平移之后校验**。
- **后续代码改动引起的锚点位移（`add-summary-and-inline-writing-hints`，2026-12-30）**：该 change 改动了
  9 个被本文档引用的文件（`B/qa/AssistController.java` +3、`B/qa/AssistService.java` +39、
  `BT/qa/AssistContractTest.java`、`BT/contract/ResponseShapeWhitelistTest.java`、
  `F/components/ArticleForm.tsx` +63、`F/lib/ai-assist.ts` +11、`F/lib/assist-form.ts` +118、
  `F/lib/copy/en.ts` +12、`FT/assist-form.test.ts` +11）。按 `9076c58^` 与 HEAD 的两版文件逐行对齐
  （`difflib` 映射，不是按 hunk 手算）平移 **48 处**锚点（落在清单 §4 `articles` 节为主，另有 §5 与
  文首复验表、本节各引用到的同文件锚点），文档实际改动 **21 行**，逐处核对**平移前后所指行的内容逐字相同**
  且**无一例前移**；仅 1 处端点内容不等 ⇒ 手工判定：`F/components/ArticleForm.tsx:44-47` 旧面是
  "两行注释 + `assistBusy` + `suggestion` 两只 state"，新面对应 `51-55` 的"四行注释 + 合成后的 `panel`
  一只 state"，语义落点仍是同一处建议槽声明，但跨度变了 ⇒ 记为 `51-55`，不冒充机械平移的产物。
  复跑第 3 步机械校验：清单 §1–§12 内 **0 缺文件、0 越界**；全文档另有 4 处不合规锚点
  （`B/resources/application.yml:53-61`、`B/guides/index/IndexPipelineRealtimeTest.java:61`、
  `B/embed/EmbeddingClient.java:46-48`、`F/lib/engagement.ts:251-285`）**全部落在本节文字内**，
  是上文举例引用的"旧版写坏的锚点"本身，不是清单锚点。
  顺带发现的既有文档缺陷（登记待下一轮）：① 节末 `> 复核 COUNT` 与节表头不一致的有 **4** 处
  （§4 `✅=101 ❌=1`、§7 `✅=102 ❌=1`、§11 `✅=21 ❌=1`、§12 `✅=41 ❌=1`），而这四节的表头与正文在
  `close-audit-gaps-2026-12-29` 翻绿后都已无 ❌ —— 那次闭环只翻了正文标记、没改这四行 COUNT；本次只改了
  自己必须动的那一行（§4，理由见下条），其余三行不在本 change 触碰的行上，按最小改动只登记；
  ② §8 有一处 `FT/home.test.ts:68-80,107-` 以**悬空尾横线**结尾，机械尺解析不出末行号（尺子按"形状良好"
  整体不匹配它，因此不会被悄悄改坏，但也得人工修）。
- **合入后补写 §4（同一 change，2026-12-30）**：deltas 已合入 `openspec/specs/articles/spec.md`（351 → **387** 行），
  审计补登 **10 条** ⇒ §4 102 → **112**、全文 801 → **811**、清单 811 → **821** 行；§4 节末 `> 复核 COUNT`
  同时改为 `条=112 ✅=112 ❌=0`（既随合入扩条，也顺带纠正上面 ① 里本 change 必须触碰的那一行）。
  R9 的摘要面**不另起场景行**——四条腿分别挂在 S9.2/S9.3/S9.4/S9.5 既有四行上（形状 / 值域 / 超限 / 审核），
  新增行只有 S9.10（2 行）与 R10 的 S10.1–S10.4（8 行）。R10 全部沿用「无 DOM 单测」括注：取证落在
  `F/lib/writing-hints.ts` 全文（运行时零依赖）、`F/lib/assist-form.ts` 的 R10 段与
  `FT/writing-hints.test.ts`、`FT/assist-toggle.test.ts`；组件面只能以源码断言与纯函数接线取证
  （`F/components/ArticleForm.tsx:51-55`／`152-156`／`194-196`／`212-223`／`253-260`）。
- 补写时顺带收紧 **4 处旧锚点跨度**（不是行号位移，是旧写法本就指偏）：S9.2 THEN 的
  `BT/qa/AssistContractTest.java:533-566` → `533-562`（旧终点越进下一节的注释）、
  `BT/contract/ResponseShapeWhitelistTest.java:828-873` → `866-917`（旧区间把 facts 采集面的 S13.7 用例整段圈进来，
  摘要键集钉 `906-913` 原本还在区间外）、S9.7 THEN 的 `BT/qa/AssistContractTest.java:458-483` → `458-478`
  （旧终点落在 `names(...)` 助手上）；另有 spec 侧 1 处随 R9 块整块替换下移一行：
  `openspec/specs/articles/spec.md:312` → `:313`（两处引用同步）。
- 本清单**漏了一个能力**：`quality-gates`（**8** 条，2026-12-29 由 `add-jacoco-coverage-gate` 新建并合入）
  从未入册 ⇒ `openspec/specs/` 的全量机械计数实为 **819** 条而非 811。文首「统计」处已加口径限定，
  补 §13 需先为非产品能力定取证口径（断言对象是 `scripts/check.sh` 与 `pom.xml`），另开 change 做。
- **合入 `harden-backend-for-public-launch`（2026-12-30，本轮）**：该 change 改了 31 个被本文档引用的
  `B/`／`BT/` 文件（含新增 `MaxBodyFilter`/`ProdConfigGuard` 与 8 个新测试类）。以 `6aaa917`（propose 前）
  与 HEAD 两版逐文件 `difflib.SequenceMatcher(autojunk=False)` 建行映射，把清单 §1–§12 内落在改动文件上的
  **284 处锚点机械平移 184 处**（0 处首行语义漂移，逐处比对平移前后首行文本逐字相同），历史勘误段文字
  刻意不动以免破坏其例证语义。合入 6 份 delta 与新建 `security-hardening` R1/R4–R8 后，清单由 §1–§12
  **811 条**扩至 §1–§13 **860 条**（bff +2、articles +6、community +2、guides +1、search +4、§13 +34；
  §9 仅改口径不扩条），顺带纠正本轮触碰到的 §7/§12 两行遗留 COUNT（`✅=102 ❌=1` → `✅=104 ❌=0`、
  `✅=41 ❌=1` → `✅=46 ❌=0`）；§11 users 的同类旧 COUNT 不在本轮触碰行上，仍按最小改动登记不修。
  §13 当时仅合入 R1/R4–R8，明确排除未实现的 R2/R3（tasks 1.2 暂缓）。
  同日用户「继续」后恢复 1.2，按 `difflib` 行映射再平移 **100 处**锚点（0 语义漂移），
  合入 R2/R3 并扩 §13 34 → **42 条**，清单 860 → **868 条**，同时更新 `articles` R8 与
  `error-codes.md` 的 clientIp 收口措辞；`quality-gates` 仍留另案。
  复跑机械尺：**2387 处锚点 / 4124 个行号区间 ⇒ 0 缺文件、0 越界**，与文首「取证口径」一致。

# Proposal: harden-backend-for-public-launch

## Why（为什么现在做）

2026-12-29 对 `backend/` 做了上线前全量只读安全体检，结论：越权与 SQL 注入两条面底子扎实（未发现可提交 IDOR、未发现可注入点），
但**公网形态下存在 4 条高危 + 10 条中危 + 8 条低危**。高危四条的共同根因是：
「不安全默认值可以原样在生产启动，且没有任何启动守卫」+「护栏建立在可伪造的输入上」。
用户指令：按高→中→低逐条修复。证据（体检时逐行核实，行号以当日文件为准）：

**高危**
- H-1 密钥默认值可带病上线：`application.yml:69/103/104/16` 四个 `${ENV:默认值}`（jwt-secret/cursor-secret/pv-salt/DB 口令），
  `JwtService.java:55-57` 只判长度 ≥32 字节——默认串本身 47 字节，判据打不中默认值；全 main 无 `@Profile`/启动守卫。
  忘配 `JWT_SECRET` ⇒ 签名密钥是 Git 里的公开文本 ⇒ 任何人可离线自签任意用户 token，整站接管。
- H-2 限流键直信 `X-Forwarded-For` 首段：同一份 `clientIp()` 复制 9 处（`search/SearchController.java:73`、
  `guides/GuidesController.java:64`、`home/HomeController.java:41`、`home/PostsController.java:115`、
  `post/ArticleRateLimitGate.java:44`、`spotranking/SpotRankingController.java:55`、
  `spotengagement/AttractionEngagementController.java:145`、`community/WaitlistController.java:87`、
  `community/PostsFeedController.java:59`）；`auth/SlidingWindowRateLimiter.java:24` 桶表只增不删（空队列不删 key）。
  每请求换一个假 XFF ⇒ 全部匿名桶失效 + Map 无界增长至 OOM。specs/articles R8 还把 `ip:<X-Forwarded-For 首段>`
  写成了契约（spec.md:275、S8.6@303）——契约本身在固化这个信任漏洞。
- H-3 JSON 请求体无总闸：`qa/AskController.java:39`、`qa/AssistController.java:40`、`qa/ChatController.java:88`
  `readAllBytes()`，`auth/AuthController.java:82,94,172,206` `@RequestBody String`——其中 register/login/verify 全在匿名清单
  （`SecurityConfig.java:50-54`）；`application.yml` 仅 multipart 有 11/12MB 上限（:27-30），JSON 面为零。
  同仓另有自觉闸 64KB/8KB 判例（`todo/TodoController.java:32`、`config/AdminGateInterceptor.java:26`、
  `home/HomeAdminController.java:20`）⇒ 这是漏配不是取舍。匿名 POST 数百 MB JSON 即可打 OOM。
- H-4 登录只有 email 维度桶：`auth/AuthService.java:104,116,121` 键仅 email（5 次失败/15min）；对一万邮箱各试 3 个弱口令
  一个桶都填不满，且每次尝试都真跑 Argon2id（CPU 成本被外部免费调用）。

**中危**
- M-1 无 SMTP 时验证邮件的活票连邮箱进日志：`mail/LogMailSender.java:20` 打 `to`+`body`（body 含 `?token=<明文票>`，
  `auth/EmailVerificationService.java:108-109`）；`application.yml` 无 `spring.mail` 配置 ⇒ 生产忘配 SMTP 时这是默认通道。
- M-2 springdoc 默认开且匿名放行：`application.yml:55/58` 默认 true + `config/SecurityConfig.java:61-62` 匿名清单；
  注释自写"生产必须 false"——又是一处"别忘了设"。
- M-3 生产带 `ddl-auto: update`（`application.yml:44`）与 `db/seed` 种子（`:35` locations，注释自认"仅 main profile"）。
  已核实种子**无** users/passwordHash 行（无默认口令后门），但 34 条假景点/12 条假帖会进生产库。
- M-4 传输面：DB 默认串 `useSSL=false&allowPublicKeyRetrieval=true`（`:14`）；Redis 无 password/ssl（`:19-24`）。
- M-5 `common/Paging.java:33-35` offset int 乘法可溢出、`:46-54` page 无上界；消费方之一拼进 SQL
  （`guides/GuidesService.java:203-204`，值已 parse 为 int，非注入，但负 OFFSET ⇒ 500 / 大 page ⇒ 逐行丢弃）。
- M-6 `qa/ChatImageService.java:48` 10MB 按压缩字节计，`:54` `ImageIO.read` 全量解码——解压炸弹（小文件巨维度）。
- M-7 `post/PostService.java:101` coverImage 只有长度闸；同仓 avatar/coverUrl/sourceUrl 全钉 `https://`
  （`usermodule/UserProfileService.java:82`、`guides/ContentFields.java:127` 等），唯它漏网 ⇒ `javascript:`/`data:` 可落库回显。
- M-8 `common/LogRedactor.java:8-13` 脱敏键表不含 password/email/token/Authorization，且全仓仅 1 个调用点；
  7 处把 Throwable 直交 slf4j 打整栈（`home/RankingCacheService.java:60,67,79`、`home/BlockCache.java:80`、
  `home/HomeService.java:87`、`usermodule/NotificationService.java:45`、`guides/index/IndexConsumer.java:64,140`）。
- M-9 搜索匿名腿每请求一次外呼 embedding + 两轮全库线性扫（`search/SearchService.java:142-160`、
  `qa/RagSearchService.java:104-113`），唯一护栏 10/分且键可伪造——**由 H-2 修复顺带治好**，本件不再动搜索内部。
- M-10 注册是邮箱存在性 oracle（`auth/AuthService.java:281-284` 409 EMAIL_TAKEN）——收口需改公开契约与发信流程，
  属产品决策，**列入开放问题**（login 侧已做对：`:286-289` 同码同文案 + `:115` 等量 Argon2）。

**低危**
- L-1 `REQUIRE_BFF_CLIENT` 默认 false（`application.yml:67`）——prod 打开（先验证 BFF 确发 `x-bff-client` 头）。
- L-2 `qa/ChatImageService.java:71` TTL 用 JVM 默认时区的 `LocalDateTime.now()`，而库/会话时区钉 UTC。
- L-3 `post/PostService.java:231,252,270` 长度按 UTF-16 `length()`，全仓其余按码点计数。
- L-4 admin 景点详情出口无精确键集测试（`contract/ResponseShapeWhitelistTest.java` 缺该端点 KEYS）。
- L-5 `community/CommentService.java:93-99` 回复列表不校验父评论存在（articles 侧 404，口径不齐）。
- L-6 `search/SearchService.java:121-130` 投影不过滤 status，下架内容在 outbox DELETE 窗口内仍可被搜到。
- L-7 `common/BodyFields.java:19` 未显式钉 Jackson `StreamReadConstraints`。
- L-8 refresh 双发竞态/烧票事务灰带（`auth/AuthService.java:139-141` 等代码自述，fail-closed）——**非目标**，见下。

## What Changes（改什么）

按严重度分三组，全部 TDD（先失败测试后实现）：

1. **高危（§1）**
   - 新增 `prod` profile（`application-prod.yml`）：密钥/DB 口令/Redis 口令**无兜底默认**（缺 env 即启动失败）、
     DB TLS、`ddl-auto: none`、locations 去 seed、`forward-headers-strategy: native` + `TRUSTED_PROXIES` 注入点；
     新增启动守卫 `ProdConfigGuard` 对清单逐项 fail-fast——判据是**默认强制**而非绑定 profile：
     仅当显式配置 `app.insecure-allowed=true` 才跳过（test yml 钉 true，本地开发经启动参数/harness 登记 opt-out）。
     这样"部署忘设 `SPRING_PROFILES_ACTIVE=prod`"不会让守卫整体落空（该风险写在这里就是为了让它不存在）。
   - 新增 `common/ClientIp`：一律 `getRemoteAddr()`，删除 9 处 XFF 自解析；`SlidingWindowRateLimiter`
     空队列删 key + 桶数上限（LinkedHashMap 50k 逐出最旧）。
   - 新增全局 JSON 请求体闸 filter：64KB（Content-Length 快速路 + 流式计数补 chunked 缺口），超限 413
     `PAYLOAD_TOO_LARGE`（复用既有码）；multipart 容器闸不变。
   - 登录三面预算：email 桶（既有）+ IP 失败桶 10/15min + 全局 300/min，判定先于 Argon2，超限 429 `RATE_LIMITED`。
2. **中危（§2）**：springdoc 基线默认 false（test/dev 显式开）；prod 缺 SMTP 拒启动（LogMailSender 禁入 prod）；
   Paging page ≤ 10000 + offset long 计算（越界 400 `VALIDATION_FAILED`，与 S7.3 同码）；图片解码维度预算
   （边 ≤10000、总像素 ≤40M ⇒ 413 `IMAGE_TOO_LARGE`）；articles `coverImage` 与 admin `coverUrl` 钉 `https://`；
   LogRedactor 扩键 + 7 处整栈日志改「事件 + 异常类名（redacted）」。
3. **低危（§3）**：L-1 prod `REQUIRE_BFF_CLIENT=true`（验证 BFF 发头后）；L-2 TTL 走 UTC；L-3 长度改码点计数；
   L-4 补 admin 景点详情键集测试；L-5 父评论不存在 ⇒ 404 `COMMENT_NOT_FOUND`（与 articles 对齐）；
   L-6 搜索结果过滤非公开状态；L-7 `StreamReadConstraints` 显式钉死。
4. **收尾（§4）**：`openspec/specs/error-codes.md` 两行口径同步（`RATE_LIMITED` 键维度、`PAYLOAD_TOO_LARGE`
   chunked 缺口关闭）+ OpenAPI 申报与契约快照同步 + `check.sh` 全绿 + 审计文档逐能力更新（含新能力节）。

## 非目标（明确不做什么）

- **M-10 注册 oracle**：改公开契约（409 → 同形响应 + 静默发信），属产品决策，本件不做，开放问题待裁决。
- **L-8 refresh 竞态/烧票事务灰带**：代码自述、方向 fail-closed；真正的修法要重排认证事务，风险大于收益，另案。
- 限流桶跨实例化（Redis 桶）：已登记灰带，需先定 Redis 故障语义，另案。
- 不引入 Spring Security 密码/会话体系重构、不升级依赖版本、不动 `frontend/`。

## 影响面

- 受影响 specs/capability：**新增 capability `security-hardening`**（R1–R8：prod 启动守卫 / 客户端 IP 口径 /
  桶表自净 / 请求体总闸 / 登录三面预算 / 分页全局上界 / 图片解码预算 / 日志脱敏）；
  **articles**（MODIFIED R8 桶键 + ADDED R11 coverImage scheme 与码点长度）；**auth**（不动，登录桶归 security-hardening R5）；
  **qa**（MODIFIED R5：维度预算 + TTL UTC）；**community**（MODIFIED R7：父评论 404）；**search**（ADDED R9：结果排除非公开）；
  **guides**（MODIFIED R6：coverUrl scheme）；**bff-credentials**（MODIFIED x-bff-client 开关：prod 默认开）。
- 受影响代码/系统：`application.yml` + 新 `application-prod.yml`、`config/`（filter、guard）、`common/`（ClientIp、Paging、
  LogRedactor、BodyFields）、`auth/`（JwtService、AuthService、SlidingWindowRateLimiter、RateLimitConfig、AuthController 面）、
  9 个含 `clientIp()` 的控制器、`qa/ChatImageService`、`post/PostService`、`community/CommentService`、`search/SearchService`、
  7 处日志点、`guides/AdminContentService`（coverUrl 校验）。零迁移、零新表、零新错误码（全部复用 RATE_LIMITED /
  PAYLOAD_TOO_LARGE / VALIDATION_FAILED / IMAGE_TOO_LARGE / IMAGE_NOT_FOUND 同码口径）。
- 数据库：无 schema 变更。行为差异：page>10000 由可用变 400；>40MP 图片由可传变 413；`javascript:` coverImage 由可存变 400
  ——均为收紧面，需在实录登记。
- 风险与回滚：守卫默认强制（豁免须显式写 `app.insecure-allowed=true`），部署忘设 profile 也不会静默失去守卫；
  代价是**现有"裸启动"路径会拒绝启动**（本地开发/任何未 opt-out 的旧启动脚本）——harness/env.md 与 README 须同步
  登记本地 opt-out 方式，这属于本件故意制造的破坏性变更。回滚 = revert 本 change 提交，无数据迁回成本。
  次风险：全局 body 闸误伤合法大正文（文章正文 8000 码点 ≈ 24KB UTF-8，64KB 裕量 ×2.6，实测过 check.sh 才算数）。

# Tasks: harden-backend-for-public-launch

> 每任务=TDD：先写失败测试（RED，记红值）→ 实现（GREEN，记绿值）→ 该腿定向绿后才勾。
> 全部定向绿后跑统一门 `sh scripts/check.sh`（唯一"绿"的标准）。行号以开工当日为准，漂移先修文档再动手。

## §0 前置取证（不改代码）

- [x] 0.1 现状盘点：`grep -rn -i "x-forwarded-for" backend/src`（main 应 9 处、test 侧列出依赖该头的用例清单）；
  `grep -rn "coverImage\|coverUrl" backend/src/test backend/src/main/resources/db/seed | grep -v https://`
  （预判空；有违例先登记再定测试数据改法）；`grep -rn "x-bff-client" frontend/`（证实 BFF 转发带头，L-1 前置）；
  `grep -rn "\.offset()" backend/src/main --include=*.java`（Paging.offset 调用点全清单，long 化波及面）。
  实录（2026-12-30）：①XFF **main 侧 10 处**（体检记 9 漏了 `auth/AuthController.java:296-304` 注册桶自用实现），
  test 侧依赖该头分桶的 5 个文件 7 行：`CommentRateLimitTest`/`EngagementRateLimitTest`/`ArticleRateLimitTest`/
  `SearchRateLimitTest`/`TodoGuardTest`——1.2 一并改 remoteAddr。②BFF **确发** `x-bff-client` 头
  （`frontend/src/server/bff.ts`、`lib/api.ts`、`lib/chat.ts`、`lib/community.ts` 等）⇒ 3.1 可做。
  ③coverImage/coverUrl 现值扫描：命中行全是**键名清单**；真实值侧（`GuidesQueryTest:26-28`、
  `SpotRankingTest:41-43` 等直插 jdbc 的 `https://cdn.test/…` 或 null）全合规且绕过写侧校验不受影响——2.4 无测试数据要改。
  ④`Paging.Window.offset()` 是 int 记录访问器，调用点 9 处（FavoriteService:78、PostsFeedService:145,168、
  AttractionEngagementService:142,167、DirectMessageService:88,110、NotificationService:70）；
  `GuidesService` nameEn 轨另有一套自算 offset（:252 起"与 common Paging.of"注释），2.2 同轮收上界。
  ⑤**拓扑发现**：`AuthController:296` 灰带注释文档化"生产 BFF 与后端同机、BFF 转发 XFF"⇒ 单纯退回
  getRemoteAddr 会匿名塌桶。方案改基线 `forward-headers-strategy: native`（ valve 仅采信受信对端的 XFF，
  默认回环+RFC1918，同机 BFF 不塌桶、公网伪造无效），design D2 与 security-hardening R2 已按此改写。
- [x] 0.2 `harness/env.md` 环境事实核对（版本/端口/启动命令）；发现漂移先修文档（规则 4）。
  实录（2026-12-30）：本机事实（Node v26.15.1/JDK25/MySQL 8.4.9/Redis 8.12.2、端口 8090/3000、
  测试依赖 MySQL+Redis 手起、max_connections≥400）与现状一致，无版本漂移。**两处文档将在本件落地后过期**，
  按规则 4 归 4.2 同轮换版而非现在改（避免文档描述未实现的行为）：①:26 "`SPRINGDOC_ENABLED` 默认 true"
  （2.1 后为默认 false）；②:26 "全部有本地默认值，可不设"（1.1 后裸启动被守卫拒）。

## §1 高危（H-1 → H-4）

- [x] 1.1 启动守卫 + prod 形态（H-1，收 M-1/M-2/M-3/M-4 的启动期半截）
  - RED：`ProdConfigGuardTest`（ApplicationContextRunner：违例组合逐项拒启、多违例一次列全、
    `app.insecure-allowed=true` 放行）+ `application-prod.yml` 关键键无兜底默认断言。定向：
    `cd backend && mvn -q test -Dtest=ProdConfigGuardTest`
  - GREEN：`config/ProdConfigGuard`（判据=默认强制+显式豁免，见 design D1 清单①–⑦）、
    `application-prod.yml`（DB/Redis 无默认、ddl none、locations 去 seed、forward-headers native+TRUSTED_PROXIES、
    require-bff-client true）、`application-test.yml` 钉 `app.insecure-allowed: true`。
  - 实录（2026-12-30）：RED 两跳才见真红——①首跑编译期 `找不到符号 ProdConfigGuard`（2 处引用）；②实现后
    第二跑 16 例仍 11 红，但**红因不是守卫漏判**：`ApplicationContextRunner` 把"启动失败"的上下文也照样交给
    消费者，消费者不碰它就是假绿（一次性探针实测 `started=true` 且 `run()` 正常返回）。夹具改成"先
    `ctx.getBeanNamesForType` 摸一把替身、再记 started"，同时把 SAFE+overrides 按键去重（不去重时"覆盖"看着生效）。
    GREEN：`mvn -B test -Dtest=ProdConfigGuardTest -Djacoco.skip=true` ⇒ **Tests run: 16, Failures: 0, Errors: 0**。
    交付物：`config/ProdConfigGuard`（@Component+@PostConstruct，只读 Environment，违例一次列全，
    已知默认串表只住这一处）、`application-prod.yml`（新增）、`application-test.yml`（+`app.insecure-allowed: true`）。
    三条登记：①定向跑必须带 `-Djacoco.skip=true`（pom 把 `jacoco-check` 绑 `test` 阶段，单类必然跌破地板）——
    这不是跳过门禁，统一门 4.3 全量跑；②prod 发信走 Boot 标准环境变量 `SPRING_MAIL_HOST`（基线 yml 本就无
    `spring.mail.*`，prod yml 不新增键），清单④据此可满足；③prod yml 不设 springdoc 键——默认转关在 2.1（D5），
    本件不重复设；`forward-headers-strategy` 同理只进基线（1.2），prod yml 仅给 `TRUSTED_PROXIES` 覆盖旋钮。
    守卫进主上下文后的全量复跑：`mvn -B test` ⇒ **Tests run: 669, Failures: 0, Errors: 0, Skipped: 6** +
    `All coverage checks have been met`（豁免面覆盖到位：全仓只有 `support/AbstractIntegrationTest` 一处
    `@SpringBootTest`，其余集成测试都继承它 ⇒ 一个 profile 就够）。
- [x] 1.2 客户端 IP 口径 + 桶表自净（H-2，M-9 根因）
  - RED：`ClientIpTest`（三种转发头均不改键）；`SlidingWindowRateLimiterTest`（窗过后空队连键删、
    观测陌生键不建桶、60k 异键桶数 ≤50k）——`git stash pop` 恢复后因包私有访问器 `bucketCount`/`tracks`
    尚未落地先编译红；`SlidingWindowRateLimiterTest` 3 例 + `ClientIpTest` 3 例。
  - GREEN：`common/ClientIp.of`（唯一取址单源 = `getRemoteAddr()`）；10 处控制器/闸方法体改委托
    （`AuthController`/`PostsFeedController`/`WaitlistController`/`GuidesController`/`HomeController`/
    `PostsController`/`ArticleRateLimitGate`/`SearchController`/`AttractionEngagementController`/
    `SpotRankingController`，stash 实际已含第 10 处）；`application.yml` 基线钉
    `server.forward-headers-strategy: native`（RemoteIpValve 仅在受信网段改写 remoteAddr，
    prod 可用 `TRUSTED_PROXIES` 覆盖）；三处旧 XFF 注释改写；`SlidingWindowRateLimiter` 改
    `LinkedHashMap + removeEldestEntry(50_000) + 空队删键`，`checkLimit` 不再 `computeIfAbsent`。
    定向 6/6 绿；`grep -rni x-forwarded-for backend/src/main` ⇒ **ZERO HITS**。
  - 实录（2026-12-30）：先用 `git stash push -u` 暂存半成品并按用户「1.2 先忽略，进行下一步」暂缓；
    同日用户「继续」后 `git stash pop` 恢复并补完余项（实现、配置、注释、spec 合入）。
    集成测试基座走 RANDOM_PORT 真 HTTP（不能设 socket remoteAddr），而 native 阀使回环对端
    转发头仍被采信，故原 5 个 XFF 分桶用例无需改写（是容器在判，不是业务代码在判）——
    全量 `mvn -B test` **699 / F0 / E0 / skip6** + 覆盖率门过实证零回归。
    `security-hardening` R2/R3 已合入 `openspec/specs/security-hardening/spec.md`，
    `articles` R8/S8.6、`specs/README.md`、`error-codes.md` 与审计 §13/头部统计同步（868 条）。
- [x] 1.3 全局 JSON 请求体闸（H-3）
  - RED：RANDOM_PORT 真实 HTTP（chunked 无法用 MockMvc 造）——register 66KB JSON ⇒ 413 `PAYLOAD_TOO_LARGE`
    且零落库；chunked（无 CL）同 413；正常小 body 与 multipart 上传不受影响（回归用例同文件）。
  - GREEN：`config/MaxBodyFilter`（65,536B，Content-Length 快速路 + 流式计数；封套与 GlobalExceptionHandler 同形）。
  - 实录（2026-12-30）：RED 实测 **Tests run: 3 / Failures: 2**——两发超限体都进到了控制器，被字段白名单
    挡成 `400 UNKNOWN_FIELD`（Field 'pad' is not accepted），证明闸前确实零防线；multipart 回归那条先绿。
    GREEN（首版）：`config/MaxBodyFilter`（原设 order -149 紧随 CredentialPolicyFilter -150；作用域
    `/api/v1/**` + 写方法 + `application/json*`，multipart 放行）+ SecurityConfig 注册 ⇒
    `mvn -B test -Dtest=MaxBodyFilterTest -Djacoco.skip=true` **Tests run: 3 / Failures: 0 / Errors: 0**。
    超限异常走 `ApiException(413, PAYLOAD_TOO_LARGE)` 由 GlobalExceptionHandler 出标准封套，过滤器兜底直写同形；
    溢出在计数流越界那一读即中止，不把整包读进内存。
    **全量暴露的契约冲突与修正**：首版按 design D3 初稿注册为独立 filter（order -149，先于安全链），
    全量 `mvn -B test` ⇒ **672 例 1 红**：`TodoPatchTest.rateLimitOutranksEverything` 期望 429 实得 413——
    `openspec/specs/todo/spec.md:144` 与 `openspec/specs/spots/spec.md:103` 已归档判定序钉死 `429 → 413`。
    改挂安全链内 `JwtAuthFilter` 之后（design D3 已按实测改写）：401/429 仍先于 413，413 仍先于控制器/
    JSON 解析/Argon2（S4.1 零落库）；复跑全量 **Tests run: 672, Failures: 0, Errors: 0, Skipped: 6** +
    `All coverage checks have been met`。
- [x] 1.4 登录三面预算（H-4）
  - RED：同 IP×12 错邮箱序列 ⇒ 10×401 + 2×429 `RATE_LIMITED`(+Retry-After)；换 IP 预算独立；
    全局桶属性覆盖=2 时第 3 次尝试 429 且未进 Argon2（断言手段实录说明）。
  - GREEN：`RateLimitConfig` 两新桶（yml 阈值键 `login-ip-fail-per-15min: 10`、`login-attempts-per-min: 300`）；
    `AuthService.login` 判定序=全局→IP→(Argon2+email 桶)，IP 桶仅失败计数。
  - 实录（2026-12-30）：RED 实测 **Tests run: 3 / Failures: 3**——第 11 发喷洒与全局覆盖第 3 发都落到
    `401 INVALID_CREDENTIALS`（无新桶），证明三面预算缺位。首版 `@SpyBean` 在 Boot 4 / Spring 7 已移除，
    改用 `org.springframework.test.context.bean.override.mockito.MockitoSpyBean`（实测确认）。
    GREEN：`RateLimitConfig` + `loginIpFailLimiter`/`loginAttemptsLimiter`；`AuthService.login` 增加
    `clientIp` 形参，判定序=全局 `tryAcquire("login:attempts")`（计全部）→ IP `checkLimit("ip:"+ip)`
    （只计失败，两处 401 分支各 `record`）→ email 桶 → Argon2；`AuthController.login` 复用既有
    `clientIp(request)` 传入（1.2 落地后自动切到 `ClientIp.of`）。S5.3 用 `@MockitoSpyBean PasswordHasher`
    + `clearInvocations` + `verifyNoInteractions` 实证第 3 发零 Argon2（非靠耗时猜测）。
    定向 `mvn -B test -Dtest=LoginBudgetTest,LoginGlobalBudgetTest -Djacoco.skip=true` ⇒
    **Tests run: 3 / Failures: 0 / Errors: 0**。
    **全量暴露的既有用例冲突与适配**：首轮全量 **675 例 1 红**——`AuthLoginTest.s2_4_bruteForceLimitAndReset`
    在同一连接地址上连发 13 次失败（5+3+5），第 11 次撞上新 IP 桶 429；该用例测的是 account S2.4
    的 email 桶清零语义，不该顺手打满地址桶。在 `AuthLoginTest.request` 按序号赋不同 `x-forwarded-for`
    （回环对端经容器 valve 采信）隔离 IP 维度，401/429 断言一字未动；地址桶语义由 `LoginBudgetTest` 钉。
    复跑全量 **Tests run: 675, Failures: 0, Errors: 0, Skipped: 6** + `All coverage checks have been met`。

## §2 中危

- [x] 2.1 springdoc 基线转关（M-2 的默认值半截）：`SPRINGDOC_ENABLED` 默认 false（两处）；test yml 钉 true。
  RED=文档/契约快照腿先红后修 test 配置；api-contract S4.1/S4.2 断言语义零改动复确认。
  实录（2026-12-30）：RED=`application.yml` 两处 `${SPRINGDOC_ENABLED:true}` 改 `false` 后，
  `OpenApiContractTest` **12/13 红** + `OpenApiContractSnapshotTest` **2/2 红**（文档 200→404）。
  GREEN 首跳踩坑：若 test yml 钉 `springdoc.api-docs.enabled: true`，该显式属性压过
  `@TestPropertySource(SPRINGDOC_ENABLED=false)` 的占位符覆盖，`OpenApiDisabledTest.s4_1` 变红（200≠404）；
  改钉占位符键本身 `SPRINGDOC_ENABLED: true` 后三者全绿（**17/17**），S4.1/S4.2 断言一字未改。
  全量 `mvn -B test` ⇒ **Tests run: 675, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过。
- [x] 2.2 分页全局上界（M-5）：`Paging` MAX_PAGE=10_000 + offset long 化（调用点随迁）。
  RED：Paging 单测（10_001/2^31-1 ⇒ 越界拒绝、无负 offset）+ 一条列表端点 400 形状冒烟。
  实录（2026-12-30）：RED=编译红（`Paging.MAX_PAGE` 未定义）。GREEN：`Paging.MAX_PAGE=10_000`、
  `Window.offset()` 改 `(long)(page-1)*size`（9 处 `.offset()` 调用点随迁、零改签名）、越界
  `page>MAX_PAGE` → 400 `VALIDATION_FAILED(field=page)`；同轮把 `GuidesService.parseOffset`
  的 nameEn offset 轨收上界并把 SQL OFFSET 算成 long（§0.1 预登记的另一套自算 offset）。
  新增 `PagingCeilingTest` 三端点冒烟（posts page=10001 / attractions?sort=nameEn&page=2147483647 /
  posts?page=10000 仍 200）；首跑末条误断响应键 `items`（实为 `data.list`，读 PostsFeedResponse 后修断言）。
  定向 `PagingTest` 5 例 + `PagingCeilingTest` 3 例 = **8/8 绿**；
  全量 `mvn -B test` ⇒ **Tests run: 680, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过。
- [x] 2.3 图片解码维度预算（M-6）：头部判定边 ≤10,000、总像素 ≤40M ⇒ 413 `IMAGE_TOO_LARGE`。
  RED：手拼 IHDR=10001×10001 的 PNG ⇒ 413 且零落库；正常小图回归。
  实录（2026-12-30）：RED 实测 `ChatImageTest` **12 例 2 红**——两枚 33B 头炸弹（IHDR 10001×10001 与
  7000×7000=49M）都落到 `400 INVALID_IMAGE`（旧链在 `ImageIO.read` 才拒，真解压炸弹会 OOM），
  10 条正常图用例先绿（小图回归基线）。GREEN：`ChatImageService.assertDimensionsWithinBudget`
  在 magic 之后、`ImageIO.read` 之前用 `ImageReader.getWidth(0)/getHeight(0)` 只读头部，
  任一边 >10,000 或乘积 >40,000,000 ⇒ 413 `IMAGE_TOO_LARGE`；无 reader/`IOException` 沿用既有 400。
  踩坑登记：`javax.imageio.ImageInputStream` 包名实为 `javax.imageio.stream.*`，maven-compiler 增量编译
  未及时重编旧 class 导致运行期出现 `Unresolved compilation problem` 500；`mvn clean` 全量编译后定位真因。
  定向 `ChatImageTest` **12/12 绿**（含两枚炸弹零落库 + 正常 png/jpeg 全绿）；
  全量 `mvn -B test` ⇒ **Tests run: 682, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过。
- [x] 2.4 coverImage / coverUrl scheme 白名单（M-7）：PostService `coverImage` 与 admin `coverUrl` 钉 `^https://`。
  RED：`javascript:`/`data:` ⇒ 400（field 各就各位）；https/缺省回归；seed/测试现值复扫贴实录。
  实录（2026-12-30）：现值复扫 `grep -rn "coverImage\|coverUrl" src/test src/main/resources/db/seed | grep -v https://`
  ⇒ 命中全是键名/字段清单/SQL 模板/注释，真实值侧（`GuidesQueryTest`/`SpotRankingTest` 直插或 null、
  V4 种子 picsum https）全合规，无测试数据要改（§0.1 预判成立）。
  RED=**27 例 2 红**（`javascript:alert(1)` 两处都落 201 并原样入库，`http://` 亦未挡）；
  首跑 `PostCrudTest` 因增量编译残留旧 class 报 `Unresolved compilation problems`，`mvn clean` 后见真红。
  GREEN：`PostService.optionalHttpsCover`（create/update 共用，覆盖 `javascript:`/`data:`/`http://`）
  与 `AdminContentService.coverUrlOrErr`（创建/PATCH 共用，沿用 images[].url 同款判词），field 各归
  `coverImage`/`coverUrl`；定向 `PostCrudTest` 11 + `AdminGuidesTest` 16 = **27/27 绿**；
  全量 `mvn -B test` ⇒ **Tests run: 684, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过。
- [x] 2.5 日志脱敏扩展 + 栈纪律（M-8）：LogRedactor 键表 +7 键；7 处整栈点改类名（+redacted 文本）。
  RED：新键掩码用例 + ListAppender 断言降级分支日志无 `\tat ` 行。
  实录（2026-12-30）：RED=`LogRedactorTest` **2/2 红**（七新键值原样外泄；ListAppender 捕获到
  `ThrowableProxy` 整栈）。GREEN：`LogRedactor` 键表抽 `KEYS` 常量扩至 10 键（password/passwd/email/
  token/accessToken/refreshToken/authorization + 原三键）并加 `Bearer <token>` 掩码；7 点按 design D9
  去掉 Throwable 实参（RankingCacheService×3 / BlockCache / HomeService / NotificationService /
  IndexConsumer×2），记事件键 + `getClass().getSimpleName()`，需要消息处用 `redact(e.toString())`。
  断言用 `event.getThrowableProxy()==null` 而非只看格式化消息——后者会漏掉"栈由日志框架另打"。
  定向 **2/2 绿**；`grep` 复查五个包零残留整栈日志点；
  全量 `mvn -B test` ⇒ **Tests run: 686, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过。

## §3 低危

- [x] 3.1 prod `REQUIRE_BFF_CLIENT=true`（L-1；0.1 已证实 BFF 带头方做，否则退登记并在此说明）。
  - 实录：`application-prod.yml` 末行钉 `app.require-bff-client: true`（基线 `application.yml` 保持 false 供本地直连）；
    §0.1 grep 已证 BFF `apiFetch`/`chat.ts` 写请求自动挂 `x-bff-client: 1`，`CredentialPolicyFilter` 开启后
    非 BFF 写请求 ⇒ 403 `BFF_CLIENT_REQUIRED`，与 OpenApiConfig 写门申报一致。
- [x] 3.2 图片 TTL UTC 口径（L-2；expiresAt 纯函数 + 固定时钟测试）。
  - RED：`ChatImageTtlTest` 固定时钟 + 切三个 JVM 默认时区 ⇒ 明文偏差/编译红（pure 函数缺席）。
  - GREEN：`ChatImageService.utc(Instant)`/`expiresAt(Instant)`（+30 天 UTC 纯函数），
    `upload` 与 `purgeExpired` 全走 UTC；`ChatImageTtlTest` 1/1 + `ChatImageTest` 12/12 绿。
- [x] 3.3 PostService 三处长度改码点计数（L-3；emoji 标题边界用例）。
  - RED：`PostCrudTest#titleLengthIsCountedInCodePoints` 200 emoji 标题 ⇒ 400（UTF-16 长度 400 > 200）。
  - GREEN：`PostService.codePoints`（`codePointCount`）收 `textOrErr`、`optionalText`、`tags` 三处；
    定向 `PostCrudTest` 12/12 绿（200 emoji 放行、201 ⇒ 400 `VALIDATION_FAILED` field=title）。
- [x] 3.4 ResponseShapeWhitelistTest 补 admin 景点详情精确键集（L-4；测试即交付物，TDD 例外已在 proposal 声明；
  先跑若红=真实外泄，立即升级为缺陷修复登记）。
  - 实录：新增 `adminAttractionDetailExposesExactlyWhitelistedKeys` 钉 16 键精确序，
    guide 缺席/在场均验；首跑即绿（**无真实外泄**，不升级为缺陷修复），
    `ResponseShapeWhitelistTest` 22/22 绿。

  3.1–3.4 合并全量 `mvn -B test` ⇒ **Tests run: 689, Failures: 0, Errors: 0, Skipped: 6** + 覆盖率门过；
  `sh scripts/check.sh` ⇒ `RESULT: PASS`。
- [x] 3.5 回复列表父评论存在性 404（L-5；不存在/软删同码 `COMMENT_NOT_FOUND`）。
  - RED：`CommentTest#repliesRequireExistingParent` 不存在 UUID / 非法形状父体原返 200 空列表。
  - GREEN：`CommentService.listReplies` 先钉 `PostAccessGate.isUuidShape` + `comments.existsById`，
    否则 404 `COMMENT_NOT_FOUND`（与 articles R3 对齐）；软删父体 `existsById` 仍真 ⇒ 回复照常可读（S8.4 不回退）。
    定向 `CommentTest` 10/10 绿。
- [x] 3.6 搜索排除非公开（L-6；融合后有界复核，IN ≤ 融合上限）。
  - RED：`SearchServiceProjectionTest#excludesNonPublicArticleImmediately` 文章转 `draft` 后仍被搜到。
  - GREEN：`SearchService.visibleDocuments` 在 `rankedDocuments`（≤10）之后、投影之前用一条有界
    `SELECT id FROM articles WHERE status='published' AND id IN (…)` 复核文章可见性（与
    `ArticleAccessGate` 同判据）；其余类型与形状不变。定向 search 相关 4 类 **12/12 绿**。
- [x] 3.7 BodyFields 钉 StreamReadConstraints（L-7；深嵌套 ⇒ 400 不 500）。
  - RED：`BodyFieldsTest#rejectsDeeplyNestedJsonAsMalformed` 100 层嵌套（<64KB）原样解析通过。
  - GREEN：Jackson 3.1.9 约束改挂 `JsonFactoryBuilder`（`JsonMapper.Builder` 无该方法；
    `StreamReadConstraints.Builder` 无 `maxArrayLength`，改用 `maxNameLength(1_000)` 并记入 design D12 实测偏离）：
    `maxNestingDepth(32)` + `maxStringLength(1_000_000)` + `maxNameLength(1_000)`，
    深嵌套抛 `StreamConstraintsException` 被 `parseObject` 收为 400 `MALFORMED_REQUEST`。
    定向 `BodyFieldsTest` 1/1 绿。

## §4 收尾（顺序敏感）

- [x] 4.1 错误面与契约同步：`openspec/specs/error-codes.md` 两行更新（`RATE_LIMITED` 加登录双新桶与 clientIp 口径；
  `PAYLOAD_TOO_LARGE` chunked 缺口关闭 + 全局化）；OpenAPI 申报补 413 可达面；契约快照重录并逐行审 diff。
  - RED：`OpenApiContractTest#s2_3_413DeclarationsCoverBodyGateAndImageUpload`（413 未申报）。
  - GREEN：`OpenApiConfig` 对 JSON 请求体写端点补 413 `PAYLOAD_TOO_LARGE`、上传端点专钉
    413 `IMAGE_TOO_LARGE`（`correctWireShapes` 把 multipart `*/*` 归一成 `application/json`，故上传分支前置）；
    `OpenApiContractTest` 14/14 绿。快照重录 **350 行纯增、0 删**（35 个 413 × 10 行，
    34 条 `PAYLOAD_TOO_LARGE` + 1 条 `IMAGE_TOO_LARGE`，全部引用 `#/components/schemas/ApiError`，
    不动任何 R8 响应白名单键）。
  - `openspec/specs/error-codes.md`：`RATE_LIMITED` 补登录三面预算与容器连接源地址口径（注明 H-2 另案）；
    `PAYLOAD_TOO_LARGE` 补全局 64KB + chunked 缺口关闭与判定序；另按 design D6 同步
    `IMAGE_TOO_LARGE` 行补头部维度预算（共三行，多的一行系 D6 要求）。
- [x] 4.2 dev 文档同步：`harness/env.md`/backend README 登记本地 opt-out（`app.insecure-allowed=true`）与
  `SPRINGDOC_ENABLED=true` 调法；`app.rate-limit` 注释块补两新桶。
  - 实录：`harness/env.md` 必需环境变量行 + 约定段新增本地 opt-out（`--app.insecure-allowed=true`、
    `SPRINGDOC_ENABLED=true`、test yml 双钉），同步修正 `.env.example` 中 `SPRINGDOC_ENABLED` 默认 true 的漂移并补
    `SPRING_BOOT_RUN_ARGUMENTS` 注释；仓库**无独立 `backend/README.md`**（已核实根 README 为骨架说明），
    故按"不建第二份事实源"统一登记在 `harness/env.md`。`application.yml` 的 `app.rate-limit`
    注释块已在 1.4 落地两新桶（`login-ip-fail-per-15min: 10`、`login-attempts-per-min: 300`），本轮复核无漂移。
- [x] 4.3 统一门：`sh scripts/check.sh` ⇒ `RESULT: PASS`，数值贴实录（后端 surefire/前端 tsc+vitest）。
  - 实录：`sh scripts/check.sh` 退出码 0，末行 `RESULT: PASS`；`[ok] backend: mvn test` /
    `[ok] frontend: tsc --noEmit` / `[ok] frontend: vitest`；后端 surefire 汇总
    **Tests run: 693, Failures: 0, Errors: 0, Skipped: 6** + jacoco BUNDLE 覆盖率地板过。
- [x] 4.4 自检 + code review：八项清单（安全/错误语义/测试有效性/契约漂移/日志/配置/文档/最小改动）逐项过，
  偏离登记进本文件。
  - 实录：对照 `git diff 6aaa917...HEAD`（50 文件 +2204/−40）与工作树逐项复核：
    ① **安全**：无硬编码新密钥；`visibleDocuments` 动态 IN 用 `?` 占位 + 常量个数的 `nCopies`（≤10），
    `MaxBodyFilter` 流式计数无全文缓冲；无危险脚本残留。② **错误语义**：413 判定在 401/429 之后、
    控制器/Argon2 之前（既有归档判定序），登录双新桶与 404 `COMMENT_NOT_FOUND` 同形复用既有码。
    ③ **测试有效性**：新增测试零 `@Disabled`/`assumeTrue`，均为行为断言；RED→GREEN 实录逐项在案。
    ④ **契约漂移**：7 份 spec delta 与已落地实现逐条对应，`error-codes.md` 三行已同步，
    OpenAPI 快照 350 行纯增已逐条审计。⑤ **日志**：五个包零残留 Throwable 整栈点，
    `LogRedactor` 扩至 10 键。⑥ **配置**：`application.yml`/`application-prod.yml`/
    `application-test.yml`/`harness/env.md`/`.env.example` 口径一致（`SPRINGDOC_ENABLED` 基线 false、
    prod `require-bff-client: true`、双新桶注释在位）。⑦ **文档**：design D2/D3/D12 实测偏离、
    1.2 按用户指令暂缓与 stash@{0} 恢复指引均已登记。⑧ **最小改动**：diff 仅含本 change 相关文件，
    无顺手重构或依赖升级。
  - **当时遗留（同日已闭环）**：1.2（R2/R3）曾按用户「先忽略，进行下一步」暂缓；
    用户「继续」后已 `git stash pop` 恢复并全量落地（见上方 tasks 1.2 实录，
    `security-hardening` R2/R3 同步合入事实源，审计 868 条 / 2387 锚点 0 缺 0 越界）。Q1/Q2 裁决见下方。
- [x] 4.5 验收后（用户确认才动）：合入 7 份 delta（MODIFIED 整块替换、ADDED 追加、delta 节头不带入）；
  `openspec/specs/README.md` 能力表新增 security-hardening 行并换 articles/qa/community/search/guides/bff 行；
  `docs/spec-coverage-audit.md` 逐能力补节/改行（新能力入册 §13，`quality-gates` 仍留另案）+ 头部统计 +
  锚点机械尺复校；复跑 check.sh；归档 `archive/YYYY-MM-DD-harden-backend-for-public-launch/`（归档当日）；
  更新 `openspec/changes/README.md`。
  - 实录（2026-12-30，用户「执行」确认）：
    - **合入口径**：6 份既有能力 delta 全量合入（`articles` R8+R11、`bff-credentials` 开关、`community` R7、
      `guides` R6、`qa` R5、`search` R9）；MODIFIED 整块替换、ADDED 追加、delta 节头零带入。
      两处按已生效行为对齐措辞：① `articles` R8/S8.6 保留「连接源地址」口径并注明业务层收口待 R2 另案
      （原 delta 写 `ClientIp.of`，1.2 暂缓未落地）；② `community` R7/S7.4 将「父体已软删 ⇒ 404」
      改为「不存在/非法形状 ⇒ 404，软删父行仍在故回复按 R8/S8.4 仍 200」（原 delta 与既有 S8.4 回归测试冲突，
      design D11 该句未采纳并在此登记）。
    - **部分合入**：`security-hardening` 新能力只合入已实现并验证的 **R1、R4–R8**（6 Requirement / 17 Scenario），
      原 delta 的 **R2/R3 未合入**（tasks 1.2 暂缓，9 处 XFF 读头仍在 `src/main`、桶表尚未自净，
      半成品存 `stash@{0}`）；该排除已明写进 `specs/security-hardening/spec.md` 前言与
      `specs/README.md` 能力表，确保事实源不声称未生效行为。
    - `openspec/specs/README.md`：新增 `security-hardening` 行，更新 6 个被改能力行。
    - `docs/spec-coverage-audit.md`：头部统计 811 → **860 条 /✅ 860 /❌ 0**（清单 §1–§13；
      `specs/` 全量 868 条含 `quality-gates` 8 条另案）；新能力入册 §13（34 条，明示排除 R2/R3）；
      按 `difflib` 行映射机械平移 **184 处**锚点（284 处落在改动文件、0 首行语义漂移）；
      复跑机械尺 **2356 处锚点 / 4072 个行号区间 ⇒ 0 缺文件、0 越界**；顺带纠正本轮触碰的 §7/§12 旧 COUNT。
    - 复跑 `sh scripts/check.sh` ⇒ `RESULT: PASS`（后端 693 / F0 / E0 / skip6 + 覆盖率门过）；
      归档至 `openspec/changes/archive/2026-12-30-harden-backend-for-public-launch/`，
      更新 `openspec/changes/README.md`。

## 开放问题（2026-12-30 用户批准时已裁决）

- Q1（M-10）：**不收口**，维持登记（用户「按照你的建议来」⇒ 采推荐项：改公开契约属产品决策，不混进安全加固件；
  本件修完后其残余风险仅剩"真实 IP 下每小时 10 次的枚举友好度"）。
- Q2：**接受**裸启动拒启动的破坏性（用户同上）——test profile 内置豁免，本地 opt-out 经 harness/env.md 登记（tasks 4.2）。
- 批准原文：「批准，按 tasks 顺序实现」（§0→§4，高→中→低，TDD）。

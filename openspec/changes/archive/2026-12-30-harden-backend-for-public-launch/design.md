# Design: harden-backend-for-public-launch

## D1 启动守卫与 prod 形态（H-1、M-2、M-3、M-4、M-1）

**`ProdConfigGuard`**（`config/`，`@Component`，实现 `ApplicationListener<ApplicationReadyEvent>`？——不，用
`@PostConstruct`：要在任何请求可服务之前拒绝启动，ReadyEvent 太晚）。
判据不是 profile 而是**默认强制 + 显式豁免**：`app.insecure-allowed`（默认 false）为 true 时整体跳过。
- `application-test.yml` 钉 `app.insecure-allowed: true`（测试库口令/短密钥是既有事实）；
- 本地开发 opt-out 写进 `harness/env.md` + `backend README`（启动参数 `--app.insecure-allowed=true`）；
- 生产：什么都不设 ⇒ 强制。忘设 `SPRING_PROFILES_ACTIVE=prod` 也躲不过守卫——故意如此。

守卫清单（任一违例 ⇒ 抛 `IllegalStateException` 拒启动，消息逐项列全部违例）：
1. `app.jwt-secret` / `app.cursor-secret` / `app.pv-salt`：长度 ≥32 字节（UTF-8）且 ≠ 三个已知默认串；
2. `spring.datasource.password` 非空且 ≠ `123456`；
3. `spring.data.redis.password` 非空（Redis 无认证 = 排行榜缓存可被任意写）；
4. `spring.mail.host` 非空（否则 `MailConfig` 会选 `LogMailSender`——活票进日志）；
5. `springdoc.api-docs.enabled` 与 `springdoc.swagger-ui.enabled` 均 false；
6. `spring.jpa.hibernate.ddl-auto` = none；
7. `spring.flyway.locations` 不含 `db/seed`。

`JwtService` 的既有长度校验保持全环境不动（守卫清单 1 是超集，判据单一化在守卫侧，不双写"已知默认串"表）。
`MailConfig` 不改代码——清单 4 挡在启动期，`LogMailSender` 在强制态到不了运行时。

**`application-prod.yml`**（配置形态件，与守卫互补）：`url: ${DB_URL}`（无兜底，注释钉 sslMode=REQUIRED 口径）、
`username: ${DB_USER}`、`password: ${DB_PASSWORD}`（三个都无默认 ⇒ 缺失即 Spring 占位符解析失败，先于守卫就拒启）、
`spring.data.redis.password: ${REDIS_PASSWORD}`、`ddl-auto: none`、`flyway.locations: classpath:db/migration`、
`server.tomcat.remoteip.trusted-proxies: ${TRUSTED_PROXIES:}`（prod 覆盖旋钮；基线 yml 已给
`forward-headers-strategy: native`，见 D2——prod 不重复设 strategy）、
`app.require-bff-client: true`（L-1；§0 已证实 `frontend/src/server/bff.ts` 等发 `x-bff-client` 头）。

失败测试：`ProdConfigGuardTest`——裸 `ApplicationContextRunner` 注入各违例组合断言启动失败与违例项出现在消息里、
`insecure-allowed=true` 时全放行；`application-prod.yml` 存在性 + 关键键无默认值（读资源断言正则 `\$\{[A-Z_]+}` 无冒号兜底）。

## D2 客户端 IP 口径与桶表自净（H-2、M-9 根因）

- 新增 `common/ClientIp.of(HttpServletRequest)` = `request.getRemoteAddr()`（原样返回，不解析任何转发头）。
- 控制器/闸的 `clientIp()` 方法体改一行委托（保留方法名最小 diff）；全仓 `grep -rn -i "x-forwarded-for" src/main` 归零（登记）。
  **§0 实测为 10 处而非 9 处**：漏计 `auth/AuthController.java:296-304`（注册 IP 桶自用，且其灰带注释登记了关键拓扑事实：
  *生产 BFF 与后端同机、BFF 转发 XFF*）。
- **拓扑修正（§0 发现，推翻本节初稿的"退回裸 remoteAddr + prod 才 native"方案）**：既然文档化生产拓扑是 BFF 同机转发，
  直接 `getRemoteAddr()` 会让全站匿名流量塌进同一桶（比可伪造更糟）。改法：`server.forward-headers-strategy: native`
  进**基线 yml（全 profile）**——转发地址的采信整体交 Tomcat `RemoteIpValve`：XFF 仅在 socket 对端落在受信代理网段时才生效，
  默认 `internalProxies` = 回环 + RFC1918（同机 BFF ⇒ 采信成立、匿名桶照常分用户；公网直连者伪造 XFF ⇒ 对端不受信 ⇒ 忽略）。
  `TRUSTED_PROXIES` env 仅在 `application-prod.yml` 作覆盖旋钮（非私网拓扑的 nginx 须列入，否则匿名桶=代理 IP 共享——
  该取舍从"任何人可绕"降为"须位于受信网段"，方向如实登记）。dev 同机拓扑行为与今一致（不塌桶）。
- `SlidingWindowRateLimiter`：`buckets` 换 `LinkedHashMap`（accessOrder=false）+ `removeEldestEntry`（>50_000 逐出最旧插入项）；
  每次 `check/record` 的 evict 后该键 deque 已空 ⇒ `buckets.remove(key)`。类不加新公开面（测试用包私有访问器读桶数）。
- 契约同步：articles R8 的键句与 S8.6 改 `ip:<连接源地址>`（delta 见 specs/articles）；error-codes.md `RATE_LIMITED`
  行括注改口径（clientIp=容器判定的连接源地址）。
- 测试侧影响：现有以 `X-Forwarded-For` 头分桶的用例（grep `X-Forwarded` in src/test）改用
  `MockHttpServletRequest` 的 remoteAddr 设置——这是**测试跟着契约走**，不是迁就实现。
- 失败测试：`ClientIpTest`（带假 XFF 头的请求仍得 remoteAddr）；限流器单测（窗过后 key 消失；灌 60k 键后桶数 ≤50k）。

## D3 全局 JSON 请求体闸（H-3）

`config/MaxBodyFilter`（`OncePerRequestFilter`，注册在安全链内 `JwtAuthFilter` 之后）：
**落地修正（tasks 1.3 实测）**：初稿把本闸设为独立 filter（order -149，紧随 -150 的 CredentialPolicyFilter，
先于安全链），全量跑 `TodoPatchTest.rateLimitOutranksEverything` 红——`openspec/specs/todo/spec.md:144` 与
`openspec/specs/spots/spec.md:103` 已归档判定序钉死 `429 → 413`，前置闸会让超限体从 429 变 413。
改为挂进安全链、紧跟 `JwtAuthFilter`：401/429 仍先于 413（已归档契约零漂移），413 仍先于控制器、
JSON 解析与 Argon2（S4.1 匿名超限注册零落库）。Cookie 拒收仍由最前的 CredentialPolicyFilter 负责
- 作用域：`/api/v1/**` 且方法 ∈ {POST,PUT,PATCH,DELETE} 且 Content-Type 以 `application/json` 开头。
  multipart 放行（容器 11/12MB + 业务 10MB 判据已有）；其它 content-type 放行（现无业务面消费）。
- 预算 65_536 字节 = 64KB（与 `AdminGateInterceptor`/`TodoController` 既有闸同值；文章正文 8000 码点 ≈24KB UTF-8，裕量 ≥2.6×）。
  admin 面维持自身 64KB/8KB 判据不变（filter 同值先行，码不变）。
- 判定两段：Content-Length 超限 ⇒ 立即 413；无 CL（chunked）⇒ 包装输入流计数，越界即中止读取并就地写
  413 `{"code":"PAYLOAD_TOO_LARGE","message":…,"traceId":…}`（封套与 GlobalExceptionHandler 同形）。
- OpenAPI：413 成为 `/api/v1/**` JSON 写端点新可达码 ⇒ 申报同步 + 契约快照重录（tasks §4）。
- 失败测试：MockMvc 往 `/api/v1/auth/register` POST 65KB+ JSON ⇒ 413 且库里零行；chunked（不设 CL）同样 413；
  正常小 body 全绿；multipart 上传路径不受影响。

## D4 登录三面预算（H-4）

- `RateLimitConfig` 新增两桶：`login-ip-fail-per-15min: 10`（键 `ip:<连接地址>`，**只计失败**——成功不发配额，
  避免 NAT/办公网误伤）、`login-attempts-per-min: 300`（全局，计全部尝试，护 Argon2 CPU 顶棚）。
- `AuthService.login` 判定序：**全局桶 → IP 桶 → （才进 Argon2 与 email 桶）**；两新桶超限均 429 `RATE_LIMITED` + `Retry-After`
  （既有码零新增）。email 桶（5 失败/15min）语义原样。
- yml 注释、error-codes.md `RATE_LIMITED` 行、api-contract 快照（login 已申报 429，无新码）同步。
- 失败测试：同一 remoteAddr 对 12 个不同 email 各 1 次错密码 ⇒ 前 10 次 401、第 11 次 429；换 IP 后同 email 序列不受影响。

## D5 springdoc 基线转关（M-2）

- `application.yml`：`SPRINGDOC_ENABLED` 默认 `true` ⇒ **false**（两处）。`application-test.yml` 显式钉 true
  （契约快照/文档测试依赖）；harness/env.md 与 dev 文档补一行：本地调 Swagger 设 `SPRINGDOC_ENABLED=true`。
- api-contract R4 的开/关语义不动（S4.1/S4.2 仍绿）；"默认即关"作为默认值事实进 security-hardening R1 清单 5。

## D6 图片解码预算（M-6）

`ChatImageService` 在 magic-bytes 判定后、`ImageIO.read` 全量解码前：`ImageIO.getImageReaders(ImageInputStream)`
取首个 reader 的 `getWidth(0)/getHeight(0)`（只读头部，不解码像素）——任一边 >10_000 或乘积 >40_000_000 ⇒
413 `IMAGE_TOO_LARGE`（同码分口径，error-codes.md 该行的口径括注补"或声明维度越界"）；无可用 reader 走既有 400 分支。
依据：40MP×4B ≈ 160MB 峰值堆占位可控；60000² ≈ 14.4GB 正是解压炸弹形态。
失败测试：手工拼 PNG（signature+IHDR 声明 10001×10001、IDAT 残缺）⇒ 413；正常 1×1 ⇒ 通过维度关（vision 未配 502 属既有链路）。

## D7 分页全局上界（M-5）

`common/Paging`：`MAX_PAGE = 10_000`，`of()` 对 `page > MAX_PAGE` 与 `page < 1` 同路 ⇒ 400 `VALIDATION_FAILED`
（`field=page`，community S7.3 同码）；`offset()` 以 long 计算（`(page-1)*size` 不再 int 溢出），返回 long，
调用点（`GuidesService:203-204` 等）随之传 long——值有界 ≤ 999,900，SQL 拼接安全。
失败测试：Paging 单测 page=10_001 / page=2147483647 ⇒ 越界拒绝；一条列表端点冒烟断言 400 形状。

## D8 URL scheme 与长度口径（M-7、L-3）

- `post/PostService`：`coverImage` 非空时必须以 `https://` 开头，违例 400 `VALIDATION_FAILED`（`field=coverImage`）；
  判据向 `UserProfileService` 的 avatar 同源（实现时对齐写法）。
- `guides/AdminContentService`：attractions `coverUrl` 补同款（R6 校验矩阵表加一行；admin 面本有 images `url ^https://` 判例）。
- `PostService:231,252,270` 三处 `length()` ⇒ `codePointCount`（MySQL utf8mb4 VARCHAR(n) 按码点计数，口径归一）。
- 实施前置 grep：`db/seed` 与既有测试里 coverImage/coverUrl 现值必须全 `https://`（V6 种子为 picsum https，预判通过；有违例即登记并改测试数据）。
- 失败测试：`javascript:alert(1)` ⇒ 400 field=coverImage；emoji 标题（代理对）按码点计数不误拒。

## D9 日志脱敏增强（M-8）

- `LogRedactor` 键表扩：`password`、`passwd`、`email`、`token`、`accessToken`、`refreshToken`、`authorization`
  （沿用既有大小写不敏感匹配风格）。
- 7 处整栈日志点（清单见 proposal M-8）改 `log.warn("<事件键> type={}", e.getClass().getSimpleName(), … 不带 Throwable)`；
  需要消息时只记 `redact(e.toString())`。响应侧零变化（500 恒固定文案+traceId 不动）。
- 失败测试：LogRedactorTest 新键用例；一处 ListAppender 捕获断言 warn 输出不含 `\tat ` 栈行。

## D10 搜索排除非公开（L-6）

融合去重后、组装投影前：对候选 articleIds 一条 `SELECT id,status FROM articles WHERE id IN (?,…)`
（IN 规模 ≤ 融合上限 20，既有 IN 有界判例），仅保留公开可读状态（与 articles 详情读的可见性同判据）。
测试：文章转 offline 后立即 search ⇒ 不出现在结果。

## D11 回复列表父评论存在性（L-5）

`CommentService` 回复查询先判父评论存在且未软删 ⇒ 404 `COMMENT_NOT_FOUND`（与 R8 软删、articles 侧同码同形）；
父评论为回复（二级）而非顶层时维持现行为（不新增限制，只补存在性）。
测试：不存在 id ⇒ 404；软删父 ⇒ 404；正常 ⇒ 200 不变。

## D12 键集测试补钉与 JSON 约束（L-4、L-7）

- `ResponseShapeWhitelistTest` 补 admin 景点详情端点的精确 KEYS 断言（**测试即交付物**——TDD 例外在 proposal 已声明，
  本任务无实现代码；先跑一遍若已红则暴露真实外泄，绿则钉门）。
- `BodyFields`：Jackson 3.1.9 中约束挂在 `JsonFactoryBuilder` 而非 `JsonMapper.Builder`，
  且 `StreamReadConstraints.Builder` 无 `maxArrayLength`（实测 javap）⇒
  `JsonMapper.builder(new JsonFactoryBuilder().streamReadConstraints(StreamReadConstraints.builder()
  .maxNestingDepth(32).maxStringLength(1_000_000).maxNameLength(1_000).build()).build())`——
  与 64KB body 闸自洽（64KB 输入物理上进不了 1M 字符串；32 层嵌套够用且掐死深嵌套攻击）。
  测试：深嵌套 100 层（<64KB）JSON ⇒ 400 `MALFORMED_REQUEST` 而非 500/OOM。

## 偏离与开放问题登记

- **Q1 M-10 注册 oracle**：收口要改公开契约（409→同形响应+静默发信），产品决策，批准时请用户裁决（默认：不做）。
- **L-1 部署前提**：prod `REQUIRE_BFF_CLIENT=true` 依赖 BFF 转发带 `x-bff-client: 1`——实现时 grep 前端 BFF 证实，
  不带则该条退登记，不硬开。
- **守卫的破坏性**：裸启动（不设 `app.insecure-allowed`）在默认密钥在位时**拒启动**——本地/CI 旧习惯会被打断，
  这是故意设计；`check.sh` 走 test profile 不受影响。
- 多实例限流（Redis 桶）、L-8 refresh 竞态：非目标，理由见 proposal。

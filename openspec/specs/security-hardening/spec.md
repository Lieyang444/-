# Capability: security-hardening — 公网上线前后端安全加固（已生效行为）

> 合流自 archive/2026-12-30-harden-backend-for-public-launch（R1–R8；零迁移零新增顶层错误码）。
> 本能力只描述**已经生效**的行为。R2/R3 原随 tasks 1.2 暂缓，2026-12-30 用户「继续」后已恢复实现
> 并合入本事实源（`common/ClientIp` 单源、10 处委托、`forward-headers-strategy: native`、
> `SlidingWindowRateLimiter` 桶表自净）；`grep -i x-forwarded-for backend/src/main` 归零。
> 测试锚点：backend `config/ProdConfigGuardTest`（7）、`common/ClientIpTest`（3）+
> `auth/SlidingWindowRateLimiterTest`（3）、`config/MaxBodyFilterTest`（3）、
> `auth/LoginBudgetTest`（2）+`auth/LoginGlobalBudgetTest`（1）、`common/PagingTest`（5）+
> `common/PagingCeilingTest`（3）、`qa/ChatImageTest`（12）中的两枚维度炸弹与 `qa/ChatImageTtlTest`（1）、
> `common/LogRedactorTest`（2）；契约面 `error-codes.md` 三行同步，OpenAPI 413 可达面 35 处申报。
> 判定序登记：413 在 401/429 之后、控制器/Argon2 之前（既有归档判定序 429 → 413）。

## Requirements

### Requirement: R1 生产形态启动护栏（fail-fast，默认强制 + 显式豁免）

系统 SHALL 在启动期运行配置守卫 `ProdConfigGuard`：当且仅当 `app.insecure-allowed=true` 显式配置时跳过，
否则逐项校验并在任一违例时拒绝启动（消息 SHALL 列出全部违例项）——①`app.jwt-secret`/`app.cursor-secret`/
`app.pv-salt` 长度 ≥32 UTF-8 字节且 ≠ 仓库内三个已知默认串；②`spring.datasource.password` 非空且 ≠ `123456`；
③`spring.data.redis.password` 非空；④`spring.mail.host` 非空；⑤`springdoc.api-docs.enabled` 与
`springdoc.swagger-ui.enabled` 均为 false；⑥`spring.jpa.hibernate.ddl-auto` = none；
⑦`spring.flyway.locations` 不含 `db/seed`。守卫判据 SHALL NOT 依赖激活 profile 名单（忘设 profile 不豁免）。
`application-prod.yml` 中密钥/DB 口令 SHALL 以无兜底默认的 `${ENV}` 给出。

#### Scenario: S1.1 默认密钥在位且未豁免 ⇒ 拒启动
- **WHEN** `app.jwt-secret` 仍为仓库默认串且未设 `app.insecure-allowed=true` 时启动
- **THEN** 启动失败，异常消息包含 jwt-secret 违例项

#### Scenario: S1.2 违例逐项列全
- **WHEN** Redis 口令为空且 springdoc 开启且 ddl-auto=update 同时成立
- **THEN** 单次启动失败的消息同时列出 ③⑤⑥ 三项违例

#### Scenario: S1.3 显式豁免全放行
- **WHEN** `app.insecure-allowed=true`（test profile 固定注入）且全部为不安全默认值
- **THEN** 守卫不校验不拦截，上下文正常启动（既有测试基座零改动）

#### Scenario: S1.4 prod 形态缺 env 先于守卫即失败
- **WHEN** 以 `prod` profile 启动且未设 `DB_PASSWORD` 环境变量
- **THEN** 占位符 `${DB_PASSWORD}` 解析失败 ⇒ 启动失败（无静默回退值）

### Requirement: R2 限流与风控的客户端键 SHALL 只取连接源地址

系统 SHALL 经唯一 helper `common/ClientIp.of(request)` 取客户端地址（= `getRemoteAddr()`），
SHALL NOT 在业务代码中解析 `X-Forwarded-For` 或任何转发头；转发地址的采信 SHALL 整体委托容器
（基线 `forward-headers-strategy: native`，Tomcat `RemoteIpValve` 仅在 socket 对端落入受信网段
——默认回环+RFC1918，`TRUSTED_PROXIES` 可在 prod 覆盖——时才改写 remoteAddr；文档化的同机 BFF 拓扑据此不塌桶）。
原 10 处复制的 `clientIp()` 私有实现 SHALL 全部改为委托该 helper。

#### Scenario: S2.1 业务层无视转发头
- **WHEN** 同一连接源每次请求携带不同的 `X-Forwarded-For` 首段打匿名限流面（连接源不受信/未过阀，如 MockMvc 直调）
- **THEN** 全部落入同一 `ip:` 桶并按预算 429（业务代码不再换头换桶）

#### Scenario: S2.2 十处闸同源
- **WHEN** 静态检查 `src/main` 内 `x-forwarded-for`（大小写不敏感）
- **THEN** 零命中；10 个控制器/闸的取址路径均经 `ClientIp.of`

### Requirement: R3 限流桶表自净（防无界增长）

`SlidingWindowRateLimiter` 的桶表 SHALL 满足：窗口过期清理后该键队列已空 ⇒ 删除键；桶总数 SHALL 有上限
（50,000），超限按插入序逐出最旧键。

#### Scenario: S3.1 窗口过后键消失
- **WHEN** 某键打满后静置超过窗口时长再触发一次任意检查
- **THEN** 桶表中该键不复存在（桶数回落）

#### Scenario: S3.2 洪泛异键有界
- **WHEN** 以 60,000 个互异键各写一次
- **THEN** 桶表大小 ≤50,000，且逐出的是最早插入的键

### Requirement: R4 JSON 请求体全局预算

`/api/v1/**` 的 POST/PUT/PATCH/DELETE 且 Content-Type 为 `application/json` 的请求体 SHALL 受全局 64KB
（65,536 字节）预算：Content-Length 超限即刻 413，无 Content-Length（chunked）时以流式计数兜底（闭合既有
`PAYLOAD_TOO_LARGE` 的 chunked 缺口）。超限响应 SHALL 为 413 `{"code":"PAYLOAD_TOO_LARGE",…}` 标准封套，
且 SHALL NOT 进入控制器（零业务副作用）。multipart 面不受本闸影响（容器 11/12MB + 业务 10MB 判据原样）。

#### Scenario: S4.1 匿名超大注册体 ⇒ 413 零落库
- **WHEN** 匿名向 `/api/v1/auth/register` POST 一个 66KB 的 JSON body
- **THEN** 413 `PAYLOAD_TOO_LARGE`，users 表零新增行，Argon2 未被调用

#### Scenario: S4.2 chunked 不可绕
- **WHEN** 不设 Content-Length、以分块传输发送 >64KB JSON
- **THEN** 同样 413 `PAYLOAD_TOO_LARGE`

#### Scenario: S4.3 正常形状不受影响
- **WHEN** 既有契约测试的全部正常请求（JSON ≤64KB、multipart 上传、GET/DELETE 无体）
- **THEN** 行为与状态码逐次不变

### Requirement: R5 登录面三面预算

登录 SHALL 依序过三道闸后才进入密码散列：全局尝试桶（`login-attempts-per-min`，默认 300/分，计全部尝试）→
连接地址失败桶（`login-ip-fail-per-15min`，默认 10/15min，仅计失败）→ 既有 email 失败桶（5/15min，语义不变）。
任一闸超限 SHALL 返回 429 `RATE_LIMITED` + `Retry-After`，且 SHALL NOT 执行 Argon2。

#### Scenario: S5.1 单 IP 多邮箱喷洒被 IP 桶截断
- **WHEN** 同一连接地址对 12 个不同 email 各尝试一次错误密码
- **THEN** 前 10 次 401 INVALID_CREDENTIALS，第 11、12 次 429 `RATE_LIMITED`（email 桶逐邮箱均未触顶也拦）

#### Scenario: S5.2 地址维度预算独立
- **WHEN** 某 IP 打满失败桶后，换另一连接地址对同批 email 尝试
- **THEN** 新地址得到完整预算（既有 `ip:` 键规则）

#### Scenario: S5.3 全局顶先于散列
- **WHEN** 全局桶阈值经属性覆盖为 2 后发起第 3 次登录尝试（任意凭据）
- **THEN** 429 `RATE_LIMITED`，且未发生 Argon2 校验

### Requirement: R6 分页全局上界与溢出安全

共享分页组件 SHALL 强制 `page ≤ 10000`（越界 400 `VALIDATION_FAILED`，`field=page`，与既有 page 非法同码同形），
offset SHALL 以 long 计算（SHALL NOT 出现 int 乘法溢出导致的负 offset 或 500）。

#### Scenario: S6.1 越界页拒绝
- **WHEN** 任一共享分页读面请求 `page=10001`
- **THEN** 400 `VALIDATION_FAILED`（`field=page`）

#### Scenario: S6.2 溢出值不再 500
- **WHEN** `page=2147483647`（旧行为：offset int 溢出）
- **THEN** 400 `VALIDATION_FAILED`（同 S6.1），零 SQL 执行

#### Scenario: S6.3 正常分页不变
- **WHEN** `page=1..10000` 的既有全部测试请求
- **THEN** 结果逐次不变

### Requirement: R7 图片解码维度预算（解压炸弹护栏）

拍照理解上传 SHALL 在全量解码前只读图像头部判定维度：任一边 >10,000 像素或总像素 >40,000,000 ⇒
413 `IMAGE_TOO_LARGE`（与 >10MB 字节闸同码分口径）；既有字节闸与 magic-bytes 判据原样先行。

#### Scenario: S7.1 巨维度小文件拒绝
- **WHEN** 上传一个体积远小于 10MB 但 IHDR 声明 10001×10001 的 PNG
- **THEN** 413 `IMAGE_TOO_LARGE`，未发生全量解码，零落库

#### Scenario: S7.2 正常图片不受影响
- **WHEN** 常规尺寸（≤40MP）jpeg/png
- **THEN** 走既有链路（字节/魔数/vision），状态码与形状不变

### Requirement: R8 日志脱敏扩展与栈纪律

日志脱敏器键表 SHALL 扩充至含 `password`、`passwd`、`email`、`token`、`accessToken`、`refreshToken`、
`authorization`（匹配风格与既有条目一致）；下列 7 处 SHALL NOT 再把 Throwable 直交日志框架输出整栈
（`home/RankingCacheService`、`home/BlockCache`、`home/HomeService`、`usermodule/NotificationService`、
`guides/index/IndexConsumer` 内共 7 点），改记事件键 + 异常类名（需消息时仅记脱敏后文本）。
HTTP 响应面不受本条影响。

#### Scenario: S8.1 新键脱敏
- **WHEN** 对含 `password=`、`email=`、`accessToken=` 的文本执行脱敏
- **THEN** 各值均被掩码替换（与既有 `password_hash` 同款）

#### Scenario: S8.2 warn 路径零栈行
- **WHEN** 触发 RankingCacheService 的 Redis 降级分支并捕获日志
- **THEN** 日志含事件键与异常类名，不含任何 `\tat ` 栈行

# Tasks: harden-backend-for-public-launch

> 每任务=TDD：先写失败测试（RED，记红值）→ 实现（GREEN，记绿值）→ 该腿定向绿后才勾。
> 全部定向绿后跑统一门 `sh scripts/check.sh`（唯一"绿"的标准）。行号以开工当日为准，漂移先修文档再动手。

## §0 前置取证（不改代码）

- [ ] 0.1 现状盘点：`grep -rn -i "x-forwarded-for" backend/src`（main 应 9 处、test 侧列出依赖该头的用例清单）；
  `grep -rn "coverImage\|coverUrl" backend/src/test backend/src/main/resources/db/seed | grep -v https://`
  （预判空；有违例先登记再定测试数据改法）；`grep -rn "x-bff-client" frontend/`（证实 BFF 转发带头，L-1 前置）；
  `grep -rn "\.offset()" backend/src/main --include=*.java`（Paging.offset 调用点全清单，long 化波及面）。
  实录：
- [ ] 0.2 `harness/env.md` 环境事实核对（版本/端口/启动命令）；发现漂移先修文档（规则 4）。
  实录：

## §1 高危（H-1 → H-4）

- [ ] 1.1 启动守卫 + prod 形态（H-1，收 M-1/M-2/M-3/M-4 的启动期半截）
  - RED：`ProdConfigGuardTest`（ApplicationContextRunner：违例组合逐项拒启、多违例一次列全、
    `app.insecure-allowed=true` 放行）+ `application-prod.yml` 关键键无兜底默认断言。定向：
    `cd backend && mvn -q test -Dtest=ProdConfigGuardTest`
  - GREEN：`config/ProdConfigGuard`（判据=默认强制+显式豁免，见 design D1 清单①–⑦）、
    `application-prod.yml`（DB/Redis 无默认、ddl none、locations 去 seed、forward-headers native+TRUSTED_PROXIES、
    require-bff-client true）、`application-test.yml` 钉 `app.insecure-allowed: true`。
  - 实录：
- [ ] 1.2 客户端 IP 口径 + 桶表自净（H-2，M-9 根因）
  - RED：`ClientIpTest`（假 XFF 不改键）；`SlidingWindowRateLimiter` 单测（窗过后键消失；60k 异键桶数 ≤50k）；
    既有以 XFF 头分桶的限流测试改用 remoteAddr（测试跟契约走，先改测试见红）。
  - GREEN：`common/ClientIp`；9 控制器方法体改委托；桶表 LinkedHashMap+removeEldestEntry+空队删键；
    articles R8 delta 措辞落地；`grep -i x-forwarded-for src/main` 归零贴实录。
  - 实录：
- [ ] 1.3 全局 JSON 请求体闸（H-3）
  - RED：MockMvc——register 66KB JSON ⇒ 413 `PAYLOAD_TOO_LARGE` 且零落库；chunked（无 CL）同 413；
    正常小 body 与 multipart 上传不受影响（回归用例同文件）。
  - GREEN：`config/MaxBodyFilter`（65,536B，Content-Length 快速路 + 流式计数；封套与 GlobalExceptionHandler 同形）。
  - 实录：
- [ ] 1.4 登录三面预算（H-4）
  - RED：同 IP×12 错邮箱序列 ⇒ 10×401 + 2×429 `RATE_LIMITED`(+Retry-After)；换 IP 预算独立；
    全局桶属性覆盖=2 时第 3 次尝试 429 且未进 Argon2（断言手段实录说明）。
  - GREEN：`RateLimitConfig` 两新桶（yml 阈值键 `login-ip-fail-per-15min: 10`、`login-attempts-per-min: 300`）；
    `AuthService.login` 判定序=全局→IP→(Argon2+email 桶)，IP 桶仅失败计数。
  - 实录：

## §2 中危

- [ ] 2.1 springdoc 基线转关（M-2 的默认值半截）：`SPRINGDOC_ENABLED` 默认 false（两处）；test yml 钉 true。
  RED=文档/契约快照腿先红后修 test 配置；api-contract S4.1/S4.2 断言语义零改动复确认。实录：
- [ ] 2.2 分页全局上界（M-5）：`Paging` MAX_PAGE=10_000 + offset long 化（调用点随迁）。
  RED：Paging 单测（10_001/2^31-1 ⇒ 越界拒绝、无负 offset）+ 一条列表端点 400 形状冒烟。实录：
- [ ] 2.3 图片解码维度预算（M-6）：头部判定边 ≤10,000、总像素 ≤40M ⇒ 413 `IMAGE_TOO_LARGE`。
  RED：手拼 IHDR=10001×10001 的 PNG ⇒ 413 且零落库；正常小图回归。实录：
- [ ] 2.4 coverImage / coverUrl scheme 白名单（M-7）：PostService `coverImage` 与 admin `coverUrl` 钉 `^https://`。
  RED：`javascript:`/`data:` ⇒ 400（field 各就各位）；https/缺省回归；seed/测试现值复扫贴实录。实录：
- [ ] 2.5 日志脱敏扩展 + 栈纪律（M-8）：LogRedactor 键表 +7 键；7 处整栈点改类名（+redacted 文本）。
  RED：新键掩码用例 + ListAppender 断言降级分支日志无 `\tat ` 行。实录：

## §3 低危

- [ ] 3.1 prod `REQUIRE_BFF_CLIENT=true`（L-1；0.1 已证实 BFF 带头方做，否则退登记并在此说明）。实录：
- [ ] 3.2 图片 TTL UTC 口径（L-2；expiresAt 纯函数 + 固定时钟测试）。实录：
- [ ] 3.3 PostService 三处长度改码点计数（L-3；emoji 标题边界用例）。实录：
- [ ] 3.4 ResponseShapeWhitelistTest 补 admin 景点详情精确键集（L-4；测试即交付物，TDD 例外已在 proposal 声明；
  先跑若红=真实外泄，立即升级为缺陷修复登记）。实录：
- [ ] 3.5 回复列表父评论存在性 404（L-5；不存在/软删同码 `COMMENT_NOT_FOUND`）。实录：
- [ ] 3.6 搜索排除非公开（L-6；融合后有界复核，IN ≤ 融合上限）。实录：
- [ ] 3.7 BodyFields 钉 StreamReadConstraints（L-7；深嵌套 ⇒ 400 不 500）。实录：

## §4 收尾（顺序敏感）

- [ ] 4.1 错误面与契约同步：`openspec/specs/error-codes.md` 两行更新（`RATE_LIMITED` 加登录双新桶与 clientIp 口径；
  `PAYLOAD_TOO_LARGE` chunked 缺口关闭 + 全局化）；OpenAPI 申报补 413 可达面；契约快照重录并逐行审 diff。实录：
- [ ] 4.2 dev 文档同步：`harness/env.md`/backend README 登记本地 opt-out（`app.insecure-allowed=true`）与
  `SPRINGDOC_ENABLED=true` 调法；`app.rate-limit` 注释块补两新桶。实录：
- [ ] 4.3 统一门：`sh scripts/check.sh` ⇒ `RESULT: PASS`，数值贴实录（后端 surefire/前端 tsc+vitest）。实录：
- [ ] 4.4 自检 + code review：八项清单（安全/错误语义/测试有效性/契约漂移/日志/配置/文档/最小改动）逐项过，
  偏离登记进本文件。实录：
- [ ] 4.5 验收后（用户确认才动）：合入 7 份 delta（MODIFIED 整块替换、ADDED 追加、delta 节头不带入）；
  `openspec/specs/README.md` 能力表新增 security-hardening 行并换 articles/qa/community/search/guides/bff 行；
  `docs/spec-coverage-audit.md` 逐能力补节/改行（新能力入册 §13，`quality-gates` 仍留另案）+ 头部统计 +
  锚点机械尺复校；复跑 check.sh；归档 `archive/YYYY-MM-DD-harden-backend-for-public-launch/`（归档当日）；
  更新 `openspec/changes/README.md`。实录：

## 开放问题（2026-12-30 用户批准时已裁决）

- Q1（M-10）：**不收口**，维持登记（用户「按照你的建议来」⇒ 采推荐项：改公开契约属产品决策，不混进安全加固件；
  本件修完后其残余风险仅剩"真实 IP 下每小时 10 次的枚举友好度"）。
- Q2：**接受**裸启动拒启动的破坏性（用户同上）——test profile 内置豁免，本地 opt-out 经 harness/env.md 登记（tasks 4.2）。
- 批准原文：「批准，按 tasks 顺序实现」（§0→§4，高→中→低，TDD）。

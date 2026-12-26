# Tasks: add-post-list-sorting

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 零迁移、零新错误码、零新配置、零新依赖（`sort` 两码均已在册；MySQL 未运行，
> 后端接口测试需先拉起 mysqld——见 harness/env.md）。

## 1. 后端：sort 解析 + 三 ORDER BY（红→绿）

- [x] 1.1 先扩红测试 `backend/src/test/.../community/PostsFeedTest.java`（MockMvc，匿名）：
      S13.2 构造 A(2 up)/B(1 up 较新)/C(无票最新)/D(1 up 与 B 破平) 后 `sort=upCount` 序列
      A,B,D,C 且项 `upCount` 即排序基数；S13.3 造"3 顶层评论挂 2 回复、1 软删"帖与"1 评论"帖
      `sort=commentCount` 序 2 在前；S13.4 三排序 offline 同剔除 `total` 同数；
      S13.5 合法游标 × `sort=upCount` → 400 `INVALID_CURSOR` 同一文案、缺省时同游标仍可用；
      S13.6 `sort=commentCount&page=1&size=5` → 200 且 `nextCursor=null` 而 `total` 为真实数；
      S13.7 `sort=views`/`sort=`/`sort=upCount desc` → 400 `VALIDATION_FAILED`
      `fieldErrors[].field="sort"`；`size=500` 在聚合排序下仍钳 100
      — 验证：`mvn test -Dtest=PostsFeedTest` 红（新用例 400/序错，R12 旧用例仍绿——
      红只许来自新断言） —— 2026-12-26 红态入账：14 用例 5 红，红恰好是 S13.2/3/5/6/7 五个
      新方法（S13.4 是不变性断言，实现前平凡成立属预期），R12 八条旧用例一字未动全绿
- [x] 1.2 实现（design D1/D3）：`PostsFeedService` 加 sort 白名单解析（内部三常量枚举，
      非法值抛与 `Paging` 同款校验失败 → `fieldErrors field=sort`）；聚合排序走派生表 SQL
      （`LEFT JOIN (… GROUP BY postId)` + `COALESCE(cnt,0) DESC`，谓词引用 tasks 2.4 既有常量，
      缺省路径的 SQL/绑定槽一字不改）；游标模式遇聚合排序先拒后解析（400 `INVALID_CURSOR`
      同一文案，design D5 分界）；`PostsFeedController` 加 `@RequestParam(required=false) sort`
      透传 — 验证：1.1 全绿 + R12 旧用例一字未改仍全绿（git diff 自证用例区无旧行改动）
      —— 2026-12-26 转绿入账：14/14；`git diff --stat` 对 PostsFeedTest.java 为
      118 insertions/0 deletions（纯追加自证）；INVALID_CURSOR 判词改由新增
      `CursorService.invalidCursor()` 单源构造（聚合×游标拒绝与四成因共用一枚文案）
- [x] 1.3 keyset 语义回归确认 [no-test·理由：无新 SQL 路径]：默认排序的游标 keyset、
      撞值破平、到底用例在 1.2 后原样绿；`grep -n 'FACE_SLOT_B\|("posts"' PostsFeedService.java`
      确认绑定槽仍 `("posts","")`（在途游标不作判据改） —— 2026-12-26 入账：S12.4 撞值破平、
      S12.5 到底、S12.7 混给三用例原样绿；grep 见 FACE/FACE_SLOT_B 定义未动，
      parse/create 两处调用仍 `cursors.parse(FACE, FACE_SLOT_B, …)`

## 2. 契约门（形状零漂移）

- [x] 2.1 `contract/ResponseShapeWhitelistTest` **不加不改任何键集**（S13.9 的门是"它绿着
      不变"）；重生成 `backend/src/test/resources/openapi/contract.snapshot.json`
      — 验证：`mvn test -Dtest='contract.*'` 全绿且快照 diff **只有** `/api/v1/posts` 的
      `parameters` 新增 `sort`（`paths`/`operations` 计数不变；多一处都要人工解释）
- [x] 2.2 全量后端：`mvn test` 全绿（重点 `community.*`、`contract.*`、`config` 安全用例）

## 3. 前端：lib 拼串 + BFF 透传钉（红→绿）

- [x] 3.1 先写红测试：`frontend/tests/posts.test.ts` 加 `postsFeedQuery` sort 三例
      （缺省不发 `sort=`、显式必发、与 cursor/page 并存时拼串位置确定）；
      `frontend/tests/posts-feed-bff.test.ts` 加 `?sort=upCount&size=5` 上游 URL 原样断言
      （design D6：给"零改动"发一张可回看的门票） — 验证：`npx vitest run posts` 红
- [x] 3.2 实现 `lib/posts.ts`：`postsFeedQuery` 入参加可选 `sort`（缺省不发参，R12 旧用例
      不动仍绿）+ `fetchPostsFeed` 透传；BFF 路由零改动 — 验证：3.1 绿 +
      `npm run typecheck` + `npm run test` 全绿

## 9. 收尾

- [x] 9.1 登记核对：`openspec/specs/error-codes.md` 的 `INVALID_CURSOR` 行适用面补
      "聚合排序 × 游标组合拒绝（R13）"；确认**无新码无新桶无新配置**；`VALIDATION_FAILED`
      行不动 — 验证：文档内引用路径全部存在
- [x] 9.2 `sh scripts/check.sh` 全绿（结构门 + mvn test + tsc + vitest）—— 2026-12-26 12:35
      RESULT: PASS（surefire 报告 mtime 12:35 证实 mvn 真跑；此前手工全量 326/0fail/5skip）
- [x] 9.3 活体取证（**先征询用户再起服务**，2026-12-26 用户批准"按建议取证"）。
      环境：mysqld(8.4)+backend `mvn spring-boot:run`(:8090)+frontend `next dev`(:3000)，
      证据一律经 :3000 BFF。种子 4 帖（id 前缀 `0f13ee0`，publishedAt 分档）、
      临时账号 `r13ev-1/2@x.com`（BFF register），写操作全走 BFF 实况通道：
      票 A×2、B×1、D×1（PUT /posts/{id}/vote 全 200）；A 发 3 顶层（其中 1 条
      DELETE /comments/{id} 软删 204）+2 回复、B 发 1 顶层（全 201）。
      ① `?sort=upCount&size=50` → 种子序列 `A(2/2) B(1/1) D(1/0) C(0/0)`，与投票实况一致、
      无票 C 沉底不插队、同票 B>D（publishedAt 破平）、展示值即排序基数；
      ② `?sort=commentCount&size=50` → `A(2) B(1) C(0) D(0)`：软删未计、回复未计、
      零评论两帖按 publishedAt C>D 破平；`nextCursor=null` 且 `total=16` 真值（S13.6）；
      ③ 缺省页签出的合法 `nextCursor` × `sort=upCount` 与 × `sort=commentCount` 均
      400 `INVALID_CURSOR` 同一文案 "Cursor is invalid or expired."、无 data 键；
      ④ 缺省路径形状五键/七键精确不变、`cursor` 页 == `page=2` 页（同游标在缺省序仍可续，
      绑定槽未动——与 1.3 的 grep/旧用例互证）；backend 直读 `Cache-Control:
      public, max-age=0, s-maxage=60` 原样；⑤ `sort=views`/`sort=`/`sort=upCount%20desc`
      均 400 `VALIDATION_FAILED` 且 `fieldErrors[0].field="sort"`。
      复原：FK 检查会话内关断后删净种子/评论/票/临时账号（自引用 fk_comment_parent
      逐行删会卡父行，登记为环境事实），复核 posts 回到 12、users 回到 30、
      种子评论/票为 0。服务已停、端口 8090/3000 已释放 — 验证：证据写进本文件（上段），
      取证数据复原。原要求"④改前签的 nextCursor 改后仍可续"无法事后重放（改前二进制
      已不在），以等价证据抵：绑定槽与五段 payload 未动（1.3 grep + R12 游标用例
      一字未改全绿）+ 活体游标续页同序（上段④）
- [x] 9.4 三方对照（spec ↔ 测试 ↔ 实现）与自审；`openspec/changes/README.md` 从"进行中"
      移入"已归档"、`openspec/specs/community/spec.md` 合入 R13 + MODIFIED R12、目录移入
      `openspec/changes/archive/<date>-add-post-list-sorting/`、两个 README 索引同步
      — 验证：复跑 `sh scripts/check.sh` 全绿 + 全仓无残留旧路径引用
      — 入账：三方对照逐条过——S13.1/2/3（聚合序+破平）↔ upCount/commentCount 两用例 ↔
      `SELECT_BY_UP/COMMENTS + ORDER_BY_UP/COMMENTS`；S13.4（total 恒等）↔ 四查询循环用例 ↔
      两路共用 `total()`；S13.5（组合拒绝）↔ `aggregateSortRejectsCursorWithoutDegradation` ↔
      `load` 内先于 `cursors.parse` 抛 `CursorService.invalidCursor()`；S13.6（`nextCursor` 恒
      `null`）↔ `aggregateSortNeverEmitsCursorEvenWithMorePages` ↔ `loadAggregate` 五参构造末位
      `null`；S13.7（非法 sort）↔ `invalidSortIsValidationFailureNotSilentDefault` ↔
      `parseSort` default 分支；S13.8（缺省零漂移）↔ R12 八用例一字未改全绿 + 快照纯 +sort ↔
      `loadDefaultOrder` 为 R12 SQL 逐字搬移；S13.9/10（前端拼串/BFF 透传）↔ posts.test +2 /
      posts-feed-bff +1 ↔ `postsFeedQuery` sort 位序。目录 `git mv` 入
      `archive/2026-12-26-add-post-list-sorting/`；`changes/README.md` 删进行中条目、
      新增归档条目、R 号注记改"R13 已随归档占用"；`specs/README.md` community 行补
      R13 合流；全仓 grep `changes/add-post-list-sorting` 零命中（`PostsFeedTest` 内为
      change-id 注记非路径）；复跑 `sh scripts/check.sh` → **`RESULT: PASS`**
      （12:52，四节全 ok、EXIT:0）
- [ ] 9.5 提交（实现与文档归档可分两个 commit）

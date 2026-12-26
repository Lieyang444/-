# Tasks: add-post-list-sorting

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 零迁移、零新错误码、零新配置、零新依赖（`sort` 两码均已在册；MySQL 未运行，
> 后端接口测试需先拉起 mysqld——见 harness/env.md）。

## 1. 后端：sort 解析 + 三 ORDER BY（红→绿）

- [ ] 1.1 先扩红测试 `backend/src/test/.../community/PostsFeedTest.java`（MockMvc，匿名）：
      S13.2 构造 A(2 up)/B(1 up 较新)/C(无票最新)/D(1 up 与 B 破平) 后 `sort=upCount` 序列
      A,B,D,C 且项 `upCount` 即排序基数；S13.3 造"3 顶层评论挂 2 回复、1 软删"帖与"1 评论"帖
      `sort=commentCount` 序 2 在前；S13.4 三排序 offline 同剔除 `total` 同数；
      S13.5 合法游标 × `sort=upCount` → 400 `INVALID_CURSOR` 同一文案、缺省时同游标仍可用；
      S13.6 `sort=commentCount&page=1&size=5` → 200 且 `nextCursor=null` 而 `total` 为真实数；
      S13.7 `sort=views`/`sort=`/`sort=upCount desc` → 400 `VALIDATION_FAILED`
      `fieldErrors[].field="sort"`；`size=500` 在聚合排序下仍钳 100
      — 验证：`mvn test -Dtest=PostsFeedTest` 红（新用例 400/序错，R12 旧用例仍绿——
      红只许来自新断言）
- [ ] 1.2 实现（design D1/D3）：`PostsFeedService` 加 sort 白名单解析（内部三常量枚举，
      非法值抛与 `Paging` 同款校验失败 → `fieldErrors field=sort`）；聚合排序走派生表 SQL
      （`LEFT JOIN (… GROUP BY postId)` + `COALESCE(cnt,0) DESC`，谓词引用 tasks 2.4 既有常量，
      缺省路径的 SQL/绑定槽一字不改）；游标模式遇聚合排序先拒后解析（400 `INVALID_CURSOR`
      同一文案，design D5 分界）；`PostsFeedController` 加 `@RequestParam(required=false) sort`
      透传 — 验证：1.1 全绿 + R12 旧用例一字未改仍全绿（git diff 自证用例区无旧行改动）
- [ ] 1.3 keyset 语义回归确认 [no-test·理由：无新 SQL 路径]：默认排序的游标 keyset、
      撞值破平、到底用例在 1.2 后原样绿；`grep -n 'FACE_SLOT_B\|("posts"' PostsFeedService.java`
      确认绑定槽仍 `("posts","")`（在途游标不作判据改）

## 2. 契约门（形状零漂移）

- [ ] 2.1 `contract/ResponseShapeWhitelistTest` **不加不改任何键集**（S13.9 的门是"它绿着
      不变"）；重生成 `backend/src/test/resources/openapi/contract.snapshot.json`
      — 验证：`mvn test -Dtest='contract.*'` 全绿且快照 diff **只有** `/api/v1/posts` 的
      `parameters` 新增 `sort`（`paths`/`operations` 计数不变；多一处都要人工解释）
- [ ] 2.2 全量后端：`mvn test` 全绿（重点 `community.*`、`contract.*`、`config` 安全用例）

## 3. 前端：lib 拼串 + BFF 透传钉（红→绿）

- [ ] 3.1 先写红测试：`frontend/tests/posts.test.ts` 加 `postsFeedQuery` sort 三例
      （缺省不发 `sort=`、显式必发、与 cursor/page 并存时拼串位置确定）；
      `frontend/tests/posts-feed-bff.test.ts` 加 `?sort=upCount&size=5` 上游 URL 原样断言
      （design D6：给"零改动"发一张可回看的门票） — 验证：`npx vitest run posts` 红
- [ ] 3.2 实现 `lib/posts.ts`：`postsFeedQuery` 入参加可选 `sort`（缺省不发参，R12 旧用例
      不动仍绿）+ `fetchPostsFeed` 透传；BFF 路由零改动 — 验证：3.1 绿 +
      `npm run typecheck` + `npm run test` 全绿

## 9. 收尾

- [ ] 9.1 登记核对：`openspec/specs/error-codes.md` 的 `INVALID_CURSOR` 行适用面补
      "聚合排序 × 游标组合拒绝（R13）"；确认**无新码无新桶无新配置**；`VALIDATION_FAILED`
      行不动 — 验证：文档内引用路径全部存在
- [ ] 9.2 `sh scripts/check.sh` 全绿（结构门 + mvn test + tsc + vitest）
- [ ] 9.3 活体取证（**先征询用户再起服务**）：起 dev，curl 经 :3000 BFF 取①`?sort=upCount`
      序与投票实况一致（临时账号投 2 票造 A，取完删净）；②`?sort=commentCount` 沉底与
      破平；③`cursor` × `sort=upCount` → 400 `INVALID_CURSOR`；④缺省序响应与改前逐字段
      一致（同参数两跑，游标在途不作废：改前签的 `nextCursor` 改后仍可续）；
      ⑤`sort=views` → 400 且 `fieldErrors[0].field="sort"` — 验证：证据写进本文件，
      取证数据复原
- [ ] 9.4 三方对照（spec ↔ 测试 ↔ 实现）与自审；`openspec/changes/README.md` 从"进行中"
      移入"已归档"、`openspec/specs/community/spec.md` 合入 R13 + MODIFIED R12、目录移入
      `openspec/changes/archive/<date>-add-post-list-sorting/`、两个 README 索引同步
      — 验证：复跑 `sh scripts/check.sh` 全绿 + 全仓无残留旧路径引用
- [ ] 9.5 提交（实现与文档归档可分两个 commit）

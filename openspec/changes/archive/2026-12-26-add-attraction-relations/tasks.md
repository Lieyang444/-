# Tasks: add-attraction-relations

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 裁决依据 design.md D1–D10；判定顺序见 D2。本期后端 only（D9），无前端任务段。

## 1. 数据层

- [x] 1.1 `V18__attraction_relations.sql`：`attraction_posts`（复合 PK `(attractionId,postId)`、
      `sortOrder SMALLINT NOT NULL`、`createdAt DATETIME(3)`、双向 FK、
      `idx_ap_attr_order(attractionId,sortOrder)` + `idx_ap_post(postId)`）＋
      `ALTER TABLE attractions ADD description VARCHAR(300) NULL`；
      SchemaMigrationTest 补断言（版本清单 +"18"、表形、加列）（红→绿）
      — 验证：`mvn test -Dtest=SchemaMigrationTest`
- [x] 1.2 `db/seed/V19__seed_attraction_relations.sql`：34 篇 description 人工短句 +
      V6 种子帖 ↔ 对应景点互挂（V10/V17 同法，不写解析器）[no-test]（种子不进 test profile；
      **撇号 `''` 转义**——V17 事故登记）
      — 验证：dev 库 `SELECT COUNT(*)` ＋ description 非空计数=34 ＋ 抽查 sortOrder 连续

## 2. 关联写面（guides R10）

- [x] 2.1 `AttractionRelationsTest` 红（admin 面）：operator 门 401/403；GET 回显
      （`{postId,title,sortOrder}` 升序、无挂链 `[]`）；PUT 整组替换 200（sortOrder=0..n-1 重排、
      空数组清空、连发两次**行级字节一致**）；未知景点 id → 404（S5.8 统一码；
      "未知 id + 坏 items → 404 赢"存在性先行钉 ＋ "未知 id + 顶层未知键 → UNKNOWN_FIELD 赢"
      控制器分诊恒先钉）；64KB → 413；`MALFORMED_REQUEST`；UNKNOWN_FIELD（顶层白名单仅 items）
      — 验证：新用例红态输出留档
- [x] 2.2 同测试类补校验矩阵红：>10 → `TOO_MANY_POSTS`；`postId` 不存在 → `POST_UNKNOWN`
      （非法 uuid 形状同码）；组内重复 → `DUPLICATE_POST_ID`；元素非对象；多违例一次报全；
      **offline 帖允许挂链**（挂链 200，公开面不露出）— 验证：红态
- [x] 2.3 实现转绿：`AdminContentController` GET/PUT `/attractions/{id}/posts` ＋
      `AdminContentService`（D2 判定顺序；单事务 DELETE-then-INSERT；BodyFields/common 复用，
      R9 同构）— 验证：2.1/2.2 全绿

## 3. 双向读投影

- [x] 3.1 景点详情 `GuidesService.detail`：聚合末键 `relatedPosts:[{id,title,publishedAt}]`
      （sortOrder 升序、恒数组、`status<>'offline'` 单源谓词、PUT 后即时生效）；
      同批红→绿：draft 景点 404 字节一致不破（关联零泄露）、无关联 `[]`
      — 验证：新增读用例红→绿
- [x] 3.2 home R5 `PostsController.detail`：末键 `attractions:[{slug,nameEn,cityCode}]`
      （仅 published 景点、`createdAt DESC, slug ASC`、LIMIT 10、恒数组）；
      红→绿用例含"挂 draft 景点不露出"与 S5.2 三态字节一致不破 — 验证：红→绿
      补（5.2 全量抓到）：本项漏改既有锚点 `home/HomeFeedTest.s5_1`——它按 MODIFIED 前的十键
      `containsExactlyInAnyOrder` 钉详情形状，新键进来必红（"新用例绿 ≠ 既有锚点已同步"）。
      已补末键并顺带钉"无挂链恒 `[]`"，键内容口径仍归 `AttractionRelationsTest` 单点负责。

## 4. 列表排序（guides R11）

- [x] 4.1 `GuidesSortTest` 红：缺省 与 `sort=publishedAt` 逐字节同现状（部署前形态的合法游标
      照常可用；此时带 `page`/`size` → 400 `VALIDATION_FAILED` field=参数名）；
      非法 sort（`pv`/空串/`nameEn desc`）→ 400 field=sort；`sort=nameEn&cursor={c}` →
      400 `INVALID_CURSOR`；`sort=nameEn` 排序确定序（nameEn ASC, id ASC）＋ offset 分页
      （page≥1、size1–20、越界 400、`nextCursor:null`、越过末尾空 items、city/tag 筛选共存）
      — 验证：红态留档 ✅ 8/8 红（`Tests run: 8, Failures: 8`）。**红态取证推翻本项判据一处**：
      游标 payload 第五段是"签发时刻+15min"（`CursorService.create`），两次请求各签一次 →
      整响应体字节相等在 S11.1 这里物理上不成立。改钉三条递进口径：items 数组字节一致 +
      隐去 nextCursor 令牌后响应体一致 + 游标前四段（绑定A/绑定B/排序键/id）同源
      （即 sort 未进 HMAC 绑定槽、绑定仍是 (city,tag)），另加双向交叉用游标 200 钉"两条拼写同一条 SQL"。
      同时钉下：offset 轨 `size=21` 是 400 不是钳制（与 community `Paging` 钳制的有意差异，D5）；
      `city=XX-YY&sort=pv` → 只报 city（继承 S1.4 既有裁决顺序，筛选值先判，既有响应零改动）
- [x] 4.2 实现转绿：`GuidesController` 参数分诊 ＋ `GuidesService.list` 双轨（**缺省路径 SQL
      一字不改**为验收条件，diff 复核）— 验证：4.1 全绿 ＋ 既有 GuideCursorTest/GuidesQueryTest 不破
      ✅ `mvn test -Dtest=GuidesSortTest,GuidesQueryTest,AttractionRelationsTest,AdminGuidesTest,
      AttractionImagesTest,GuidesPvTest` → `Tests run: 54, Failures: 0, Errors: 0`。缺省路径**发出
      的 SQL 文本与绑定槽零改动**：`LIST_COLUMNS` 常量 + `appendFilters` 是文本原样搬迁
      （community `PostsFeedService.SELECT_COLUMNS` 同法——两条 SQL 迟早一条改了另一条没改），
      S1.1/S1.5 旧用例即零漂移哨兵。判定顺序落定：筛选值（city/tag，既有）→ sort 白名单 →
      offset 轨页参数越界 → 游标组合（INVALID_CURSOR）。
      注：`GuideCursorTest` 已随 add-post-list-stats-pagination 合并为 `common/CursorServiceTest`
      （GuidesQueryTest S1.5 注释仍写旧名），其绿由 5.2 全量覆盖。

## 5. 契约门

- [x] 5.1 ResponseShapeWhitelistTest 键集（详情 `attraction.description`/聚合 `relatedPosts`；
      posts 详情 `attractions`；admin posts GET/PUT 形状）；contract.snapshot/OpenAPI 重生成
      （新路径 + `sort/page/size` 参数 + `description` 字段）— 验证：白名单与快照用例绿
      ✅ 新增 `attractionRelationsExposeExactlyWhitelistedKeys`：聚合四键
      `{attraction,guide,publishedAt,relatedPosts}` ＋ attraction 块十二键（description 在
      nameZh 后）＋ guide 块九键 ＋ relatedPosts 项三键 ＋ admin posts GET/PUT `{items}` ×
      `{postId,title,sortOrder}` ＋ 帖详情十一键（`DETAIL_KEYS` 末键新增 `attractions`，
      前十键零位移）；`mvn test -Dtest=ResponseShapeWhitelistTest` →
      `Tests run: 12, Failures: 0, Errors: 0`
      ✅ 快照先红（56 处，全部"新增"零删除）→ `-Dopenapi.snapshot.update=true` 重生成，
      diff `162 insertions(+) / 0 deletions`，逐行复核只含两组：`/api/v1/admin/attractions/
      {id}/posts` 的 get/put 整块 + `/api/v1/attractions` 的 `sort`/`page`/`size` 三个 query 参数。
      **本项判据修正一处**：tasks 原文把 `description` 字段列为"OpenAPI 重生成"的产物——不成立。
      详情面响应是 `Map<String,Object>`，springdoc 只能推成 `type:object, additionalProperties:{}`
      （本类 Javadoc 记的同一根因），响应字段在快照里**物理上不出现**（已 grep 证零命中）。
      字段级新增的闸门只有 ResponseShapeWhitelistTest 这一层，5.1 的两道门因此不可互相替代。
- [x] 5.2 `mvn test` 全量绿 — 验证：全量输出 0 fail
      ✅ `mvn test` → `Tests run: 405, Failures: 0, Errors: 0, Skipped: 5`，BUILD SUCCESS
      （Skipped 5 为既有跳过项，非本 change 引入）。首跑 1 fail 即上记 `HomeFeedTest.s5_1`
      漏同步，补键后转绿。

## 6. 性能

- [x] 6.0 [no-test] 压测豁免（design D10：PK 前缀/反查常数行、写在 admin 门内）

## 9. 收尾

- [x] 9.1 `error-codes.md` 零变更确认（顶层码零新增，D6）
      — 验证：`git status` 对 `openspec/specs/error-codes.md` 零改动 ✅（`git diff --stat --
      openspec/specs/` 输出为空：整个 `specs/` 目录在本 change 实施期零改动，
      `TOO_MANY_POSTS`/`POST_UNKNOWN`/`DUPLICATE_POST_ID` 均为 fieldErrors 级 code，不入顶层码表）
- [x] 9.2 `sh scripts/check.sh` PASS — 验证：RESULT: PASS
      ✅ 四节全 `[ok]`，`RESULT: PASS`（第 4 节含 `backend: mvn test` 405 全绿 +
      `frontend: tsc --noEmit` + `frontend: vitest`）
- [x] 9.3 活体取证（**先经 AskUserQuestion 用户同意才动手**）：admin PUT posts → 景点详情
      relatedPosts（offline 过滤）→ 帖详情 attractions（draft 景点不露出）→ 违例抽样
      （POST_UNKNOWN/TOO_MANY_POSTS/sort=pv）→ sort=nameEn 首页 ＋ 组合 INVALID_CURSOR →
      取证数据复原（挂链集合回到取证前态）— 验证：链路逐项留档
      ✅ 用户选"执行取证"。实链路 dev :8090（单服务——本期后端 only，无前端渲染环节）：
      ①**V18/V19 dev 首启**：Flyway `Migrating … to version "18 - attraction relations"` +
      `"19 - seed attraction relations"`，`now at version v19`；库内 description 非空 34/34、
      挂链 12 行（V17 撇号事故同法复查：种子含 `Xi''an` 的行走完 HTTP 无炸裂）；
      ②operator 门：无 token admin GET → 401；白名单内 GET 回显 `{items:[{postId,title,sortOrder}]}`；
      ③PUT 整组替换（原帖 + offline 帖 + resolved 帖）200，sortOrder 重排 0..2；
      ④景点详情末键 `relatedPosts` **只 2 项**（offline 帖不露出、sortOrder 升序、项三键），
      `description` 出中文种子短句、attraction 块十二键 description 紧随 nameZh；
      ⑤帖详情末键 `attractions` = `[{slug,nameEn,cityCode}]`，同帖另挂的 **draft 景点不露出**
      （只回 yu-garden / the-bund），十一键既有顺序零位移；
      ⑥违例抽样：不存在的 postId → `POST_UNKNOWN`（`items[1].postId`）、11 条 →
      `TOO_MANY_POSTS`（field=items）、组内重复 → `DUPLICATE_POST_ID`、顶层多余键 →
      `UNKNOWN_FIELD`（恒先于存在性）、未知景点 id → 404 统一码；
      ⑦排序双轨：缺省轨 20 项 + nextCursor 翻页照常（部署前形态零改动）、`sort=pv` → 400
      field=sort、`sort=nameEn` p1/p2 严格 nameEn ASC 且 `nextCursor:null`、offset 参数落到
      缺省轨 → 400 `Only supported with sort=nameEn.`、`size=21` → 400（不钳制）、
      `sort=nameEn` + 游标轨游标 → `INVALID_CURSOR`；`sort=publishedAt` 与缺省**items 数组逐字节
      相同**、隐去游标令牌后响应体相同、游标绑定槽仍 `['','']`（sort 未进 HMAC 绑定）；
      ⑧复原：临时帖/临时景点删除、yu-garden 挂链回到 1 行 `sortOrder=0` +
      `createdAt=2026-12-24 05:04:00.000`（取证前原值）、全表回到 12 行、取证账号删除。
      QA 服务已停 ✅
- [x] 9.4 归档：delta 合入 `specs/guides`（R10/R11 ADDED、R2/R6 整块替换、模块边界补
      ⑩关联 ⑪排序、数据结构节补 V18 表形+V19 种子、测试锚点 +`AttractionRelationsTest`/
      `GuidesSortTest`、验收行）＋ 合入 `specs/home`（R5 整块替换、测试锚点、合流自注记）；
      双 README 索引同步（changes/README 进行中→（无）＋R 号位段补 guides R10/R11＋归档长条目；
      specs/README guides/home 两行）；目录 `git mv` 入 `changes/archive/<date>-add-attraction-relations/`
      — 验证：check.sh 复跑绿 ＋ 旧路径 grep 零命中
      ✅ 合入完成：`specs/guides`（头注合流自注记 + 测试锚点 + 模块边界 ⑩关联/⑪排序 +
      R2 S2.1/S2.2/S2.6 扩写与新增 S2.9 + R6 description 行与关联 PUT 行 + 整块 ADDED
      R10（S10.1–S10.5）/R11（S11.1–S11.4）+ 数据结构关联段（复合 PK 语义 + V19 撇号转义）+
      验收行）；`specs/home`（头注合流自注记与"写面归 guides R10"分工 + 测试锚点补
      AttractionRelationsTest + R5 S5.1 十一键与 `attractions` 口径 + S5.2 补注）；
      双 README（changes/README 进行中→（无）＋ R 号位段补 guides R10/R11 ＋ 归档长条目；
      specs/README guides/home 两行）；目录已入 `changes/archive/2026-12-26-add-attraction-relations/`
      （原目录未入过库，`mv` 即等价 `git mv`）。复跑 `sh scripts/check.sh` → **RESULT: PASS**
      且第 3 节显示 `(无进行中 change)`；`grep -rn "changes/add-attraction-relations"` 全仓零命中
- [x] 9.5 提交（实现与文档归档分两笔）
      — 验证：实现笔 `feat: …（add-attraction-relations tasks 1.x–6.x）`；
      归档笔 `docs(openspec): …并归档 add-attraction-relations（tasks 9.x）`
      ✅ 两笔落地（笔次顺序即依赖顺序：先实现后文档）：实现笔 `411d49b`——14 文件（V18/V19 迁移与种子、
      guides 关联读写 + 双轨排序、home `attractions` 投影、admin 挂链端点、
      `AttractionRelationsTest`/`GuidesSortTest` 新增、白名单与 OpenAPI 快照、
      `AbstractIntegrationTest`/`SchemaMigrationTest` 锚点）；归档笔 4 改（双 README ＋
      `specs/guides`/`specs/home`）＋ 本目录整体入库。
      提交后 `git status --short` 工作树干净，`git log --oneline -2` 可见两笔相邻。

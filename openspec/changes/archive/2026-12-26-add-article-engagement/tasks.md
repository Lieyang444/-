# Tasks: add-article-engagement

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 裁决依据 design.md D1–D9；判定顺序六步见 design「判定顺序」段。本期后端 only，无前端任务段。
> 命令统一 `cd backend && mvn -o -B test -Dtest=<类名>`；阶段收尾跑 `sh scripts/check.sh`。
> 红态一律留档（把失败断言原文写进本文件该项的证据位），不允许"新用例绿 ≠ 既有锚点已同步"。

## 1. 数据层与基建搬家

- [x] 1.1 `backend/src/main/resources/db/migration/V20__article_engagement.sql`：
      `article_comments`（九列一次建齐：`id/articleId/userId/parentCommentId/content/verified/
      createdAt/updatedAt/deletedAt`，`KEY idx_ac_article(articleId,createdAt)` +
      `idx_ac_parent(parentCommentId,createdAt)`，FK→articles/users/自身）、
      `article_votes`（复合 PK `(userId,articleId)` + `value ENUM('up','down')` + `idx_av_article`）、
      `article_favorites`（复合 PK `(userId,articleId)` + `idx_af_user(userId,createdAt)`）。
      **FK 一律不带 CASCADE**（design D9）。头注释按 V13/V14 同法写明"两套表勿混"与列风格出处。
      `SchemaMigrationTest`：号位清单 `containsExactly(..., "18")` → 追加 `"20"`（不追加则启动期即红），
      并新增 `articleEngagementTablesSchemaInPlace` 用例钉三表列形/PK/索引/三态 FK/ENUM 拒绝/
      复合 PK 撞键/`ON DUPLICATE KEY UPDATE value=VALUES(value)` 改票仍同一行（红→绿）
      — 验证：`mvn -o -B test -Dtest=SchemaMigrationTest`（先红：表不存在/号位不含 20）
      ✅ 红→绿留档。红：`Tests run: 17, Failures: 2`——`migrationsAppliedFromEmptyDatabase:26`
      断言号位集 `could not find ["20"]`（applied 实际到 `"18"` 为止）＋
      `articleEngagementTablesSchemaInPlace:621` `Expecting actual: [] to contain exactly
      ["id:char(36):NO","articleId:char(36):NO",...]`（`article_comments` 列集为空=表不存在）。
      绿：`Tests run: 17, Failures: 0`。**红态期间抓到本测试自身一处缺陷**（非实现缺陷）：
      `article_favorites` 段我直接断"重复收藏撞 PK"，却漏了首次插入那一枪，第一次插当然不撞键——
      补 `INSERT` 后再 `assertThatThrownBy` 才成立；教训与 add-attraction-relations 3.2 同族
      （"断言异常"必须先造出触发它的前置状态）。另：`verified` 用 `SELECT COUNT(*) WHERE verified=0`
      钉而非读回值——`tinyint(1)` 经 JdbcTemplate 直读会被翻译成 `Boolean`（todo 表 `done` 同判例）。
      附带取得 design D9 的 Schema 级证据：`DELETE FROM articles` 在明细存在时抛
      `DataIntegrityViolationException`，清明细后同一条 DELETE 成功。
- [x] 1.2 `support/AbstractIntegrationTest.resetDatabase` 清表清单 +3 行
      （`article_comments` → `article_votes` → `article_favorites`，均在 `DELETE FROM articles` 之前；
      注释写明"计数聚合读的是明细，残留即串数"）[no-test]：基座自身无断言，
      但漏登记会让 3.x 的聚合用例跨用例串数——必须在 1.1 同一笔内落地
      — 验证（偏差记档）：原计划的"3.1 用例连跑两次"当时还不存在，改以"1.1 的 17 个 Schema 用例
      与 1.3 的 31 个用例在同一 JVM 内连跑稳定"作替代证据（`Tests run: 17, Failures: 0` /
      `Tests run: 31, Failures: 0`）；三行 `DELETE` 在 V20 落库前先跑会抛 BadSqlGrammar，
      即清单与迁移必须同笔的机械证明。**3.1 落地后仍须补一次"连跑两次"观察**。
- [x] 1.3 `community/Paging.java` → `common/Paging.java`（design D6，import-only 搬家 + 可见性放宽：
      class、`of(...)`、`Window.offset()`、三常量由 package-private 提为 public）；
      改三个调用方 import（`CommentService:68,81`、`FavoriteService:64`、`PostsFeedService:114,128,163`）、
      `community/PagingTest.java` 随迁、两处 Javadoc 指称（`PostsFeedController.java:38`、
      `GuidesService.java:229`）改为新路径
      — 验证：`mvn -o -B test -Dtest=PagingTest+CommentTest+FavoriteTest+PostsFeedTest` 全绿
      （**口径零变更**：PagingTest 断言集逐条不改，只改包名）
      红：搬家后三参重载漏放宽，`PostsFeedService:[115,38] 无法将类 common.Paging 中的方法
      of 应用到给定类型`——编译期即红（跨包可见性缺口只有编译才暴露，这类"搬家"必须跑编译而非只跑单测）。
      绿：`PagingTest 3 / CommentTest 9 / FavoriteTest 5 / PostsFeedTest 14，Tests run: 31,
      Failures: 0，BUILD SUCCESS`。用 `git mv` 保历史，PagingTest 断言集逐条未改。

## 2. 既有 CRUD 事实回写所需的删除口径（R1）

- [x] 2.1 `post/PostCrudTest` 新增 `deletingArticleClearsItsEngagementRows`（红）：
      raw jdbc 造一篇 published 文章 + 1 条评论 + 1 条回复 + 1 票 + 1 收藏，
      owner Bearer `DELETE /api/v1/articles/{id}` → 204，随后四表 `COUNT(*)` 全为 0，
      且详情/列表不再出现该 id。**必须在 1.1 之后**（FK 已存在，此时删除仍是 500/红）
      — 验证：红态原文留档（预期 500 `INTERNAL_ERROR` 或 FK 违反）
      红态到手（`-Dtest='PostCrudTest#deletingArticleClearsItsEngagementRows'`，`Tests run: 1, Failures: 1`）：
      `PostCrudTest:268 expected: 204 but was: 500`，体 `{"code":"INTERNAL","message":"Something went
      wrong on our side. Please try again later.","traceId":"228f4608e8ec407c81190af352b5f837"}`
      ——顺带纠一处摘要口径：本仓兜底码字面量是 `INTERNAL`，不是 `INTERNAL_ERROR`（写断言时以 `error-codes.md`
      /`GlobalExceptionHandler` 为准，别照抄提案里的写法）。前置断言（明细 2/1/1）在红态是先过的，
      证明红的是删除这一步而非造数失败。
- [x] 2.2 实现转绿：`PostService.delete` 在既有 `@Transactional` 内、`repository.delete(entity)`
      之前按序 `jdbc.update("DELETE FROM article_favorites/article_votes/article_comments WHERE articleId=?")`
      （先子表后父表；`article_comments` 自引用 FK 靠按 articleId 整删覆盖，与 `comments` 同法）。
      判定顺序不变：门（404）→ 归属（403）→ 清理 → 删文章；响应形状零变化（仍 204 空体）
      — 验证：2.1 绿 ＋ `mvn -o -B test -Dtest=PostCrudTest` 全绿
      绿：`Tests run: 10, Failures: 0，BUILD SUCCESS`（新增 1 个 + 既有 9 个，零回归）。
      **与本文原写法的一处偏差（改实现、不改口径）**：`article_comments` 不是一把 `WHERE articleId=?`
      整删，而是两趟——先 `AND parentCommentId IS NOT NULL` 清回复，再按 `articleId` 清其余。
      理由：`fk_ac_parent` 是自引用 RESTRICT，InnoDB 对多行 DELETE 的**行序未定义**，父行若先被处理
      就当场违例；两趟后第二趟只剩 `parentCommentId IS NULL` 的行、不再被任何行引用，任意层深都成立且不赌行序。
      原注释"与 `comments` 同法"站不住——`comments` 侧的删除只出现在 `AbstractIntegrationTest` 的
      `SET FOREIGN_KEY_CHECKS=0` 里，仓内**没有**生产代码删过带回复的评论树，此处是新判例（已在 Javadoc 写明）。
      `PostService` 因此新注入 `JdbcTemplate`（`PostRepository` 无法表达这些 DELETE；判例 `AdminContentService:632/965/1037`）。

## 3. 读面三计数（R7）

- [x] 3.1 `post/ArticleEngagementCountsTest` 红：列表项与详情末三键 `commentCount/upCount/favoriteCount`
      恒为数字；口径三条分别钉死——评论数**只数顶层未删**（回复与软删不计）、`upCount` 只 `value='up'`
      （踩 3 条不涨）、收藏全量行数；**批量 = 单篇**（同页批量聚合的每个数与逐篇详情读到的数相等）；
      **空集合不发 SQL**（列表 0 篇时不出现 `IN ()` 语法错误，`FeedAggregateTest` 同款哨兵）；
      draft 文章与未知 id 仍三态字节同形、不因计数键泄露差异
      — 验证：红态留档（预期键不存在）
      红态：`Tests run: 5, Failures: 3` ——`detailCarriesThreeCountsWithExactCalibers:136` 与
      `listItemsCarrySameCountsAsDetail:171` 都是 `keys(...)` 十二键 `containsExactly` 差三键
      （列表项实形九键，末三键不存在）；`writeEchoKeepsNineKeys:219` 红在
      `commentCount ... expected 5L but was 0L`（缺键读成 0，正是"缺键与 0 在 JSON 里不可分辨"的现场）。
      **另两个用例（`emptyPageNeverReachesInClause`、`draftAndUnknownRemainIndistinguishable`）在红态即绿**：
      它们钉的是实现引入后的副作用（空页递出 `IN ()`、draft 详情多挂计数键），无红可红——与
      add-attraction-relations 3.2 那条"新用例绿 ≠ 既有锚点已同步"是同一族诚实账，此处显式记账。
      另修一处自写缺陷：`comment()` 造回复时把 `parentCommentId` 填成随机 UUID，会撞
      `fk_ac_parent`；改为先插顶层拿回 id 再挂回复（造数也必须走真实外键）。
- [x] 3.2 实现转绿：`post/ArticleCount.java`（投影 `getArticleId()/getCnt()`，design D7）＋
      三条 `WHERE articleId IN (:ids) GROUP BY articleId` 聚合（与单篇详情共用同一份 WHERE，
      design「聚合口径」段）＋ `PostService` 列表侧批量填充、详情侧三条标量；
      **写回显（POST 201/PUT 200）保持九键**（design D5），只在读面拼末三键
      — 验证：3.1 绿 ＋ 用 SQL 计数交叉核对三条数（测试内 jdbc 断言即可）
      绿：`Tests run: 5, Failures: 0`。落点与本文有出入，按仓库既成模式收敛：
      三条聚合挂在**既有 `PostRepository`**（`@Query(nativeQuery=true)` + `default` 空集合短路，
      逐条照搬 `community/VoteRepository:57-64`）而非新建仓储——3.2 未点名新仓储文件，而
      4.3/5.2 各自的 `ArticleCommentRepository`/`ArticleVoteRepository` 负责行读写与列表，
      计数只此一份，避免"评论数有两处定义"。详情侧不写标量版 SQL：传一个单元素集合走**同一条**
      聚合（`getPublished`），S7.3 的"同源"由此变成结构性事实而非纪律。
      新文件三个：`ArticleCount`（投影 + `asMap`/`orZero`）、`PostReadDTO`（十二键记录，键序即契约）、
      `PostReadResponse`（详情专用响应）；`PostListResponse` 的项类型由 `PostDTO` 改 `PostReadDTO`。
      写面三处（POST 201/PUT 200 的 `PostResponse`）零改动，S7.5 因此是可证的而非声称的。
- [x] 3.3 同步既有锚点：`contract/ResponseShapeWhitelistTest` 把 `POST_DTO_KEYS`（九键）拆为
      写回显常量与读面十二键常量（`POST_READ_DTO_KEYS` = 九键 + 末三键），
      `postCrudResponsesExposeExactlyWhitelistedKeys`（`:180-202`）改为 create 用九键、详情与列表项用十二键；
      全仓 `grep -rn "api/v1/articles" src/test` 逐个检查是否还有按九键钉死的旧断言（判例：
      add-attraction-relations 3.2 漏改 `HomeFeedTest`）— 验证：`-Dtest=ResponseShapeWhitelistTest+PostCrudTest` 全绿
      grep 结果只有三个文件命中：白名单测试（改两处常量引用）、`PostCrudTest`
      （`anonymousDetailReturnsPublishedPost` 的详情九键断言 → 十二键，DisplayName 同步）、
      以及本 change 新写的 `ArticleEngagementCountsTest`。前端零命中（详情页参与面尚未实现，已登记为后续项）。
      绿：`-Dtest=ResponseShapeWhitelistTest,PostCrudTest,ArticleEngagementCountsTest` →
      `12 + 10 + 5 = Tests run: 27, Failures: 0`。
      ⚠ **踩坑记档**：`-Dtest` 的多类分隔符是**逗号**，不是 `+`——写成 `A+B` 会得到
      `No tests matching pattern ... were executed!`（本文 1.3/3.3 原文的 `+` 皆按此读）。
      **已知在飞的红灯**：`OpenApiContractSnapshotTest.s3_1` 现已因详情/列表 schema 变化失败
      （"契约与已提交快照不一致"），这是 7.2 的活，故意留到九条端点全部落地后一次重生成 + 人工审 diff，
      避免中途生成两份快照把真正的 diff 淹掉。

## 4. 评论面（R2/R3/R4）

- [x] 4.1 `post/ArticleCommentTest` 红（写面）：Bearer 发顶层评论 201 七键；
      body 白名单仅 `{content,parentCommentId}`（未知键 → `UNKNOWN_FIELD`）、`MALFORMED_REQUEST`、
      空/超长 content → `VALIDATION_FAILED`；门先于一切（draft/未知/非法形状三态 404
      `ARTICLE_NOT_FOUND` **字节同形**，且**不得**出现 `POST_NOT_FOUND`）；
      `parentCommentId` 三种非法（不存在 / 已软删 / 属于别的文章）→ **400 字段级**（`fieldErrors`
      含该字段名）而非 404（community S6.3 判例）
      — 验证：红态留档
      红态（4.1+4.2 一次写全 9 个用例，`Tests run: 9, Failures: 9`），两种签名都是"端点还不存在"：
      写侧 `{"code":"NOT_FOUND","message":"Resource not found."}`（无 handler 的通用 404，
      与 `ARTICLE_NOT_FOUND` 不同码，所以门用例也是红的）、匿名读侧
      `{"code":"AUTH_REQUIRED",...}`（路径未进 `PERMIT_ALL_GET`，还没走到 handler）。
      红态期间修掉两处自写缺陷：`fieldErrors(String)` 助手形参误写成 `JsonNode`（5 处调用编译不过）；
      `verified` 又想直读列值——改回 `SELECT COUNT(*) … AND verified = 0` 等值计数（同 1.1 教训）。
- [x] 4.2 同测试类补读面与软删红：`GET /articles/{id}/comments` 匿名 200，容器恰四键
      `{list,total,page,size}`、项恰七键、`createdAt ASC, id ASC`、软删行排除、只回顶层；
      page/size 走 `common/Paging`（缺省 20、超限**钳制**、非法 → 400 field=参数名）；
      `GET /article-comments/{id}/replies` 匿名分页同形，且**父体已软删仍可读到回复**（S8.4）；
      `DELETE /article-comments/{id}`：作者本人 204 且 `deletedAt` 非空（行仍在）、
      非作者 403 `FORBIDDEN`、对不存在/非法形状/已软删三态 404 `COMMENT_NOT_FOUND` **字节同形**
      — 验证：红态留档
      同上，读面三用例（顶层列表、分页矩阵、回复面）与软删两用例全在 4.1 那一枪里红。
      造数刻意为排序与排除服务：`createdAt` 用显式 `Timestamp.valueOf(LocalDateTime)` 逐分钟递增
      （`Instant.now()` 连插会同毫秒，测不出 `createdAt ASC` 而只会得到偶发红）。
      软删断言钉三件事：HTTP 204 空体、`SELECT COUNT(*)` 仍 1（软删不是物理删）、
      `deletedAt` 非空，外加 R7 的 `commentCount` 与顶层列表同时消失——S4.1 的"三处一起变"。
- [x] 4.3 实现转绿：`post/ArticleAccessGate`（JdbcTemplate 直查 `SELECT status FROM articles WHERE id=?`，
      照 `PostAccessGate` 形态，非法形状与不存在与 draft 三态同 `ARTICLE_NOT_FOUND`）＋
      `ArticleCommentRepository`/`ArticleCommentService`/`ArticleCommentController`＋响应类；
      列名 `content` 与 posts 侧 `bodyMd` 的差异在 DDL 与 DTO 层写注释钉住（别再照抄错列名）
      — 验证：4.1/4.2 全绿
      绿：`Tests run: 9, Failures: 0` 一次到位；连同受影响面复跑
      `-Dtest=PostCrudTest,ArticleEngagementCountsTest,ArticleCommentTest,ResponseShapeWhitelistTest,SchemaMigrationTest,PagingTest,CommentTest,FavoriteTest,PostsFeedTest`
      → `Tests run: 84, Failures: 0`。
      新增 6 个文件：`ArticleAccessGate`、`ArticleCommentEntity`、`ArticleCommentRepository`、
      `ArticleCommentResponse`（`Data`/`Single`/`Page`）、`ArticleCommentService`、`ArticleCommentController`。
      三处刻意的偏差/收敛：① 门的判据是 `status='published'`（posts 侧排除的是 `offline`），
      与 `PostService#getPublished` 同判据，否则 draft 会从参与面被读出来；
      ② `ARTICLE_NOT_FOUND` 的码与文案收进 `ArticleAccessGate#notFound()` 单一持有处，
      `PostService#notFound` 改为委派——两处各写一份字符串，"字节同形"就只是注释里的一句话；
      ③ 回复面不重走文章门、也不校验父体软删（S3.4），与 posts 侧同形。
      **提前做掉 7.1**：`SecurityConfig.PERMIT_ALL_GET` 补 `/api/v1/articles/*/comments` 与
      `/api/v1/article-comments/*/replies` 两行——不补则 4.2 的匿名读面永远停在 `AUTH_REQUIRED`，
      本步无法转绿；7.1 因此退化为"核对这两行 + 写侧确不在清单"。
      限流门（6.1/6.2）与 OpenAPI 快照（7.2）按排在后，本步不提前塞。

## 5. 投票 / 收藏 / 我的状态（R5/R6）

- [x] 5.1 `post/ArticleEngagementTest` 红：`PUT /articles/{id}/vote` Bearer 200 `{value}`
      （body 白名单仅 `{value}`；`up|down` 之外的值 → `VALIDATION_FAILED`）；改票后
      `article_votes` 仍**恰好一行**且 value 被覆盖；`DELETE /articles/{id}/vote` 204、
      未投过再撤也 204（幂等，与 posts 同口径——**先核对 `VoteTest` 现行口径再写断言，别凭想象**）；
      `POST /articles/{id}/favorite` 首次 201 `{alreadyFavorited:false}` / 重复 **200** `true`
      （EXISTS 预读裁决，不用 affected rows——`FavoriteService:64-68` 原文坑）；
      `DELETE /articles/{id}/favorite` 204、未收藏再撤 204；
      `GET /articles/{id}/engagement` Bearer 200 `{myVote,favorited}`（未投 `myVote:null`）、
      无凭据 401 `AUTH_REQUIRED`；三面门先于一切（三态 404 `ARTICLE_NOT_FOUND` 字节同形）
      — 验证：红态留档
      ✅ 红态到手（`-Dtest=ArticleEngagementTest`，`Tests run: 9, Failures: 8`）。九端点未挂时
      两种签名，都说出"路由根本不存在"而非门在撒谎：
      ① 兜底 404 `{"code":"NOT_FOUND","message":"Resource not found."}` ——
      `firstThenRepeatFavoriteIsIdempotent:200`/`unfavoriteIsIdempotent:225` `expected: 201 but was: 404`、
      `upVoteThenSwitchStaysOneRow:106` `expected: 200 but was: 404`、
      `withdrawIsIdempotent:140`、`repeatedSubmitCannotGrowSecondRow:339`、
      `validatesValueAndCredentials:164` `[{} → {...NOT_FOUND...}] expected: 400 but was: 404`、
      `articleGatePrecedesAllThreeFaces:308` `expected: "ARTICLE_NOT_FOUND" but was: "NOT_FOUND"`
      （**这条正是本项最想要的红**：三态同形的断言先在"码不对"上失败，证明它真的在拿
      `ARTICLE_NOT_FOUND` 比对，而不是一上来就靠兜底 404 蒙对）；
      ② `engagementReflectsOnlyMyOwnState:248` `Expecting actual: ["code", "message"] to contain
      exactly ["code", "message", "data"]`——`data` 键根本不存在。
      **红态即绿 1 例（显式记账，同 3.1 的处理）**：`engagementRequiresBearer` 在红态就通过——
      `SecurityConfig` 的 `anyRequest().authenticated()` 排在 handler 映射**之前**，游客不带
      Bearer 时连"路由不存在"都看不见，直接 401 `AUTH_REQUIRED`。它钉的是"该端点不属公开读"，
      这一条在红态已成立；它的 `data` 形状由 `engagementReflectsOnlyMyOwnState` 负责，那里红着。
      取红前先踩两处**测试自身**缺陷（编译期/写时就地修，非实现缺陷）：
      `countDetailField` 调 `send` 未声明 `throws Exception` → `未报告的异常错误 java.lang.Exception`；
      以及对 `article_votes.updatedAt` 做断言——**V20 两表都只有 `createdAt` 一列**，照抄
      `comments` 的列形就会凭空造列。教训与 1.1 同族：断言前先看本表 DDL。
- [x] 5.2 实现转绿：`ArticleVoteRepository`（`ON DUPLICATE KEY UPDATE value=VALUES(value)`）+
      `ArticleFavoriteRepository`（`ON DUPLICATE KEY UPDATE createdAt=createdAt` + EXISTS）+
      两 service + 两 controller，复用 `BodyFields.parse`/`ApiException`/`Uuid7`
      — 验证：5.1 全绿 ＋ 并发重复提交以复合 PK 兜住（同请求连发两次断言行数=1）
      ✅ 绿：`Tests run: 9, Failures: 0`；受影响面 `-Dtest=ArticleEngagementTest,ArticleCommentTest,
      ArticleEngagementCountsTest,PostCrudTest,ResponseShapeWhitelistTest,SchemaMigrationTest,
      CommentTest,FavoriteTest,VoteTest,EngagementTest,PostsFeedTest,PagingTest` →
      `Tests run: 101, Failures: 0, Errors: 0，BUILD SUCCESS`（community 三面对照 + 契约门 +
      Schema + 删除连带全部未扰动；`ResponseShapeWhitelistTest` 12 用例照绿，说明新端点
      **不在**它的按端点白名单里，"恰好这些键"由 7.3 补，别把这条绿当成契约已登记）。
      新增 12 个文件（全部 `post` 包）：`UserArticleId`（IdClass，刻意不与 `community/UserPostId`
      共用——那边字段叫 `postId`，共用等于抹掉 V20 头注释那条"两套表勿混"边界）、
      `ArticleVoteEntity`/`ArticleFavoriteEntity`（`columnDefinition` 与 V20 逐列对齐，让 dev 的
      `ddl-auto=update` 在既有列上让位）、`ArticleVoteRepository`/`ArticleFavoriteRepository`、
      `ArticleEngagementResponse`（`{value}`/`{alreadyFavorited}`/`{myVote,favorited}` 三封套，
      形状同 community 但**类型不复用**）、`ArticleVoteService`/`ArticleFavoriteService`/
      `ArticleEngagementService`、`ArticleVoteController`/`ArticleFavoriteController`/
      `ArticleEngagementController`。
      **偏差记档 1（tasks 原文"两 service + 两 controller"实为 3+3）**：engagement 是拼两个写侧
      service 的纯读面，塞进 vote 或 favorite 任一侧都会让"读面借用写侧校验"发生，而
      `community` 判例本就是 `EngagementService`+`EngagementController` 独立（D7 同源）。
      **偏差记档 2（`Uuid7` 未用到）**：两表是复合 PK，没有单列 id 需要生成——原文列它是照抄
      评论面时的顺手项，此处无对应物，不为此造第二个 id 源。
      **两处"计数只在一处"的收口**：`ArticleVoteRepository`/`ArticleFavoriteRepository` 都只做
      单点写与单点读，`upCount`/`favoriteCount` 的聚合仍在 3.x 的 `PostRepository` 一处；
      Javadoc 里写明这条边界，防止下期把聚合复制到参与面仓储。
      **限流门刻意未挂**（`RateLimitGate.acquire` 零处）：那是 6.1 的三把新桶，提前塞进 5.2
      会让 6.2 的"今日 articles 零 gate"红态消失。三处 controller 的类注释已标注入口位置。

## 6. 限流三桶（R8）

- [x] 6.1 `RateLimitConfig` 三把新桶 + `application.yml` 三阈值键：
      `article-read-per-min: 120`（四条公开读：列表/详情/评论列表/回复列表）、
      `article-comment-per-min: 10`（POST 评论 + DELETE 评论）、
      `article-engagement-per-min: 60`（vote PUT/DELETE + favorite POST/DELETE + engagement GET）；
      键规则登录 `u:<sub>`、游客 `ip:<XFF 首段>`（照 `PostsFeedController.java:47-48`）
      — 验证：编译 + 6.2 用例
      ✅ 三桶三键落盘（`article-read-per-min: 120` / `article-comment-per-min: 10` /
      `article-engagement-per-min: 60`，`@Value` 均带同名默认值，缺键即启动期红）。
      键构造收在新文件 `post/ArticleRateLimitGate.java`（`acquireUser` = `u:<sub>`、
      `acquireReader` = 登录 `u:<sub>` / 游客 `ip:<XFF 首段>`，无 XFF 回落 `getRemoteAddr()`），
      七个入口各挂一次：`PostController#list/get`、`ArticleCommentController#list/replies`
      （读桶）与 `#create/delete`（评论桶）、`ArticleVoteController` 两面、
      `ArticleFavoriteController` 两面、`ArticleEngagementController`（参与桶）。
      **偏差记档 1（判定顺序）**：design「判定顺序」写的是 门(1) → MALFORMED/UNKNOWN(2) →
      限流(3)，实现是 **限流排在门与解析之前**。理由有三：① 已归档的 `community/RateLimitGate`
      类注把这条写成原则——"调用方都在解析请求体之前调用，超限的代价不该包含一次 JSON 解析或查库"；
      ② design 同一句自称"与 posts 同序"，而 posts 的实际序就是限流在前（`VoteController:41-44`
      `AuthContext → RateLimitGate → BodyFields.parse`，门在 service 里），编号清单才是漂移的那一方；
      ③ 排在门后等于给"拿随机 id 打 `{id}`"留出免限流的查库面。429 只陈述调用方自己的预算，
      不透露资源信息，因此 design「门先于一切」真正要防的存在性泄漏没有发生。
      这条**不靠注释兜**：`ArticleRateLimitTest.rateLimitPrecedesArticleGate` 显式钉
      "配额已尽时打在 draft 文章上、以及带坏 JSON `{` 的 draft 请求，都是 429 而非 404"。
      **偏差记档 2（XFF 解析未提升）**：仓库已有五份同样的 XFF 取首段
      （`PostsFeedController:59`、`WaitlistController:75`、`GuidesController:64`、
      `HomeController:41`、`home/PostsController:115`），本处是第六份。tasks 原文即"照
      `PostsFeedController.java:47-48`"（复制授权）；提升成 `common` 单源要动五个已归档模块的
      调用点，属跨模块重构，不在本 change 的最小改动范围。至少 articles 七个入口共用这一处。
- [x] 6.2 `post/ArticleRateLimitTest` 红→绿：三桶各自打满第 N+1 次 → 429 `RATE_LIMITED` +
      `Retry-After` 头；**预算隔离**双向钉（把 `article-comment` 打满不影响 `comment` 桶，
      反之亦然——add-todo-list 拒共桶判例）；游客 `ip:` 键与登录 `u:` 键互不影响；
      读桶打满后列表/详情/评论列表一起 429（同桶证据）
      — 验证：红（今日 articles 零 gate）→ 绿
      ✅ 红：`-Dtest=ArticleRateLimitTest` → `Tests run: 7, Failures: 6`，全部停在同一处
      `assertRateLimited:113`，四种"本该 429 却放过去了"的签名各自对应一个还没挂门的入口：
      `expected: 429 but was: 201`（第 4 条评论，S8.2 与正向隔离）、`but was: 204`
      （第 5 次参与落在 DELETE favorite 上，S8.3）、`but was: 200`（读桶：公开详情与登录读各一次，
      S8.4/S8.6）、`but was: 404`（`rateLimitPrecedesArticleGate`——门在、限流不在，
      这条正是"新门会盖住旧语义"的哨兵）。
      **红态即绿 1 例（显式记账）**：`postsCommentBucketDoesNotDrainArticleComment` 零 gate 时
      就全绿（posts 侧本就有桶，阈值 2 真被打满并 429；文章侧因无门而 201/200）。它不是无效用例：
      若 6.1 把 articles 评论错挂到 `commentLimiter` 上，它会立刻红——它是"共桶错误"的机械哨兵。
      ✅ 绿：`Tests run: 7, Failures: 0`；受影响面
      `-Dtest=ArticleRateLimitTest,ArticleEngagementTest,ArticleCommentTest,ArticleEngagementCountsTest,
      PostCrudTest,ResponseShapeWhitelistTest,SchemaMigrationTest,CommentTest,FavoriteTest,VoteTest,
      EngagementTest,PostsFeedTest,PagingTest` → `Tests run: 108, Failures: 0, Errors: 0，BUILD SUCCESS`。
      既有 articles 用例**一条都没被新读门误伤**：基座 `resetDatabase` 里
      `rateLimiters.forEach(SlidingWindowRateLimiter::clear)` 是按 `List<SlidingWindowRateLimiter>`
      注入的全部 bean，三把新桶自动纳管，跨用例不残留计数。
      桶内断言一律"摊在多个面上打满"（读桶前五发分布在列表/详情/评论列表/回复列表），
      这样"四面各一把桶"的错误实现同样会红——只在某一个面打满第 N+1 次是测不出共桶的。

## 7. 安全登记与契约门

- [x] 7.1 `config/SecurityConfig.PERMIT_ALL_GET` 显式补两行
      `"/api/v1/articles/*/comments"`、`"/api/v1/article-comments/*/replies"`
      （Ant 匹配不到多尾段，`:77-78` 原文警告；注释按 community R7 同法写明"写侧刻意不在此列"）
      — 验证：4.x 匿名读用例绿；`GET /article-comments/x/replies` 无凭据不再 401
      ✅ 已在 4.3 提前落盘（偏差见 4.3 证据位），本项只做核对：`SecurityConfig.java:84` 实到
      `"/api/v1/articles/*/comments", "/api/v1/article-comments/*/replies"` 两 Pattern 串，
      注释（`:80-83`）写明「多尾段必须逐条列」与「写侧刻意不在此列」。
      覆盖面核对：本 change 九端点里**只有这两条是匿名可读**，其余七条
      （POST 评论 / DELETE 评论 / vote PUT+DELETE / favorite POST+DELETE / engagement GET）
      刻意不入白名单 —— `ArticleCommentTest:215`（顶层列表匿名）与 `:279`（父体软删后回复仍匿名可读）
      两条用例即为其可执行证据；engagement 无凭据 401 由 `ArticleEngagementTest` 钉住。
      结论：白名单不多不少，无「顺手放开写侧」的越权面。
- [x] 7.2 OpenAPI 快照重生成：`mvn -o -B test -Dtest=OpenApiContractSnapshotTest -Dopenapi.snapshot.update=true`，
      然后**人工审阅 diff**（九端点 × 方法 × 状态码 × 凭据标注；确认无意外删除既有路径），
      并把审阅结论写进本项证据位。注意 `data` 被推成自由对象 → 快照**看不见字段**，
      键集唯一防线在 7.3（`changes/README.md:67` 实证）
      — 验证：`-Dtest=OpenApiContractSnapshotTest+OpenApiContractTest` 绿，diff 纯新增
      ✅ 红：重生成前 `-Dtest=OpenApiContractSnapshotTest` → `Tests run: 2, Failures: 1`，
      断言原文「契约与已提交快照不一致（**228 处**）」，首两条为
      `新增 .components.schemas.PageResultPostReadDTO.properties.list.items.$ref = #/components/schemas/PostReadDTO`。
      绿：`-Dopenapi.snapshot.update=true` 重生成后 `-Dtest=OpenApiContractSnapshotTest,OpenApiContractTest`
      → `Tests run: 11, Failures: 0`，BUILD SUCCESS。
      ⚠ 踩坑（同 3.3 记档复现）：本项原文写 `-Dtest=A+B`，`+` 分隔符 Maven 不认（`No tests matching pattern`），
      实际按 `,` 跑 —— 不改 tasks 原文，只在此记档。
      **人工审阅结论（以 JSON 结构化比对为事实源，非肉眼扫 `git diff`）**：
      行数 `+653 / -18`，但 18 行删除经结构化核对**全部**属 `PageResultPostDTO` 整体改名
      （3.2 列表项换 `PostReadDTO` 的直接后果）：叶子键删除 9 个、全部落在旧
      `PageResultPostDTO` 内，新快照内 `"#/components/schemas/PageResultPostDTO"` 悬空引用 = **0**。
      其余零删除、零扰动：`paths` 删除 **0** 条、`方法×路径` 操作删除 **0** 条、
      既有端点响应状态码集合变化 **0** 条；schemas 新增
      `PageResultPostReadDTO`/`PostReadDTO`/`PostReadResponse` 三个。
      九端点（6 条新 path × 9 个 method-op）齐：`GET|POST /articles/{id}/comments`、
      `GET /article-comments/{parentId}/replies`、`DELETE /article-comments/{id}`、
      `PUT|DELETE /articles/{id}/vote`、`POST|DELETE /articles/{id}/favorite`、`GET /articles/{id}/engagement`。
      凭据标注与 posts 侧同构：两条匿名读 `sec=<inherit>`（仅 `200`/`429`），
      其余七条 `sec=[{bearerAccessJwt:[]}]`，且与 `POST /posts/{id}/comments`、
      `PUT /posts/{id}/vote`、`GET /posts/{id}/engagement` 等判例的响应码集合**逐条同形**
      （含 springdoc 既有口径：`DELETE` 一律申报 `200` 而非 204 —— posts 侧同样如此，非本 change 引入的漂移）。
      已知盲区按 `changes/README.md:67` 记账：`data` 被推成自由对象，快照**看不见字段**，
      故 12 键/七键/`{value}` 等形状不在本项防线内，由 7.3 承担。
- [x] 7.3 `ResponseShapeWhitelistTest` 为九端点各加"恰好这些键"用例（容器四键、项七键、
      `{value}`、`{alreadyFavorited}`、`{myVote,favorited}`），并钉 `DELETE` 三面 204 空体无封套
      — 验证：`-Dtest=ResponseShapeWhitelistTest` 全绿
      ✅ 新增 `articleEngagementResponsesExposeExactlyWhitelistedKeys` 一个用例覆盖九端点全部
      形状（评论项七键 = 新常量 `ARTICLE_COMMENT_KEYS`，与 posts 侧仅第二键不同；
      两轨列表容器四键 `PAGE_KEYS`；`{value}`；`{alreadyFavorited}`；`{myVote,favorited}`），
      另钉三面 `DELETE` 204 **且体为空**（撤票重复第二次、撤收藏、软删评论各一次）与
      文章写回显仍九键（`POST_DTO_KEYS`，堵 D5 的渗透）。
      `-Dtest=ResponseShapeWhitelistTest` → `Tests run: 13, Failures: 0`，BUILD SUCCESS。
      本项属"给已落盘实现补契约锚点"，首跑即绿，故按仓库口径补一次**变异自检**证明断言真的会咬：
      把 `ARTICLE_COMMENT_KEYS` 的 `authorId` 改成 `author` → `Tests run: 13, Failures: 1`，
      且红的**只有** `articleEngagementResponsesExposeExactlyWhitelistedKeys:430`（既有用例零受影响，
      证明新增覆盖未被别处重复兜住）；改回后复跑 13/13 绿。

## 8. 全量与活体取证

- [x] 8.1 `sh scripts/check.sh` 全绿（含后端全量 `mvn test`）；记录跑量（`Tests run / Failures / Errors / Skipped`）
      — 验证：`RESULT: PASS`
      ✅ `sh scripts/check.sh` → `RESULT: PASS`、退出码 0，三层全 `[ok]`
      （结构合规 / 技能 frontmatter / 进行中 change 结构 + `backend: mvn test` +
      `frontend: tsc --noEmit` + `frontend: vitest`）。
      跑量：`check.sh` 把 mvn 输出丢弃（`mvn -q -B test >/dev/null 2>&1`），故数字取自本轮
      全量跑刚落盘的 surefire 报告聚合 —— **71 个测试类 / Tests run 438 / Failures 0 / Errors 0 / Skipped 5**。
      两条口径记档：① 5 个 skipped 全为既有的环境门控用例（`QaEvalTest` 4、`QaRealProviderSmokeTest` 1），
      与本 change 无关；② 聚合时排除 `target/surefire-reports/com.myfirstproject.backend.community.PagingTest.txt`
      —— 它是 1.3 把 `Paging`/`PagingTest` 搬到 `common` 前留下的旧报告残片（构建产物，非 `git` 跟踪内容），
      计入会把已搬走的类重复计数。
      **归档后追记（9.2/9.3 之后复跑）**：`sh scripts/check.sh` 再跑一次仍 `RESULT: PASS`（97.9s），
      第三层此时打印 `(无进行中 change)` —— 归档把本 change 移出「进行中」后结构闸的正确表现；
      surefire 聚合原始值 `72 类 / 441 跑 / 0 败 / 0 错 / 5 skip`，减去上面那条 stale
      `community.PagingTest.txt`（时间戳 18:44，早于 20:24 的 `common.PagingTest.txt`，可证是残片）
      后回到 **71 类 / 438 跑 / 0 / 0 / 5**，与 8.1 首跑一致 —— 文档归档零行为变更得证。
- [x] 8.2 dev 活体取证（**须先经用户同意再连 dev 库**）：dev `articles` 表 0 行，
      须手工造 1 篇 published 文章 + 1 个评论者账号，逐条 curl 走九端点 + 列表/详情十二键各一次，
      记录状态码与响应体；**取证后逐条 DELETE 复原并 `SELECT COUNT(*)` 归零留证**
      （判例：add-attraction-relations 9.3）
      — 验证：证据写回本项；`git status --short` 无数据文件改动
      ✅ 2026-12-26 经 AskUserQuestion 明确授权（「执行，取证后复原」）后连本机 dev 库
      `wanderchina`（`application.yml:12`），`mvn -o -B spring-boot:run` 起 :8090。
      **顺带取到一条迁移证据**：起服务前 `SHOW TABLES LIKE 'article%'` 只有 `articles`
      （报 `Table 'wanderchina.article_comments' doesn't exist`），起服务后三表齐、
      `flyway_schema_history` 顶格 `version=20 / success=1` —— V20 在 dev 上是**真实迁移**而非 `ddl-auto` 补的。
      基线：取证前 `SELECT COUNT(*) FROM articles` = **0**。
      造数据：注册 `dev82-author-*` / `dev82-reader-*` 两账号 + 1 篇 published 文章。
      活体实况（键集与 7.3 白名单逐条一致，无一处偏差）：
      注册 201 `{user,accessToken,refreshToken}`；`POST /articles` 201 data **九键**；
      `GET /articles` 200 容器四键、列表项**十二键**（尾三键 0/0/0）；`GET /articles/{id}` 200 **同十二键**；
      评论 201 七键 ×2（顶层 + `parentCommentId` 回复）；
      两轨匿名读（无 Authorization、无 x-bff-client）200 容器四键 + 项七键；
      `PUT /vote` 200 `{value}`（第二次改 `down` 仍 200 单键）；`GET /engagement` 200 `{myVote,favorited}`；
      `POST /favorite` **201** `{alreadyFavorited:false}` → 重复 **200** `true`；
      参与后详情 `commentCount=1`（回复不计入）、`upCount=0`（改踩后赞数归零，踩不外露）、`favoriteCount=1`；
      四面 `DELETE`（票 / 票幂等 / 收藏 / 软删评论）全 **204 且体为空串**；软删回复后顶层 `total` 仍 1。
      复原：重新造出票+收藏（让删除连带清理在活体上真跑一次）→ 删除前 `comments=2 votes=1 favorites=1`
      → 作者 `DELETE /articles/{id}` **204** → 四表 `COUNT(*) WHERE articleId=…` 全 **0**、
      `GET /articles/{id}` 转 404 `{"code":"ARTICLE_NOT_FOUND","message":"Article not found."}`；
      再按 `information_schema` 列出的 users 引用面清子表（实际只有 `refresh_tokens` 4 行）后删两账号，
      `users WHERE email LIKE 'dev82-%'` = **0**，四表总数回到 **0/0/0/0**。
      收尾：`TaskStop` 关服务（:8090 已无 LISTENING）、`git status --short` 中除本 change 代码/文档外
      无数据文件改动（唯二的非代码项是 7.2 的 `contract.snapshot.json` 与 1.1 的 `V20__*.sql`，均为交付物）。
- [x] 8.3 错误码登记表核对：`openspec/specs/error-codes.md` 的 `ARTICLE_NOT_FOUND`/`COMMENT_NOT_FOUND`
      两条"产生方"列补上 articles 新路径（本 change **零新增顶层码**，只改产生方列）；
      若发现必须新增码，停下来回到 proposal 报批，不得顺手加
      — 验证：`grep -n "article" openspec/specs/error-codes.md`
      ✅ 两行就地改列（`git diff --numstat` = `2 2`，零增删行、零新表项）：
      `ARTICLE_NOT_FOUND` 产生方补参与面**七**端点（GET+POST `/articles/{id}/comments`、
      PUT+DELETE `/articles/{id}/vote`、POST+DELETE `/articles/{id}/favorite`、GET `/articles/{id}/engagement`），
      并写明 `GET /article-comments/{id}/replies` 与 `DELETE /article-comments/{id}` 刻意不过文章门、
      故不产此码（与实现一一对应：`requireReadable` 恰在 `ArticleCommentService:49,68`、
      `ArticleVoteService:36,45`、`ArticleFavoriteService:32,43`、`ArticleEngagementService:30` 七处）；
      `COMMENT_NOT_FOUND` 产生方补 `DELETE /api/v1/article-comments/{id}`。
      零新增顶层码核对：十个新增/改动主代码文件里的错误码字面量全集 =
      `ARTICLE_NOT_FOUND` / `COMMENT_NOT_FOUND` / `FORBIDDEN` / `VALIDATION_FAILED` 四个，
      全部为既有码（`RATE_LIMITED` 由共享 `RateLimitGate` 产出，未在本 change 重复定义）。

## 9. 收尾

- [x] 9.1 按 `skills/requesting-code-review/` 自检一遍 diff（重点：三份近似 SQL 是否同口径、
      删除清理是否在事务内、门是否真的先于限流与校验）
      ✅ 三个重点逐条核：
      ① **同口径**：批量聚合 `PostRepository:32-34` 的评论谓词 `articleId IN (:articleIds) AND
      parentCommentId IS NULL AND deletedAt IS NULL` 与评论列表 `
      ArticleCommentRepository.findByArticleIdAndParentCommentIdIsNullAndDeletedAtIsNull` 是同一谓词；
      详情侧不另写标量 SQL，而是 `List.of(id)` 复用同三条（`PostService.getPublished`），
      故"两个数对不上"在当前结构里没有出生路径，S7.3 与 `assertCountsMatchIndependentSql` 双向钉住。
      posts 侧三条与本 change 三条属同模式两份具现 —— 这是 D7 已登记的已知重复，不本次收敛。
      ② **事务内**：`PostService.delete` 带 `@Transactional`（`:162`），四条 `jdbc.update` 清理与
      `repository.delete(entity)` 同事务，不存在"清了明细、文章没删"或反向的半程状态；
      活体侧 8.2 的 `删除前 2/1/1 → 删除后 0/0/0` 为同一事实的第二份证据。
      ③ **判定序**：`requireReadable` 恰在七个面（`ArticleCommentService:49,68`、
      `ArticleVoteService:36,45`、`ArticleFavoriteService:32,43`、`ArticleEngagementService:30`），
      且**先于字段校验**（`ArticleCommentService` 门在 `:49`、`VALIDATION_FAILED` 收口在 `:53-55`）；
      两个不过门的面（replies 读轨、评论软删）各自按自身资源裁决，不越权判文章。
      ⚠ **自检揪出一处文档与实现的次序冲突并已裁决**：spec 前言与 design 原稿写"门先于限流"，
      实现（照 `community/VoteController:41-44` 实序）是"限流→体解析→门"。经用户 2026-12-26
      AskUserQuestion 裁决「改文档迁就实现」，已回写 `specs/articles/spec.md` 前言判定次序条、
      `design.md` §判定顺序（并保留原稿口径与裁决来历一行）、`openspec/specs/error-codes.md:43` 措辞。
      零代码改动；反向选项（把门提到限流前）会开出"拿随机 id 免限流打 `{id}` 白查库"的面，已否决。
      另核：`parentCommentId` 非法走 400 字段级（非 404），未开出"存在但不属于本文"的 oracle；
      错误码零新增（8.3 已证）；三份新桶互不共桶（6.2 双向钉）；空 id 集合不发 SQL（S7.4）。
- [x] 9.2 归档：`specs/articles/spec.md`（R1–R8）新建入 `openspec/specs/articles/`，
      目录 `mv` 到 `openspec/changes/archive/2026-12-26-add-article-engagement/`（见 `openspec/AGENTS.md`）
      ✅ `openspec/specs/articles/` 原不存在（`ls` 确认），故为**新建能力**：delta 无 MODIFIED/REMOVED 块，
      合并即整块追加 + 三处机械变换（标题→`# Capability: articles — 文章的读写与参与面（已生效行为）`、
      插入 provenance blockquote（合流自本 archive，测试锚点取 surefire **实测**用例数：
      `SchemaMigrationTest` 17 / `PostCrudTest` 10 / `ArticleEngagementCountsTest` 5 / `ArticleCommentTest` 9 /
      `ArticleEngagementTest` 9 / `ArticleRateLimitTest` 7 / `ResponseShapeWhitelistTest` 13 /
      `OpenApiContractTest` 9 / `common/PagingTest` **3**（旧记录的 31 是合跑数，按实测订正））、
      `## ADDED Requirements` → `## Requirements`）。
      核对：合并后 `### Requirement` **8** / `#### Scenario` **42** / 残留 `## ADDED Requirements` **0**，
      与 delta（8 / 42）逐块一致；样式随 `community`/`auth` 用 `### Requirement: R…`（非 `todo` 的 `### R1`）。
      `mv` 结果：`openspec/changes/archive/2026-12-26-add-article-engagement/` 内含
      `design.md proposal.md specs/ tasks.md` 四件，进行中目录只剩 `README.md` + `archive/` + `templates/`。
- [x] 9.3 `openspec/specs/README.md` 表新增 articles 行（最近更新=2026-12-26、新建自本 change）；
      `openspec/changes/README.md` 进行中改回「（无）」、删除已兑现的 articles 后续项条目、
      R 号位段补「articles 为新能力、自带 R1–R8」
      ✅ 双 README 已改：`specs/README.md` 在 `api-contract` 行后插 `articles` 行（2026-12-26、
      **新建能力**、R1–R8 + V20 三表 + 九端点 + 十二键 + 三把独立限流桶 + 零新增顶层错误码 +
      `Paging` 提为 `common`）；`changes/README.md` 的「## 进行中」改为「- （无）」，
      原 articles 后续项 blockquote 收敛为「**后端部分已兑现**」并只保留未兑现的
      **前端详情页参与面组件**（指向本 archive），R 号位段末句改为「…已随 `add-article-engagement`
      归档**新建** `specs/articles`，与其他能力不撞号」，「## 已归档」清单顶部新增本 change 长条目
      （house style：V20 三表形状 / 九端点 / 判定序 / D5 十二键 / 批量聚合 / D6 Paging / D7 已知重复 /
      D8 三桶 / D9 删除清理 / 完成证据 / 实现期次序裁决）。归档后复跑 `sh scripts/check.sh` 见 8.1 追记。
- [x] 9.4 提交（实现与文档归档分两笔；正文用 here-doc `git commit -q -F - <<'EOF'`，
      避免上一轮 13 万 token 超限事故）— 验证：`git status --short` 干净、`git log --oneline -2` 两笔相邻
      ✅ 两笔落地（笔次顺序即依赖顺序：先实现后文档，正文全部走 here-doc  stdin，不经命令行参数）：
      实现笔 `ba91447` —— 46 文件 / `+3568 -56`（V20 迁移、`post` 包 19 个新类、`common/Paging` 与
      `common/PagingTest` 两处 rename、七处既有类改 import/桶/白名单、四个新测试类 +
      `ResponseShapeWhitelistTest`/`SchemaMigrationTest`/`PostCrudTest`/`AbstractIntegrationTest` 改、
      `contract.snapshot.json` 重生成）；归档笔 4 改（双 README + `specs/error-codes.md` +
      `specs/articles/spec.md` 新建）＋ 本目录整体入库。
      本条勾选在归档笔内完成（勾选无法自证于自身 commit，与前七次归档同法）。

## 批准

- [x] 用户已批准本 tasks.md 与 proposal.md，同意进入实现（2026-12-26 AskUserQuestion：
      「按照你的建议来」= 按本文件顺序自 1.1 起逐项开工；同题要求自行启动本机 MySQL。
      基座状态：mysqld 8.4.9 已由助手后台起于 3306，`GET-NetTCPConnection` 确认 LISTENING）

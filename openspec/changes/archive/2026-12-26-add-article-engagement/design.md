# Design: add-article-engagement

## 方案概述

把 posts 侧已跑通并归档的参与面（community R6–R10 + R12 三计数）整体移植到 `articles`：
V20 建三张 `article_*` 表（FK 全指 `articles`），九条端点走**独立路径族**，
四条读面加三计数、写回显保持九键，门（`ArticleAccessGate`）与三把限流桶全部独立。
判定顺序、软删语义、赞踩互斥、收藏幂等、批量聚合口径逐条照搬已归档判例，
本期**不新造任何语义**——新意只有「资源从 posts 换成 articles」这一处。

## 关键决策

| # | 决策点 | 备选 | 选择与理由 |
|---|---|---|---|
| D1 | 迁移号位 | V19 / **V20** | **V20**。`db/seed/V19__seed_attraction_relations.sql` 已占 19 号，dev profile 把 migration 与 seed 合成一次扫描（`application-dev.yml` 两条 locations），同号会撞 Flyway「Found more than one migration with version 19」（V17/V19 两个 seed 的号位避让即为此）。test profile 不加载 seed，但号位必须全局唯一 |
| D2 | 路由族 | 复用 `/api/v1/comments/{id}/replies` / **另起 `/api/v1/article-comments/*`** | **另起**。`/api/v1/comments/{id}/replies` 已被 posts 占用（`SecurityConfig.java:79` + community R7）；若共用一个匿名 GET，就得在同一个 handler 里判「这个评论 id 属于哪张表」——两张表 id 同为 UUIDv7 无法从形状分辨，只能双查，凭空加一次 DB 往返和一个跨资源探测面。评论回复与软删两条面因此落在 `article-comments` 族；其余七条按 REST 惯例挂 `/articles/{id}/...` |
| D3 | 三表 vs 多态 owner | 三表 / 给 `post_*` 加 `ownerType` 让 posts 与 articles 共用三表 | **三表**。多态 owner 要 ALTER 三张已归档表的 PK/FK（`post_votes` 的 PK 是 `(userId,postId)`，动 PK=重建表），且必然丢掉 FK 完整性——仓库对**用户产生的关系**从不允许多态：`V13__community.sql:30-31`、`V14__community_engagement.sql:13,25-26,37-38`、`V18__attraction_relations.sql:18-19` 每张关系表每列都配真身外键；`(type,id)` 只出现在 `page_view_stats`/`index_outbox`/`doc_embeddings` 三张**派生表**上，且 `type` 是闭集 ENUM（`V3__content.sql:128,134-135,151-152`）。把评论/投票/收藏降成无真身的 (type,id)，「指向已不存在的文章」就只能靠应用自觉。代价是三份近似 DDL，与 community D4 的取舍同判例 |
| D4 | 评论表形状 | 先建扁平、下期 ALTER（V13→V14 老路）/ **一次建齐** | **一次建齐**（含 `parentCommentId`/`deletedAt`）。V13 那次两段式是因为「社区帖已在线上，下期开评论不能等 ALTER」；本期没有那个时间压力，两段式只会把同一份裁决做两次 |
| D5 | 计数落点 | 写回显也加键 / **只读面加键** | **只读面（列表项 + 详情）十二键，写回显（POST 201/PUT 200）九键不变**。写回显带计数要么恒 0（PUT 一篇已有 5 条评论的文章时报 0 是假话），要么在写事务里多打三条聚合。前端详情页要的数从 `GET /articles/{id}` 拿，写面回显只承担「你刚写的东西落库了没有」 |
| D6 | 页参数裁决器 | `post` 包内再写一份 / **提升 `community/Paging` → `common/Paging`** | **提升**。`Paging` 的 Javadoc 自述「口径与 articles 列表逐条同形」，而 `PostService.intParam` 正是它的原型——第三份复制正在成型。提升是 import-only 搬家 + 可见性放宽，零口径变更，判例是游标三份收敛成 `common/CursorService`。代价面可数：三个 import 调用方（`CommentService:68,81`、`FavoriteService:64`、`PostsFeedService:114,128,163`）、两处 Javadoc 指称（`PostsFeedController.java:38` `{@link Paging}`、`GuidesService.java:229` 文字提及）；`Paging` 现为 package-private（`community/Paging.java:19`），搬家要把 class、`of(...)`、`Window.offset()` 与三个常量放宽，由 check.sh 全绿兜住 |
| D7 | 计数投影 | 泛化 `PostCount` 为中性名 / **新建 `ArticleCount`** | **新建 `ArticleCount`（`getArticleId()`/`getCnt()`）**。泛化要给 posts 三条已归档 SQL 加列别名（把 `postId` 别名成中性词），那是跨能力的命名裁决，不该夹带在一次功能变更里。两份并列为「同一模式的具现」，登记为已知重复 |
| D8 | 限流桶 | 借 posts 的 `commentLimiter`/`engagementLimiter` / **三把独立桶** | **独立**。同一用户在 posts 刷评论会耗尽 articles 的预算（两资源同键互伤），add-todo-list 已裁决拒共桶。读侧另立 `articleReadLimiter`：articles 列表每页要额外打三条聚合，必须有一把能独立调阈值的桶（今天这两个 GET 不在任何桶内，纳入是有意变更，代价见 proposal 影响面） |
| D9 | 文章物理删与三表外键 | FK 加 `ON DELETE CASCADE` / 有明细则拒删 409 / **同事务先清理明细** | **同事务先清理**。理由与两条否决见「边界与失败模式」条。这是本 change 唯一改到的既有行为，须回写 R1 条款与场景 |

## 数据/接口形状

### V20 三表

列风格沿用仓库既成事实（此规范无独立文档，事实源是迁移注释原文——`V12__articles.sql:4-5`
「表列风格沿用仓库 database-conventions 既成事实：camelCase + DATETIME(3) UTC + CHAR(36) UUIDv7
主键 + utf8mb4_0900_ai_ci」，`V13__community.sql:4-5`、`V14__community_engagement.sql:3-4` 同文重申）：

```sql
CREATE TABLE article_comments (
    id CHAR(36) NOT NULL, articleId CHAR(36) NOT NULL, userId CHAR(36) NOT NULL,
    parentCommentId CHAR(36) NULL,            -- NULL=顶层；非 NULL=该评论的回复
    content MEDIUMTEXT NOT NULL,
    verified TINYINT(1) NOT NULL DEFAULT 0,   -- 审核位，本期无写入方（A4 待接）
    createdAt DATETIME(3) NOT NULL, updatedAt DATETIME(3) NOT NULL,
    deletedAt DATETIME(3) NULL,               -- 非 NULL=软删，读侧一律排除
    PRIMARY KEY (id),
    KEY idx_ac_article (articleId, createdAt),
    KEY idx_ac_parent (parentCommentId, createdAt),
    CONSTRAINT fk_ac_article FOREIGN KEY (articleId) REFERENCES articles (id),
    CONSTRAINT fk_ac_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_ac_parent FOREIGN KEY (parentCommentId) REFERENCES article_comments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE article_votes (      -- PK 即"一人一票"的事实源，改票=同一行 value 覆盖
    userId CHAR(36) NOT NULL, articleId CHAR(36) NOT NULL,
    value ENUM('up','down') NOT NULL, createdAt DATETIME(3) NOT NULL,
    PRIMARY KEY (userId, articleId), KEY idx_av_article (articleId),
    CONSTRAINT fk_av_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_av_article FOREIGN KEY (articleId) REFERENCES articles (id)
) ...;

CREATE TABLE article_favorites (  -- 重复收藏撞主键 → 应用层映射 200 alreadyFavorited
    userId CHAR(36) NOT NULL, articleId CHAR(36) NOT NULL, createdAt DATETIME(3) NOT NULL,
    PRIMARY KEY (userId, articleId), KEY idx_af_user (userId, createdAt),
    CONSTRAINT fk_af_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_af_article FOREIGN KEY (articleId) REFERENCES articles (id)
) ...;
```

`articles` 表**零改动**（计数不落列，读时聚合——community D4 判例）。

### 九端点与响应键集（封套恒 `{code,message,data}`）

| 端点 | 凭据 | data |
|---|---|---|
| `GET /api/v1/articles/{id}/comments?page&size` | 匿名 | `{list,total,page,size}`，项七键 `{id,articleId,parentCommentId,content,authorId,createdAt,updatedAt}`，`createdAt ASC, id ASC` |
| `POST /api/v1/articles/{id}/comments` | Bearer | 单条七键，201；body 白名单 `{content,parentCommentId}` |
| `GET /api/v1/article-comments/{id}/replies?page&size` | 匿名 | 同上四键容器 + 七键项 |
| `DELETE /api/v1/article-comments/{id}` | Bearer | 204 空体 |
| `PUT /api/v1/articles/{id}/vote` | Bearer | `{value}`，200；body 白名单 `{value}` |
| `DELETE /api/v1/articles/{id}/vote` | Bearer | 204 空体 |
| `POST /api/v1/articles/{id}/favorite` | Bearer | `{alreadyFavorited}`，首次 201 / 重复 200 |
| `DELETE /api/v1/articles/{id}/favorite` | Bearer | 204 空体 |
| `GET /api/v1/articles/{id}/engagement` | Bearer | `{myVote,favorited}`，`myVote ∈ up|down|null` |

读面加键（只读面）：`GET /articles` 列表项与 `GET /articles/{id}` 详情由九键扩为十二键，
末三键 `commentCount`/`upCount`/`favoriteCount`，恒为数字（缺席补 0，不缺键不 null）；
容器 `{list,total,page,size}` 四键不动。

### 判定顺序（逐条钉死，与 posts 同序）

> 本表原稿把门列为第 1 条，实现期 6.1 裁决为**限流实际排在最前**（理由见 tasks 6.1 偏差记档三条），
> 2026-12-26 经用户裁决按实现序回写本表；「与 posts 同序」这一约束本身不变，变的是序的写法。

1. 限流（写侧各自桶；读侧 `articleReadLimiter`）→ 429 `RATE_LIMITED` + `Retry-After`。
   位置在 controller 而非服务内：拒一个已耗尽配额的调用方不该为它查库，也不给"拿随机 id
   打 `{id}`"留出免限流的查库面（`VoteController:41-44` 同形）。
2. MALFORMED_REQUEST / UNKNOWN_FIELD（controller 解析层，先于服务）。它不读文章可见性，
   所以排在门前不会开出"400 还是 404"的探测 oracle。
3. **门先于一切依赖文章状态的判定**：路径 `{id}` 非法形状 / 不存在 / `status='draft'` → 404
   `ARTICLE_NOT_FOUND` 三态字节同形（**不复用 `POST_NOT_FOUND`**：`V13__community.sql:4` 原文
   「两套表，勿混」，复用会把「文章存在但下线」说成帖子语义，还会开出跨资源探测 oracle）。
   门用 `JdbcTemplate` 直查 `SELECT status FROM articles WHERE id=?`，照 `PostAccessGate` 形态。
4. 字段校验 → 400 `VALIDATION_FAILED` + `fieldErrors`；`parentCommentId` 非法
   （不存在/已软删/跨文章）走 **400 字段级而非 404**（community S6.3 判例：
   404 会说出「这条评论存在但不属于本文」）。
5. 归属门：评论软删非作者 → 403 `FORBIDDEN`（复用顶层码，不新造）。
6. 评论软删对「不存在 / 非法形状 / 已软删」三态同 404 `COMMENT_NOT_FOUND`（复用既有码，
   归档时在本码「产生方」列补 articles 路径）。

### 聚合口径（列表页禁 N+1）

三条 `WHERE articleId IN (:本页id) GROUP BY articleId`：评论数只数顶层未删
（`parentCommentId IS NULL AND deletedAt IS NULL`，与评论列表逐条件同口径）、
`upCount` 只 `value='up'`（踩数不外露）、收藏数全量行数。空 id 集合**不发 SQL**
（`IN ()` 是 SQL 语法错误，`FeedAggregateTest` 同款哨兵钉住）。批量结果与单篇详情走同一份
WHERE——两个数对不上只能由两份定义的存在而诞生。

## 新增依赖

无。全部复用既有基建：`SlidingWindowRateLimiter` + `RateLimitGate`、`Paging`（提升到 `common`）、
`PageResult`、`BodyFields.parse`、`ApiException`、`Uuid7`。

## 边界与失败模式

- **articles 无 publishedAt/slug**：排序维持 `createdAt DESC, id DESC`，本期不加 `sort`（那是另一条
  已登记债，与参与面无耦合）；计数不受排序影响，翻页时同一篇文章的计数不会两轨不一致（本表只有 offset 轨）。
- **列表计数最长陈旧 0 秒**：articles 读面今天不带 `Cache-Control`，本 change 也不加
  ——加了 CDN 可缓存性就要写「计数最长陈旧 N 秒」的接受条款，而本期 `myVote`/`favorited`
  的实时性优先，不给读面加缓存头（与 posts 列表 `s-maxage=60` 是**有意差异**，写明免被当成漂移）。
- **父评论被软删**：其回复仍可读（community S8.4）——`replies` 面刻意**不**校验父体软删，
  否则回复的上下文一起蒸发；但 `content` 校验里的 `parentCommentId` 合法性判定要求父体未软删
  （不能往一条已删的评论下新增回复）。
- **并发**：投票/收藏并发重复提交由复合 PK 兜住（撞主键→改票/幂等），长不出第二行；
  收藏用 `ON DUPLICATE KEY UPDATE createdAt = createdAt` 做零改动 upsert，`alreadyFavorited`
  由 EXISTS 预读裁决（Connector/J `CLIENT_FOUND_ROWS` 下 affected rows 会把「命中但未变」报成 1，
  故不能用 affected rows 区分 201/200——`FavoriteService:64-68` 原文坑）。
- **文章被物理删（D9，本 change 唯一动到的既有行为）**：`PostService#delete`（`post/PostService.java:138-146`）
  是 `repository.delete(entity)` 真删 `articles` 行；V20 三张表的外键会把它顶成约束违反 → 500。
  **口径：`delete` 在同一 `@Transactional` 内先按序 `DELETE` 三张明细表再删文章**——
  删一篇文章即连带蒸发其评论/投票/收藏，这条后果写进 spec R1 的条款与场景，不留口头。
  备选与否决：① FK 加 `ON DELETE CASCADE` 代码最少，但全仓 14 个迁移零 CASCADE，数据消失
  藏在 DDL 里等于取消取证，否决；②「有明细则拒删（409）」把文章永久锁死——非目标已定作者删不掉
  别人的评论，作者自己清不干净，是个没有出口的状态，否决；③ 应用层显式清理是既有判例：
  `guides/AdminContentService.java:632`（attraction_tags）、`:965`（attraction_images）、
  `:1037`（attraction_posts）都是同一事务里先 `DELETE FROM <子表> WHERE <父>Key = ?` 再写回。
  posts 侧不需要这套（社区帖靠 `status='offline'` 隐藏，无物理删端点），articles 只有
  draft/published 两态、没有「下线」这一档，留一篇删不掉的文章比丢一份互动数据更糟。
- **A4**：`verified` 列建成但没有写入方，评论面在审核接线前不得公开生产部署。

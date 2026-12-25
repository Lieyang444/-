# Design: add-community-engagement

## DDL（`V14__community_engagement.sql` 全文草案）

```sql
-- add-community-engagement：把 V13 预留的扁平 comments 升级为可回复 + 可软删，
-- 并新建投票/收藏两张关系表。列风格沿用 database-conventions（camelCase +
-- DATETIME(3) UTC + CHAR(36) UUIDv7 + utf8mb4_0900_ai_ci）。

ALTER TABLE comments
    ADD COLUMN parentCommentId CHAR(36) NULL COMMENT 'NULL=顶层评论；非 NULL=该评论的回复' AFTER userId,
    ADD COLUMN deletedAt DATETIME(3) NULL COMMENT 'UTC；非 NULL=已软删，读侧一律排除' AFTER updatedAt,
    ADD KEY idx_comment_parent (parentCommentId, createdAt),
    ADD CONSTRAINT fk_comment_parent FOREIGN KEY (parentCommentId) REFERENCES comments (id);

CREATE TABLE post_votes (
    userId    CHAR(36)             NOT NULL,
    postId    CHAR(36)             NOT NULL,
    value     ENUM('up', 'down')   NOT NULL,
    createdAt DATETIME(3)          NOT NULL COMMENT 'UTC（改票不刷新，语义是首次投票时间）',
    PRIMARY KEY (userId, postId),
    KEY idx_vote_post (postId),
    CONSTRAINT fk_vote_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_vote_post FOREIGN KEY (postId) REFERENCES posts (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE post_favorites (
    userId    CHAR(36)    NOT NULL,
    postId    CHAR(36)    NOT NULL,
    createdAt DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, postId),
    KEY idx_fav_user (userId, createdAt),
    CONSTRAINT fk_fav_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_fav_post FOREIGN KEY (postId) REFERENCES posts (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
```

## 关键决策

**D1 `comments` 走 ALTER，不新建第二张表**（用户裁决）。V13 建它的全部理由就是"下期开评论不能等
ALTER"；当时没料到的只是需要 `parentCommentId`。同一语义两张表会让"哪张是事实源"变成人脑知识。
dev 库该表 0 行（无读写方），此刻 ALTER 是最便宜的一刻。

**D2 实体字段叫 `content`，映射到既有列 `bodyMd`**（用户裁决保留列名）。`CommentEntity extends
BaseEntity` 成立（`comments` 恰有 `id/createdAt/updatedAt` 三列，与 `BaseEntity` 对得上）；
列名不改，API 侧字段名统一叫 `content`，映射靠 `@Column(name = "bodyMd")`。列类型维持
`MEDIUMTEXT`（比 `TEXT` 宽，收紧是纯风险）。业务上限由应用层判据管（2000 码点），
不是由列宽管——这条与 guides/articles 的正文口径一致。

**D3 投票一致性靠主键，不靠"先查后写"**。`post_votes` PK `(userId, postId)` 是"一人一票"的
事实源：`PUT` 走 upsert（`INSERT ... ON DUPLICATE KEY UPDATE value=VALUES(value)`，同事务），
赞↔踩互斥切换由同一行的 `value` 覆盖完成，不需要 DELETE-then-INSERT，也就没有中间态。
并发重复提交不会长出第二行。计数字段不落 `posts`（用户裁决），读时 `COUNT(*) GROUP BY value`
走 `idx_vote_post`——避免"计数列与明细行不一致"这类必须靠对账才能发现的问题。

**D3 实现期补注（收藏的 201/200 判据）**：收藏同法用 `ON DUPLICATE KEY UPDATE createdAt = createdAt`
（空操作撞键）守住"只有一行"，但<b>不能</b>拿该语句的 affected-rows 区分首次与重复：
Connector/J 默认 `useAffectedRows=false`（`CLIENT_FOUND_ROWS`），驱动报的是匹配行数而非变化行数，
插入与空操作撞键都返回 1，照它分流会永远返回 201（实现期实测）。因此 `alreadyFavorited`
由一次 `existsByUserIdAndPostId` 预读给出；并发双首次最坏都报 201，但复合 PK 仍保证表内恒一行。
不用 `INSERT IGNORE`——它会把外键违例一并按 warning 吞掉。

**D4 `replyCount` 保持种子静态值，另出 `commentCount`**（用户裁决）。热帖榜（home R4）
`ORDER BY replyCount DESC` 是 home 唯一被频率断言的查询之一，本期不碰它。详情页新增
`commentCount`（实时顶层未删评论数），两数并存的事实源写在 specs/community R6 与 home R5 里。
种子帖本来没评论，所以 `replyCount`（静态 88 之类）与 `commentCount`（真 0）会明显不等——
这是已知且已裁决的表现，不是 bug。

**D5 评论作者只投影 `authorId`**。全站没有 displayName/nickname 列（`users` 只有 `email`，
`trip_profiles` 只有城市/日期/证件/支付状态）。脱敏 email（`trav***@x.com`）会在前端造出第二个
身份事实源，且与 auth R8 的响应安全边界对撞，故不给。`authorId` 是不透明 UUIDv7，
与 `posts.userId` 同类。补齐显示身份属下期独立 change。

**D6 软删只影响"读自己"，不抹掉回复**。被软删的顶层评论从顶层列表消失，但它的回复仍可经
`GET /api/v1/comments/{parentId}/replies` 读到（回复的上下文不该因父体被删而蒸发）。
代价：从回复往回跳父体时会拿到 404 `COMMENT_NOT_FOUND`——本期前端不做跳转，接受。

**D7 评论读写的前置门复用 home S5.2 三态**。写/查评论前先按帖子状态裁决：`offline`、不存在、
非法 id 形状 → 一律 404 `POST_NOT_FOUND`（与详情端点字节同形，不新造码、不泄露"存在但下线"）。

**D8 回复目标非法 → 400 字段级，不用 404**。`parentCommentId` 不存在 / 已软删 / 不属于本帖 →
400 `VALIDATION_FAILED`，`fieldErrors[].field = parentCommentId`。理由：这是请求参数的取值错误，
且用 404 会把"这个评论 id 存在但不属于该帖"这件事说出来。

**D9 限流桶两把，键都是 userId（不是 IP）**。这三个面必须登录，凭证就是天然的键，比 IP 准
（IP 在 NAT 后会误伤）：`comment-per-min` 默认 10（评论是唯一能灌内容的面）、
`engagement-per-min` 默认 60（覆盖 vote/favorite 两个轻量 upsert，防脚本刷）。
读侧不挂新桶（沿用 home/articles 的读侧口径）。

**D10 分页封套复用 `{list, total, page, size}`**（articles `PageResult` 同形），`size` 默认 20、
上限 50，`page` 从 1 起；评论/回复排序 `createdAt ASC`（线程阅读顺序，且分页游标稳定），
「我的收藏」按 `favoritedAt DESC`（R10，最近收的在最前，同毫秒再以 `postId DESC` 定序）。

**D11 收藏列表剔除 `offline` 帖**（与 home 热帖榜 `status <> 'offline'` 同口径）。收藏行不删
（用户收藏的东西我们不改写），只在读时不显示；`total` 用同一 JOIN 算，避免"分页说有 21 条、
列表只出 20 条"。

**D12 `post_votes`/`post_favorites` 不继承 `BaseEntity`**。两表没有单列 `id`，硬套 `@MappedSuperclass`
会让 dev 的 `ddl-auto=update` 补出 spec 外列（`community_waitlist` 同判例）。它们用
`@IdClass` + 复合主键，`createdAt` 由 `@PrePersist` 打戳。

## 端点一览（全部 `/api/v1`；除详情扩展外均需 Bearer）

| 方法 | 路径 | 凭据 | 成功 | 说明 |
|---|---|---|---|---|
| GET | `/posts/{id}/comments?page&size` | 匿名可 | 200 `{list,total,page,size}` | 顶层未删评论 |
| POST | `/posts/{id}/comments` | Bearer | 201 + 单条 | body `{content, parentCommentId?}` |
| GET | `/comments/{parentId}/replies?page&size` | 匿名可 | 200 `{list,total,page,size}` | 回复分页 |
| DELETE | `/comments/{id}` | Bearer | 204 | 仅作者；非作者 403 `FORBIDDEN`，无/已删 404 `COMMENT_NOT_FOUND` |
| PUT | `/posts/{id}/vote` | Bearer | 200 `{value}` | upsert；`value ∈ {up,down}` |
| DELETE | `/posts/{id}/vote` | Bearer | 204 | 未投过也 204（幂等） |
| POST | `/posts/{id}/favorite` | Bearer | 201 / 200 | 重复收藏 → 200，`data.alreadyFavorited` |
| DELETE | `/posts/{id}/favorite` | Bearer | 204 | 幂等 |
| GET | `/users/me/favorites?page&size` | Bearer | 200 `{list,total,page,size}` | 剔除 offline |
| GET | `/posts/{id}/engagement` | Bearer | 200 `{myVote,favorited}` | 只回"我的状态" |
| GET | `/posts/{id}`（home R5，改） | 匿名可 | 200 | **+`commentCount`/`upCount`/`downCount`** |

评论/回复投影（同一形状，两处复用）：
`{id, postId, parentCommentId, content, authorId, createdAt, updatedAt}`。

## 开放问题（不阻塞本期，登记即可）

- 评论要不要"编辑"与"作者可见的删除标记"（deleted 占位而非消失）？
- 投票是否要计入热帖榜排序（`replyCount` 静态值迟早要么被真值取代、要么被下线）。
- 作者显示名（D5）需要 `users` 或 `trip_profiles` 加列，属跨模块 change。

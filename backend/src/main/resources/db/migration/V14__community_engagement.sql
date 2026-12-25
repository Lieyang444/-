-- add-community-engagement（帖子详情页的评论/投票/收藏三个参与面）：
-- 把 V13 预留的扁平 comments 升级为可回复 + 可软删，并新建投票/收藏两张关系表。
-- 列风格沿用 database-conventions（camelCase + DATETIME(3) UTC + CHAR(36) UUIDv7
-- + utf8mb4_0900_ai_ci）。

-- D1：走 ALTER 而非另建第二张表——同一语义两张表会让"哪张是事实源"变成人脑知识。
-- dev 库该表此刻 0 行（V13 起无读写方），是无回填成本的一刻。
-- parentCommentId NOT NULL 与否就是"顶层/回复"的唯一判据；deletedAt 承载软删（读侧一律排除）。
ALTER TABLE comments
    ADD COLUMN parentCommentId CHAR(36) NULL COMMENT 'NULL=顶层评论；非 NULL=该评论的回复' AFTER userId,
    ADD COLUMN deletedAt DATETIME(3) NULL COMMENT 'UTC；非 NULL=已软删，读侧一律排除' AFTER updatedAt,
    ADD KEY idx_comment_parent (parentCommentId, createdAt),
    ADD CONSTRAINT fk_comment_parent FOREIGN KEY (parentCommentId) REFERENCES comments (id);

-- D3：PK (userId, postId) 即"一人一票"的事实源——赞踩互斥切换由同一行 value 覆盖完成，
-- 不需要 DELETE-then-INSERT，也就没有"票消失"的中间态；并发重复提交长不出第二行。
-- 计数不落 posts 列，读时 COUNT GROUP BY value 走 idx_vote_post（见 home R5 三计数）。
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

-- 收藏同样以复合 PK 为事实源（重复收藏撞主键 → 应用层映射 200 alreadyFavorited）。
-- idx_fav_user(userId, createdAt) 支撑"我的收藏"按收藏时刻倒序分页（R10）。
CREATE TABLE post_favorites (
    userId    CHAR(36)    NOT NULL,
    postId    CHAR(36)    NOT NULL,
    createdAt DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, postId),
    KEY idx_fav_user (userId, createdAt),
    CONSTRAINT fk_fav_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_fav_post FOREIGN KEY (postId) REFERENCES posts (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

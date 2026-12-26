-- add-article-engagement（文章的评论/投票/收藏三个参与面）：V20 一次建齐三张 article_* 表。
-- 为什么必须另建三张而不是复用 V13/V14 的 comments/post_votes/post_favorites：那三张表的
-- postId 外键全部钉在 posts（社区帖，V5）上，对 articles（后台文章，V12）计数恒为 0——
-- 挂上去就是三个装饰性的 0。多态 owner（给 post_* 加 ownerType）要 ALTER 已归档表的 PK/FK
-- 且丢掉外键完整性，仓库对用户产生的关系从不允许多态（design D3），故取三表。
-- 列风格沿用 database-conventions 既成事实（V12/V13/V14 同文重申）：camelCase + DATETIME(3) UTC
-- + CHAR(36) UUIDv7 主键 + utf8mb4_0900_ai_ci。号位取 20 而非 19：db/seed/V19 已占 19，
-- dev profile 把 migration 与 seed 合成一次扫描，同号会撞 Flyway「Found more than one migration
-- with version 19」。

-- article_comments：一次建齐可回复 + 可软删（design D4）。V13→V14 那次两段式是"社区帖已在线上、
-- 下期开评论不能等 ALTER"的应急，本期没有那个时间压力，两段式只会把同一份裁决做两次。
-- parentCommentId NOT NULL 与否就是"顶层/回复"的唯一判据；deletedAt 承载软删（读侧一律排除）。
-- 注意本表正文列名是 content（响应键同名），不像 comments 那样叫 bodyMd——照抄前先看清列名。
CREATE TABLE article_comments (
    id              CHAR(36)     NOT NULL,
    articleId       CHAR(36)     NOT NULL,
    userId          CHAR(36)     NOT NULL,
    parentCommentId CHAR(36)     NULL COMMENT 'NULL=顶层评论；非 NULL=该评论的回复',
    content         MEDIUMTEXT   NOT NULL,
    verified        TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '审核位；本期无写入方，A4 审核未接线前不得公开生产部署',
    createdAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    deletedAt       DATETIME(3)  NULL COMMENT '非 NULL=软删，读侧一律排除（不物理删，留审计）',
    PRIMARY KEY (id),
    KEY idx_ac_article (articleId, createdAt),
    KEY idx_ac_parent (parentCommentId, createdAt),
    CONSTRAINT fk_ac_article FOREIGN KEY (articleId) REFERENCES articles (id),
    CONSTRAINT fk_ac_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_ac_parent FOREIGN KEY (parentCommentId) REFERENCES article_comments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- article_votes：复合 PK (userId, articleId) 本身就是"一人一票"的事实源，不靠先查后写；
-- 改票 = 同一行 value 被 ON DUPLICATE KEY UPDATE 覆盖，赞踩互斥切换长不出第二行（spec articles S5.2）。
-- 计数不落 articles 列，一律由明细实时聚合（spec articles R7，community D4 同判例）。
CREATE TABLE article_votes (
    userId    CHAR(36)            NOT NULL,
    articleId CHAR(36)            NOT NULL,
    value     ENUM('up', 'down')  NOT NULL,
    createdAt DATETIME(3)         NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, articleId),
    KEY idx_av_article (articleId),
    CONSTRAINT fk_av_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_av_article FOREIGN KEY (articleId) REFERENCES articles (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- article_favorites：同样以复合 PK 为事实源（重复收藏撞主键 → 应用层映射 200 alreadyFavorited）；
-- idx_af_user(userId, createdAt) 为下期"articles 版我的收藏"预留（本期不做该列表，见 proposal 非目标）。
CREATE TABLE article_favorites (
    userId    CHAR(36)     NOT NULL,
    articleId CHAR(36)     NOT NULL,
    createdAt DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, articleId),
    KEY idx_af_user (userId, createdAt),
    CONSTRAINT fk_af_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_af_article FOREIGN KEY (articleId) REFERENCES articles (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 三张表的外键一律 RESTRICT（全仓 14 个迁移零 ON DELETE CASCADE，数据消失不藏在 DDL 里）。
-- 后果由应用层承担且已写进契约：DELETE /api/v1/articles/{id} 须在同一事务内先清这三张表的明细
-- 再删文章（design D9 / spec articles S1.7）——SchemaMigrationTest 里"带明细的文章删不动"是机理事实。

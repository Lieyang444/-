-- connect-spots-to-backend（/spots 接入真实后端）：景点参与面的两张表。
-- 为什么另建而非复用 V14/V20：那两族表的外键分别钉死 posts/articles，全仓用户关系表每列配真身 FK
-- 从不允许多态 owner（V20 D3 同判）；也不借 attraction_posts 挂到关联帖——V19 仅 12 条关联，
-- 且"给景点评论/收藏"与"给关联帖评论/收藏"是两件事。本 change 页面无投票 UI，故不建 attraction_votes。
-- 列风格沿用 database-conventions：camelCase + DATETIME(3) UTC + CHAR(36) UUIDv7 + utf8mb4_0900_ai_ci。
-- 号位 22 避让 V21__credential_epoch 与 db/seed/V19。

CREATE TABLE attraction_comments (
    id              CHAR(36)     NOT NULL,
    attractionId    CHAR(36)     NOT NULL,
    userId          CHAR(36)     NOT NULL,
    parentCommentId CHAR(36)     NULL COMMENT 'NULL=顶层；非 NULL=该评论的回复',
    content         MEDIUMTEXT   NOT NULL,
    verified        TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '审核位；本期无写入方，A4 审核未接线前不得公开生产部署',
    createdAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    deletedAt       DATETIME(3)  NULL COMMENT '非 NULL=软删，读侧一律排除（不物理删，留审计）',
    PRIMARY KEY (id),
    KEY idx_ac_attraction (attractionId, createdAt),
    KEY idx_ac_parent (parentCommentId, createdAt),
    CONSTRAINT fk_ata_attraction FOREIGN KEY (attractionId) REFERENCES attractions (id),
    CONSTRAINT fk_ata_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_ata_parent FOREIGN KEY (parentCommentId) REFERENCES attraction_comments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE attraction_favorites (
    userId       CHAR(36)    NOT NULL,
    attractionId CHAR(36)    NOT NULL,
    createdAt    DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, attractionId),
    KEY idx_af_user (userId, createdAt),
    CONSTRAINT fk_ataf_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_ataf_attraction FOREIGN KEY (attractionId) REFERENCES attractions (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

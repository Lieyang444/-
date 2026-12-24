-- V5 首页模块（add-home-feed §3.1）：recommend_slots + posts 最小列集。
-- 号位顺延裁决（spec §3.1）：原拟 V4 已被 db/seed/V4__seed_content.sql 占用——main profile
-- locations: db/migration,db/seed 共享 Flyway 版本空间；与 guides V2→V3 顺延同判例。
-- 本文件只含 DDL（test profile 钉回仅 migration，接口测试自种）；种子热帖在 db/seed/V6__seed_posts.sql。
-- targetId 为多态软引用（S2.1 读时跳过降级），不建 FK；posts 三个可空列建 FK（V3 同法）。

CREATE TABLE recommend_slots (
    id         CHAR(36)         NOT NULL,
    targetType ENUM('guide', 'card') NOT NULL,
    targetId   CHAR(36)         NOT NULL COMMENT 'guide=attraction_guides.id / card=scene_cards.id（软引用，S2.6）',
    sortOrder  TINYINT UNSIGNED NOT NULL,
    active     TINYINT(1)       NOT NULL DEFAULT 1,
    createdAt  DATETIME(3)      NOT NULL COMMENT 'UTC',
    updatedAt  DATETIME(3)      NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uq_target (targetType, targetId),               -- 一 target 一槽位
    KEY idx_active (active, sortOrder)                          -- 读装配主路径（≤6 行，应用层不变量）
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE posts (
    id          CHAR(36)              NOT NULL,
    title       VARCHAR(200)          NOT NULL,
    bodyMd      MEDIUMTEXT            NOT NULL,
    -- CHAR(6) 与父列 cities.code 同型（V3 attractions 同判例）：utf8mb4_0900_ai_ci 为
    -- NO PAD，VARCHAR 引 CHAR(6) 主键时 FK 比对含存储侧右补位 → 一切有效值 1452（dev 实测）。
    cityCode    CHAR(6)               NULL,
    cardId      CHAR(36)              NULL,
    userId      CHAR(36)              NULL,                     -- editor 种子可空（社区 P1 启用 user）
    authorType  ENUM('user', 'editor') NOT NULL DEFAULT 'editor',
    status      ENUM('open', 'resolved', 'offline') NOT NULL DEFAULT 'open',
    replyCount  INT UNSIGNED          NOT NULL DEFAULT 0,       -- 种子静态值（S4.2 声明）
    publishedAt DATETIME(3)           NOT NULL COMMENT 'UTC',
    createdAt   DATETIME(3)           NOT NULL COMMENT 'UTC',
    updatedAt   DATETIME(3)           NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    KEY idx_hot (status, replyCount, publishedAt),              -- 热帖流主路径（S4.1）
    CONSTRAINT fk_posts_city FOREIGN KEY (cityCode) REFERENCES cities (code),
    CONSTRAINT fk_posts_card FOREIGN KEY (cardId)   REFERENCES scene_cards (id),
    CONSTRAINT fk_posts_user FOREIGN KEY (userId)   REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

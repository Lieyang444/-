-- guides spec §3.1：内容域 8 表 + 索引 outbox（add-attraction-guides）。
-- 命名登记：tasks 1.1 原写 V2__content.sql，V2 已被 trip_profiles 占用 → 顺延 V3。
CREATE TABLE cities (
    code   CHAR(6)     NOT NULL,
    nameEn VARCHAR(60) NOT NULL,
    nameZh VARCHAR(60) NOT NULL,
    active TINYINT(1)  NOT NULL DEFAULT 1,
    PRIMARY KEY (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 八城种子（原 account 过渡白名单闭环；admin 可增改）。
INSERT INTO cities (code, nameEn, nameZh) VALUES
    ('CN-BJ', 'Beijing',   '北京'),
    ('CN-SH', 'Shanghai',  '上海'),
    ('CN-XA', "Xi'an",     '西安'),
    ('CN-CD', 'Chengdu',   '成都'),
    ('CN-CQ', 'Chongqing', '重庆'),
    ('CN-HZ', 'Hangzhou',  '杭州'),
    ('CN-GZ', 'Guangzhou', '广州'),
    ('CN-SZ', 'Shenzhen',  '深圳');

CREATE TABLE tags (
    id   CHAR(36)    NOT NULL,
    name VARCHAR(40) NOT NULL,
    slug VARCHAR(48) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_slug (slug)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE attractions (
    id              CHAR(36)     NOT NULL,
    nameEn          VARCHAR(120) NOT NULL,
    nameZh          VARCHAR(120) NULL,
    slug            VARCHAR(96)  NOT NULL,
    cityCode        CHAR(6)      NOT NULL,
    addressEn       VARCHAR(255) NULL,
    lat             DECIMAL(9, 6) NULL,
    lng             DECIMAL(9, 6) NULL,
    openHours       JSON         NULL,
    ticketPriceNote VARCHAR(200) NULL,
    coverUrl        VARCHAR(500) NULL,
    status          ENUM('draft', 'published', 'offline') NOT NULL DEFAULT 'draft', -- 景点下架≠删攻略，联动见 S7.2
    createdAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uk_attr_slug (slug),
    CONSTRAINT fk_attr_city FOREIGN KEY (cityCode) REFERENCES cities (code),
    KEY idx_attr_city_status (cityCode, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE attraction_guides (
    id                  CHAR(36)     NOT NULL,
    attractionId        CHAR(36)     NOT NULL,
    bodyMd              MEDIUMTEXT   NOT NULL,
    requiresBooking     TINYINT(1)   NOT NULL DEFAULT 0,
    passportChannelNote VARCHAR(500) NULL,
    docsRequired        JSON         NULL,
    paymentNote         VARCHAR(500) NULL,
    checklist           JSON         NULL,
    sourceLinks         JSON         NOT NULL,
    lastVerifiedAt      DATE         NOT NULL,
    status              ENUM('draft', 'published', 'offline') NOT NULL DEFAULT 'draft',
    publishedAt         DATETIME(3)  NULL,
    createdAt           DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt           DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uk_guide_attraction (attractionId), -- 1:1（S5.3）
    CONSTRAINT fk_guide_attr FOREIGN KEY (attractionId) REFERENCES attractions (id),
    KEY idx_browse (status, publishedAt, id)       -- 列表分页主路径
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE attraction_tags (
    attractionId CHAR(36) NOT NULL,
    tagId        CHAR(36) NOT NULL,
    PRIMARY KEY (attractionId, tagId),
    CONSTRAINT fk_at_attr FOREIGN KEY (attractionId) REFERENCES attractions (id),
    CONSTRAINT fk_at_tag FOREIGN KEY (tagId) REFERENCES tags (id),
    KEY idx_tag (tagId)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE scene_cards (
    id             CHAR(36)     NOT NULL,
    slug           VARCHAR(96)  NOT NULL,
    title          VARCHAR(120) NOT NULL,
    bodyMd         MEDIUMTEXT   NOT NULL,
    scenarioTag    ENUM('payment', 'transit', 'booking', 'medical', 'refund', 'dining', 'other') NOT NULL,
    sourceLinks    JSON         NOT NULL,
    lastVerifiedAt DATE         NOT NULL,
    status         ENUM('draft', 'published', 'offline') NOT NULL DEFAULT 'draft',
    publishedAt    DATETIME(3)  NULL,
    createdAt      DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt      DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uk_card_slug (slug),
    KEY idx_card_status (status, publishedAt)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE guide_revision_log (
    id          BIGINT     NOT NULL AUTO_INCREMENT,
    guideId     CHAR(36)   NOT NULL,
    snapshotJson JSON      NOT NULL,
    publishedBy CHAR(36)   NOT NULL,
    createdAt   DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    KEY idx_log_guide (guideId)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 榜单唯一数据源（home 只读）。裁决：草图 'guide' 并入 'attraction'（guide 1:1，S2.3）；
-- 'post' 预留社区 P1，本期无写入方。
CREATE TABLE page_view_stats (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    targetType ENUM('attraction', 'card', 'post') NOT NULL,
    targetId   CHAR(36)        NOT NULL,
    date       DATE            NOT NULL,
    pv         INT UNSIGNED    NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_target_day (targetType, targetId, date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- visitor 日去重登记表（S4.1 推导需求）：uk_target_day 只能保证"每 target 每天一行 pv 计数"，
-- "同 visitor 同日只 +1"需要 (target,date,visitor) 维度的存在性判定。visitor 一律存
-- SHA256(登录=userId/匿名=ip+UTCday+salt)，原始 IP/userId 不落库（S4.2）。
CREATE TABLE page_view_visitors (
    targetType  ENUM('attraction', 'card', 'post') NOT NULL,
    targetId    CHAR(36)        NOT NULL,
    date        DATE            NOT NULL,
    visitorHash CHAR(64)        NOT NULL,
    firstSeenAt DATETIME(3)     NOT NULL COMMENT 'UTC',
    PRIMARY KEY (targetType, targetId, date, visitorHash)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE index_outbox (
    id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    sourceType ENUM('guide', 'card') NOT NULL,
    sourceId   CHAR(36)        NOT NULL,
    op         ENUM('UPSERT', 'DELETE') NOT NULL,
    version    INT UNSIGNED    NOT NULL,
    status     ENUM('PENDING', 'DONE', 'FAILED') NOT NULL DEFAULT 'PENDING',
    attempts   TINYINT UNSIGNED NOT NULL DEFAULT 0,
    lastError  VARCHAR(500)    NULL,
    updatedAt  DATETIME(3)     NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    KEY idx_pending (status, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 裁决登记：ai-assistant spec §3.1 原文"doc_embeddings 归本 change 建"，但本变更的索引消费者
-- 是首个写入方——按 page_view_stats 同判例（首个写入者建表）提前到此；形状逐字取 ai-assistant
-- spec §3.1（一期 embedding JSON、应用层余弦）。ai-assistant 实施时不再重复建表。
CREATE TABLE doc_embeddings (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    sourceType   ENUM('guide', 'card') NOT NULL,
    sourceId     CHAR(36)        NOT NULL,
    chunkIndex   SMALLINT UNSIGNED NOT NULL,
    chunkText    MEDIUMTEXT      NOT NULL,
    embedding    JSON            NOT NULL,
    indexVersion INT UNSIGNED    NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_chunk (sourceType, sourceId, chunkIndex, indexVersion)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- cityCode FK 闭环（V2 注释预告的 V3 切换点）：先洗掉不在 cities 的过渡期脏值再加约束。
UPDATE trip_profiles SET cityCode = NULL
 WHERE cityCode IS NOT NULL AND cityCode NOT IN (SELECT code FROM cities);
ALTER TABLE trip_profiles
    ADD CONSTRAINT fk_tp_city FOREIGN KEY (cityCode) REFERENCES cities (code);

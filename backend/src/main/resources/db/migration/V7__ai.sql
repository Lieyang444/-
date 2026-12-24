-- add-ai-assistant tasks 1.1（qa spec §3.1）：会话/消息/图片/观测四表。
-- 号位登记：spec §3.1 原文"V3__ai.sql"写于迁移空间仅 V1/V2 时；V3 已被 guides 内容域占用、
-- V4/V6 为 db/seed 共享全局版本空间（V5 注释同判例），schema 顺延至 7。
-- doc_embeddings 故意缺席——guides V3 提前建表判例见 V3__content.sql 尾注（首写方建表），本变更不再重复建。
-- FK 一律 RESTRICT（spec §3.1"删除走应用层"）；FK 列与被引列同型同长（home V5 CHAR(6) 判例——
-- NO PAD collation 下子列必须与父键列同型，VARCHAR 引 CHAR 会对一切有效值误报 1452）。

-- 图片先建：chat_messages.imageId 引用它（建表顺序即依赖序）。
CREATE TABLE chat_images (
    id                CHAR(36)        NOT NULL,
    userId            CHAR(36)        NOT NULL,
    mime              VARCHAR(32)     NOT NULL,
    sizeBytes         INT UNSIGNED    NOT NULL,
    body              LONGBLOB        NOT NULL,
    visionDescription TEXT            NOT NULL,
    expiresAt         DATETIME(3)     NOT NULL,
    createdAt         DATETIME(3)     NOT NULL,
    PRIMARY KEY (id),
    KEY idx_expires (expiresAt)                        -- S5.2 TTL 30d 清扫 job 扫描键
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
-- userId 无 FK 登记：spec §3.1 列注仅 chat_sessions.userId/chat_messages.sessionId/imageId 画箭头；
-- chat_images.userId 归属判定由应用层 S5.2（非本人→404）承担，随 spec 原文执行。

CREATE TABLE chat_sessions (
    id        CHAR(36)     NOT NULL,
    userId    CHAR(36)     NOT NULL,
    title     VARCHAR(240) NOT NULL,                   -- S2.1 首条消息截 60 码点；240 为 utf8mb4 宽限
    createdAt DATETIME(3)  NOT NULL,
    updatedAt DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_user_updated (userId, updatedAt),          -- S2.4 列表游标分页
    CONSTRAINT fk_cs_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE chat_messages (
    id             CHAR(36)                            NOT NULL,
    sessionId      CHAR(36)                            NOT NULL,
    role           ENUM('user', 'assistant')           NOT NULL,
    content        MEDIUMTEXT                          NOT NULL,
    imageId        CHAR(36)                            NULL,
    citations      JSON                                NULL,   -- assistant 引用卡快照（只增不改，S3.3）
    solvedStatus   ENUM('solved', 'unsolved')          NULL,   -- NULL=未反馈
    unsolvedReason ENUM('WRONG_INFO', 'HARD_TO_UNDERSTAND', 'NOT_RESOLVED') NULL,
    moderated      TINYINT(1)                          NOT NULL DEFAULT 0,
    truncated      TINYINT(1)                          NOT NULL DEFAULT 0,
    createdAt      DATETIME(3)                         NOT NULL,
    PRIMARY KEY (id),
    KEY idx_session_created (sessionId, createdAt),             -- R2 窗口/全量取数
    CONSTRAINT fk_cm_session FOREIGN KEY (sessionId) REFERENCES chat_sessions (id),
    CONSTRAINT fk_cm_image   FOREIGN KEY (imageId)   REFERENCES chat_images (id),
    CONSTRAINT ck_cm_feedback_only_assistant CHECK (solvedStatus IS NULL OR role = 'assistant')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 观测全量落（proposal：含失败与兜底；无命中=补卡需求池）。
-- sessionId 允许 NULL：输入审核拒绝发生在隐式建档之前（S7.1 判定顺序），此时无会话可指。
CREATE TABLE ai_query_log (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    sessionId      CHAR(36)        NULL,
    queryText      VARCHAR(500)    NOT NULL,
    hit            TINYINT(1)      NOT NULL,
    topScore       DECIMAL(5,4)    NULL,                        -- 无检索（越界拒答）时 NULL
    latencyMs      INT             NOT NULL,
    firstTokenMs   INT             NULL,
    moderationFlag TINYINT(1)      NOT NULL DEFAULT 0,
    offTopic       TINYINT(1)      NOT NULL DEFAULT 0,
    finishReason   VARCHAR(16)     NOT NULL,
    createdAt      DATETIME(3)     NOT NULL,
    PRIMARY KEY (id),
    KEY idx_created (createdAt)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- add-user-module tasks 1.1（specs/users R1–R3）：个人中心、消息通知与站内信数据面。
-- 号位顺延自 V23（V24 为 db/seed 通道评分回填，仅 main profile 执行）。
-- FK 一律 RESTRICT（spec §3.1 判例：删除走应用层）；时间列统一 DATETIME(3) UTC。

ALTER TABLE users
    ADD COLUMN nickname  VARCHAR(40)  NULL COMMENT '用户昵称，trim 后 1-40 码点' AFTER emailVerifiedAt,
    ADD COLUMN bio       VARCHAR(300) NULL COMMENT '个人简介，trim 后 ≤300 码点' AFTER nickname,
    ADD COLUMN avatarUrl VARCHAR(500) NULL COMMENT '头像 https URL' AFTER bio;

-- R1 固定标签目录复用 V3 的 tags(slug)，零新目录表。
CREATE TABLE user_interest_tags (
    userId    CHAR(36)     NOT NULL,
    tagSlug   VARCHAR(48)  NOT NULL,
    createdAt DATETIME(3)  NOT NULL,
    PRIMARY KEY (userId, tagSlug),
    KEY idx_uit_tag (tagSlug),
    CONSTRAINT fk_uit_user FOREIGN KEY (userId)  REFERENCES users (id),
    CONSTRAINT fk_uit_tag  FOREIGN KEY (tagSlug) REFERENCES tags (slug)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- R2 互动通知：targetId 多态（post/article/attraction）故不建 FK，与 ai_query_log 同判例。
CREATE TABLE notifications (
    id           CHAR(36)     NOT NULL,
    recipientId  CHAR(36)     NOT NULL,
    actorId      CHAR(36)     NOT NULL,
    type         ENUM('POST_VOTE', 'POST_COMMENT', 'POST_FAVORITE',
                      'ARTICLE_VOTE', 'ARTICLE_COMMENT', 'ARTICLE_FAVORITE',
                      'ATTRACTION_COMMENT', 'ATTRACTION_FAVORITE') NOT NULL,
    targetType   ENUM('post', 'article', 'attraction') NOT NULL,
    targetId     CHAR(36)     NOT NULL,
    readAt       DATETIME(3)  NULL,
    createdAt    DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_notif_inbox (recipientId, readAt, createdAt DESC, id DESC),
    CONSTRAINT fk_notif_recipient FOREIGN KEY (recipientId) REFERENCES users (id),
    CONSTRAINT fk_notif_actor     FOREIGN KEY (actorId)     REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- R3 双人唯一会话：userA < userB 恒由应用层规范化，UNIQUE 兜住并发双会话。
CREATE TABLE dm_conversations (
    id                 CHAR(36)      NOT NULL,
    userA              CHAR(36)      NOT NULL,
    userB              CHAR(36)      NOT NULL,
    lastMessagePreview VARCHAR(200)  NULL,
    lastMessageAt      DATETIME(3)   NULL,
    createdAt          DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_dmc_pair (userA, userB),
    KEY idx_dmc_a (userA, lastMessageAt),
    KEY idx_dmc_b (userB, lastMessageAt),
    CONSTRAINT fk_dmc_a FOREIGN KEY (userA) REFERENCES users (id),
    CONSTRAINT fk_dmc_b FOREIGN KEY (userB) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE dm_messages (
    id             CHAR(36)      NOT NULL,
    conversationId CHAR(36)      NOT NULL,
    senderId       CHAR(36)      NOT NULL,
    body           VARCHAR(2000) NOT NULL,
    readAt         DATETIME(3)   NULL,
    createdAt      DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_dm_conv (conversationId, createdAt, id),
    CONSTRAINT fk_dm_conversation FOREIGN KEY (conversationId) REFERENCES dm_conversations (id),
    CONSTRAINT fk_dm_sender       FOREIGN KEY (senderId)       REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

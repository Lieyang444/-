-- account spec §3.1：users + refresh_tokens（MySQL 8.4，utf8mb4_0900_ai_ci；
-- email 唯一索引在该 collation 下天然大小写不敏感，应用层 trim→lowercase→NFC 双保险）
CREATE TABLE users (
    id           CHAR(36)     NOT NULL COMMENT 'UUIDv7（时间有序）',
    email        VARCHAR(254) NOT NULL,
    passwordHash VARCHAR(255) NOT NULL COMMENT 'Argon2id 编码串（含参数）',
    createdAt    DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt    DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE refresh_tokens (
    id        CHAR(36)    NOT NULL COMMENT 'UUIDv7',
    userId    CHAR(36)    NOT NULL,
    jti       CHAR(36)    NOT NULL,
    familyId  CHAR(36)    NOT NULL COMMENT '登录=新族；refresh 同族续命',
    expiresAt DATETIME(3) NOT NULL COMMENT 'UTC，签发+30d',
    revokedAt DATETIME(3) NULL COMMENT '非空=已吊销/已消费（一次性 jti）',
    createdAt DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_rt_jti (jti),
    KEY idx_rt_user (userId, expiresAt),
    KEY idx_rt_family (familyId),
    CONSTRAINT fk_rt_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

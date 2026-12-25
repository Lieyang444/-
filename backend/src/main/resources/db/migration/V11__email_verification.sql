-- add-account-security R12：给 email_unverified 态补上生产者与出口所需的数据面（specs/auth R12）。
-- tokenHash 只存验证 token 的 SHA-256（hex 小写 64 位）：明文只在发送通道出现一次，库被读也无法复用。
-- 一次性消费写 consumedAt 而非删行（保留可审计的重放证据）；idx_user 支撑 send 的"未过期即复用"与验证后的清理查询。
CREATE TABLE email_verifications (
    id         CHAR(36)     NOT NULL COMMENT 'UUIDv7（时间有序）',
    userId     CHAR(36)     NOT NULL,
    tokenHash  CHAR(64)     NOT NULL COMMENT '验证 token 的 SHA-256（hex 小写），不存明文',
    expiresAt  DATETIME(3)  NOT NULL COMMENT 'UTC，签发 +30min；NOT NULL：不允许无限期凭据',
    consumedAt DATETIME(3)  NULL COMMENT '非空=已消费（一次性 token）',
    createdAt  DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uq_ev_token (tokenHash),
    KEY idx_user (userId, expiresAt),
    CONSTRAINT fk_ev_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 验证完成时刻，NULL=从未验证。与 status 分工：status 是 R9 闸门裁决的唯一依据，本列是事实记录（send 幂等判据）。
ALTER TABLE users
    ADD COLUMN emailVerifiedAt DATETIME(3) NULL COMMENT 'UTC，邮箱验证完成时刻；NULL=未验证'
    AFTER status;

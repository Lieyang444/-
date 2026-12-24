-- add-auth-security-and-status R9：users.status 四态（active/locked/deleted/email_unverified）。
-- 新增行默认 active（不回退已生效 S1.1 注册即登录）；存量行由 DEFAULT 回填 active。
-- MySQL ENUM 与后端 UserStatus 枚举双保险，非法/空值直接在 DB 层拒绝。
ALTER TABLE users
    ADD COLUMN status ENUM('active', 'locked', 'deleted', 'email_unverified')
    NOT NULL DEFAULT 'active' COMMENT '账户状态：active/locked/deleted/email_unverified'
    AFTER passwordHash;

-- add-todo-list（todo spec §3.2）：单用户私有待办清单。
-- 列型逐格对 spec：CHAR(36) UUIDv7 主键（database-conventions，时间有序免页裂）、
-- utf8mb4 使 VARCHAR(n) 按字符计、与 API 的 Unicode 码点口径天然一致；
-- DATETIME(3) 毫秒精度是 keyset 排序稳定的前提（createdAt 撞值靠 id 破平）。
-- version 是应用层乐观锁位（仅成功变更 +1，幂等无操作不动），不是 JPA @Version。
-- 索引一把四段：idx_user_done_created (userId, done, createdAt, id) 覆盖
-- active/done 过滤 + 排序 + 破平；status=all 走同索引的 (userId,…) 前缀。
-- userId 不出现在任何请求/响应里，但它是行归属的事实源——FK 兜住悬空归属。

CREATE TABLE todo (
    id        CHAR(36)       NOT NULL COMMENT 'UUIDv7（时间有序）',
    userId    CHAR(36)       NOT NULL COMMENT '归属，只从 JWT 派生，永不出现在请求/响应',
    title     VARCHAR(200)   NOT NULL COMMENT 'trim 后 1–200 码点',
    notes     VARCHAR(2000)  NULL COMMENT 'NULL=无备注/已清空，与空串可辨',
    done      TINYINT(1)     NOT NULL DEFAULT 0,
    version   INT UNSIGNED   NOT NULL DEFAULT 0 COMMENT '乐观锁，仅成功变更 +1',
    createdAt DATETIME(3)    NOT NULL COMMENT 'UTC',
    updatedAt DATETIME(3)    NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    KEY idx_user_done_created (userId, done, createdAt, id),
    CONSTRAINT fk_todo_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

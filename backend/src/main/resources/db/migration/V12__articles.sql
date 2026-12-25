-- spec 后端 CRUD（post 模块）：文章表。
-- 为什么不与 home 的 posts 共表（V5）：posts.status 是 ENUM('open','resolved','offline') 社区帖
-- 语义，与 draft|published 不可调和，且 GET /api/v1/posts/{id} 路由已被 PostsController 占用
-- （同路径二次挂 handler 会 ambiguous mapping 启动失败）。表列风格沿用仓库 database-conventions
-- 既成事实：camelCase + DATETIME(3) UTC + CHAR(36) UUIDv7 主键 + utf8mb4_0900_ai_ci。
CREATE TABLE articles (
    id         CHAR(36)                  NOT NULL,
    authorId   CHAR(36)                  NOT NULL,
    title      VARCHAR(200)              NOT NULL,
    content    MEDIUMTEXT                NOT NULL,
    coverImage VARCHAR(500)              NULL,
    tags       JSON                      NULL,
    status     ENUM('draft','published') NOT NULL DEFAULT 'draft',
    createdAt  DATETIME(3)               NOT NULL,
    updatedAt  DATETIME(3)               NOT NULL,
    PRIMARY KEY (id),
    KEY idx_status_created (status, createdAt),
    KEY idx_author (authorId),
    CONSTRAINT fk_articles_author FOREIGN KEY (authorId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

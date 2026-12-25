-- add-community-placeholder（社区 P1 占位层）：waitlist 收集 + 评论/打标表预建。
-- 社区帖本体复用 V5 的 posts（含 db/seed/V6 十二条 editor 种子）与 home R5 的
-- GET /api/v1/posts/{id}，本期不新建帖表、不新建详情端点——posts(社区帖) 与
-- articles(后台文章，V12) 是两套表，勿混。列风格沿用 database-conventions：
-- camelCase + DATETIME(3) UTC + CHAR(36) UUIDv7 主键 + utf8mb4_0900_ai_ci。

-- 唯一上线前的需求收集面：email 去重全靠 collation 层 UNIQUE（大小写不敏感），
-- 应用层规范化只是让重复以幂等而非 500 呈现；并发同邮箱由本唯一键兜住。
CREATE TABLE community_waitlist (
    id        CHAR(36)      NOT NULL,
    email     VARCHAR(254)  NOT NULL COMMENT '已规范化（trim+lowercase+NFC）',
    createdAt DATETIME(3)   NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uq_waitlist_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- comments / post_tags 本期只建表、无读写方（design §关键决策）：
-- 社区帖已在线上，下期开评论/打标不能等 ALTER，故此刻按 §3.4 扁平形状落库。
-- comments 不预加 parentId：§3.4 未声明 threaded 回复，预留列反而要背上索引与语义裁决（开放问题）。
CREATE TABLE comments (
    id        CHAR(36)    NOT NULL,
    postId    CHAR(36)    NOT NULL,
    userId    CHAR(36)    NOT NULL,
    bodyMd    MEDIUMTEXT  NOT NULL,
    verified  TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '审核位，本期无写入方',
    createdAt DATETIME(3) NOT NULL COMMENT 'UTC',
    updatedAt DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    KEY idx_comment_post (postId, createdAt),
    CONSTRAINT fk_comment_post FOREIGN KEY (postId) REFERENCES posts (id),
    CONSTRAINT fk_comment_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE post_tags (
    postId CHAR(36) NOT NULL,
    tagId  CHAR(36) NOT NULL,
    PRIMARY KEY (postId, tagId),
    KEY idx_pt_tag (tagId),
    CONSTRAINT fk_pt_post FOREIGN KEY (postId) REFERENCES posts (id),
    CONSTRAINT fk_pt_tag FOREIGN KEY (tagId) REFERENCES tags (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

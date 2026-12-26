-- add-attraction-relations（guides R10/R11 + D1/D4）：景点↔帖子多对多关联表 + attractions.description 加列。
-- design D1：复合 PK (attractionId, postId) 即"同一对只一行"的事实源（post_votes/post_favorites
-- 同法，不靠先查后写；也无代理 id——整组替换后行级字节收敛）。FK 双向指向 attractions（V3）与
-- posts（V5，home 建表；跨能力读依赖早已存在，此处仅 DDL 显式化）。
-- sortOrder 由 PUT 整组替换服务端重排 0..n-1（D2，R9 同构）；createdAt 是挂链时刻，
-- 帖侧投影（home R5 attractions）按它倒序。
-- idx_ap_attr_order 景点侧运营读、idx_ap_post 帖侧反查（D10 免压测：前缀等值常数行）。
-- description 纯加列（V9 transport 同法）：详情页短导语，可空标量（S2.6 口径 NULL 原样）。

CREATE TABLE attraction_posts (
    attractionId CHAR(36)    NOT NULL COMMENT 'UUID，写面只从路径参数取',
    postId       CHAR(36)    NOT NULL COMMENT 'UUID；offline 帖允许挂链（D2 裁决：写面只查存在性）',
    sortOrder    SMALLINT    NOT NULL COMMENT '服务端按数组序重排 0..n-1，客户端不可写',
    createdAt    DATETIME(3) NOT NULL COMMENT 'UTC 挂链时刻，帖侧投影排序键',
    PRIMARY KEY (attractionId, postId),
    KEY idx_ap_attr_order (attractionId, sortOrder),
    KEY idx_ap_post (postId),
    CONSTRAINT fk_ap_attr FOREIGN KEY (attractionId) REFERENCES attractions (id),
    CONSTRAINT fk_ap_post FOREIGN KEY (postId) REFERENCES posts (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

ALTER TABLE attractions ADD description VARCHAR(300) NULL COMMENT '短导语（R6 ≤300 码点），NULL=未配置';

-- add-attraction-images（guides R9）：景点图集行表。
-- design D1：URL 行表而非 JSON 列/LONGBLOB——图集要独立写面（不吃攻略 PATCH 的 64KB 闸
-- 与重索引），组内去重只有 UNIQUE 能钉；外链形态沿用 attractions.coverUrl 先例（D2：
-- qa 的 LONGBLOB+vision 通道是 QA 域专属裁决，不套用到内容图）。
-- sortOrder 由 PUT 整组替换服务端重排 0..n-1（design D3），行序即展示序。
-- idx_img_attr_order 是公开读投影 (attractionId, sortOrder) 的覆盖前缀（每景点 ≤10 行，D9 免压测）。
-- FK 不带 CASCADE 删除链之外的语义：景点删除即图集随行俱灭（admin 面景点无删除端点，兜底用）。

CREATE TABLE attraction_images (
    id           CHAR(36)     NOT NULL COMMENT 'UUIDv7',
    attractionId CHAR(36)     NOT NULL COMMENT '归属景点，写面只从路径参数取',
    url          VARCHAR(500) NOT NULL COMMENT '^https:// 前缀，与 coverUrl 同宽同例',
    alt          VARCHAR(200) NULL COMMENT '可空；空则前端兜底 nameEn（design D8）',
    sortOrder    SMALLINT     NOT NULL COMMENT '服务端按数组序重排 0..n-1，客户端不可写',
    createdAt    DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uk_img_attr_url (attractionId, url),
    KEY idx_img_attr_order (attractionId, sortOrder),
    CONSTRAINT fk_img_attr FOREIGN KEY (attractionId) REFERENCES attractions (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- add-spot-ranking-page-and-api（/spots/ranking 高分榜）：attractions 真实评分列与榜单读索引。
-- 可空 DECIMAL(2,1)：draft/offline/未评分行保持 NULL，高分榜只取非 NULL，不派生假评分（design D2）。
-- 号位 23 避让 db/migration/V22 与 db/seed/V19；dev 评分种子顺延 V24（db/seed 通道，test profile 不跑）。

ALTER TABLE attractions
    ADD COLUMN rating DECIMAL(2,1) NULL COMMENT 'Editorial score 1.0-5.0' AFTER coverUrl,
    ADD KEY idx_attr_rating (status, rating DESC);

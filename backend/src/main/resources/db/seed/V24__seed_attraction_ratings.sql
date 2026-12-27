-- add-spot-ranking-page-and-api（design D2）：main profile dev 库 35 条 published 景点确定性评分种子。
-- 仅走 db/seed 通道（与 V4/V6/V10/V17/V19 同法），test profile 钉回仅 migration，故接口测试自种评分与收藏。
-- 评分 4.1–4.9 按固定步长 7 分布，与 nameEn 字母序不重合，使高分榜与热度榜 visibly 不同；不新建评分表。

UPDATE attractions SET rating = 4.1 WHERE slug = '798-art-district' AND status = 'published';
UPDATE attractions SET rating = 4.8 WHERE slug = 'badaling-great-wall' AND status = 'published';
UPDATE attractions SET rating = 4.6 WHERE slug = 'baiyun-mountain' AND status = 'published';
UPDATE attractions SET rating = 4.4 WHERE slug = 'big-wild-goose-pagoda' AND status = 'published';
UPDATE attractions SET rating = 4.2 WHERE slug = 'canton-tower' AND status = 'published';
UPDATE attractions SET rating = 4.9 WHERE slug = 'chen-clan-ancestral-hall' AND status = 'published';
UPDATE attractions SET rating = 4.7 WHERE slug = 'chengdu-giant-panda-base' AND status = 'published';
UPDATE attractions SET rating = 4.5 WHERE slug = 'dameisha-beach' AND status = 'published';
UPDATE attractions SET rating = 4.3 WHERE slug = 'du-fu-thatched-cottage' AND status = 'published';
UPDATE attractions SET rating = 4.1 WHERE slug = 'e2e-bund-night' AND status = 'published';
UPDATE attractions SET rating = 4.8 WHERE slug = 'hefang-street' AND status = 'published';
UPDATE attractions SET rating = 4.6 WHERE slug = 'hongya-cave' AND status = 'published';
UPDATE attractions SET rating = 4.4 WHERE slug = 'huaqiangbei' AND status = 'published';
UPDATE attractions SET rating = 4.2 WHERE slug = 'jiefangbei' AND status = 'published';
UPDATE attractions SET rating = 4.9 WHERE slug = 'jinli-old-street' AND status = 'published';
UPDATE attractions SET rating = 4.7 WHERE slug = 'lingyin-temple' AND status = 'published';
UPDATE attractions SET rating = 4.5 WHERE slug = 'mount-qingcheng' AND status = 'published';
UPDATE attractions SET rating = 4.3 WHERE slug = 'muslim-quarter' AND status = 'published';
UPDATE attractions SET rating = 4.1 WHERE slug = 'oriental-pearl-tower' AND status = 'published';
UPDATE attractions SET rating = 4.8 WHERE slug = 'shamian-island' AND status = 'published';
UPDATE attractions SET rating = 4.6 WHERE slug = 'shanghai-disneyland' AND status = 'published';
UPDATE attractions SET rating = 4.4 WHERE slug = 'shanghai-museum' AND status = 'published';
UPDATE attractions SET rating = 4.2 WHERE slug = 'shenzhen-bay-park' AND status = 'published';
UPDATE attractions SET rating = 4.9 WHERE slug = 'summer-palace' AND status = 'published';
UPDATE attractions SET rating = 4.7 WHERE slug = 'temple-of-heaven' AND status = 'published';
UPDATE attractions SET rating = 4.5 WHERE slug = 'terracotta-army' AND status = 'published';
UPDATE attractions SET rating = 4.3 WHERE slug = 'the-bund' AND status = 'published';
UPDATE attractions SET rating = 4.1 WHERE slug = 'the-forbidden-city' AND status = 'published';
UPDATE attractions SET rating = 4.8 WHERE slug = 'west-lake' AND status = 'published';
UPDATE attractions SET rating = 4.6 WHERE slug = 'window-of-the-world' AND status = 'published';
UPDATE attractions SET rating = 4.4 WHERE slug = 'xi-an-city-wall' AND status = 'published';
UPDATE attractions SET rating = 4.2 WHERE slug = 'xixi-wetland' AND status = 'published';
UPDATE attractions SET rating = 4.9 WHERE slug = 'yangtze-cableway' AND status = 'published';
UPDATE attractions SET rating = 4.7 WHERE slug = 'yu-garden' AND status = 'published';
UPDATE attractions SET rating = 4.5 WHERE slug = 'zuocang-art-district' AND status = 'published';

-- add-weekly-fact-auto-refresh tasks 3.4（design D10 ④ / specs/guides R15）：
-- attraction_facts.status 增两个自动面终态 auto_applied / auto_skipped。
-- 号位顺延自 V28。既有三个状态值的语义与既有行的取值零改动——ENUM 尾部追加成员，
-- 不重排、不改名，人工通路（accept / reject 都以 status='pending' 为唯一入口判据）一字未动。
--
-- 三处必须写在迁移里、不能只留在代码里的理由：
-- ①为什么是新号 V29 而不是回去改 V28：V28 已在 dev 库应用，Flyway 对已应用迁移按 checksum 校验，
--   编辑它会让下一次 migrate 直接 validate failed——"改历史迁移"不是发布，是造一台能跑、
--   另一台跑不起来的状态。形状的新增只走新号。这不违反 V28 头部那条"零 ALTER 既有表"：
--   那句说的是 attractions / attraction_guides 的**列集**，本件对候选表只做**枚举成员加法**，
--   既不加列也不改任何既有列的类型与可空性。
-- ②为什么扩展 status 而不是另加一列 autoDecision：加列会让"运营待办队列"的判据从
--   status='pending' 变成 (status='pending' AND autoDecision IS NULL) 这种两列合取，
--   两处各写一份就可能各漂一份；而借用 rejected 会把"自动跳过"混进人工拒绝统计。
--   status 单一真值域是 R14 的既有形状，扩展它是最小改动（用户 2026-12-29 裁决，见 design D10 ④）。
-- ③为什么必须把 DEFAULT 'pending' 重述一遍：MySQL 的 MODIFY COLUMN 是**整列重定义**，
--   不写回 DEFAULT 就把"导入即 pending"（D1／S13.1）的默认值静默丢掉。SchemaMigrationTest 里
--   有一条不传 status 的 INSERT 专拦这种丢失，别指望人眼看出少了一小截子句。

ALTER TABLE attraction_facts
    MODIFY COLUMN status ENUM('pending', 'accepted', 'rejected', 'auto_applied', 'auto_skipped')
    NOT NULL DEFAULT 'pending'
    COMMENT 'pending 待人工裁 / accepted|rejected 人工终态 / auto_applied|auto_skipped 自动面终态（D10 ④）：自动量不得混进人工统计';

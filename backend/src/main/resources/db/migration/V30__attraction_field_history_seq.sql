-- add-weekly-fact-auto-refresh tasks 3.6（design D5）：给字段历史一列单调序，"按历史倒序还原"才有定义。
--
-- ①为什么不回改 V28：V28 已在 dev 库应用，编辑已应用迁移会让下一次 migrate 按 checksum 直接
--   validate failed（判例同 V29 另起新号，而不是把 status 域塞回 V27/V28）。
-- ②为什么 `ORDER BY appliedAt DESC, id DESC` 不够——V28 头部与 §2.1 断言的注释都把 id 当作"同毫秒
--   tiebreaker"，这句话是错的：`common/Uuid7.java` 在同一毫秒内 `rand_a` 是 12 bit 随机数，
--   于是同一毫秒里 id 的字典序与写入先后**统计独立**。`appliedAt` 只到 DATETIME(3)，一次
--   auto-accept 循环里两条 history 的 `LocalDateTime.now` 几乎必然落在同一毫秒；而同一 runId 重跑
--   （V28 轮次表 PK 注释明写"重跑覆盖，不长出第二行"，说明重跑是本设计预期会发生的事）会让同一
--   (attractionId, field) 出现两条**不同 prevValue** 的历史——此时倒序就是抛硬币，抛错一次，
--   回滚把字段停在中间值上：静默错值，且坏在 proposal 风险表 1/2 行唯一的缓解措施上。
--   单调 `seq` 存的是物理写入序，与 id 随机性、JVM 时钟精度都无关，是这里唯一可靠的序。
-- ③为什么必须同迁移建键：MySQL 要求 AUTO_INCREMENT 列必须被索引，否则 ALTER 直接报错。
--   键做成普通二级键即可——rollback 一次取整轮历史，不按 seq 做范围查。
-- 存量行由 InnoDB 按表的物理顺序回填 1..n（本表所有既有写入都发生在同一写入口，物理序即写入序）。
ALTER TABLE attraction_field_history
    ADD COLUMN seq BIGINT NOT NULL AUTO_INCREMENT,
    ADD KEY idx_afh_seq (seq);

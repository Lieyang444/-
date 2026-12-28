package com.myfirstproject.backend.common;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * RAG 索引 outbox 的唯一入队口径（guides S7.1，expand-rag-knowledge-base tasks 2.5）。
 *
 * <p>为什么是一个件而不是两处私有方法：version 的 {@code COALESCE(MAX(version),0)+1} 是消费者
 * "按文档原子换版"（S7.1）的唯一判据，两个写入方各写一套 SQL 时，任何一侧改成"全局 MAX"或
 * "漏掉 +1"都会让新旧版本在 {@code doc_embeddings} 里同时可见——检索会同时引用改前与改后的正文，
 * 且没有任何报错。故 guides/cards/attractions/articles 四类来源 SHALL 全部经此入队。
 *
 * <p>调用方约定：SHALL 与业务写库同一事务（本件不自带 {@code @Transactional}，
 * 由调用方的事务边界负责——outbox 的语义前提就是"与业务变更同事务提交"）。
 */
@Component
public class IndexOutbox {

    private final JdbcTemplate jdbc;

    public IndexOutbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** S7.1 同事务写 outbox：version 按 (sourceType,sourceId) 单调 +1；表内 MAX 即该文档历史版本数。 */
    public void enqueue(String sourceType, String sourceId, String op) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(version), 0) FROM index_outbox"
                + " WHERE sourceType = ? AND sourceId = ?", Integer.class, sourceType, sourceId);
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, status, attempts, updatedAt)"
                        + " VALUES (?, ?, ?, ?, 'PENDING', 0, ?)",
                sourceType, sourceId, op, (max == null ? 0 : max) + 1, nowTs());
    }

    /** 该文档是否已有待消化行（PENDING/FAILED）：reindex 幂等判据（guides S12.2）。 */
    public boolean hasPending(String sourceType, String sourceId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM index_outbox WHERE sourceType = ? AND sourceId = ?"
                + " AND status IN ('PENDING','FAILED')", Integer.class, sourceType, sourceId);
        return n != null && n > 0;
    }

    private static LocalDateTime nowTs() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}

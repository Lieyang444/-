package com.myfirstproject.backend.guides.index;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.embed.EmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * outbox → 切块 → 嵌入 → 按文档原子换版 的索引消费者（guides R7 / tasks 2.3）。
 *
 * <p>S7.1 UPSERT：整批 (sourceType,sourceId,indexVersion=version) 插入与 outbox 置 DONE
 * 同事务；**提交点后**删除旧 indexVersion 行——检索任意时刻只见一个版本；
 * 删除失败仅记日志（幂等，下一次换版兜底清理），不回滚已完成的换版。
 * S7.2 DELETE：删该文档全部向量行。
 * S7.3 嵌入失败：单文档退避（app.index.retry-backoff-seconds 五档=第 1~5 次失败后的等待），
 * 初始 1 次 + 退避重试 5 次，即 attempts&gt;5 时置 FAILED（死信）+ error 日志（含 traceId，A6）。
 * S7.4 未配置 embedding：整个 tick 直接返回——行保持 PENDING、attempts 不计数、不报错；
 * 配置就绪后下个 tick 自动排空（EmbeddingClient 每调用现读配置，免重启）。
 *
 * <p>裁决登记：表无 nextAttemptAt 列（spec §3 SQL 即如此），退避等待以 attempts 档
 * 对照 updatedAt（每次尝试都刷新）推导——免加列免迁移。
 * 每行独立 try/catch：任何异常永不升级为公开读的 5xx（R8/S7.3 可用性优先）。
 */
@Component
public class IndexConsumer {

    private static final Logger log = LoggerFactory.getLogger(IndexConsumer.class);
    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final String DEFAULT_BACKOFF = "60,300,900,3600,21600";

    private final JdbcTemplate jdbc;
    private final EmbeddingClient embedder;
    private final Environment env;
    private final TransactionTemplate tx;

    public IndexConsumer(JdbcTemplate jdbc, EmbeddingClient embedder, Environment env, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.embedder = embedder;
        this.env = env;
        this.tx = tx;
    }

    @Scheduled(initialDelayString = "${app.index.initial-delay-ms:10000}",
            fixedDelayString = "${app.index.poll-ms:5000}")
    public void poll() {
        try {
            drainBatch();
        } catch (Exception e) {
            log.error("index poll tick failed", e);
        }
    }

    /** 一个 tick：处理一批到期的 PENDING 行，返回本轮触达行数。测试手动驱动（调度在 test profile 停摆）。 */
    public int drainBatch() {
        if (!embedder.isConfigured()) {
            return 0;   // S7.4：积压不报错、不计数
        }
        long[] backoff = backoffSeconds();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, sourceType, sourceId, op, version, attempts, updatedAt"
                        + " FROM index_outbox WHERE status = 'PENDING' ORDER BY id LIMIT 50");
        int processed = 0;
        Instant now = Instant.now();
        for (Map<String, Object> row : rows) {
            int attempts = ((Number) row.get("attempts")).intValue();
            if (attempts > 0) {
                long waitSec = backoff[Math.min(attempts - 1, backoff.length - 1)];
                Instant eligibleAt = toInstant(row.get("updatedAt")).plusSeconds(waitSec);
                if (eligibleAt.isAfter(now)) {
                    continue;   // 退避窗口未至
                }
            }
            process(row, attempts, backoff.length);
            processed++;
        }
        return processed;
    }

    private void process(Map<String, Object> row, int priorAttempts, int maxRetries) {
        long id = ((Number) row.get("id")).longValue();
        String type = String.valueOf(row.get("sourceType"));
        String sourceId = (String) row.get("sourceId");
        int version = ((Number) row.get("version")).intValue();
        MDC.put("traceId", Uuid7.next().toString());
        try {
            if ("DELETE".equals(String.valueOf(row.get("op")))) {
                jdbc.update("DELETE FROM doc_embeddings WHERE sourceType = ? AND sourceId = ?", type, sourceId);
                markDone(id);
                return;
            }
            String bodyMd = bodyOf(type, sourceId);
            if (bodyMd == null) {
                // 防御分支：内容永不硬删（admin 无 DELETE），出现即数据事故 → 死信可见
                markFailed(id, "source row not found");
                log.error("index dead-letter: source row not found sourceType={} sourceId={} outboxId={}",
                        type, sourceId, id);
                return;
            }
            List<String> chunks = Chunker.chunks(bodyMd);
            List<float[]> vectors = embedder.embed(chunks);
            tx.executeWithoutResult(status -> {
                for (int i = 0; i < chunks.size(); i++) {
                    jdbc.update("INSERT INTO doc_embeddings"
                                    + " (sourceType, sourceId, chunkIndex, chunkText, embedding, indexVersion)"
                                    + " VALUES (?, ?, ?, ?, ?, ?)",
                            type, sourceId, i, chunks.get(i), OM.writeValueAsString(vectors.get(i)), version);
                }
                markDone(id);
            });
            try {
                int stale = jdbc.update("DELETE FROM doc_embeddings"
                        + " WHERE sourceType = ? AND sourceId = ? AND indexVersion <> ?", type, sourceId, version);
                if (stale > 0) {
                    log.info("index swapped: sourceType={} sourceId={} version={} chunks={} dropped={}",
                            type, sourceId, version, chunks.size(), stale);
                }
            } catch (Exception e) {
                log.error("stale-version cleanup failed (idempotent, next swap retries)"
                        + " sourceType={} sourceId={}", type, sourceId, e);
            }
        } catch (Exception e) {
            int attempts = priorAttempts + 1;
            String err = abbreviate(String.valueOf(e));
            if (attempts > maxRetries) {
                markFailed(id, err);
                log.error("index dead-letter after {} attempts: sourceType={} sourceId={} outboxId={} err={}",
                        attempts, type, sourceId, id, err);
            } else {
                jdbc.update("UPDATE index_outbox SET attempts = ?, lastError = ?, updatedAt = ? WHERE id = ?",
                        attempts, err, Timestamp.from(Instant.now()), id);
                log.warn("index attempt {} failed (backoff pending): sourceType={} sourceId={} err={}",
                        attempts, type, sourceId, err);
            }
        } finally {
            MDC.remove("traceId");
        }
    }

    private String bodyOf(String type, String sourceId) {
        String sql = switch (type) {
            case "guide" -> "SELECT bodyMd FROM attraction_guides WHERE id = ?";
            case "card" -> "SELECT bodyMd FROM scene_cards WHERE id = ?";
            default -> throw new IllegalArgumentException("unknown sourceType: " + type);
        };
        List<String> found = jdbc.queryForList(sql, String.class, sourceId);
        return found.isEmpty() ? null : found.get(0);
    }

    private void markDone(long id) {
        jdbc.update("UPDATE index_outbox SET status = 'DONE', lastError = NULL, updatedAt = ? WHERE id = ?",
                Timestamp.from(Instant.now()), id);
    }

    private void markFailed(long id, String err) {
        jdbc.update("UPDATE index_outbox SET status = 'FAILED', attempts = attempts + 1, lastError = ?,"
                + " updatedAt = ? WHERE id = ?", err, Timestamp.from(Instant.now()), id);
    }

    private long[] backoffSeconds() {
        String raw = env.getProperty("app.index.retry-backoff-seconds", DEFAULT_BACKOFF);
        String[] parts = raw.split(",");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Long.parseLong(parts[i].trim());
        }
        return out;
    }

    /** DATETIME(3)=UTC 墙钟；queryForList 按驱动返回 Timestamp 或 LocalDateTime（本仓库旧雷区同款双形）。 */
    private static Instant toInstant(Object v) {
        if (v instanceof Timestamp ts) {
            return ts.toInstant();
        }
        return ((java.time.LocalDateTime) v).toInstant(java.time.ZoneOffset.UTC);
    }

    private static String abbreviate(String s) {
        return s.length() <= 500 ? s : s.substring(0, 500);
    }
}

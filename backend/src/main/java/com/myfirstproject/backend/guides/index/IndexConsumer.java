package com.myfirstproject.backend.guides.index;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.LogRedactor;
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
 * S7.2 DELETE：删该文档全部向量行；<b>UPSERT 遇空装配亦走此路径</b>（源行硬删或装配无内容 ⇒
 * 删旧行 + DONE，不是死信——{@code articles} 是硬删表，"源行消失"在本文是正常态）。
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
    private final AttractionFactCard factCard = new AttractionFactCard(OM);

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
            log.error("index poll tick failed type={}", e.getClass().getSimpleName());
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
            if (bodyMd == null || bodyMd.isBlank()) {
                // S7.2（expand-rag 2.3）：空装配 SHALL 等价 op=DELETE。源行消失（articles 是硬删表）
                // 或装配无内容（draft 转正后被撤回、正文字段清空）都不是数据事故，而是"这条内容不再
                // 可被引用"——只置 DONE 不删旧行会留下"内容已下架却仍进 citations"的脏向量。
                int dropped = jdbc.update("DELETE FROM doc_embeddings WHERE sourceType = ? AND sourceId = ?",
                        type, sourceId);
                markDone(id);
                log.info("index empty-assembly treated as DELETE: sourceType={} sourceId={} dropped={}",
                        type, sourceId, dropped);
                return;
            }
            List<String> chunks = Chunker.chunks(bodyMd);
            List<float[]> vectors = embedder.embed(chunks);
            tx.executeWithoutResult(status -> {
                for (int i = 0; i < chunks.size(); i++) {
                    // S7.8：dimension 写入时取（=该行向量长度），禁止事后从 embedding 反推
                    jdbc.update("INSERT INTO doc_embeddings"
                                    + " (sourceType, sourceId, chunkIndex, chunkText, embedding, dimension,"
                                    + " indexVersion)"
                                    + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                            type, sourceId, i, chunks.get(i), OM.writeValueAsString(vectors.get(i)),
                            vectors.get(i).length, version);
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
                        + " sourceType={} sourceId={} detail={}",
                        type, sourceId, LogRedactor.redact(e.toString()));
            }
        } catch (Exception e) {
            int attempts = priorAttempts + 1;
            String err = abbreviate(String.valueOf(e));
            if (attempts > maxRetries) {
                markFailed(id, err);
                // traceId 必须进消息文本：全站 logging pattern 不含 %X{traceId}，只 put 到 MDC 的话
                // 这条死信在日志里无法与同一次尝试的其余行关联（guides S7.3 要求"含 MDC traceId"）。
                log.error("index dead-letter after {} attempts: sourceType={} sourceId={} outboxId={}"
                        + " err={} traceId={}", attempts, type, sourceId, id, err, MDC.get("traceId"));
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

    /** S7.1 装配分派：四类来源各定自己的语料口径（返回 null/空 ⇒ S7.2 空装配等价 DELETE）。 */
    private String bodyOf(String type, String sourceId) {
        return switch (type) {
            case "guide" -> singleText("SELECT bodyMd FROM attraction_guides WHERE id = ?", sourceId);
            case "card" -> singleText("SELECT bodyMd FROM scene_cards WHERE id = ?", sourceId);
            case "attraction" -> attractionBody(sourceId);
            case "article" -> articleBody(sourceId);
            // 未知 sourceType 是代码/ENUM 失配（迁移未跑或漏分支），属实现缺陷 ⇒ 保留死信可见性
            default -> throw new IllegalArgumentException("unknown sourceType: " + type);
        };
    }

    private String singleText(String sql, String sourceId) {
        List<String> found = jdbc.queryForList(sql, String.class, sourceId);
        return found.isEmpty() ? null : found.get(0);
    }

    /** S7.6：语料为结构化字段派生的事实卡文本，一行 {@code bodyMd} 都不参与（攻略正文归 guide）。 */
    private String attractionBody(String sourceId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT nameEn, nameZh, cityCode, openHours,"
                + " transport, ticketPriceNote, description, addressEn FROM attractions WHERE id = ?", sourceId);
        return rows.isEmpty() ? null : factCard.render(rows.get(0));
    }

    /** S7.7：标题一行 + 正文原文（Markdown 不剥离）；非 published（含 draft/硬删）⇒ 空装配。 */
    private String articleBody(String sourceId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT title, content, status FROM articles WHERE id = ?", sourceId);
        if (rows.isEmpty() || !"published".equals(String.valueOf(rows.get(0).get("status")))) {
            return null;
        }
        String title = rows.get(0).get("title") == null ? null : String.valueOf(rows.get(0).get("title")).trim();
        String content = rows.get(0).get("content") == null ? null : String.valueOf(rows.get(0).get("content"));
        if (title == null || title.isEmpty()) {
            return content;
        }
        return content == null || content.isBlank() ? "# " + title : "# " + title + "\n" + content;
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

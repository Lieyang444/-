package com.myfirstproject.backend.guides.index;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.IndexOutbox;
import com.myfirstproject.backend.embed.EmbeddingClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 索引运维面（guides S12.1/S12.2，expand-rag-knowledge-base 4.1/4.2）。
 *
 * <p>为什么要这么啰嗦地把"没料"和"没配置"分开写：本轮立项前，`index_outbox` 积了 57 行 PENDING
 * 整整一个版本周期，唯一线索是日志里根本没有的痕迹——`isConfigured()` 为假时 `drainBatch()`
 * 直接 {@code return 0}，既不报错也不留痕。所以这个面的价值不在能返 200，而在<b>三种难堪状态
 * （空库 / 未配置 / 维度混用）各自在响应里长什么样是定死的</b>：`configured:false` +
 * `indexVersion:null` + 计数 0 说明"根本没跑"，`pending` 长期不减说明"跑了但喂不动"，
 * `dimension:null` + `lastError:"mixed-dimension"` 说明"该重灌了"。
 *
 * <p>观测面永不 5xx（沿用 guides R8「PV/embedding 异常不得升级为 5xx」的判例）：把"没索引"
 * 表达成 5xx，运维脚本就会去重启服务，而真正要做的是补配置或点一次 reindex。
 */
@Service
public class IndexHealthService {

    private final JdbcTemplate jdbc;
    private final EmbeddingClient embed;
    private final IndexOutbox outbox;

    public IndexHealthService(JdbcTemplate jdbc, EmbeddingClient embed, IndexOutbox outbox) {
        this.jdbc = jdbc;
        this.embed = embed;
        this.outbox = outbox;
    }

    /**
     * S12.1：当前单一版本快照的实况 + outbox 五计数 + 最近一条死信。
     *
     * <p>计数只取 {@code MAX(indexVersion)} 那一版（S3.4 单一版本口径），否则旧版残留会让
     * `documents` 虚高，运维对着一个比实际大的数字会以为重灌成功了。
     */
    public Map<String, Object> health() {
        Integer version = jdbc.queryForObject("SELECT MAX(indexVersion) FROM doc_embeddings", Integer.class);
        Integer documents = 0;
        Integer chunks = 0;
        Integer dimension = null;
        boolean mixed = false;
        if (version != null) {
            Map<String, Object> shape = jdbc.queryForMap("SELECT COUNT(DISTINCT sourceType, sourceId) AS documents,"
                    + " COUNT(*) AS chunks FROM doc_embeddings WHERE indexVersion = ?", version);
            documents = ((Number) shape.get("documents")).intValue();
            chunks = ((Number) shape.get("chunks")).intValue();
            List<Integer> dims = jdbc.queryForList("SELECT DISTINCT dimension FROM doc_embeddings"
                    + " WHERE indexVersion = ?", Integer.class, version);
            mixed = dims.size() > 1;
            dimension = dims.size() == 1 ? dims.get(0) : null;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configured", embed.isConfigured());
        result.put("indexVersion", version);
        result.put("dimension", dimension);
        result.put("documents", documents);
        result.put("chunks", chunks);
        result.put("outbox", outboxStats());
        // 维度混用占掉 lastError 这个位置：它比一条历史死信更紧急（此时检索已整体降级，见 S7.8），
        // 而历史死信仍能从 outbox.failed 的计数追到。
        result.put("lastError", mixed ? "mixed-dimension" : lastFailedError());
        return result;
    }

    /**
     * S12.2：把全部可索引文档逐文档入队 UPSERT，返回实际新入队数。
     *
     * <p>不自建批量（design D7）：重灌要沿用消费者既有的 LIMIT 50/轮询/退避/换版，另起一条批量
     * 通道等于把这些保护全绕开。幂等靠 {@link IndexOutbox#hasPending}——已有 PENDING/FAILED 行
     * 的文档跳过，所以连点不会重复计费（第二次 `enqueued:0`）。
     *
     * <p>`configured:false` 时照样入队并报 200（D10）：补配后排空会自动发生，这是既有正确行为，
     * 造一枚 4xx 只会让运维去猜是不是坏了。
     */
    public Map<String, Object> reindex() {
        int enqueued = 0;
        for (String[] doc : indexableDocs()) {
            if (outbox.hasPending(doc[0], doc[1])) {
                continue;
            }
            outbox.enqueue(doc[0], doc[1], "UPSERT");
            enqueued++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enqueued", enqueued);
        result.put("configured", embed.isConfigured());
        return result;
    }

    /** 可索引面 = 四类来源的 published 文档（guides S7.1/S7.7）；draft/offline 一律不进（零泄漏）。 */
    private List<String[]> indexableDocs() {
        List<String[]> docs = new java.util.ArrayList<>();
        collect(docs, "guide", "SELECT id FROM attraction_guides WHERE status = 'published'");
        collect(docs, "card", "SELECT id FROM scene_cards WHERE status = 'published'");
        collect(docs, "attraction", "SELECT id FROM attractions WHERE status = 'published'");
        collect(docs, "article", "SELECT id FROM articles WHERE status = 'published'");
        return docs;
    }

    private void collect(List<String[]> into, String sourceType, String sql) {
        for (String id : jdbc.queryForList(sql, String.class)) {
            into.add(new String[]{sourceType, id});
        }
    }

    /**
     * outbox 五计数。`oldestPendingSeconds` 用 UTC 对 UTC（`index_outbox.updatedAt` 注释钉死 UTC，
     * 写入侧是 `LocalDateTime.now(ZoneOffset.UTC)`）——用 NOW() 会在非 UTC 时区的本机上凭空
     * 多出几个小时的假积压。
     */
    private Map<String, Object> outboxStats() {
        Map<String, Object> row = jdbc.queryForMap("SELECT"
                + " COALESCE(SUM(status = 'PENDING'), 0) AS pending,"
                + " COALESCE(SUM(status = 'DONE'), 0) AS done,"
                + " COALESCE(SUM(status = 'FAILED'), 0) AS failed,"
                + " COALESCE(MAX(CASE WHEN status <> 'DONE' THEN attempts END), 0) AS maxAttempts,"
                + " TIMESTAMPDIFF(SECOND, MIN(CASE WHEN status = 'PENDING' THEN updatedAt END),"
                + " UTC_TIMESTAMP()) AS oldestPendingSeconds"
                + " FROM index_outbox");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", ((Number) row.get("pending")).intValue());
        out.put("done", ((Number) row.get("done")).intValue());
        out.put("failed", ((Number) row.get("failed")).intValue());
        out.put("oldestPendingSeconds", row.get("oldestPendingSeconds") == null
                ? null : ((Number) row.get("oldestPendingSeconds")).longValue());
        out.put("maxAttempts", ((Number) row.get("maxAttempts")).intValue());
        return out;
    }

    private String lastFailedError() {
        List<String> errs = jdbc.queryForList("SELECT lastError FROM index_outbox"
                + " WHERE status = 'FAILED' ORDER BY updatedAt DESC, id DESC LIMIT 1", String.class);
        return errs.isEmpty() ? null : errs.get(0);
    }
}

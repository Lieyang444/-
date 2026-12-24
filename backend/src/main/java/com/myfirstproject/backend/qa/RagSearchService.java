package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.embed.EmbeddingClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 消费者侧向量检索（S3.1/S3.4，proposal 裁决①：应用层暴力余弦，不引向量库）。
 *
 * <p>版本快照：每次检索先读 MAX(indexVersion)，与进程内快照一致则复用（1.2 基准：400-chunk
 * 装载 331ms 只在换版发生，P50=0.3ms/查询）。S3.4 单一版本：装载按版本全量取，换版竞态
 * 先到先见全新/全旧，禁止混合两版。单实例缓存失效同 home BlockCache 判例（多实例=重启即愈）。
 *
 * <p>降级口径（裁决③延伸登记）：embed 未配置/调用失败/库空 → 空结果（=无命中轨一 fallback），
 * 绝不抛 5xx——检索失败对用户就是"没查到"。
 */
@Service
public class RagSearchService {

    /** 候选片段（分数=cosine，0..1）。 */
    public record Hit(String sourceType, String sourceId, String chunkText, double score) {
    }

    /** topScore=null ⇔ 未发生检索（embed 不可用/库空）；ranked 分数降序。 */
    public record Result(Double topScore, List<Hit> ranked) {
    }

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final int CANDIDATES = 12; // answered 5 + 卡片池 3 的余量，K 趟线性扫描（1.2 判例）

    private record Chunk(String sourceType, String sourceId, String chunkText, float[] vec) {
    }

    private final JdbcTemplate jdbc;
    private final EmbeddingClient embed;

    private volatile List<Chunk> snapshot = List.of();
    private volatile int snapshotVersion = -1;

    public RagSearchService(JdbcTemplate jdbc, EmbeddingClient embed) {
        this.jdbc = jdbc;
        this.embed = embed;
    }

    public Result search(String query) {
        if (!embed.isConfigured()) {
            return new Result(null, List.of());
        }
        float[] q;
        try {
            q = embed.embed(List.of(query)).get(0);
        } catch (RuntimeException e) {
            return new Result(null, List.of()); // 降级=无命中（类注释登记）
        }
        List<Chunk> snap = snapshot();
        List<Hit> ranked = new ArrayList<>();
        for (Chunk c : snap) {
            ranked.add(new Hit(c.sourceType(), c.sourceId(), c.chunkText(), cosine(q, c.vec())));
        }
        ranked.sort((a, b) -> Double.compare(b.score(), a.score()));
        if (ranked.size() > CANDIDATES) {
            ranked = List.copyOf(ranked.subList(0, CANDIDATES));
        }
        return new Result(ranked.isEmpty() ? null : ranked.get(0).score(), ranked);
    }

    private synchronized List<Chunk> snapshot() {
        Integer max = jdbc.queryForObject("SELECT MAX(indexVersion) FROM doc_embeddings", Integer.class);
        if (max == null) {
            snapshot = List.of();
            snapshotVersion = -1;
        } else if (max != snapshotVersion) {
            snapshot = jdbc.query(
                    "SELECT sourceType, sourceId, chunkText, embedding FROM doc_embeddings WHERE indexVersion = ?",
                    (rs, i) -> new Chunk(rs.getString(1), rs.getString(2), rs.getString(3),
                            parseVec(rs.getString(4))),
                    max);
            snapshotVersion = max;
        }
        return snapshot;
    }

    /** 测试/换版清理钩子（AbstractIntegrationTest.resetDatabase 同 homeCaches 判例）。 */
    public void clearCache() {
        snapshot = List.of();
        snapshotVersion = -1;
    }

    private static float[] parseVec(String json) {
        JsonNode arr = OM.readTree(json);
        float[] v = new float[arr.size()];
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) arr.get(i).asDouble();
        }
        return v;
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}

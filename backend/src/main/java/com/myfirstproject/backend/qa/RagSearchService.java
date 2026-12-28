package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.embed.EmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *
 * <p>S7.8（expand-rag-knowledge-base 3.1）把同一条口径延伸到维度：查询向量与快照内维度不一致、
 * 或同一 {@code indexVersion} 里维度混用 ⇒ 整个快照判为不可信，同样退空结果 + warn（日志必须
 * 同时带上两个维度，否则运维分不清是查询侧换模型还是库侧没排空）。以前靠 {@code cosine} 里的
 * {@code Math.min} 兜着，换模型只会静默出错分数——那是最难发现的一类线上退化。
 */
@Service
public class RagSearchService {

    /** 候选片段（分数=cosine，0..1）。 */
    public record Hit(String sourceType, String sourceId, int chunkIndex, String chunkText, double score) {
    }

    /** topScore=null ⇔ 未发生检索（embed 不可用/库空）；ranked 分数降序。 */
    public record Result(Double topScore, List<Hit> ranked) {
    }

    /** 快照块视图；vector 仅检索内部使用，关键词腿只读 {@code chunkText} 与定位字段。 */
    public record ChunkView(String sourceType, String sourceId, int chunkIndex, String chunkText, float[] vec) {
    }

    /**
     * 单一 indexVersion 的原子快照。语义与既有 {@code snapshot()} 一致：{@code dimension=-1}
     * 空快照、{@code 0} 混用/未记账、正数为单一维度。搜索服务用它把两腿钉在同一版本上。
     */
    public record Snapshot(int version, int dimension, List<ChunkView> chunks) {
        static final Snapshot EMPTY = new Snapshot(-1, -1, List.of());
    }

    private static final Logger log = LoggerFactory.getLogger(RagSearchService.class);
    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final int CANDIDATES = 12; // answered 5 + 卡片池 3 的余量，K 趟线性扫描（1.2 判例）

    private final JdbcTemplate jdbc;
    private final EmbeddingClient embed;

    private volatile Snapshot snapshot = Snapshot.EMPTY;

    public RagSearchService(JdbcTemplate jdbc, EmbeddingClient embed) {
        this.jdbc = jdbc;
        this.embed = embed;
    }

    public Result search(String query) {
        float[] q = embedOrNull(query);
        return q == null ? new Result(null, List.of()) : rank(snapshot(), q);
    }

    /** 在调用方已经取得的原子快照上检索；常量、排序与维度守卫与 {@link #search(String)} 一字不差。 */
    public Result search(String query, Snapshot snapshot) {
        float[] q = embedOrNull(query);
        return q == null ? new Result(null, List.of()) : rank(snapshot, q);
    }

    /** 查询向量；未配置或调用失败返回 {@code null}——降级=无命中的判据两入口共用一份（类注释登记）。 */
    private float[] embedOrNull(String query) {
        if (!embed.isConfigured()) {
            return null;
        }
        try {
            return embed.embed(List.of(query)).get(0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Result rank(Snapshot snap, float[] q) {
        // S7.8 维度守卫：换 embedding 模型后新旧向量混在一版里，cosine 会静默按短的那条截断，
        // 算出比真实命中还高的分数（实测 8 维库 vs 2 维查询给 0.9837）。宁可判为"没查到"走兜底，
        // 也不给出无法解释的引用——降级口径与 embed 不可用一致：空结果、非 5xx、topScore NULL。
        if (snap.dimension() == 0) {
            log.warn("rag corpus dimension unusable in indexVersion={} (mixed or unaccounted)"
                    + " - degrade to no-hit", snap.version());
            return new Result(null, List.of());
        }
        if (snap.dimension() > 0 && snap.dimension() != q.length) {
            log.warn("rag dimension mismatch: query={} corpus={} (indexVersion={})"
                    + " - degrade to no-hit", q.length, snap.dimension(), snap.version());
            return new Result(null, List.of());
        }
        List<Hit> ranked = new ArrayList<>();
        for (ChunkView c : snap.chunks()) {
            ranked.add(new Hit(c.sourceType(), c.sourceId(), c.chunkIndex(), c.chunkText(),
                    cosine(q, c.vec())));
        }
        ranked.sort((a, b) -> Double.compare(b.score(), a.score()));
        if (ranked.size() > CANDIDATES) {
            ranked = List.copyOf(ranked.subList(0, CANDIDATES));
        }
        return new Result(ranked.isEmpty() ? null : ranked.get(0).score(), ranked);
    }

    /** 当前 MAX(indexVersion) 的原子快照；搜索混合腿用它把关键词和向量两路钉在同一版本。 */
    public synchronized Snapshot snapshot() {
        Integer max = jdbc.queryForObject("SELECT MAX(indexVersion) FROM doc_embeddings", Integer.class);
        if (max == null) {
            snapshot = Snapshot.EMPTY;
        } else if (max != snapshot.version()) {
            List<ChunkView> chunks = jdbc.query(
                    "SELECT sourceType, sourceId, chunkIndex, chunkText, embedding FROM doc_embeddings"
                            + " WHERE indexVersion = ?",
                    (rs, i) -> new ChunkView(rs.getString(1), rs.getString(2), rs.getInt(3),
                            rs.getString(4), parseVec(rs.getString(5))),
                    max);
            List<Integer> dims = jdbc.queryForList("SELECT DISTINCT dimension FROM doc_embeddings"
                    + " WHERE indexVersion = ?", Integer.class, max);
            snapshot = new Snapshot(max, dims.isEmpty() ? -1 : (dims.size() == 1 ? dims.get(0) : 0), chunks);
        }
        return snapshot;
    }

    /** 测试/换版清理钩子（AbstractIntegrationTest.resetDatabase 同 homeCaches 判例）。 */
    public void clearCache() {
        snapshot = Snapshot.EMPTY;
    }

    private static float[] parseVec(String json) {
        JsonNode arr = OM.readTree(json);
        float[] v = new float[arr.size()];
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) arr.get(i).asDouble();
        }
        return v;
    }

    /**
     * S7.8 口径声明：这里保留 {@code Math.min} 只是不让数值工具自己崩，<b>等长由 {@link #search}
     * 的维度守卫保证</b>——不等长走到这里即调用方漏守卫，属实现缺陷而非运行期事实，新增调用点
     * 必须先过守卫（实测漏守卫时 8 维库配 2 维查询会给出 0.9837 的假高分）。
     */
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

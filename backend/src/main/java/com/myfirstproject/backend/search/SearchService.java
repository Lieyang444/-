package com.myfirstproject.backend.search;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.myfirstproject.backend.qa.RagSearchService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 语义搜索检索服务（search R1–R5）。关键词腿一期为零迁移的查询二元组覆盖；
 * 向量腿复用 {@code RagSearchService} 的快照与检索算法。
 */
@Service
public class SearchService {

    /** 向量腿有效门槛（沿用既有 RAG 引用门槛数字），只用于 matchedBy 命名。 */
    static final double VECTOR_MIN = 0.5;
    /** 关键词腿有效门槛，只用于 matchedBy 命名与关键词候选筛选。 */
    static final double KEYWORD_MIN = 0.5;
    static final int KEYWORD_CAP = 20;
    static final int MAX_RESULTS = 10;
    /** S3.4：摘要按码点截断上限，超出加 {@code "…"}。 */
    static final int EXCERPT_MAX = 200;

    /** 统一候选：一条 chunk 的两腿原始分数（缺失腿为 0）。 */
    record Candidate(String sourceType, String sourceId, int chunkIndex, String chunkText,
            double vectorScore, double keywordScore) {

        double fused() {
            // S2.2：低于 KEYWORD_MIN 的关键词覆盖率只参与 matchedBy 的弱贡献命名，
            // 不取得分入池；否则零向量 + 2/3 覆盖会被误当作命中保留。
            double effectiveKeyword = keywordScore >= KEYWORD_MIN ? keywordScore : 0.0;
            return Math.max(vectorScore, effectiveKeyword);
        }

        String matchedBy() {
            return matchType(vectorScore, keywordScore);
        }

        String docKey() {
            return sourceType + "\u0001" + sourceId;
        }

        String chunkKey() {
            return docKey() + "\u0001" + chunkIndex;
        }
    }

    private record ScoredChunk(RagSearchService.ChunkView chunk, double keywordScore) {
    }

    private final RagSearchService rag;
    private final JdbcTemplate jdbc;

    public SearchService(RagSearchService rag, JdbcTemplate jdbc) {
        this.rag = rag;
        this.jdbc = jdbc;
    }

    /**
     * 文档级检索结果（S1.1 七键）：投影复用四类源表的 {@code metaSql}（与
     * {@code qa/AskService.metaSql} 同一 SQL 形状），meta 缺失者剔除（S3.3 幻影剔除）。
     * 全程只读——不调 {@code GuidesService.detail}/{@code card}，零 PV、零落库（R5）。
     */
    public List<Map<String, Object>> search(String query) {
        List<Candidate> docs = visibleDocuments(rankedDocuments(query));
        if (docs.isEmpty()) {
            return List.of();
        }
        Map<String, String[]> meta = loadMeta(docs); // docKey → [title, 对外定位符]
        List<Map<String, Object>> items = new ArrayList<>();
        for (Candidate doc : docs) {
            String[] ts = meta.get(doc.docKey());
            if (ts == null) {
                continue; // 索引里有、源表里没有：宁可不给一条空壳项，也不给假标题
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sourceType", doc.sourceType());
            item.put("sourceId", doc.sourceId());
            item.put("title", ts[0]);
            item.put("slug", ts[1]);
            item.put("excerpt", excerpt(doc.chunkText()));
            // score 落库口径沿用引用卡：四舍五入到 4 位小数（排序已用未取整的 fused）
            item.put("score", Math.round(doc.fused() * 10000) / 10000.0);
            item.put("matchedBy", doc.matchedBy());
            items.add(item);
        }
        return items;
    }

    /**
     * R9：融合去重后、投影前，用一条有界 IN（≤ {@link #MAX_RESULTS}）复核候选文章当前状态，
     * 仅留 {@code published}——不依赖 outbox 对索引的异步 DELETE 最终一致窗口。
     */
    private List<Candidate> visibleDocuments(List<Candidate> docs) {
        List<String> articleIds = docs.stream()
                .filter(d -> "article".equals(d.sourceType()))
                .map(Candidate::sourceId)
                .distinct()
                .toList();
        if (articleIds.isEmpty()) {
            return docs;
        }
        String ph = String.join(",", java.util.Collections.nCopies(articleIds.size(), "?"));
        Set<String> published = new HashSet<>(jdbc.queryForList(
                "SELECT id FROM articles WHERE status = 'published' AND id IN (" + ph + ")",
                String.class, articleIds.toArray()));
        return docs.stream()
                .filter(d -> !"article".equals(d.sourceType()) || published.contains(d.sourceId()))
                .toList();
    }

    /** 逐类批量取标题与对外定位符；键含 sourceType，避免跨类同 id 串卡。 */
    private Map<String, String[]> loadMeta(List<Candidate> docs) {
        Map<String, String[]> meta = new HashMap<>();
        for (String type : List.of("guide", "card", "attraction", "article")) {
            List<String> ids = docs.stream().filter(d -> d.sourceType().equals(type))
                    .map(Candidate::sourceId).distinct().toList();
            if (ids.isEmpty()) {
                continue;
            }
            String sql = metaSql(type, String.join(",", java.util.Collections.nCopies(ids.size(), "?")));
            if (sql == null) {
                continue; // 值域外的历史行：不猜一条投影
            }
            jdbc.query(sql, rs -> { // 块 lambda：表达式体会歧义 ResultSetExtractor/RowCallbackHandler（7.x 判例）
                meta.put(type + "\u0001" + rs.getString(1), new String[] {rs.getString(2), rs.getString(3)});
            }, ids.toArray());
        }
        return meta;
    }

    /**
     * 与 {@code qa/AskService.metaSql} 同形状的三列查询（列序恒为 id, title, 对外定位符）。
     * {@code article} 第三列给 {@code id}：{@code articles} 没有 slug 列，对外详情路径就是
     * {@code /articles/{id}}——这一位的语义是对外定位符，不是列名承诺。
     */
    private static String metaSql(String type, String ph) {
        return switch (type) {
            case "guide" -> "SELECT g.id, a.nameEn, a.slug FROM attraction_guides g"
                    + " JOIN attractions a ON a.id = g.attractionId WHERE g.id IN (" + ph + ")";
            case "card" -> "SELECT id, title, slug FROM scene_cards WHERE id IN (" + ph + ")";
            case "attraction" -> "SELECT id, nameEn, slug FROM attractions WHERE id IN (" + ph + ")";
            case "article" -> "SELECT id, title, id FROM articles WHERE id IN (" + ph + ")";
            default -> null;
        };
    }

    /** S3.4：超 200 码点取前 200 码点加 {@code "…"}；否则原样，不返回整块原文。 */
    static String excerpt(String chunkText) {
        int[] cps = chunkText.codePoints().toArray();
        if (cps.length <= EXCERPT_MAX) {
            return chunkText;
        }
        return new String(cps, 0, EXCERPT_MAX) + "…";
    }

    /** 两腿统一候选池（1.2 接缝）：向量候选原样带 cosine，关键词候选带二元组覆盖率。 */
    List<Candidate> candidates(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return List.of();
        }
        RagSearchService.Snapshot snapshot = rag.snapshot();
        RagSearchService.Result vectorResult = rag.search(q, snapshot);

        Map<String, Double> keywordScores = new HashMap<>();
        List<ScoredChunk> keywordCandidates = new ArrayList<>();
        for (RagSearchService.ChunkView chunk : snapshot.chunks()) {
            double score = keywordScore(q, chunk.chunkText());
            if (score > 0) {
                keywordScores.put(chunkKey(chunk), score);
            }
            if (score >= KEYWORD_MIN) {
                keywordCandidates.add(new ScoredChunk(chunk, score));
            }
        }
        keywordCandidates.sort((a, b) -> {
            int byScore = Double.compare(b.keywordScore(), a.keywordScore());
            return byScore != 0 ? byScore : compareChunk(a.chunk(), b.chunk());
        });
        List<ScoredChunk> keywordTop = keywordCandidates.size() > KEYWORD_CAP
                ? new ArrayList<>(keywordCandidates.subList(0, KEYWORD_CAP))
                : keywordCandidates;

        LinkedHashMap<String, Candidate> byChunk = new LinkedHashMap<>();
        for (RagSearchService.Hit hit : vectorResult.ranked()) {
            String key = hit.sourceType() + "\u0001" + hit.sourceId() + "\u0001" + hit.chunkIndex();
            Candidate candidate = new Candidate(hit.sourceType(), hit.sourceId(), hit.chunkIndex(),
                    hit.chunkText(), hit.score(), keywordScores.getOrDefault(key, 0.0));
            byChunk.merge(key, candidate, SearchService::merge);
        }
        for (ScoredChunk scored : keywordTop) {
            String key = chunkKey(scored.chunk());
            Candidate candidate = new Candidate(scored.chunk().sourceType(), scored.chunk().sourceId(),
                    scored.chunk().chunkIndex(), scored.chunk().chunkText(), 0.0, scored.keywordScore());
            byChunk.merge(key, candidate, SearchService::merge);
        }
        return byChunk.values().stream().filter(c -> c.fused() > 0).toList();
    }

    /** 向量腿原始候选（最多 12，未做融合/去重），仅用于测试钉住候选上限。 */
    List<Candidate> vectorCandidates(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return List.of();
        }
        return rag.search(q, rag.snapshot()).ranked().stream()
                .map(hit -> new Candidate(hit.sourceType(), hit.sourceId(), hit.chunkIndex(),
                        hit.chunkText(), hit.score(), 0.0))
                .toList();
    }

    /** 关键词腿候选（门槛 0.5、降序截 20），仅用于测试钉住候选上限。 */
    List<Candidate> keywordCandidates(String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return List.of();
        }
        List<ScoredChunk> candidates = new ArrayList<>();
        for (RagSearchService.ChunkView chunk : rag.snapshot().chunks()) {
            double score = keywordScore(q, chunk.chunkText());
            if (score >= KEYWORD_MIN) {
                candidates.add(new ScoredChunk(chunk, score));
            }
        }
        candidates.sort((a, b) -> {
            int byScore = Double.compare(b.keywordScore(), a.keywordScore());
            return byScore != 0 ? byScore : compareChunk(a.chunk(), b.chunk());
        });
        return candidates.stream()
                .limit(KEYWORD_CAP)
                .map(c -> new Candidate(c.chunk().sourceType(), c.chunk().sourceId(),
                        c.chunk().chunkIndex(), c.chunk().chunkText(), 0.0, c.keywordScore()))
                .toList();
    }

    /** 文档级排序结果（1.3 接缝）：每文档留最高 fused，同分取最小 chunkIndex。 */
    List<Candidate> rankedDocuments(String query) {
        LinkedHashMap<String, Candidate> byDocument = new LinkedHashMap<>();
        for (Candidate candidate : candidates(query)) {
            byDocument.merge(candidate.docKey(), candidate, SearchService::betterDocument);
        }
        return byDocument.values().stream()
                .sorted((a, b) -> {
                    int byFused = Double.compare(b.fused(), a.fused());
                    if (byFused != 0) {
                        return byFused;
                    }
                    int byType = a.sourceType().compareTo(b.sourceType());
                    return byType != 0 ? byType : a.sourceId().compareTo(b.sourceId());
                })
                .limit(MAX_RESULTS)
                .toList();
    }

    private static Candidate betterDocument(Candidate a, Candidate b) {
        int byFused = Double.compare(b.fused(), a.fused());
        if (byFused != 0) {
            return byFused > 0 ? b : a;
        }
        return a.chunkIndex() <= b.chunkIndex() ? a : b;
    }

    private static String normalize(String query) {
        return query == null ? "" : query.trim();
    }

    private static String chunkKey(RagSearchService.ChunkView chunk) {
        return chunk.sourceType() + "\u0001" + chunk.sourceId() + "\u0001" + chunk.chunkIndex();
    }

    private static Candidate merge(Candidate a, Candidate b) {
        return new Candidate(a.sourceType(), a.sourceId(), a.chunkIndex(), a.chunkText(),
                Math.max(a.vectorScore(), b.vectorScore()), Math.max(a.keywordScore(), b.keywordScore()));
    }

    private static int compareChunk(RagSearchService.ChunkView a, RagSearchService.ChunkView b) {
        int byType = a.sourceType().compareTo(b.sourceType());
        if (byType != 0) {
            return byType;
        }
        int byId = a.sourceId().compareTo(b.sourceId());
        return byId != 0 ? byId : Integer.compare(a.chunkIndex(), b.chunkIndex());
    }

    /**
     * 查询二元组覆盖率，大小写无关（双方 toLowerCase(Locale.ROOT)）。
     * 查询按码点切相邻 2 码点滑窗；单码点查询命中计 1。
     */
    static double keywordScore(String query, String chunkText) {
        String q = query.toLowerCase(Locale.ROOT);
        String c = chunkText.toLowerCase(Locale.ROOT);
        int[] qcps = q.codePoints().toArray();
        if (qcps.length == 1) {
            return c.contains(new String(qcps, 0, 1)) ? 1.0 : 0.0;
        }
        int[] ccps = c.codePoints().toArray();
        int total = Math.max(2, qcps.length - 1);
        int hits = 0;
        for (int i = 0; i < qcps.length - 1; i++) {
            int a = qcps[i];
            int b = qcps[i + 1];
            for (int j = 0; j < ccps.length - 1; j++) {
                if (ccps[j] == a && ccps[j + 1] == b) {
                    hits++;
                    break;
                }
            }
        }
        return (double) hits / total;
    }

    /**
     * 两腿均 >= 各自门槛 ⇒ both；否则按有效腿命名。两腿均低于门槛但 fused > 0 时
     * 按较大贡献腿命名；向量腿降级为 0 不得标 vector。
     */
    static String matchType(double vectorScore, double keywordScore) {
        boolean vectorEffective = vectorScore >= VECTOR_MIN;
        boolean keywordEffective = keywordScore >= KEYWORD_MIN;
        if (vectorEffective && keywordEffective) {
            return "both";
        }
        if (vectorEffective) {
            return "vector";
        }
        if (keywordEffective) {
            return "keyword";
        }
        if (vectorScore > 0 && vectorScore > keywordScore) {
            return "vector";
        }
        return "keyword";
    }
}

package com.myfirstproject.backend.home;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Supplier;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * home R1 聚合装配（S1.1–S1.4）：响应固定四键，每区块 {items, generatedAt} 整体进缓存；
 * 任区块数据源异常 → 该键值为 null（HTTP 仍 200）+ WARN 带 traceId（S1.2）。
 * 缓存两档：hotAttractions/hotPosts 走 rankCache 3600s，editorPicks/sceneEntries 走 blockCache 300s。
 */
@Service
public class HomeService {

    private static final Logger log = LoggerFactory.getLogger(HomeService.class);
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    /** S6.1 固定展示序（guides 枚举去掉 other）。 */
    private static final List<String> SCENE_TAGS =
            List.of("payment", "transit", "booking", "medical", "refund", "dining");
    private static final int EXCERPT_CODE_POINTS = 160;

    private final JdbcTemplate jdbc;
    private final HotAttractionsRepository hotAttractions;
    private final BlockCache rankCache;
    private final BlockCache blockCache;
    private final SlidingWindowRateLimiter readLimiter;

    public HomeService(JdbcTemplate jdbc, HotAttractionsRepository hotAttractions,
            @Qualifier("homeRankCache") BlockCache rankCache,
            @Qualifier("homeBlockCache") BlockCache blockCache,
            @Qualifier("homeReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.jdbc = jdbc;
        this.hotAttractions = hotAttractions;
        this.rankCache = rankCache;
        this.blockCache = blockCache;
        this.readLimiter = readLimiter;
    }

    /** S1.4：匿名 IP 60/min（聚合端点防刷穿 DB）。 */
    public void readGate(String ip) {
        OptionalLong retry = readLimiter.tryAcquire("ip:" + ip);
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
    }

    public Map<String, Object> sections() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("editorPicks", safeBlock("editorPicks",
                () -> blockCache.get("editorPicks", this::loadEditorPicks)));
        body.put("hotAttractions", safeBlock("hotAttractions",
                () -> rankCache.get("rank", this::loadHotAttractions)));
        body.put("hotPosts", safeBlock("hotPosts",
                () -> rankCache.get("posts", this::loadHotPosts)));
        body.put("sceneEntries", safeBlock("sceneEntries",
                () -> blockCache.get("sceneEntries", this::loadSceneEntries)));
        return body;
    }

    /** S2.5：推荐位变更后主动失效。 */
    public void evictEditorPicks() {
        blockCache.evict("editorPicks");
    }

    private Map<String, Object> safeBlock(String name, Supplier<Map<String, Object>> block) {
        try {
            return block.get();
        } catch (RuntimeException ex) {
            String traceId = UUID.randomUUID().toString().replace("-", "");
            log.warn("home block degraded to null block={} traceId={}", name, traceId, ex);
            return null; // 键保留、值 null（S3.4 §3.4 示意），前端隐藏区块
        }
    }

    private static Map<String, Object> blockOf(List<Map<String, Object>> items) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("items", items);
        block.put("generatedAt", ISO_MILLIS.format(LocalDateTime.now(ZoneOffset.UTC).atZone(ZoneOffset.UTC)));
        return block;
    }

    // ===== R2 编辑推荐位 =====

    private Map<String, Object> loadEditorPicks() {
        List<Map<String, Object>> slots = jdbc.queryForList(
                "SELECT targetType, targetId FROM recommend_slots WHERE active = 1"
                        + " ORDER BY sortOrder ASC LIMIT 6");
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> slot : slots) {
            String type = (String) slot.get("targetType");
            String targetId = (String) slot.get("targetId");
            if ("guide".equals(type)) {
                // 双 published（同 guides S1.6）：guide 与 attraction 任一非 published → 读时跳过（S2.1）
                for (Map<String, Object> row : jdbc.queryForList(
                        "SELECT a.id AS attractionId, a.slug, a.nameEn, a.cityCode"
                                + " FROM attraction_guides g JOIN attractions a ON a.id = g.attractionId"
                                + " WHERE g.id = ? AND g.status = 'published' AND a.status = 'published'",
                        targetId)) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("targetType", "guide");
                    item.put("attractionId", row.get("attractionId"));
                    item.put("slug", row.get("slug"));
                    item.put("nameEn", row.get("nameEn"));
                    item.put("cityCode", row.get("cityCode"));
                    items.add(item);
                }
            } else {
                for (Map<String, Object> row : jdbc.queryForList(
                        "SELECT id AS cardId, slug, title FROM scene_cards"
                                + " WHERE id = ? AND status = 'published'",
                        targetId)) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("targetType", "card");
                    item.put("cardId", row.get("cardId"));
                    item.put("slug", row.get("slug"));
                    item.put("title", row.get("title"));
                    items.add(item);
                }
            }
        }
        return blockOf(items);
    }

    // ===== R3 热门景点榜 =====

    private Map<String, Object> loadHotAttractions() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : hotAttractions.rank()) {
            Map<String, Object> item = new LinkedHashMap<>(); // pv7 原值不外泄（S3.1）
            item.put("attractionId", row.get("attractionId"));
            item.put("slug", row.get("slug"));
            item.put("nameEn", row.get("nameEn"));
            item.put("cityCode", row.get("cityCode"));
            items.add(item);
        }
        return blockOf(items);
    }

    // ===== R4 热帖流 =====

    private Map<String, Object> loadHotPosts() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id AS postId, title, bodyMd, replyCount, publishedAt FROM posts"
                        + " WHERE status <> 'offline' ORDER BY replyCount DESC, publishedAt DESC LIMIT 10")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("postId", row.get("postId"));
            item.put("title", row.get("title"));
            item.put("excerpt", excerpt((String) row.get("bodyMd")));
            item.put("replyCount", row.get("replyCount"));
            item.put("publishedAt", isoMillis(toLdt(row.get("publishedAt"))));
            items.add(item);
        }
        return blockOf(items);
    }

    /**
     * S4.1：正文前 160 码点 + 省略号；未超限原样（码点语义，代理对不切碎，A1）。
     * public 是 add-community-engagement design D2 的复用点：「我的收藏」投影必须与
     * 热帖流同一口径，否则同一帖在两个面上截出两个不同的摘要。
     */
    public static String excerpt(String bodyMd) {
        if (bodyMd == null) {
            return "";
        }
        int count = bodyMd.codePointCount(0, bodyMd.length());
        if (count <= EXCERPT_CODE_POINTS) {
            return bodyMd;
        }
        int[] codePoints = bodyMd.codePoints().limit(EXCERPT_CODE_POINTS).toArray();
        return new String(codePoints, 0, codePoints.length) + "…";
    }

    // ===== R6 场景卡入口 =====

    private Map<String, Object> loadSceneEntries() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String tag : SCENE_TAGS) {
            for (Map<String, Object> row : jdbc.queryForList(
                    "SELECT slug, title FROM scene_cards WHERE scenarioTag = ? AND status = 'published'"
                            + " ORDER BY publishedAt DESC LIMIT 1", tag)) { // 同 tag 取最新（S6.1）
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("scenarioTag", tag);
                item.put("slug", row.get("slug"));
                item.put("title", row.get("title"));
                items.add(item);
            }
        }
        return blockOf(items);
    }

    // ===== 转换 helpers（guides 同法） =====

    public static LocalDateTime toLdt(Object v) {
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (v instanceof LocalDateTime ldt) {
            return ldt;
        }
        return v == null ? null : LocalDateTime.parse(v.toString().replace(' ', 'T'));
    }

    public static String isoMillis(LocalDateTime utc) {
        return ISO_MILLIS.format(utc.atZone(ZoneOffset.UTC));
    }
}

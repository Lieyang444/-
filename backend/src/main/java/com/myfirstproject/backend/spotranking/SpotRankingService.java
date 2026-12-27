package com.myfirstproject.backend.spotranking;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 公开景点排行榜读服务（add-spot-ranking-page-and-api design D2）：
 * heat / rating / bookmark 三榜各一条 SQL，统一八键行投影；不接 Redis、不改首页 hotAttractions 四键缓存。
 */
@Service
public class SpotRankingService {

    public static final String TYPE_HEAT = "heat";
    public static final String TYPE_RATING = "rating";
    public static final String TYPE_BOOKMARK = "bookmark";
    public static final int DEFAULT_TOP = 10;
    public static final int MAX_TOP = 20;
    private static final Set<String> TYPES = Set.of(TYPE_HEAT, TYPE_RATING, TYPE_BOOKMARK);

    private static final String ROWS = "a.slug, a.nameEn, a.nameZh, a.cityCode, a.coverUrl";

    /** 近 7 个 UTC 日历日景点 PV；与 home S3.1 同源，但本公开热度榜展示 views7d 作为排序依据。 */
    private static final String HEAT_SQL =
            "SELECT " + ROWS + ", SUM(s.pv) AS metricValue"
                    + " FROM page_view_stats s JOIN attractions a ON a.id = s.targetId AND a.status = 'published'"
                    + " WHERE s.targetType = 'attraction' AND s.date >= UTC_DATE() - INTERVAL 6 DAY"
                    + " GROUP BY a.id, " + ROWS
                    + " ORDER BY metricValue DESC, a.nameEn ASC, a.slug ASC LIMIT ?";

    /** V23 真实评分列；只取非 NULL，不做假评分兜底。 */
    private static final String RATING_SQL =
            "SELECT " + ROWS + ", a.rating AS metricValue"
                    + " FROM attractions a"
                    + " WHERE a.status = 'published' AND a.rating IS NOT NULL"
                    + " ORDER BY a.rating DESC, a.nameEn ASC, a.slug ASC LIMIT ?";

    /** V22 attraction_favorites 实时聚合；0 收藏时返回空数组。 */
    private static final String BOOKMARK_SQL =
            "SELECT " + ROWS + ", COUNT(*) AS metricValue"
                    + " FROM attraction_favorites f JOIN attractions a ON a.id = f.attractionId AND a.status = 'published'"
                    + " GROUP BY a.id, " + ROWS
                    + " HAVING COUNT(*) > 0"
                    + " ORDER BY metricValue DESC, a.nameEn ASC, a.slug ASC LIMIT ?";

    private final JdbcTemplate jdbc;
    private final SlidingWindowRateLimiter readLimiter;

    public SpotRankingService(JdbcTemplate jdbc,
            @Qualifier("contentReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.jdbc = jdbc;
        this.readLimiter = readLimiter;
    }

    /** 公开读桶：登录 sub、匿名 IP；超限 429 RATE_LIMITED，先于任何参数校验。 */
    public void readGate(String userIdOrNull, String ip) {
        OptionalLong retry = readLimiter.tryAcquire(userIdOrNull != null ? "u:" + userIdOrNull : "ip:" + ip);
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
    }

    /** 权威参数裁决与三榜 SQL 单源；未知字段在 Controller 层按 UNKNOWN_FIELD 先拒。 */
    public Map<String, Object> ranking(String typeRaw, String topRaw) {
        if (typeRaw == null || typeRaw.isBlank() || !TYPES.contains(typeRaw)) {
            throw invalid("type", "Ranking type must be one of heat, rating, bookmark.");
        }
        int top = DEFAULT_TOP;
        if (topRaw != null && !topRaw.isBlank()) {
            if (!topRaw.matches("\\d+") || topRaw.length() > 9) {
                throw invalid("top", "top must be an integer between 1 and " + MAX_TOP + ".");
            }
            top = Integer.parseInt(topRaw);
            if (top < 1 || top > MAX_TOP) {
                throw invalid("top", "top must be an integer between 1 and " + MAX_TOP + ".");
            }
        }
        String sql = switch (typeRaw) {
            case TYPE_HEAT -> HEAT_SQL;
            case TYPE_RATING -> RATING_SQL;
            default -> BOOKMARK_SQL;
        };
        String metricType = switch (typeRaw) {
            case TYPE_HEAT -> "views7d";
            case TYPE_RATING -> "rating";
            default -> "favoriteCount";
        };

        List<Map<String, Object>> items = new ArrayList<>();
        int rank = 1;
        for (Map<String, Object> row : jdbc.queryForList(sql, top)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rank", rank++);
            item.put("slug", row.get("slug"));
            item.put("nameEn", row.get("nameEn"));
            item.put("nameZh", row.get("nameZh"));
            item.put("cityCode", row.get("cityCode"));
            item.put("coverUrl", row.get("coverUrl"));
            item.put("metricType", metricType);
            item.put("metricValue", row.get("metricValue"));
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", typeRaw);
        body.put("top", top);
        body.put("items", items);
        return body;
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message,
                List.of(new ApiException.FieldError(field, message)));
    }
}

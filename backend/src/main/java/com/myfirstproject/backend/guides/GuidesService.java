package com.myfirstproject.backend.guides;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.common.RateLimitedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 公开读（guides R1/R2/R3/R4 读侧）：仅 published（景点与攻略双 published，S1.6）；
 * 防探测（S2.2/S3.1/S2.5）——不存在/私有态/非法 slug 三种 404 的封套字节一致（固定 code+message，
 * 不回显 slug）；stale 服务端判定（S2.4）只给布尔；PV 异步（S2.3）在响应数据就绪后触发。
 */
@Service
public class GuidesService {

    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final String SLUG_RE = "^[a-z0-9]+(-[a-z0-9]+)*$";
    private static final int PAGE_SIZE = 20;
    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;
    private final CursorService cursors;
    private final SlidingWindowRateLimiter readLimiter;
    private final PvService pv;

    public GuidesService(JdbcTemplate jdbc, CursorService cursors,
            @Qualifier("contentReadLimiter") SlidingWindowRateLimiter readLimiter, PvService pv) {
        this.jdbc = jdbc;
        this.cursors = cursors;
        this.readLimiter = readLimiter;
        this.pv = pv;
    }

    /** R8：公开读桶，key=登录 sub、匿名 IP。 */
    public void readGate(String userIdOrNull, String ip) {
        OptionalLong retry = readLimiter.tryAcquire(userIdOrNull != null ? "u:" + userIdOrNull : "ip:" + ip);
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
    }

    // ===== R1 列表 =====

    public Map<String, Object> list(String city, String tag, String cursor, String userIdOrNull) {
        String cityOrNull = blankToNull(city);
        String tagOrNull = blankToNull(tag);
        if (cityOrNull != null) {
            if (!cityOrNull.matches("^[A-Z]{2}-[A-Z]{2}$")
                    || count("SELECT COUNT(*) FROM cities WHERE code = ? AND active = 1", cityOrNull) == 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid filter value.",
                        List.of(new ApiException.FieldError("city", "Unknown city.", "CITY_UNKNOWN")));
            }
        }
        String tagId = null;
        if (tagOrNull != null) {
            List<String> ids = jdbc.queryForList("SELECT id FROM tags WHERE slug = ?", String.class, tagOrNull);
            if (ids.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid filter value.",
                        List.of(new ApiException.FieldError("tag", "Unknown tag.", "TAG_UNKNOWN")));
            }
            tagId = ids.get(0);
        }

        StringBuilder sql = new StringBuilder(
                "SELECT g.id, g.publishedAt, g.lastVerifiedAt, a.slug, a.nameEn, a.cityCode, a.coverUrl, a.ticketPriceNote"
                        + " FROM attraction_guides g JOIN attractions a ON a.id = g.attractionId"
                        + " WHERE g.status = 'published' AND a.status = 'published'");
        List<Object> args = new ArrayList<>();
        if (cityOrNull != null) {
            sql.append(" AND a.cityCode = ?");
            args.add(cityOrNull);
        }
        if (tagId != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM attraction_tags at WHERE at.attractionId = a.id AND at.tagId = ?)");
            args.add(tagId);
        }
        if (cursor != null && !cursor.isEmpty()) {
            CursorService.CursorPoint p = cursors.parse(cityOrNull, tagOrNull, cursor);
            sql.append(" AND (g.publishedAt < ? OR (g.publishedAt = ? AND g.id < ?))");
            // 绑定 LocalDateTime（对象路径原样写墙钟）；勿换 Timestamp——setTimestamp 会按
            // JVM 默认时区↔connectionTimeZone 换算，与写入路径不对称（踩坑登记，第二页清空即此症）。
            args.add(p.sortKey());
            args.add(p.sortKey());
            args.add(p.id());
        }
        sql.append(" ORDER BY g.publishedAt DESC, g.id DESC LIMIT ").append(PAGE_SIZE + 1);
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());

        boolean hasMore = rows.size() > PAGE_SIZE;
        List<Map<String, Object>> page = hasMore ? rows.subList(0, PAGE_SIZE) : rows;
        List<Object> items = new ArrayList<>();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        for (Map<String, Object> row : page) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("slug", row.get("slug"));
            item.put("nameEn", row.get("nameEn"));
            item.put("cityCode", row.get("cityCode"));
            item.put("coverUrl", row.get("coverUrl"));
            item.put("ticketPriceNote", row.get("ticketPriceNote"));
            item.put("publishedAt", isoMillis(toLdt(row.get("publishedAt"))));
            item.put("stale", isStale(toDate(row.get("lastVerifiedAt")), today));
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", hasMore
                ? cursors.create(cityOrNull, tagOrNull, toLdt(page.get(PAGE_SIZE - 1).get("publishedAt")),
                        (String) page.get(PAGE_SIZE - 1).get("id"))
                : null);
        return body;
    }

    /** 公开标签字典（3.2 筛选条结构推导，只读最小集）。 */
    public List<Map<String, Object>> tags() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT id, name, slug FROM tags ORDER BY slug")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("name", row.get("name"));
            item.put("slug", row.get("slug"));
            out.add(item);
        }
        return out;
    }

    // ===== R2 详情 =====

    public Map<String, Object> detail(String slug, Optional<String> userId, String ip) {
        if (slug == null || !slug.matches(SLUG_RE)) {
            throw attractionNotFound(); // S2.5 与不存在同形状，不报 400 泄露规则
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT a.id AS attrId, a.nameEn, a.nameZh, a.cityCode, a.addressEn, a.lat, a.lng, a.openHours,"
                        + " a.transport, a.ticketPriceNote, a.coverUrl, g.id AS guideId, g.bodyMd, g.requiresBooking,"
                        + " g.passportChannelNote, g.docsRequired, g.paymentNote, g.checklist, g.sourceLinks,"
                        + " g.lastVerifiedAt, g.publishedAt"
                        + " FROM attractions a JOIN attraction_guides g ON g.attractionId = a.id"
                        + " WHERE a.slug = ? AND a.status = 'published' AND g.status = 'published'",
                slug);
        if (rows.isEmpty()) {
            throw attractionNotFound(); // S2.2：draft/offline 与不存在不可分辨
        }
        Map<String, Object> row = rows.get(0);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        Map<String, Object> attr = new LinkedHashMap<>();
        attr.put("nameEn", row.get("nameEn"));
        attr.put("nameZh", row.get("nameZh"));
        attr.put("cityCode", row.get("cityCode"));
        attr.put("addressEn", row.get("addressEn"));
        attr.put("lat", row.get("lat"));
        attr.put("lng", row.get("lng"));
        attr.put("openHours", parseJson(row.get("openHours")));
        attr.put("transport", parseJsonArrayOrEmpty(row.get("transport"))); // S2.7：NULL→[]，前端 .length 直读
        attr.put("ticketPriceNote", row.get("ticketPriceNote"));
        attr.put("coverUrl", row.get("coverUrl"));
        // S2.8：图集恒数组（无图 []，S2.6 口径延伸）、sortOrder 升序；公开面不回显 id/sortOrder（D4）。
        attr.put("images", jdbc.queryForList(
                "SELECT url, alt FROM attraction_images WHERE attractionId = ? ORDER BY sortOrder",
                row.get("attrId")));

        Map<String, Object> guide = new LinkedHashMap<>();
        guide.put("bodyMd", row.get("bodyMd"));
        Object req = row.get("requiresBooking");
        guide.put("requiresBooking", req instanceof Boolean b ? b : ((Number) req).intValue() != 0);
        guide.put("passportChannelNote", row.get("passportChannelNote"));
        guide.put("docsRequired", parseJsonArrayOrEmpty(row.get("docsRequired")));
        guide.put("paymentNote", row.get("paymentNote"));
        guide.put("checklist", parseJsonArrayOrEmpty(row.get("checklist")));
        guide.put("sourceLinks", parseJson(row.get("sourceLinks")));
        guide.put("lastVerifiedAt", String.valueOf(toDate(row.get("lastVerifiedAt"))));
        guide.put("stale", isStale(toDate(row.get("lastVerifiedAt")), today));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("attraction", attr);
        body.put("guide", guide);
        body.put("publishedAt", isoMillis(toLdt(row.get("publishedAt"))));

        pv.recordAsync("attraction", (String) row.get("attrId"), userId, ip); // S2.3：数据就绪后异步，失败不影响响应
        return body;
    }

    // ===== R3 场景卡 =====

    public Map<String, Object> card(String slug, Optional<String> userId, String ip) {
        if (slug == null || !slug.matches(SLUG_RE)) {
            throw cardNotFound();
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, slug, title, bodyMd, scenarioTag, sourceLinks, lastVerifiedAt"
                        + " FROM scene_cards WHERE slug = ? AND status = 'published'", slug);
        if (rows.isEmpty()) {
            throw cardNotFound();
        }
        Map<String, Object> row = rows.get(0);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("slug", row.get("slug"));
        body.put("title", row.get("title"));
        body.put("scenarioTag", row.get("scenarioTag"));
        body.put("bodyMd", row.get("bodyMd"));
        body.put("sourceLinks", parseJson(row.get("sourceLinks")));
        body.put("lastVerifiedAt", String.valueOf(toDate(row.get("lastVerifiedAt"))));
        body.put("stale", isStale(toDate(row.get("lastVerifiedAt")), today));
        pv.recordAsync("card", (String) row.get("id"), userId, ip);
        return body;
    }

    // ===== helpers =====

    /** S2.4：stale = (today − lastVerifiedAt) > 90 天（90 整不算）。 */
    private static boolean isStale(LocalDate verifiedAt, LocalDate today) {
        return verifiedAt.isBefore(today.minusDays(90));
    }

    private static ApiException attractionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ATTRACTION_NOT_FOUND", "Attraction not found.");
    }

    private static ApiException cardNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "Scene card not found.");
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    /** JSON 列 → JsonNode（Connector/J 对 JSON 列返回 String）；null 原样。 */
    private static JsonNode parseJson(Object v) {
        if (v == null) {
            return null;
        }
        String s = v instanceof byte[] b ? new String(b, java.nio.charset.StandardCharsets.UTF_8) : v.toString();
        return OM.readTree(s);
    }

    /** S2.6：docsRequired/checklist 写侧可缺省落 DB NULL，公开读归一为 []（前端 .length 契约）。 */
    private JsonNode parseJsonArrayOrEmpty(Object v) {
        JsonNode n = parseJson(v);
        return n == null || n.isNull() ? OM.createArrayNode() : n;
    }

    // Connector/J 9：DATE→LocalDate、DATETIME→LocalDateTime（instanceof 双兼容，account 16E 踩坑登记同款）
    private static LocalDate toDate(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDate ld) {
            return ld;
        }
        return ((java.sql.Date) v).toLocalDate();
    }

    private static LocalDateTime toLdt(Object v) {
        if (v == null) {
            return null;
        }
        return v instanceof LocalDateTime ldt ? ldt
                : v instanceof Timestamp ts ? ts.toLocalDateTime() : null;
    }

    private static String isoMillis(LocalDateTime utc) {
        return ISO_MILLIS.format(utc.atZone(ZoneOffset.UTC));
    }
}

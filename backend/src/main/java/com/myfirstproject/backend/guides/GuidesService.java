package com.myfirstproject.backend.guides;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.myfirstproject.backend.common.Paging;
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
    /**
     * 列表两轨（R1 游标轨 / R11 nameEn offset 轨）共用的取数列与可见性谓词
     * （community PostsFeedService.SELECT_COLUMNS 同法：两条 SQL 迟早一条改了另一条没改）。
     * 抽常量不改缺省轨<b>发出的 SQL 文本</b>——S11.1 的"一字不改"钉的是发出去的串与绑定槽，
     * GuidesQueryTest S1.1/S1.5 旧用例即零漂移哨兵。
     */
    private static final String LIST_COLUMNS =
            "SELECT g.id, g.publishedAt, g.lastVerifiedAt, a.slug, a.nameEn, a.cityCode, a.coverUrl, a.ticketPriceNote"
                    + " FROM attraction_guides g JOIN attractions a ON a.id = g.attractionId"
                    + " WHERE g.status = 'published' AND a.status = 'published'";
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

    /**
     * R11（add-attraction-relations design D5）：排序两轨。{@code publishedAt}（含缺省）走
     * R1 现状游标轨——那条 SQL、绑定槽 (city,tag)、页大小一律不动；{@code nameEn} 走 offset 轨。
     * 分页机制按排序分轨：游标是默认全序上的坐标，打到名称序上是用法错误（community R13 D2 同判）。
     *
     * @param sortRaw 原始串，白名单裁决在 {@link #parseSort}——Controller 只透传
     */
    public Map<String, Object> list(String city, String tag, String cursor, String sortRaw,
                                    String pageRaw, String sizeRaw, String userIdOrNull) {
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

        Sort sort = parseSort(sortRaw);
        if (sort == Sort.NAME_EN) {
            return listByNameEn(cityOrNull, tagId, cursor, pageRaw, sizeRaw);
        }
        // S11.1：缺省轨上出现 offset 参数是"两套分页机制并存"的误用，拒而不忽略（design D5）。
        rejectOffsetOnDefaultTrack(pageRaw, sizeRaw);

        StringBuilder sql = new StringBuilder(LIST_COLUMNS);
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, cityOrNull, tagId);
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
        Map<String, List<String>> tagsBySlug = tagsBySlug(page.stream().map(r -> (String) r.get("slug")).toList());
        for (Map<String, Object> row : page) {
            items.add(card(row, today, tagsBySlug));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("nextCursor", hasMore
                ? cursors.create(cityOrNull, tagOrNull, toLdt(page.get(PAGE_SIZE - 1).get("publishedAt")),
                        (String) page.get(PAGE_SIZE - 1).get("id"))
                : null);
        return body;
    }

    /** 列表卡片投影（S1.1 键序）：两轨共用，出参形状不可能因排序轨而分叉。 */
    private static Map<String, Object> card(Map<String, Object> row, LocalDate today,
                                            Map<String, List<String>> tagsBySlug) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("slug", row.get("slug"));
        item.put("nameEn", row.get("nameEn"));
        item.put("cityCode", row.get("cityCode"));
        item.put("coverUrl", row.get("coverUrl"));
        item.put("ticketPriceNote", row.get("ticketPriceNote"));
        item.put("publishedAt", isoMillis(toLdt(row.get("publishedAt"))));
        item.put("stale", isStale(toDate(row.get("lastVerifiedAt")), today));
        item.put("tags", tagsBySlug.getOrDefault(row.get("slug"), List.of())); // 末键追加：既有七键零位移
        return item;
    }

    /**
     * connect-spots-to-backend D3：整页标签一次批量取回（零 N+1），按 slug 升序保证确定性；
     * 以 a.slug 关联而非改 LIST_COLUMNS，缺省游标轨发出的 SQL 文本与绑定槽一字不改（S11.1）。
     */
    private Map<String, List<String>> tagsBySlug(List<String> slugs) {
        Map<String, List<String>> out = new HashMap<>();
        if (slugs.isEmpty()) return out;
        String marks = String.join(",", java.util.Collections.nCopies(slugs.size(), "?"));
        String sql = "SELECT a.slug AS attrSlug, t.slug AS tagSlug FROM attractions a"
                + " JOIN attraction_tags at ON at.attractionId = a.id"
                + " JOIN tags t ON t.id = at.tagId"
                + " WHERE a.slug IN (" + marks + ") ORDER BY t.slug";
        jdbc.query(sql, rs -> {
            out.computeIfAbsent(rs.getString("attrSlug"), k -> new ArrayList<>()).add(rs.getString("tagSlug"));
        }, slugs.toArray());
        return out;
    }

    /** 两轨共用的筛选谓词（city 等值 + tag EXISTS 子查询）与绑定槽追加。 */
    private static void appendFilters(StringBuilder sql, List<Object> args, String cityOrNull, String tagId) {
        if (cityOrNull != null) {
            sql.append(" AND a.cityCode = ?");
            args.add(cityOrNull);
        }
        if (tagId != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM attraction_tags at WHERE at.attractionId = a.id AND at.tagId = ?)");
            args.add(tagId);
        }
    }

    /**
     * nameEn 轨（S11.2）：offset 分页 + {@code nameEn ASC, g.id ASC} 确定序。
     * 不做 keyset 的理由见 design D5（CursorService 五段 payload 第三段是 datetime 毫秒，
     * 字符串键要塞进去就得动已签字的共享游标口径）。
     */
    private Map<String, Object> listByNameEn(String cityOrNull, String tagId, String cursor,
                                             String pageRaw, String sizeRaw) {
        OffsetWindow w = parseOffset(pageRaw, sizeRaw);   // 参数形状先判：非法值归校验码
        if (cursor != null && !cursor.isEmpty()) {
            // S11.3：与游标内容无关的组合错误，走游标码（同四成因同族、同判词），
            // 不给"忽略 cursor 当第一页"的伪装空间。
            throw CursorService.invalidCursor();
        }
        StringBuilder sql = new StringBuilder(LIST_COLUMNS);
        List<Object> args = new ArrayList<>();
        appendFilters(sql, args, cityOrNull, tagId);
        sql.append(" ORDER BY a.nameEn ASC, g.id ASC LIMIT ").append(w.size())
                .append(" OFFSET ").append((long) (w.page() - 1) * w.size());
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());

        List<Object> items = new ArrayList<>();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, List<String>> tagsBySlug = tagsBySlug(rows.stream().map(r -> (String) r.get("slug")).toList());
        for (Map<String, Object> row : rows) {
            items.add(card(row, today, tagsBySlug));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);   // 越过末尾 → 200 空 items（S1.3 精神）
        body.put("nextCursor", null);  // 恒 null：offset 轨不签出游标（R13 S13.6 同判）
        return body;
    }

    /** sort 白名单（S11.4）：null（缺省）即默认序；其余取值含空串一律 400，不回落、不 500。 */
    private static Sort parseSort(String raw) {
        if (raw == null) {
            return Sort.PUBLISHED_AT;
        }
        switch (raw) {
            case "publishedAt":
                return Sort.PUBLISHED_AT;
            case "nameEn":
                return Sort.NAME_EN;
            default:
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                        "Some fields need attention.",
                        List.of(new ApiException.FieldError("sort", "Must be publishedAt or nameEn.")));
        }
    }

    /** 缺省轨上 offset 参数按<b>存在</b>即拒（S11.1 双分页机制禁并存），取值好坏无关。 */
    private static void rejectOffsetOnDefaultTrack(String pageRaw, String sizeRaw) {
        List<ApiException.FieldError> errors = new ArrayList<>();
        if (hasText(pageRaw)) {
            errors.add(new ApiException.FieldError("page", "Only supported with sort=nameEn."));
        }
        if (hasText(sizeRaw)) {
            errors.add(new ApiException.FieldError("size", "Only supported with sort=nameEn."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Some fields need attention.", errors);
        }
    }

    /**
     * offset 轨页参数（S11.2）：page≥1 缺省 1、size 缺省 20。与 common {@code Paging.of}
     * 的唯一口径差异：<b>size 超上限是 400 而不是钳制</b>——本页上限即 R1 页大小 20，
     * 多要不要由调用方说清（钳制会让客户端以为拿到了 21 条）。多违例一次报全同族。
     */
    private static OffsetWindow parseOffset(String pageRaw, String sizeRaw) {
        List<ApiException.FieldError> errors = new ArrayList<>();
        int page = intParam(pageRaw, 1, "page", errors);
        int size = intParam(sizeRaw, PAGE_SIZE, "size", errors);
        if (page > Paging.MAX_PAGE) {
            errors.add(new ApiException.FieldError("page", "Must be " + Paging.MAX_PAGE + " or less."));
        }
        if (sizeRaw != null && !sizeRaw.isBlank() && (size < 1 || size > PAGE_SIZE)) {
            errors.add(new ApiException.FieldError("size", "Must be between 1 and " + PAGE_SIZE + "."));
            size = PAGE_SIZE;
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Some fields need attention.", errors);
        }
        return new OffsetWindow(page, size);
    }

    private static int intParam(String raw, int defaultValue, String field,
                                List<ApiException.FieldError> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                errors.add(new ApiException.FieldError(field, "Must be 1 or greater."));
                return defaultValue;
            }
            return value;
        } catch (NumberFormatException e) {
            errors.add(new ApiException.FieldError(field, "Must be an integer."));
            return defaultValue;
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private record OffsetWindow(int page, int size) {
    }

    private enum Sort {
        PUBLISHED_AT, NAME_EN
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
                "SELECT a.id AS attrId, a.nameEn, a.nameZh, a.description, a.cityCode, a.addressEn, a.lat, a.lng, a.openHours,"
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
        attr.put("description", row.get("description")); // S2.6 可空标量清单：NULL 原样（V18）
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
        attr.put("tags", jdbc.queryForList( // 末键追加：既有十二键零位移（S2.1 键序钉位）
                "SELECT t.slug FROM attraction_tags at JOIN tags t ON t.id = at.tagId"
                        + " WHERE at.attractionId = ? ORDER BY t.slug", String.class, row.get("attrId")));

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
        // S2.9（add-attraction-relations）：关联帖读面——status<>'offline' 是帖公开可见集单源谓词
        // （community PostsFeedService.READABLE 同判据）；≤10 由写面上限 R10 保证，不重复设限；
        // sortOrder 升序、恒数组（无行 []），整组替换 PUT 后即时生效（无缓存层，S2.8 同保障）。
        List<Map<String, Object>> relatedPosts = new ArrayList<>();
        for (Map<String, Object> pr : jdbc.queryForList(
                "SELECT p.id, p.title, p.publishedAt FROM attraction_posts ap JOIN posts p ON p.id = ap.postId"
                        + " WHERE ap.attractionId = ? AND p.status <> 'offline' ORDER BY ap.sortOrder",
                row.get("attrId"))) {
            Map<String, Object> rp = new LinkedHashMap<>();
            rp.put("id", pr.get("id"));
            rp.put("title", pr.get("title"));
            rp.put("publishedAt", isoMillis(toLdt(pr.get("publishedAt"))));
            relatedPosts.add(rp);
        }
        body.put("relatedPosts", relatedPosts);

        pv.recordAsync("attraction", (String) row.get("attrId"), userId, ip); // S2.3：数据就绪后异步，失败不影响响应
        return body;
    }

    /**
     * specs/qa R10 S10.2（add-ai-writing-and-attraction-tools design D5）：对话工具的紧凑事实投影。
     *
     * <p><b>刻意不复用 {@link #detail}</b>：{@code detail} 末尾无条件 {@code pv.recordAsync}，工具复用即
     * 模型每查一次就给运营统计灌一次"人看了"，直接污染 home 榜单与 spots 排行榜的输入。绕开控制器没用——
     * {@code readGate} 只是限流桶，PV 在服务方法体内。
     *
     * <p>可见性谓词与 {@code detail} 同条件（两张表都 {@code published}），"查不到"复用同一个
     * {@link #attractionNotFound()}，故 draft/offline 经工具查询与公开读的"不存在"同形。
     * 与 {@code detail} 字段交集的口径必须逐字相等（{@code AttractionToolsTest} 钉同名值），改一处要改两处。
     */
    public Map<String, Object> toolFact(String slug) {
        if (slug == null || !slug.matches(SLUG_RE)) {
            throw attractionNotFound(); // 与公开读同形：非法 slug 不报 400，避免泄露规则（S2.5 同判）
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT a.slug, a.nameEn, a.nameZh, a.cityCode, a.openHours, a.ticketPriceNote, a.transport,"
                        + " a.description"
                        + " FROM attractions a JOIN attraction_guides g ON g.attractionId = a.id"
                        + " WHERE a.slug = ? AND a.status = 'published' AND g.status = 'published'",
                slug);
        if (rows.isEmpty()) {
            throw attractionNotFound();
        }
        Map<String, Object> row = rows.get(0);
        Map<String, Object> fact = new LinkedHashMap<>();
        fact.put("slug", row.get("slug"));
        fact.put("nameEn", row.get("nameEn"));
        fact.put("nameZh", row.get("nameZh"));
        fact.put("cityCode", row.get("cityCode"));
        fact.put("openHours", parseJson(row.get("openHours")));                 // 同 detail：NULL 原样
        fact.put("ticketPriceNote", row.get("ticketPriceNote"));
        fact.put("transport", parseJsonArrayOrEmpty(row.get("transport")));      // 同 detail：NULL→[]
        fact.put("description", row.get("description"));
        return fact; // 零 PV：本方法全程只有 SELECT，不调 pv.recordAsync（S10.2 由用例钉死）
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

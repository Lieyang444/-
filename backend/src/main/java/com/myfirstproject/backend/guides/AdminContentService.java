package com.myfirstproject.backend.guides;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.IndexOutbox;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.home.RankingCacheService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * admin 写侧（guides R5/R6/R7 写触发 + S5.4 状态机 + S5.5 闸门 + S5.6 快照 + S7.1/S7.2 outbox）。
 * 判定顺序沿用全局：429/413（Gate）→ MALFORMED/UNKNOWN_FIELD（Controller）→ 404 存在性 → 业务校验
 * （fieldErrors 聚合，一次 400 全量回显）。状态迁移只有三条合法边（d→p、p→o、o→p），
 * "任意→draft" 经 status 不入 PATCH 白名单结构性不可达（S5.4/A3）。
 * 状态机错误码复用 GUIDE_STATE_CONFLICT（景点/卡与攻略同一语义——裁决登记）。
 */
@Service
public class AdminContentService {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");
    private static final Pattern CITY_CODE = Pattern.compile("^[A-Z]{2}-[A-Z]{2}$");
    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final Set<String> DAYS = Set.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
    // improve-guide-practical-info S2.7：交通到达方式枚举（R6 transport 行同一份口径）
    private static final Set<String> TRANSPORT_MODES = Set.of("metro", "bus", "ferry", "train", "taxi", "walk", "other");
    private static final Set<String> SCENARIO_TAGS =
            Set.of("payment", "transit", "booking", "medical", "refund", "dining", "other");
    private static final String NOT_FOUND_MSG = "Resource not found.";

    private final JdbcTemplate jdbc;
    private final RankingCacheService rankingCache;
    private final IndexOutbox outbox;

    public AdminContentService(JdbcTemplate jdbc, RankingCacheService rankingCache, IndexOutbox outbox) {
        this.jdbc = jdbc;
        this.rankingCache = rankingCache;
        this.outbox = outbox;
    }

    // ===== attractions =====

    @Transactional
    public Map<String, Object> createAttraction(JsonNode body) {
        List<FieldError> errs = new ArrayList<>();
        String slug = textOrErr(body, "slug", 96, true, errs);
        if (slug != null && !SLUG.matcher(slug).matches()) {
            errs.add(new FieldError("slug", "Slug must be lowercase words joined by single dashes."));
        }
        String nameEn = textOrErr(body, "nameEn", 120, true, errs);
        String nameZh = textOrErr(body, "nameZh", 120, false, errs);
        String description = textOrErr(body, "description", 300, false, errs); // R6（V18/D4）
        String cityCode = textOrErr(body, "cityCode", 6, true, errs);
        if (cityCode != null) {
            checkCity(cityCode, errs);
        }
        String addressEn = textOrErr(body, "addressEn", 255, false, errs);
        String price = textOrErr(body, "ticketPriceNote", 200, false, errs);
        String coverUrl = textOrErr(body, "coverUrl", 500, false, errs);
        BigDecimal[] geo = geoPair(body, null, null, errs);
        String openHours = openHoursJson(body, errs);
        String transport = transportJson(body, errs);
        List<String> tagIds = resolveTags(body, errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        String id = Uuid7.next();
        LocalDateTime now = nowTs();
        try {
            jdbc.update("INSERT INTO attractions (id, nameEn, nameZh, description, slug, cityCode, addressEn, lat, lng,"
                            + " openHours, transport, ticketPriceNote, coverUrl, status, createdAt, updatedAt)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'draft', ?, ?)",
                    id, nameEn, nameZh, description, slug, cityCode, addressEn, geo[0], geo[1], openHours, transport, price, coverUrl, now, now);
        } catch (DuplicateKeyException e) {
            throw slugTaken();
        }
        replaceTags(id, tagIds);
        rankingCache.evict("heat"); // 景点数据变化 → 主动清除排行榜缓存
        return created(id, slug);
    }

    @Transactional
    public Map<String, Object> patchAttraction(String id, JsonNode body) {
        Map<String, Object> row = single("SELECT * FROM attractions WHERE id = ?", id); // 404 存在性先行
        List<FieldError> errs = new ArrayList<>();
        String slug = textOrErr(body, "slug", 96, false, errs);
        if (slug != null && !SLUG.matcher(slug).matches()) {
            errs.add(new FieldError("slug", "Slug must be lowercase words joined by single dashes."));
        }
        String nameEn = textOrErr(body, "nameEn", 120, false, errs);
        if (body.has("nameEn") && !isNullAt(body, "nameEn") && nameEn != null && nameEn.isEmpty()) {
            errs.add(new FieldError("nameEn", "Length or format is out of bounds.")); // 非空列不可清空
        }
        String nameZh = textOrErr(body, "nameZh", 120, false, errs);
        String description = textOrErr(body, "description", 300, false, errs); // 可空标量语义随 paymentNote（D4）
        String cityCode = textOrErr(body, "cityCode", 6, false, errs);
        if (cityCode != null) {
            checkCity(cityCode, errs);
        }
        String addressEn = textOrErr(body, "addressEn", 255, false, errs);
        String price = textOrErr(body, "ticketPriceNote", 200, false, errs);
        String coverUrl = textOrErr(body, "coverUrl", 500, false, errs);
        BigDecimal[] geo = geoPair(body, decimal(row.get("lat")), decimal(row.get("lng")), errs);
        String openHours = openHoursJson(body, errs);
        String transport = transportJson(body, errs);
        List<String> tagIds = resolveTags(body, errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (body.has("slug")) { sets.add("slug = ?"); args.add(slug); }
        if (body.has("nameEn")) { sets.add("nameEn = ?"); args.add(nameEn); }
        if (body.has("nameZh")) { sets.add("nameZh = ?"); args.add(nameZh); }
        if (body.has("description")) { sets.add("description = ?"); args.add(description); }
        if (body.has("cityCode")) { sets.add("cityCode = ?"); args.add(cityCode); }
        if (body.has("addressEn")) { sets.add("addressEn = ?"); args.add(addressEn); }
        if (body.has("ticketPriceNote")) { sets.add("ticketPriceNote = ?"); args.add(price); }
        if (body.has("coverUrl")) { sets.add("coverUrl = ?"); args.add(coverUrl); }
        if (body.has("lat") || body.has("lng")) { sets.add("lat = ?"); args.add(geo[0]); sets.add("lng = ?"); args.add(geo[1]); }
        if (body.has("openHours")) { sets.add("openHours = ?"); args.add(openHours); }
        if (body.has("transport")) { sets.add("transport = ?"); args.add(transport); }
        sets.add("updatedAt = ?");
        args.add(nowTs());
        args.add(id);
        try {
            jdbc.update("UPDATE attractions SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
        } catch (DuplicateKeyException e) {
            throw slugTaken();
        }
        if (body.has("tags")) {
            replaceTags(id, tagIds);
        }
        if ("published".equals(row.get("status"))) {
            // S7.1 热修（口径同 patchGuide 的 published 判定）：draft/offline 态 PATCH 零入队
            enqueue("attraction", id, "UPSERT");
        }
        rankingCache.evict("heat"); // 景点数据变化 → 主动清除排行榜缓存
        return attractionView(id);
    }

    @Transactional
    public Map<String, Object> publishAttraction(String id) {
        String st = statusOf("attractions", id);
        if (!"draft".equals(st) && !"offline".equals(st)) {
            throw stateConflict();
        }
        LocalDateTime now = nowTs();
        jdbc.update("UPDATE attractions SET status = 'published', updatedAt = ? WHERE id = ?", now, id);
        enqueue("attraction", id, "UPSERT");   // S7.1 触发面扩容（tasks 2.4）：景点事实卡入索引
        rankingCache.evict("heat"); // 景点发布影响 published 榜单集合
        return Map.of("id", id, "status", "published");
    }

    /** 景点下架联动（V3 注释预告/S7.2）：其 published 攻略随之下架 + 各自 DELETE 出索引（不删数据）。 */
    @Transactional
    public Map<String, Object> offlineAttraction(String id) {
        String st = statusOf("attractions", id);
        if (!"published".equals(st)) {
            throw stateConflict();
        }
        LocalDateTime now = nowTs();
        List<String> guideIds = jdbc.queryForList(
                "SELECT id FROM attraction_guides WHERE attractionId = ? AND status = 'published'", String.class, id);
        jdbc.update("UPDATE attractions SET status = 'offline', updatedAt = ? WHERE id = ?", now, id);
        enqueue("attraction", id, "DELETE");   // 景点事实卡自己也要下架（tasks 2.4：此前只有攻略下架）
        for (String gid : guideIds) {
            jdbc.update("UPDATE attraction_guides SET status = 'offline', updatedAt = ? WHERE id = ?", now, gid);
            enqueue("guide", gid, "DELETE");
        }
        rankingCache.evict("heat"); // 景点下架影响 published 榜单集合
        return Map.of("id", id, "status", "offline");
    }

    public Map<String, Object> attractionView(String id) {
        Map<String, Object> row = single("SELECT * FROM attractions WHERE id = ?", id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("slug", row.get("slug"));
        out.put("nameEn", row.get("nameEn"));
        out.put("nameZh", row.get("nameZh"));
        out.put("description", row.get("description"));
        out.put("cityCode", row.get("cityCode"));
        out.put("addressEn", row.get("addressEn"));
        out.put("lat", decimal(row.get("lat")));
        out.put("lng", decimal(row.get("lng")));
        out.put("openHours", parseJson(row.get("openHours")));
        out.put("transport", parseJson(row.get("transport"))); // admin 视图不归一：null=未配置的编辑语义（S2.6）
        out.put("ticketPriceNote", row.get("ticketPriceNote"));
        out.put("coverUrl", row.get("coverUrl"));
        out.put("status", row.get("status"));
        out.put("tags", jdbc.queryForList(
                "SELECT t.slug FROM attraction_tags atg JOIN tags t ON t.id = atg.tagId WHERE atg.attractionId = ?",
                String.class, id));
        List<Map<String, Object>> guides = jdbc.queryForList(
                "SELECT * FROM attraction_guides WHERE attractionId = ?", id);
        out.put("guide", guides.isEmpty() ? null : guideViewMap(guides.get(0)));
        return out;
    }

    // ===== guides =====

    @Transactional
    public Map<String, Object> createGuide(JsonNode body) {
        JsonNode attr = body.get("attractionId");
        if (attr == null || !attr.isTextual()) {
            throw invalid(List.of(new FieldError("attractionId", "This field is required and must be a string.")));
        }
        Integer known = jdbc.queryForObject("SELECT COUNT(*) FROM attractions WHERE id = ?", Integer.class, attr.asText());
        if (known == null || known == 0) {
            throw notFound(); // 404 存在性先于业务校验（全局判定顺序）
        }
        Integer hasGuide = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attraction_guides WHERE attractionId = ?", Integer.class, attr.asText());
        if (hasGuide != null && hasGuide > 0) {
            throw stateConflict(); // S5.3 每景点仅一份生效 guide
        }
        List<FieldError> errs = new ArrayList<>();
        String bodyMd = textOrErr(body, "bodyMd", 20000, false, errs);
        Boolean requiresBooking = boolOrErr(body, "requiresBooking", errs);
        String passport = textOrErr(body, "passportChannelNote", 500, false, errs);
        String docs = strArrayJson(body, "docsRequired", 10, errs);
        String payment = textOrErr(body, "paymentNote", 500, false, errs);
        String checklist = strArrayJson(body, "checklist", 15, errs);
        String sourceLinks = sourceLinksJson(body, errs);
        LocalDate verified = dateOrErr(body, "lastVerifiedAt", errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        String id = Uuid7.next();
        LocalDateTime now = nowTs();
        try {
            jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking,"
                            + " passportChannelNote, docsRequired, paymentNote, checklist, sourceLinks,"
                            + " lastVerifiedAt, status, createdAt, updatedAt)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'draft', ?, ?)",
                    id, attr.asText(), bodyMd == null ? "" : bodyMd, requiresBooking != null && requiresBooking ? 1 : 0,
                    passport, docs, payment, checklist, sourceLinks == null ? "[]" : sourceLinks,
                    verified == null ? java.sql.Date.valueOf(todayUtc()) : java.sql.Date.valueOf(verified), now, now);
        } catch (DuplicateKeyException e) {
            throw stateConflict(); // uk_guide_attraction 兜底（并发双建的 1:1 保证）
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("attractionId", attr.asText());
        out.put("status", "draft");
        return out;
    }

    /** S5.7 热修：published 态可 PATCH，成功后同事务触发重索引（S7.1 版本 +1），状态不变。 */
    @Transactional
    public Map<String, Object> patchGuide(String id, JsonNode body) {
        Map<String, Object> row = single("SELECT * FROM attraction_guides WHERE id = ?", id);
        List<FieldError> errs = new ArrayList<>();
        String bodyMd = textOrErr(body, "bodyMd", 20000, false, errs);
        if (isNullAt(body, "bodyMd")) {
            errs.add(new FieldError("bodyMd", "This field cannot be removed."));
        }
        Boolean requiresBooking = boolOrErr(body, "requiresBooking", errs);
        String passport = textOrErr(body, "passportChannelNote", 500, false, errs);
        String docs = strArrayJson(body, "docsRequired", 10, errs);
        String payment = textOrErr(body, "paymentNote", 500, false, errs);
        String checklist = strArrayJson(body, "checklist", 15, errs);
        String sourceLinks = sourceLinksJson(body, errs);
        if (isNullAt(body, "sourceLinks")) {
            errs.add(new FieldError("sourceLinks", "This field cannot be removed."));
        }
        LocalDate verified = dateOrErr(body, "lastVerifiedAt", errs);
        if (isNullAt(body, "lastVerifiedAt")) {
            errs.add(new FieldError("lastVerifiedAt", "This field cannot be removed."));
        }
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (body.has("bodyMd")) { sets.add("bodyMd = ?"); args.add(bodyMd); }
        if (body.has("requiresBooking")) { sets.add("requiresBooking = ?"); args.add(Boolean.TRUE.equals(requiresBooking) ? 1 : 0); }
        if (body.has("passportChannelNote")) { sets.add("passportChannelNote = ?"); args.add(passport); }
        if (body.has("docsRequired")) { sets.add("docsRequired = ?"); args.add(docs); }
        if (body.has("paymentNote")) { sets.add("paymentNote = ?"); args.add(payment); }
        if (body.has("checklist")) { sets.add("checklist = ?"); args.add(checklist); }
        if (body.has("sourceLinks")) { sets.add("sourceLinks = ?"); args.add(sourceLinks); }
        if (body.has("lastVerifiedAt")) { sets.add("lastVerifiedAt = ?"); args.add(java.sql.Date.valueOf(verified)); }
        sets.add("updatedAt = ?");
        args.add(nowTs());
        args.add(id);
        jdbc.update("UPDATE attraction_guides SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
        if ("published".equals(row.get("status"))) {
            enqueue("guide", id, "UPSERT");
        }
        return guideViewMap(single("SELECT * FROM attraction_guides WHERE id = ?", id));
    }

    /** S5.4/S5.5/S5.6/S7.1 一次事务：迁移 + 闸门 + 快照 + outbox。重上架 publishedAt 取当次（列表排序语义=最近上架）。 */
    @Transactional
    public Map<String, Object> publishGuide(String id) {
        Map<String, Object> row = single("SELECT * FROM attraction_guides WHERE id = ?", id);
        String st = (String) row.get("status");
        if (!"draft".equals(st) && !"offline".equals(st)) {
            throw stateConflict();
        }
        List<FieldError> gate = publishGate(row);
        if (!gate.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PUBLISH_GATE_FAILED",
                    "Content does not pass the publish gate.", gate);
        }
        LocalDateTime now = nowTs();
        jdbc.update("UPDATE attraction_guides SET status = 'published', publishedAt = ?, updatedAt = ? WHERE id = ?",
                now, now, id);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("bodyMd", row.get("bodyMd"));
        snapshot.put("sourceLinks", parseJson(row.get("sourceLinks")));
        snapshot.put("lastVerifiedAt", String.valueOf(row.get("lastVerifiedAt")));
        snapshot.put("publishedAt", iso(now));
        jdbc.update("INSERT INTO guide_revision_log (guideId, snapshotJson, publishedBy, createdAt) VALUES (?, ?, ?, ?)",
                id, OM.writeValueAsString(snapshot), AuthContext.require().sub(), now);
        enqueue("guide", id, "UPSERT");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("status", "published");
        out.put("publishedAt", iso(now));
        return out;
    }

    @Transactional
    public Map<String, Object> offlineGuide(String id) {
        Map<String, Object> row = single("SELECT * FROM attraction_guides WHERE id = ?", id);
        if (!"published".equals(row.get("status"))) {
            throw stateConflict();
        }
        jdbc.update("UPDATE attraction_guides SET status = 'offline', updatedAt = ? WHERE id = ?", nowTs(), id);
        enqueue("guide", id, "DELETE");
        return Map.of("id", id, "status", "offline");
    }

    /** 闸门三项（S5.5）：bodyMd 非空、sourceLinks ≥1（写入面已保证全 https，这里复核条数）、lastVerifiedAt ≤ today。 */
    private List<FieldError> publishGate(Map<String, Object> row) {
        List<FieldError> gate = new ArrayList<>();
        Object bodyMd = row.get("bodyMd");
        if (bodyMd == null || String.valueOf(bodyMd).isBlank()) {
            gate.add(new FieldError("bodyMd", "Guide body must not be empty."));
        }
        JsonNode links = parseJson(row.get("sourceLinks"));
        if (links == null || !links.isArray() || links.size() < 1) {
            gate.add(new FieldError("sourceLinks", "At least one source link is required."));
        }
        LocalDate verified = toLocalDate(row.get("lastVerifiedAt"));
        if (verified == null || verified.isAfter(todayUtc())) {
            gate.add(new FieldError("lastVerifiedAt", "Verification date must not be in the future."));
        }
        return gate;
    }

    private Map<String, Object> guideViewMap(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("attractionId", row.get("attractionId"));
        out.put("bodyMd", row.get("bodyMd"));
        out.put("requiresBooking", toBool(row.get("requiresBooking")));
        out.put("passportChannelNote", row.get("passportChannelNote"));
        out.put("docsRequired", parseJson(row.get("docsRequired")));
        out.put("paymentNote", row.get("paymentNote"));
        out.put("checklist", parseJson(row.get("checklist")));
        out.put("sourceLinks", parseJson(row.get("sourceLinks")));
        out.put("lastVerifiedAt", row.get("lastVerifiedAt") == null ? null : String.valueOf(row.get("lastVerifiedAt")));
        out.put("status", row.get("status"));
        out.put("publishedAt", iso(row.get("publishedAt")));
        return out;
    }

    // ===== scene cards =====

    @Transactional
    public Map<String, Object> createCard(JsonNode body) {
        List<FieldError> errs = new ArrayList<>();
        String slug = textOrErr(body, "slug", 96, true, errs);
        if (slug != null && !SLUG.matcher(slug).matches()) {
            errs.add(new FieldError("slug", "Slug must be lowercase words joined by single dashes."));
        }
        String title = textOrErr(body, "title", 120, true, errs);
        String bodyMd = textOrErr(body, "bodyMd", 20000, false, errs);
        String scenarioTag = textOrErr(body, "scenarioTag", 20, true, errs);
        if (scenarioTag != null && !SCENARIO_TAGS.contains(scenarioTag)) {
            errs.add(new FieldError("scenarioTag", "Must be one of payment/transit/booking/medical/refund/dining/other."));
        }
        String sourceLinks = sourceLinksJson(body, errs);
        LocalDate verified = dateOrErr(body, "lastVerifiedAt", errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        String id = Uuid7.next();
        LocalDateTime now = nowTs();
        try {
            jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks,"
                            + " lastVerifiedAt, status, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, 'draft', ?, ?)",
                    id, slug, title, bodyMd == null ? "" : bodyMd, scenarioTag, sourceLinks == null ? "[]" : sourceLinks,
                    java.sql.Date.valueOf(verified == null ? todayUtc() : verified), now, now);
        } catch (DuplicateKeyException e) {
            throw slugTaken();
        }
        return created(id, slug);
    }

    @Transactional
    public Map<String, Object> patchCard(String id, JsonNode body) {
        Map<String, Object> row = single("SELECT * FROM scene_cards WHERE id = ?", id);
        List<FieldError> errs = new ArrayList<>();
        String slug = textOrErr(body, "slug", 96, false, errs);
        if (slug != null && !SLUG.matcher(slug).matches()) {
            errs.add(new FieldError("slug", "Slug must be lowercase words joined by single dashes."));
        }
        String title = textOrErr(body, "title", 120, false, errs);
        if (body.has("title") && !isNullAt(body, "title") && title != null && title.isEmpty()) {
            errs.add(new FieldError("title", "Length or format is out of bounds."));
        }
        String bodyMd = textOrErr(body, "bodyMd", 20000, false, errs);
        if (isNullAt(body, "bodyMd")) {
            errs.add(new FieldError("bodyMd", "This field cannot be removed."));
        }
        String scenarioTag = textOrErr(body, "scenarioTag", 20, false, errs);
        if (scenarioTag != null && !SCENARIO_TAGS.contains(scenarioTag)) {
            errs.add(new FieldError("scenarioTag", "Must be one of payment/transit/booking/medical/refund/dining/other."));
        }
        String sourceLinks = sourceLinksJson(body, errs);
        if (isNullAt(body, "sourceLinks")) {
            errs.add(new FieldError("sourceLinks", "This field cannot be removed."));
        }
        LocalDate verified = dateOrErr(body, "lastVerifiedAt", errs);
        if (isNullAt(body, "lastVerifiedAt")) {
            errs.add(new FieldError("lastVerifiedAt", "This field cannot be removed."));
        }
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (body.has("slug")) { sets.add("slug = ?"); args.add(slug); }
        if (body.has("title")) { sets.add("title = ?"); args.add(title); }
        if (body.has("bodyMd")) { sets.add("bodyMd = ?"); args.add(bodyMd); }
        if (body.has("scenarioTag")) { sets.add("scenarioTag = ?"); args.add(scenarioTag); }
        if (body.has("sourceLinks")) { sets.add("sourceLinks = ?"); args.add(sourceLinks); }
        if (body.has("lastVerifiedAt")) { sets.add("lastVerifiedAt = ?"); args.add(java.sql.Date.valueOf(verified)); }
        sets.add("updatedAt = ?");
        args.add(nowTs());
        args.add(id);
        try {
            jdbc.update("UPDATE scene_cards SET " + String.join(", ", sets) + " WHERE id = ?", args.toArray());
        } catch (DuplicateKeyException e) {
            throw slugTaken();
        }
        if ("published".equals(row.get("status"))) {
            enqueue("card", id, "UPSERT");
        }
        return cardView(id);
    }

    @Transactional
    public Map<String, Object> publishCard(String id) {
        Map<String, Object> row = single("SELECT * FROM scene_cards WHERE id = ?", id);
        String st = (String) row.get("status");
        if (!"draft".equals(st) && !"offline".equals(st)) {
            throw stateConflict();
        }
        List<FieldError> gate = publishGate(row);
        if (!gate.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PUBLISH_GATE_FAILED",
                    "Content does not pass the publish gate.", gate);
        }
        LocalDateTime now = nowTs();
        jdbc.update("UPDATE scene_cards SET status = 'published', publishedAt = ?, updatedAt = ? WHERE id = ?",
                now, now, id);
        enqueue("card", id, "UPSERT");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("status", "published");
        out.put("publishedAt", iso(now));
        return out;
    }

    @Transactional
    public Map<String, Object> offlineCard(String id) {
        Map<String, Object> row = single("SELECT * FROM scene_cards WHERE id = ?", id);
        if (!"published".equals(row.get("status"))) {
            throw stateConflict();
        }
        jdbc.update("UPDATE scene_cards SET status = 'offline', updatedAt = ? WHERE id = ?", nowTs(), id);
        enqueue("card", id, "DELETE");
        return Map.of("id", id, "status", "offline");
    }

    public Map<String, Object> cardView(String id) {
        return cardViewMap(single("SELECT * FROM scene_cards WHERE id = ?", id));
    }

    private Map<String, Object> cardViewMap(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("slug", row.get("slug"));
        out.put("title", row.get("title"));
        out.put("bodyMd", row.get("bodyMd"));
        out.put("scenarioTag", row.get("scenarioTag"));
        out.put("sourceLinks", parseJson(row.get("sourceLinks")));
        out.put("lastVerifiedAt", String.valueOf(row.get("lastVerifiedAt")));
        out.put("status", row.get("status"));
        out.put("publishedAt", iso(row.get("publishedAt")));
        return out;
    }

    // ===== admin lists（3.3 控制台结构推导：单页 ≤50、updatedAt 倒序、无游标、全状态可见、不携正文） =====

    public List<Map<String, Object>> listAttractions() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id, slug, nameEn, cityCode, status, updatedAt FROM attractions"
                        + " ORDER BY updatedAt DESC LIMIT 50")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("slug", row.get("slug"));
            item.put("nameEn", row.get("nameEn"));
            item.put("cityCode", row.get("cityCode"));
            item.put("status", row.get("status"));
            item.put("updatedAt", iso(row.get("updatedAt")));
            out.add(item);
        }
        return out;
    }

    public List<Map<String, Object>> listCards() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id, slug, title, scenarioTag, status, publishedAt, updatedAt FROM scene_cards"
                        + " ORDER BY updatedAt DESC LIMIT 50")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("slug", row.get("slug"));
            item.put("title", row.get("title"));
            item.put("scenarioTag", row.get("scenarioTag"));
            item.put("status", row.get("status"));
            item.put("publishedAt", iso(row.get("publishedAt")));
            item.put("updatedAt", iso(row.get("updatedAt")));
            out.add(item);
        }
        return out;
    }

    // ===== taxonomy =====

    public List<Map<String, Object>> cities() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList("SELECT code, nameEn, nameZh, active FROM cities ORDER BY code")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", row.get("code"));
            item.put("nameEn", row.get("nameEn"));
            item.put("nameZh", row.get("nameZh"));
            item.put("active", toBool(row.get("active")));
            out.add(item);
        }
        return out;
    }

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

    @Transactional
    public Map<String, Object> createTag(JsonNode body) {
        List<FieldError> errs = new ArrayList<>();
        String name = textOrErr(body, "name", 40, true, errs);
        String slug = textOrErr(body, "slug", 48, true, errs);
        if (slug != null && !SLUG.matcher(slug).matches()) {
            errs.add(new FieldError("slug", "Slug must be lowercase words joined by single dashes."));
        }
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        String id = Uuid7.next();
        try {
            jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, ?, ?)", id, name, slug);
        } catch (DuplicateKeyException e) {
            throw slugTaken();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("name", name);
        out.put("slug", slug);
        return out;
    }

    // ===== 状态机 / outbox =====

    private String statusOf(String table, String id) {
        String sql = switch (table) {
            case "attractions" -> "SELECT status FROM attractions WHERE id = ?";
            case "attraction_guides" -> "SELECT status FROM attraction_guides WHERE id = ?";
            case "scene_cards" -> "SELECT status FROM scene_cards WHERE id = ?";
            default -> throw new IllegalStateException("unknown status table: " + table);
        };
        List<String> vals = jdbc.query(sql, (rs, i) -> rs.getString(1), id);
        if (vals.isEmpty()) {
            throw notFound();
        }
        return vals.get(0);
    }

    /**
     * S7.1 同事务写 outbox。口径本体已提为 {@link IndexOutbox}（expand-rag tasks 2.5：
     * version 的 {@code COALESCE(MAX(version),0)+1} 是消费者换版唯一判据，不得在 guides 与
     * articles 两处各写一套 SQL），此处只保留调用点惯用的短名。
     */
    private void enqueue(String sourceType, String sourceId, String op) {
        outbox.enqueue(sourceType, sourceId, op);
    }

    private void replaceTags(String attractionId, List<String> tagIds) {
        if (tagIds == null) {
            return;
        }
        jdbc.update("DELETE FROM attraction_tags WHERE attractionId = ?", attractionId);
        for (String tagId : new java.util.LinkedHashSet<>(tagIds)) {
            jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", attractionId, tagId);
        }
    }

    // ===== 校验助手（fieldErrors 聚合） =====

    /**
     * 文本闸：strip 控制字符后按码点计量（spec 头注）。
     * 裁决登记：strip 豁免 \n/\t——"输入仅 strip 控制字符"若含换行，"正文 Markdown 原样存储"即不可满足
     * （Markdown 无换行不成立）；\r 一并剥除（换行统一 LF 口径）。required=必须给且非空。
     */
    private String textOrErr(JsonNode body, String field, int maxCp, boolean required, List<FieldError> errs) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            if (required) {
                errs.add(new FieldError(field, "This field is required."));
            }
            return null;
        }
        if (!v.isTextual()) {
            errs.add(new FieldError(field, "This field must be a string."));
            return null;
        }
        String s = v.asText().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
        int cp = s.codePointCount(0, s.length());
        if (cp > maxCp || (required && cp == 0)) {
            errs.add(new FieldError(field, "Length or format is out of bounds."));
        }
        return s;
    }

    private Boolean boolOrErr(JsonNode body, String field, List<FieldError> errs) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isBoolean()) {
            errs.add(new FieldError(field, "This field must be a boolean."));
            return null;
        }
        return v.asBoolean();
    }

    private void checkCity(String code, List<FieldError> errs) {
        Integer known = jdbc.queryForObject(
                "SELECT COUNT(*) FROM cities WHERE code = ? AND active = 1", Integer.class, code);
        if (!CITY_CODE.matcher(code).matches() || known == null || known == 0) {
            errs.add(new FieldError("cityCode", "Unknown city.", "CITY_UNKNOWN"));
        }
    }

    /** 经纬成对（给一必须两）+ 闭区间界；PATCH 与存量合并后裁决。缺省/成对 null 允许（NULL 列）。 */
    private BigDecimal[] geoPair(JsonNode body, BigDecimal curLat, BigDecimal curLng, List<FieldError> errs) {
        JsonNode lat = body.get("lat");
        JsonNode lng = body.get("lng");
        if (lat == null && lng == null) {
            return new BigDecimal[]{curLat, curLng};
        }
        BigDecimal latV = curLat;
        BigDecimal lngV = curLng;
        if (lat != null) {
            if (lat.isNull()) {
                latV = null;
            } else if (!lat.isNumber()) {
                errs.add(new FieldError("lat", "Latitude must be a number.", "INVALID_GEO"));
            } else {
                latV = new BigDecimal(lat.toString());
            }
        }
        if (lng != null) {
            if (lng.isNull()) {
                lngV = null;
            } else if (!lng.isNumber()) {
                errs.add(new FieldError("lng", "Longitude must be a number.", "INVALID_GEO"));
            } else {
                lngV = new BigDecimal(lng.toString());
            }
        }
        boolean pairBroken = (latV == null) != (lngV == null);
        if (pairBroken && latV == null) {
            errs.add(new FieldError("lat", "Latitude and longitude must be provided together.", "INVALID_GEO"));
        }
        if (pairBroken && lngV == null) {
            errs.add(new FieldError("lng", "Latitude and longitude must be provided together.", "INVALID_GEO"));
        }
        if (latV != null && (latV.doubleValue() < -90 || latV.doubleValue() > 90)) {
            errs.add(new FieldError("lat", "Latitude must be within -90..90.", "INVALID_GEO"));
        }
        if (lngV != null && (lngV.doubleValue() < -180 || lngV.doubleValue() > 180)) {
            errs.add(new FieldError("lng", "Longitude must be within -180..180.", "INVALID_GEO"));
        }
        return new BigDecimal[]{latV, lngV};
    }

    private String openHoursJson(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("openHours");
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > 7) {
            errs.add(new FieldError("openHours", "Must be an array of at most 7 day windows."));
            return null;
        }
        for (JsonNode item : v) {
            JsonNode day = item.get("day");
            JsonNode open = item.get("open");
            JsonNode close = item.get("close");
            boolean ok = item.isObject() && day != null && day.isTextual() && DAYS.contains(day.asText())
                    && open != null && open.isTextual() && HH_MM.matcher(open.asText()).matches()
                    && close != null && close.isTextual() && HH_MM.matcher(close.asText()).matches();
            if (!ok) {
                errs.add(new FieldError("openHours", "Each window needs day Mon..Sun and HH:mm open/close."));
                return null;
            }
        }
        return v.toString();
    }

    /** S2.7/R6 transport 行：[{mode,line,station,note}] ≤6 项；mode 必落枚举，line/station ≤80、note ≤200 码点且可缺省。 */
    private String transportJson(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("transport");
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > 6) {
            errs.add(new FieldError("transport", "Must be an array of at most 6 ways to get there."));
            return null;
        }
        for (JsonNode item : v) {
            JsonNode mode = item.get("mode");
            if (!item.isObject() || mode == null || !mode.isTextual() || !TRANSPORT_MODES.contains(mode.asText())) {
                errs.add(new FieldError("transport",
                        "Each item needs mode in metro/bus/ferry/train/taxi/walk/other."));
                return null;
            }
            for (String f : new String[] {"line", "station"}) {
                String s = optText(item, f, 80, errs);
                if (s == null && item.hasNonNull(f)) {
                    return null;
                }
            }
            String note = optText(item, "note", 200, errs);
            if (note == null && item.hasNonNull("note")) {
                return null;
            }
        }
        return v.toString();
    }

    /** 对象内的可选文本：缺省/null 放行，类型错或超长记错并返回 null。 */
    private static String optText(JsonNode item, String field, int maxCp, List<FieldError> errs) {
        JsonNode n = item.get(field);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isTextual() || n.asText().codePointCount(0, n.asText().length()) > maxCp) {
            errs.add(new FieldError("transport", "Field \"" + field + "\" must be a string of at most "
                    + maxCp + " code points."));
            return null;
        }
        return n.asText();
    }

    private String strArrayJson(JsonNode body, String field, int maxItems, List<FieldError> errs) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > maxItems) {
            errs.add(new FieldError(field, "Must be a string array of at most " + maxItems + " items."));
            return null;
        }
        for (JsonNode item : v) {
            if (!item.isTextual() || item.asText().codePointCount(0, item.asText().length()) > 200) {
                errs.add(new FieldError(field, "Each item must be a string of at most 200 code points."));
                return null;
            }
        }
        return v.toString();
    }

    /** 写入面只管形状（≤5 条、https 前缀、题长）；"≥1 条"是发布闸门的活（S5.5，draft 可空装）。 */
    private String sourceLinksJson(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("sourceLinks");
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > 5) {
            errs.add(new FieldError("sourceLinks", "Must be an array of at most 5 links."));
            return null;
        }
        for (JsonNode item : v) {
            JsonNode title = item.get("title");
            JsonNode url = item.get("url");
            boolean ok = item.isObject() && title != null && title.isTextual()
                    && title.asText().codePointCount(0, title.asText().length()) <= 80
                    && url != null && url.isTextual() && url.asText().startsWith("https://");
            if (!ok) {
                errs.add(new FieldError("sourceLinks", "Each link needs title<=80 and an https URL."));
                return null;
            }
        }
        return v.toString();
    }

    /** R6：YYYY-MM-DD 且 ≤ today（未来拒）；缺省语义（POST 置今天）在调用处。 */
    private LocalDate dateOrErr(JsonNode body, String field, List<FieldError> errs) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            errs.add(new FieldError(field, "This field must be a string."));
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(v.asText());
            if (d.isAfter(todayUtc())) {
                errs.add(new FieldError(field, "Date must not be in the future."));
            }
            return d;
        } catch (java.time.format.DateTimeParseException e) {
            errs.add(new FieldError(field, "Date must be YYYY-MM-DD."));
            return null;
        }
    }

    /** 景点挂标签（tags=slug 数组，admin 侧扩展字段，公开筛选的数据入口）；未知 → TAG_UNKNOWN。 */
    private List<String> resolveTags(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("tags");
        if (v == null) {
            return null;
        }
        if (v.isNull()) {
            return List.of();
        }
        if (!v.isArray() || v.size() > 10) {
            errs.add(new FieldError("tags", "Must be an array of at most 10 tag slugs."));
            return null;
        }
        List<String> ids = new ArrayList<>();
        for (JsonNode item : v) {
            String slug = item.isTextual() ? item.asText() : null;
            List<String> found = slug == null ? List.of()
                    : jdbc.queryForList("SELECT id FROM tags WHERE slug = ?", String.class, slug);
            if (found.isEmpty()) {
                errs.add(new FieldError("tags", "Unknown tag.", "TAG_UNKNOWN"));
            } else {
                ids.add(found.get(0));
            }
        }
        return ids;
    }

    // ===== R9 景点图集（add-attraction-images；整组替换，design D3：控制器分诊 → 存在性 → 条目校验） =====

    /** GET 回显：含运营身份（id/sortOrder），公开面不回显这两键（design D4）。 */
    public Map<String, Object> listImages(String attractionId) {
        single("SELECT id FROM attractions WHERE id = ?", attractionId); // S9.3 存在性先行
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", jdbc.queryForList(
                "SELECT id, url, alt, sortOrder FROM attraction_images WHERE attractionId = ? ORDER BY sortOrder",
                attractionId));
        return out;
    }

    /**
     * PUT 整组替换（S9.2）：服务端按数组序重排 0..n-1、全删全插单事务——幂等是<b>集合收敛</b>，
     * id 每次重生成（非复用位）。条内未知键随取随丢（openHours/transport 元素同cope：
     * 只读声明的 url/alt 两键，多余键无落点即无泄面）。
     */
    @Transactional
    public Map<String, Object> replaceImages(String attractionId, JsonNode body) {
        single("SELECT id FROM attractions WHERE id = ?", attractionId); // 存在性先于条目校验（S9.3）
        List<FieldError> errs = new ArrayList<>();
        JsonNode items = body.get("items");
        if (items == null || !items.isArray()) {
            errs.add(new FieldError("items", "Must be an array of image objects."));
            throw invalid(errs);
        }
        if (items.size() > 10) {
            errs.add(new FieldError("items", "At most 10 images are accepted.", "TOO_MANY_IMAGES"));
        }
        List<Object[]> rows = new ArrayList<>(); // [url, alt|null]
        Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            JsonNode it = items.get(i);
            if (!it.isObject()) {
                errs.add(new FieldError("items", "Each image must be an object."));
                continue;
            }
            String f = "items[" + i + "]";
            for (String name : it.propertyNames()) {
                if (!"url".equals(name) && !"alt".equals(name)) {
                    errs.add(new FieldError(f, "Field '" + name + "' has no place in an image item."));
                }
            }
            String url = null;
            JsonNode urlN = it.get("url");
            if (urlN == null || !urlN.isTextual()) {
                errs.add(new FieldError(f + ".url", "This field is required and must be a string."));
            } else {
                url = urlN.asText();
                if (!url.startsWith("https://")) { // sourceLinks 同判法：前缀大小写敏感
                    errs.add(new FieldError(f + ".url", "Image url must start with https://.", "INVALID_IMAGE_URL"));
                } else if (url.codePointCount(0, url.length()) > 500) {
                    errs.add(new FieldError(f + ".url", "Length or format is out of bounds."));
                } else if (!seen.add(url)) {
                    errs.add(new FieldError(f + ".url", "The same url appears twice in one group.",
                            "DUPLICATE_IMAGE_URL"));
                }
            }
            String alt = null;
            JsonNode altN = it.get("alt");
            if (altN != null && !altN.isNull()) {
                if (!altN.isTextual()) {
                    errs.add(new FieldError(f + ".alt", "This field must be a string."));
                } else {
                    alt = altN.asText().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", ""); // textOrErr 同 strip 口径
                    if (alt.codePointCount(0, alt.length()) > 200) {
                        errs.add(new FieldError(f + ".alt", "Length or format is out of bounds."));
                    }
                }
            }
            if (url != null) {
                rows.add(new Object[]{url, alt}); // 任何 errs 都会先 throw——半写不可达（无 errs 才落库）
            }
        }
        if (!errs.isEmpty()) {
            throw invalid(errs); // 多违例一次报全（S9.4）
        }
        jdbc.update("DELETE FROM attraction_images WHERE attractionId = ?", attractionId);
        LocalDateTime now = nowTs();
        for (int i = 0; i < rows.size(); i++) {
            jdbc.update("INSERT INTO attraction_images (id, attractionId, url, alt, sortOrder, createdAt)"
                            + " VALUES (?, ?, ?, ?, ?, ?)",
                    Uuid7.next(), attractionId, rows.get(i)[0], rows.get(i)[1], i, now);
        }
        return listImages(attractionId); // 回显与 GET 同一查询——字节同源
    }

    // ===== R10 景点↔帖子关联（add-attraction-relations；整组替换，D2：控制器分诊 → 存在性 → 条目校验） =====

    /** GET 回显：{postId,title,sortOrder} 升序——title 供运营核对（S10.1），公开面另有谓词（S2.9）。 */
    public Map<String, Object> listLinkedPosts(String attractionId) {
        single("SELECT id FROM attractions WHERE id = ?", attractionId); // S10.3 存在性先行
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", jdbc.queryForList(
                "SELECT ap.postId, p.title, ap.sortOrder FROM attraction_posts ap"
                        + " JOIN posts p ON p.id = ap.postId WHERE ap.attractionId = ? ORDER BY ap.sortOrder",
                attractionId));
        return out;
    }

    /**
     * PUT 整组替换（S10.2）：服务端按数组序重排 0..n-1、全删全插单事务——复合 PK 无代理 id，
     * 连发同一 body <b>行级字节一致</b>（强于 R9 的集合收敛）。offline 帖允许挂链（D2：
     * 写面只查存在性不查 status，可见性由读面 S2.9 单源谓词裁决，帖下线不级联清链）。
     */
    @Transactional
    public Map<String, Object> replaceLinkedPosts(String attractionId, JsonNode body) {
        single("SELECT id FROM attractions WHERE id = ?", attractionId); // 存在性先于条目校验（S10.3）
        List<FieldError> errs = new ArrayList<>();
        JsonNode items = body.get("items");
        if (items == null || !items.isArray()) {
            errs.add(new FieldError("items", "Must be an array of link objects."));
            throw invalid(errs);
        }
        if (items.size() > 10) {
            errs.add(new FieldError("items", "At most 10 posts are accepted.", "TOO_MANY_POSTS"));
        }
        List<String> rows = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            JsonNode it = items.get(i);
            if (!it.isObject()) {
                errs.add(new FieldError("items", "Each item must be an object."));
                continue;
            }
            String f = "items[" + i + "]";
            for (String name : it.propertyNames()) {
                if (!"postId".equals(name)) {
                    errs.add(new FieldError(f, "Field '" + name + "' has no place in a link item."));
                }
            }
            JsonNode idN = it.get("postId");
            if (idN == null || !idN.isTextual()) {
                errs.add(new FieldError(f + ".postId", "This field is required and must be a string."));
                continue;
            }
            String postId = idN.asText();
            if (!seen.add(postId)) {
                errs.add(new FieldError(f + ".postId", "The same postId appears twice in one group.",
                        "DUPLICATE_POST_ID"));
            } else if (jdbc.queryForList("SELECT id FROM posts WHERE id = ?", postId).isEmpty()) {
                errs.add(new FieldError(f + ".postId", "No such post (any status).", "POST_UNKNOWN")); // 非法 uuid 形状查无即同码
            } else {
                rows.add(postId);
            }
        }
        if (!errs.isEmpty()) {
            throw invalid(errs); // 多违例一次报全（S10.4）
        }
        jdbc.update("DELETE FROM attraction_posts WHERE attractionId = ?", attractionId);
        LocalDateTime now = nowTs();
        for (int i = 0; i < rows.size(); i++) {
            jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                            + " VALUES (?, ?, ?, ?)",
                    attractionId, rows.get(i), i, now);
        }
        return listLinkedPosts(attractionId); // 回显与 GET 同一查询——字节同源
    }

    // ===== 封套 / 形态助手 =====

    private Map<String, Object> single(String sql, Object... args) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args);
        if (rows.isEmpty()) {
            throw notFound();
        }
        return rows.get(0);
    }

    private static Map<String, Object> created(String id, String slug) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("slug", slug);
        out.put("status", "draft");
        return out;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", NOT_FOUND_MSG);
    }

    private static ApiException stateConflict() {
        return new ApiException(HttpStatus.CONFLICT, "GUIDE_STATE_CONFLICT",
                "This transition is not allowed from the current status.");
    }

    private static ApiException slugTaken() {
        return new ApiException(HttpStatus.CONFLICT, "SLUG_TAKEN", "Slug is already in use.");
    }

    private static ApiException invalid(List<FieldError> errs) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errs);
    }

    private static LocalDate todayUtc() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static LocalDateTime nowTs() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String iso(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDateTime ldt) {
            return ISO_MILLIS.format(ldt);
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ISO_MILLIS.format(ts.toLocalDateTime());
        }
        throw new IllegalArgumentException("unexpected datetime value: " + v);
    }

    private static LocalDate toLocalDate(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof LocalDate d) {
            return d;
        }
        if (v instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        try {
            return LocalDate.parse(String.valueOf(v));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static BigDecimal decimal(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal b) {
            return b;
        }
        return new BigDecimal(v.toString());
    }

    private static boolean toBool(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        return v instanceof Number n && n.intValue() != 0;
    }

    private static boolean isNullAt(JsonNode body, String field) {
        JsonNode v = body.get(field);
        return v != null && v.isNull();
    }

    private static JsonNode parseJson(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof JsonNode j) {
            return j;
        }
        String s = String.valueOf(v);
        if (s.isBlank()) {
            return null;
        }
        try {
            return OM.readTree(s);
        } catch (RuntimeException e) {
            return null;
        }
    }
}

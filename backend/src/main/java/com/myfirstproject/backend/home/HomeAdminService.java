package com.myfirstproject.backend.home;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * R2 admin 推荐位（S2.3 整组替换）：数组序即 sortOrder（1 起）；提交集外 active 置 0；
 * 同 target 复用原行（uq_target upsert）→ 天然幂等。目标校验双 published（S2.1 同口径），
 * 定位到下标 fieldErrors（code=TARGET_NOT_FOUND/TARGET_NOT_PUBLISHED）。成功后主动 evict（S2.5）。
 */
@Service
public class HomeAdminService {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final int MAX_SLOTS = 6;

    private final JdbcTemplate jdbc;
    private final HomeService home;

    public HomeAdminService(JdbcTemplate jdbc, HomeService home) {
        this.jdbc = jdbc;
        this.home = home;
    }

    public Map<String, Object> currentGroup() {
        return groupOf(jdbc.queryForList(
                "SELECT targetType, targetId, sortOrder FROM recommend_slots"
                        + " WHERE active = 1 ORDER BY sortOrder ASC"));
    }

    @Transactional
    public Map<String, Object> replace(String rawBody) {
        JsonNode root = parseObject(rawBody);
        for (String name : root.propertyNames()) {
            if (!"items".equals(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        JsonNode items = root.path("items");
        if (!items.isArray()) {
            throw validationFailed("items", "items must be an array.");
        }
        if (items.size() > MAX_SLOTS) {
            throw validationFailed("items", "At most " + MAX_SLOTS + " recommendation slots are allowed.");
        }
        List<Map<String, Object>> validated = new ArrayList<>();
        List<ApiException.FieldError> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int i = 0;
        for (JsonNode item : items) {
            String index = "items[" + i + "]";
            if (!item.isObject()) {
                errors.add(new ApiException.FieldError(index, "Each slot must be an object."));
                i++;
                continue;
            }
            for (String name : item.propertyNames()) {
                if (!name.equals("targetType") && !name.equals("targetId")) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                            "Field '" + index + "." + name + "' is not accepted.",
                            List.of(new ApiException.FieldError(index + "." + name, "This field is not accepted.")));
                }
            }
            String type = text(item.path("targetType"));
            String targetId = text(item.path("targetId"));
            if (!"guide".equals(type) && !"card".equals(type)) {
                errors.add(new ApiException.FieldError(index + ".targetType",
                        "Must be 'guide' or 'card'."));
                i++;
                continue;
            }
            if (targetId == null || !seen.add(type + "|" + targetId)) {
                errors.add(new ApiException.FieldError("items",
                        targetId == null ? "targetId is required." : "Duplicate target in items."));
                i++;
                continue;
            }
            String lookupError = inspectTarget(type, targetId);
            if (lookupError != null) {
                errors.add(lookupError.equals("TARGET_NOT_FOUND")
                        ? new ApiException.FieldError(index + ".targetId", "Target not found.", "TARGET_NOT_FOUND")
                        : new ApiException.FieldError(index + ".targetId",
                                "Target is not published.", "TARGET_NOT_PUBLISHED"));
                i++;
                continue;
            }
            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("targetType", type);
            slot.put("targetId", targetId);
            validated.add(slot);
            i++;
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Some recommendation slots are not valid.", errors);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("UPDATE recommend_slots SET active = 0, updatedAt = ? WHERE active = 1", now);
        int sortOrder = 1;
        for (Map<String, Object> slot : validated) {
            String type = (String) slot.get("targetType");
            String targetId = (String) slot.get("targetId");
            int updated = jdbc.update("UPDATE recommend_slots SET active = 1, sortOrder = ?, updatedAt = ?"
                            + " WHERE targetType = ? AND targetId = ?", sortOrder, now, type, targetId);
            if (updated == 0) {
                jdbc.update("INSERT INTO recommend_slots (id, targetType, targetId, sortOrder, active,"
                                + " createdAt, updatedAt) VALUES (?, ?, ?, ?, 1, ?, ?)",
                        Uuid7.next().toString(), type, targetId, sortOrder, now, now);
            }
            slot.put("sortOrder", sortOrder);
            sortOrder++;
        }
        home.evictEditorPicks(); // S2.5：主动失效，前台即时可见
        return groupOf(validated);
    }

    /** null=可入槽（双 published）；否则 TARGET_NOT_FOUND / TARGET_NOT_PUBLISHED。 */
    private String inspectTarget(String type, String targetId) {
        if ("guide".equals(type)) {
            boolean exists = !jdbc.queryForList(
                    "SELECT 1 FROM attraction_guides WHERE id = ?", targetId).isEmpty();
            if (!exists) {
                return "TARGET_NOT_FOUND";
            }
            boolean published = !jdbc.queryForList(
                    "SELECT 1 FROM attraction_guides g JOIN attractions a ON a.id = g.attractionId"
                            + " WHERE g.id = ? AND g.status = 'published' AND a.status = 'published'",
                    targetId).isEmpty();
            return published ? null : "TARGET_NOT_PUBLISHED";
        }
        boolean exists = !jdbc.queryForList("SELECT 1 FROM scene_cards WHERE id = ?", targetId).isEmpty();
        if (!exists) {
            return "TARGET_NOT_FOUND";
        }
        boolean published = !jdbc.queryForList(
                "SELECT 1 FROM scene_cards WHERE id = ? AND status = 'published'", targetId).isEmpty();
        return published ? null : "TARGET_NOT_PUBLISHED";
    }

    private Map<String, Object> groupOf(List<Map<String, Object>> rows) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("targetType", row.get("targetType"));
            item.put("targetId", row.get("targetId"));
            item.put("sortOrder", row.get("sortOrder"));
            items.add(item);
        }
        return Map.of("items", items);
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : null;
    }

    private static JsonNode parseObject(String raw) {
        JsonNode body;
        try {
            body = OM.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (body == null || !body.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        return body;
    }

    private static ApiException validationFailed(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                message, List.of(new ApiException.FieldError(field, message)));
    }
}

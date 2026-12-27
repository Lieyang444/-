package com.myfirstproject.backend.spotengagement;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * connect-spots-to-backend S8：景点收藏与评论的唯一逻辑层（纯 JDBC，与 {@code guides/GuidesService} 同形）。
 * 判定序：429/413 在控制器先于一切 → UNKNOWN/MALFORMED → 景点存在性门 → 字段校验 → 作者门 → 软删三态。
 * 门先于校验，避免 draft 景点的存在性从 400 的字段差里漏出来（add-article-engagement D2 判例）。
 */
@Service
public class AttractionEngagementService {

    private static final int MAX_CONTENT_CODEPOINTS = 2000;
    private static final String UUID_SHAPE = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public AttractionEngagementService(JdbcTemplate jdbc, NotificationService notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** 三态同形 404：不存在 / draft / offline 不可分辨（与 guides R2 S2.2 同口径）。 */
    public String requireAttraction(String slug) {
        if (slug == null || !slug.matches("^[a-z0-9]+(-[a-z0-9]+)*$")) {
            throw attractionNotFound();
        }
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM attractions WHERE slug = ? AND status = 'published'", String.class, slug);
        if (ids.isEmpty()) throw attractionNotFound();
        return ids.get(0);
    }

    public Map<String, Object> engagement(String slug, String userIdOrNull) {
        String attractionId = requireAttraction(slug);
        boolean favorited = userIdOrNull != null && jdbc.queryForObject(
                "SELECT COUNT(*) FROM attraction_favorites WHERE userId = ? AND attractionId = ?",
                Integer.class, userIdOrNull, attractionId) > 0;
        long comments = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attraction_comments WHERE attractionId = ? AND deletedAt IS NULL",
                Long.class, attractionId);
        long favorites = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attraction_favorites WHERE attractionId = ?",
                Long.class, attractionId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("favorited", favorited);
        out.put("commentCount", comments);
        out.put("favoriteCount", favorites);
        return out;
    }

    /** 首次 201（alreadyFavorited=false），重复 200（alreadyFavorited=true）；复合 PK 守住"只有一行"。 */
    public Map<String, Object> favorite(String slug, String userId) {
        String attractionId = requireAttraction(slug);
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attraction_favorites WHERE userId = ? AND attractionId = ?",
                Integer.class, userId, attractionId);
        if (exists != null && exists > 0) {
            return Map.of("alreadyFavorited", true);
        }
        try {
            jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)",
                    userId, attractionId, Instant.now());
        } catch (DuplicateKeyException e) {
            return Map.of("alreadyFavorited", true); // 并发首次撞 PK：表里仍恒一行
        }
        notifications.emitMany(relatedPostAuthors(attractionId), userId,
                "ATTRACTION_FAVORITE", "attraction", attractionId);
        return Map.of("alreadyFavorited", false);
    }

    /** 撤回幂等：删不到行也算成功。 */
    public void unfavorite(String slug, String userId) {
        String attractionId = requireAttraction(slug);
        jdbc.update("DELETE FROM attraction_favorites WHERE userId = ? AND attractionId = ?", userId, attractionId);
    }

    public Map<String, Object> createComment(String slug, String userId, JsonNode body) {
        String attractionId = requireAttraction(slug);
        List<FieldError> errors = new ArrayList<>();
        String content = requireContent(body, errors);
        String parentId = optionalParent(body, attractionId, errors);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errors);
        }
        String id = Uuid7.next();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO attraction_comments"
                        + " (id, attractionId, userId, parentCommentId, content, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, attractionId, userId, parentId, content, now, now);
        if (parentId != null) {
            String parentAuthor = jdbc.queryForObject(
                    "SELECT userId FROM attraction_comments WHERE id = ?", String.class, parentId);
            notifications.emit(parentAuthor, userId, "ATTRACTION_COMMENT", "attraction", attractionId);
        } else {
            notifications.emitMany(relatedPostAuthors(attractionId), userId,
                    "ATTRACTION_COMMENT", "attraction", attractionId);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("postId", attractionId); // 与 lib/engagement.ts 的 CommentDto 同形（design D5）
        out.put("parentCommentId", parentId);
        out.put("content", content);
        out.put("authorId", userId);
        out.put("createdAt", ISO_MILLIS.format(now.atZone(ZoneOffset.UTC)));
        out.put("updatedAt", ISO_MILLIS.format(now.atZone(ZoneOffset.UTC)));
        return out;
    }

    public Map<String, Object> listTopLevel(String slug, String pageRaw, String sizeRaw) {
        String attractionId = requireAttraction(slug);
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        String where = " WHERE attractionId = ? AND parentCommentId IS NULL AND deletedAt IS NULL";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM attraction_comments" + where,
                Long.class, attractionId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, attractionId, parentCommentId, content, userId, createdAt, updatedAt"
                        + " FROM attraction_comments" + where
                        + " ORDER BY createdAt ASC, id ASC LIMIT ? OFFSET ?",
                attractionId, window.size(), window.offset());
        return page(rows, total, window);
    }

    /**
     * 回复面先钉父评论存在且归属于本景点（S8.3：跨景点/不存在/非法形状 → 404 COMMENT_NOT_FOUND）；
     * 不重走父体软删门：父体删了它的回复仍由此唯一入口可读（articles R4 同判）。
     */
    public Map<String, Object> listReplies(String slug, String parentId, String pageRaw, String sizeRaw) {
        String attractionId = requireAttraction(slug);
        List<String> owners = parentId != null && parentId.matches(UUID_SHAPE)
                ? jdbc.queryForList("SELECT attractionId FROM attraction_comments WHERE id = ?",
                        String.class, parentId)
                : List.of();
        if (owners.isEmpty() || !attractionId.equals(owners.get(0))) {
            throw commentNotFound();
        }
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        String where = " WHERE attractionId = ? AND parentCommentId = ? AND deletedAt IS NULL";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM attraction_comments" + where,
                Long.class, attractionId, parentId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, attractionId, parentCommentId, content, userId, createdAt, updatedAt"
                        + " FROM attraction_comments" + where
                        + " ORDER BY createdAt ASC, id ASC LIMIT ? OFFSET ?",
                attractionId, parentId, window.size(), window.offset());
        return page(rows, total, window);
    }

    public void softDelete(String userId, String id) {
        if (id == null || !id.matches(UUID_SHAPE)) {
            throw commentNotFound();
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT userId, deletedAt FROM attraction_comments WHERE id = ?", id);
        if (rows.isEmpty() || rows.get(0).get("deletedAt") != null) {
            throw commentNotFound();
        }
        if (!userId.equals(rows.get(0).get("userId"))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only delete your own comments.");
        }
        jdbc.update("UPDATE attraction_comments SET deletedAt = ? WHERE id = ?", Instant.now(), id);
    }

    /** 景点无作者归属：通知收件人取关联公开帖的作者（去重、≤20，无关联则空）。 */
    private List<String> relatedPostAuthors(String attractionId) {
        return jdbc.queryForList("SELECT DISTINCT p.userId FROM attraction_posts ap"
                        + " JOIN posts p ON p.id = ap.postId"
                        + " WHERE ap.attractionId = ? AND p.status <> 'offline' LIMIT 20",
                String.class, attractionId);
    }

    private Map<String, Object> page(List<Map<String, Object>> rows, long total, Paging.Window window) {
        List<Object> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", r.get("id"));
            item.put("postId", r.get("attractionId"));
            item.put("parentCommentId", r.get("parentCommentId"));
            item.put("content", r.get("content"));
            item.put("authorId", r.get("userId"));
            item.put("createdAt", iso((LocalDateTime) r.get("createdAt")));
            item.put("updatedAt", iso((LocalDateTime) r.get("updatedAt")));
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", items);
        out.put("total", total);
        out.put("page", window.page());
        out.put("size", window.size());
        return out;
    }

    private static String iso(LocalDateTime v) {
        return v == null ? null : ISO_MILLIS.format(v.atZone(ZoneOffset.UTC));
    }

    private static String requireContent(JsonNode body, List<FieldError> errors) {
        JsonNode node = body.path("content");
        if (node.isMissingNode() || node.isNull() || !node.isString()) {
            errors.add(new FieldError("content", "This field is required."));
            return null;
        }
        String value = node.asString().trim();
        if (value.isEmpty()) {
            errors.add(new FieldError("content", "This field cannot be empty."));
            return null;
        }
        if (value.codePointCount(0, value.length()) > MAX_CONTENT_CODEPOINTS) {
            errors.add(new FieldError("content", "Must be at most " + MAX_CONTENT_CODEPOINTS + " characters."));
            return null;
        }
        return value;
    }

    /** 不存在 / 已软删 / 跨景点三种非法同码同字段（不借 404 泄露"它属于别处"）。 */
    private String optionalParent(JsonNode body, String attractionId, List<FieldError> errors) {
        JsonNode node = body.path("parentCommentId");
        if (node.isMissingNode() || node.isNull()) return null;
        if (!node.isString() || !node.asString().matches(UUID_SHAPE)
                || jdbc.queryForObject("SELECT COUNT(*) FROM attraction_comments"
                        + " WHERE id = ? AND attractionId = ? AND deletedAt IS NULL",
                        Integer.class, node.asString(), attractionId) == 0) {
            errors.add(new FieldError("parentCommentId", "No such comment in this attraction."));
            return null;
        }
        return node.asString();
    }

    private static ApiException attractionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ATTRACTION_NOT_FOUND", "Attraction not found.");
    }

    private static ApiException commentNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comment not found.");
    }
}

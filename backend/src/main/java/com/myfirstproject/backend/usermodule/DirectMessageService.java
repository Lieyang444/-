package com.myfirstproject.backend.usermodule;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.BodyFields;
import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * specs/users R3：双人唯一会话与文字私信。userA < userB 恒由规范化给出，UNIQUE 兜并发；
 * 所有归属判定只认 AuthContext.sub，他人/未知/非法形状同形 404 CONVERSATION_NOT_FOUND。
 */
@Service
public class DirectMessageService {

    private static final String UUID_SHAPE = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";
    private static final Set<String> CREATE_FIELDS = Set.of("recipientId");
    private static final Set<String> MESSAGE_FIELDS = Set.of("body");
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int MAX_BODY_CODEPOINTS = 2000;
    private static final int MAX_PREVIEW_CODEPOINTS = 200;
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final JdbcTemplate jdbc;

    public DirectMessageService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 返回是否新建（true=201 / false=200）与会话视图。 */
    @Transactional
    public Map<String, Object> createOrGet(String selfId, String raw) {
        JsonNode body = BodyFields.parse(raw, CREATE_FIELDS);
        JsonNode node = body.get("recipientId");
        if (node == null || !node.isTextual() || !node.asString().matches(UUID_SHAPE)) {
            throw invalid("recipientId", "Recipient id must be a lowercase UUID.", null);
        }
        String recipient = node.asString();
        if (recipient.equals(selfId)) {
            throw invalid("recipientId", "Cannot start a conversation with yourself.", null);
        }
        Integer known = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, recipient);
        if (known == null || known == 0) {
            throw invalid("recipientId", "Unknown user.", "USER_UNKNOWN");
        }
        String a = selfId.compareTo(recipient) < 0 ? selfId : recipient;
        String b = a.equals(selfId) ? recipient : selfId;
        List<String> existing = jdbc.queryForList(
                "SELECT id FROM dm_conversations WHERE userA = ? AND userB = ?", String.class, a, b);
        if (!existing.isEmpty()) {
            return Map.of("created", false, "view", conversationView(existing.get(0), selfId));
        }
        String id = Uuid7.next();
        jdbc.update("INSERT INTO dm_conversations (id, userA, userB, createdAt) VALUES (?, ?, ?, ?)",
                id, a, b, LocalDateTime.now());
        return Map.of("created", true, "view", conversationView(id, selfId));
    }

    public Map<String, Object> list(String selfId, String pageRaw, String sizeRaw) {
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        String where = " WHERE (c.userA = ? OR c.userB = ?)";
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM dm_conversations c" + where,
                Long.class, selfId, selfId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT c.id, c.userA, c.userB, u.nickname AS peerNickname, u.avatarUrl AS peerAvatarUrl,"
                        + " c.lastMessagePreview, c.lastMessageAt,"
                        + " (SELECT COUNT(*) FROM dm_messages m WHERE m.conversationId = c.id"
                        + "  AND m.senderId <> ? AND m.readAt IS NULL) AS unreadCount"
                        + " FROM dm_conversations c"
                        + " JOIN users u ON u.id = CASE WHEN c.userA = ? THEN c.userB ELSE c.userA END"
                        + where + " ORDER BY c.lastMessageAt DESC, c.id DESC LIMIT ? OFFSET ?",
                selfId, selfId, selfId, selfId, window.size(), window.offset());
        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String peer = selfId.equals(row.get("userA")) ? (String) row.get("userB") : (String) row.get("userA");
            items.add(conversationItem(row, peer));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", items);
        out.put("total", total == null ? 0L : total);
        out.put("page", window.page());
        out.put("size", window.size());
        return out;
    }

    public Map<String, Object> history(String selfId, String conversationId, String pageRaw, String sizeRaw) {
        requireMember(conversationId, selfId);
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        Long total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dm_messages WHERE conversationId = ?", Long.class, conversationId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, conversationId, senderId, body, readAt, createdAt FROM dm_messages"
                        + " WHERE conversationId = ? ORDER BY createdAt ASC, id ASC LIMIT ? OFFSET ?",
                conversationId, window.size(), window.offset());
        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            items.add(messageItem(row));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", items);
        out.put("total", total == null ? 0L : total);
        out.put("page", window.page());
        out.put("size", window.size());
        return out;
    }

    @Transactional
    public Map<String, Object> send(String selfId, String conversationId, String raw) {
        if (raw == null || raw.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                    "Request body exceeds 64KB.");
        }
        JsonNode node = BodyFields.parse(raw, MESSAGE_FIELDS).get("body");
        requireMember(conversationId, selfId);
        if (node == null || !node.isTextual()) {
            throw invalid("body", "Body must be a string.", null);
        }
        String body = node.asString().trim();
        int cp = body.codePointCount(0, body.length());
        if (cp < 1 || cp > MAX_BODY_CODEPOINTS) {
            throw invalid("body", "Body must be 1-2000 characters.", null);
        }
        String id = Uuid7.next();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO dm_messages (id, conversationId, senderId, body, createdAt)"
                        + " VALUES (?, ?, ?, ?, ?)", id, conversationId, selfId, body, now);
        String preview = body.substring(0, body.offsetByCodePoints(0, Math.min(cp, MAX_PREVIEW_CODEPOINTS)));
        jdbc.update("UPDATE dm_conversations SET lastMessagePreview = ?, lastMessageAt = ? WHERE id = ?",
                preview, now, conversationId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("conversationId", conversationId);
        out.put("senderId", selfId);
        out.put("body", body);
        out.put("readAt", null);
        out.put("createdAt", iso(now));
        return out;
    }

    public void markRead(String selfId, String conversationId) {
        requireMember(conversationId, selfId);
        jdbc.update("UPDATE dm_messages SET readAt = ? WHERE conversationId = ? AND senderId <> ? AND readAt IS NULL",
                LocalDateTime.now(), conversationId, selfId);
    }

    private void requireMember(String conversationId, String selfId) {
        if (conversationId == null || !conversationId.matches(UUID_SHAPE)
                || jdbc.queryForObject("SELECT COUNT(*) FROM dm_conversations"
                        + " WHERE id = ? AND (userA = ? OR userB = ?)",
                        Integer.class, conversationId, selfId, selfId) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation not found.");
        }
    }

    private Map<String, Object> conversationView(String id, String selfId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT c.id, c.userA, c.userB, u.nickname AS peerNickname, u.avatarUrl AS peerAvatarUrl,"
                        + " c.lastMessagePreview, c.lastMessageAt,"
                        + " (SELECT COUNT(*) FROM dm_messages m WHERE m.conversationId = c.id"
                        + "  AND m.senderId <> ? AND m.readAt IS NULL) AS unreadCount"
                        + " FROM dm_conversations c"
                        + " JOIN users u ON u.id = CASE WHEN c.userA = ? THEN c.userB ELSE c.userA END"
                        + " WHERE c.id = ?", selfId, selfId, id);
        String peer = selfId.equals(rows.get(0).get("userA"))
                ? (String) rows.get(0).get("userB") : (String) rows.get(0).get("userA");
        return conversationItem(rows.get(0), peer);
    }

    private static Map<String, Object> conversationItem(Map<String, Object> row, String peer) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("peerId", peer);
        out.put("peerNickname", row.get("peerNickname"));
        out.put("peerAvatarUrl", row.get("peerAvatarUrl"));
        out.put("lastMessagePreview", row.get("lastMessagePreview"));
        out.put("lastMessageAt", iso(row.get("lastMessageAt")));
        out.put("unreadCount", ((Number) row.get("unreadCount")).longValue());
        return out;
    }

    private static Map<String, Object> messageItem(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.get("id"));
        out.put("conversationId", row.get("conversationId"));
        out.put("senderId", row.get("senderId"));
        out.put("body", row.get("body"));
        out.put("readAt", iso(row.get("readAt")));
        out.put("createdAt", iso(row.get("createdAt")));
        return out;
    }

    private static String iso(Object v) {
        return v instanceof LocalDateTime ldt ? ISO_MILLIS.format(ldt) : null;
    }

    private static ApiException invalid(String field, String message, String code) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                List.of(code == null ? new FieldError(field, message)
                        : new FieldError(field, message, code)));
    }
}

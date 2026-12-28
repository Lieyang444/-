package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.CursorService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * R8 会话历史 + R6 反馈（qa spec S8.1/S8.2/S8.4/S6.1/S6.3）。私有性：userId 一律进 SQL/游标
 * 绑定，他人资源与不存在同码（S8.1 防探测）；分页=cursor 20/页（多取 1 判 hasMore）。
 * citations 原 JSON 直返（§4 A-三方对照的 API 半边：SSE 帧==此处==DB 字符串，零改写）。
 */
@Service
public class ChatHistoryService {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final int PAGE = 20;
    private static final List<String> UNSOLVED_REASONS =
            List.of("WRONG_INFO", "HARD_TO_UNDERSTAND", "NOT_RESOLVED"); // V7 枚举列
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final JdbcTemplate jdbc;
    private final CursorService cursors;

    public ChatHistoryService(JdbcTemplate jdbc, CursorService cursors) {
        this.jdbc = jdbc;
        this.cursors = cursors;
    }

    // ---- S8.1 会话列表（updatedAt DESC, id DESC） ----

    public Map<String, Object> listSessions(String userId, String cursor) {
        CursorService.CursorPoint after =
                cursor == null ? null : cursors.parse(userId, "s", cursor);
        StringBuilder sql = new StringBuilder(
                "SELECT id, title, createdAt, updatedAt FROM chat_sessions WHERE userId = ?");
        List<Object> args = new ArrayList<>();
        args.add(userId);
        if (after != null) {
            sql.append(" AND (updatedAt < ? OR (updatedAt = ? AND id < ?))");
            args.add(after.sortKey());
            args.add(after.sortKey());
            args.add(after.id());
        }
        sql.append(" ORDER BY updatedAt DESC, id DESC LIMIT ").append(PAGE + 1);
        List<Map<String, Object>> rows = jdbc.query(sql.toString(), (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getString(1));
            m.put("title", rs.getString(2));
            m.put("createdAt", rs.getObject(3, LocalDateTime.class).format(ISO));
            m.put("updatedAt", rs.getObject(4, LocalDateTime.class).format(ISO));
            return m;
        }, args.toArray());
        return paged(userId, "s", rows, m -> (String) m.get("id"));
    }

    // ---- S8.2 消息列表（createdAt DESC=新→旧, id DESC） ----

    public Map<String, Object> listMessages(String userId, String sessionId, String cursor) {
        requireSession(userId, sessionId);
        CursorService.CursorPoint after =
                cursor == null ? null : cursors.parse(userId, "m", cursor);
        StringBuilder sql = new StringBuilder("SELECT cm.id, cm.role, cm.content, cm.citations, cm.truncated,"
                + " cm.moderated, cm.imageId, cm.solvedStatus, cm.unsolvedReason, cm.createdAt"
                + " FROM chat_messages cm WHERE cm.sessionId = ?");
        List<Object> args = new ArrayList<>();
        args.add(sessionId);
        if (after != null) {
            sql.append(" AND (cm.createdAt < ? OR (cm.createdAt = ? AND cm.id < ?))");
            args.add(after.sortKey());
            args.add(after.sortKey());
            args.add(after.id());
        }
        sql.append(" ORDER BY cm.createdAt DESC, cm.id DESC LIMIT ").append(PAGE + 1);
        List<Map<String, Object>> rows = jdbc.query(sql.toString(), (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getString(1));
            m.put("role", rs.getString(2));
            m.put("content", rs.getString(3));
            String citations = rs.getString(4);
            m.put("citations", citations == null ? null : OM.readTree(citations)); // 原 JSON 直返
            m.put("truncated", rs.getBoolean(5));
            m.put("moderated", rs.getBoolean(6));
            m.put("imageId", rs.getString(7));
            m.put("solvedStatus", rs.getString(8));
            m.put("unsolvedReason", rs.getString(9));
            m.put("createdAt", rs.getObject(10, LocalDateTime.class).format(ISO));
            return m;
        }, args.toArray());
        return paged(userId, "m", rows, m -> (String) m.get("id"));
    }

    /** 多取 1 判 hasMore：截到 PAGE，游标指向截断后末行。 */
    private Map<String, Object> paged(String userId, String stream, List<Map<String, Object>> fetched,
            java.util.function.Function<Map<String, Object>, String> idOf) {
        boolean hasMore = fetched.size() > PAGE;
        List<Map<String, Object>> items = hasMore ? fetched.subList(0, PAGE) : fetched;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("nextCursor", null);
        if (hasMore) {
            Map<String, Object> last = items.get(items.size() - 1);
            out.put("nextCursor", cursors.create(userId, stream, sortKeyOf(last), idOf.apply(last)));
        }
        return out;
    }

    private static LocalDateTime sortKeyOf(Map<String, Object> row) {
        String key = row.containsKey("updatedAt") ? "updatedAt" : "createdAt";
        return LocalDateTime.parse((String) row.get(key), ISO);
    }

    // ---- S8.4 改名 ----

    public Map<String, Object> rename(String userId, String sessionId, String rawBody) {
        JsonNode body = parseObject(rawBody, List.of("title"));
        JsonNode title = body.path("title");
        String t = title.isString() ? title.asString() : "";
        if (!title.isString() || t.codePointCount(0, t.length()) < 1
                || t.codePointCount(0, t.length()) > 80) { // S8.4：1–80 码点
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Field 'title' must be a string of 1 to 80 characters.",
                    List.of(new ApiException.FieldError("title", "Must be 1 to 80 characters.")));
        }
        requireSession(userId, sessionId);
        jdbc.update("UPDATE chat_sessions SET title = ? WHERE id = ?", t, sessionId); // 改名不动 updatedAt
        Map<String, Object> row = jdbc.queryForMap("SELECT title, updatedAt FROM chat_sessions WHERE id = ?", sessionId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", sessionId);
        out.put("title", row.get("title"));
        out.put("updatedAt", ((LocalDateTime) row.get("updatedAt")).format(ISO));
        return out;
    }

    // ---- S2.7 会话删除（upgrade-ai-chat-window 3.1）----

    /**
     * 硬删（design D4）：单事务两条 DELETE，**先子后父**——§3.1 外键恒 RESTRICT、删除走应用层，
     * 加软删位要给全部读面加谓词，本面唯一诉求是清干净。归属判定复用 requireSession：
     * 非本人与不存在同形 404（S2.5 防探测），重复删第二次自然落 404 而非 500。
     * chat_images / ai_query_log 零级联：前者归 R5 S5.2 TTL 清扫（变孤儿行后整行删除），
     * 后者是观测事实，与业务生命周期解耦。
     */
    @Transactional
    public void delete(String userId, String sessionId) {
        requireSession(userId, sessionId);
        jdbc.update("DELETE FROM chat_messages WHERE sessionId = ?", sessionId);
        jdbc.update("DELETE FROM chat_sessions WHERE id = ?", sessionId);
    }

    // ---- S6.1/S6.3 一次性反馈 ----

    public void feedback(String userId, String messageId, String rawBody) {
        JsonNode body = parseObject(rawBody, List.of("solved", "unsolvedReason"));
        JsonNode solved = body.path("solved");
        boolean hasReason = body.has("unsolvedReason") && !body.get("unsolvedReason").isNull();
        String reason = hasReason ? body.get("unsolvedReason").asString() : null;
        String bad = "Fields 'solved' (boolean) and 'unsolvedReason' (enum) must follow the contract.";
        if (!solved.isBoolean()) {
            throw validation("solved", "Must be a boolean.");
        }
        if (solved.asBoolean()) {
            if (hasReason) {
                throw validation("unsolvedReason", "Only applies when solved is false."); // S6.1 互斥
            }
        } else if (!hasReason || !UNSOLVED_REASONS.contains(reason)) {
            throw validation("unsolvedReason", "Must be one of " + String.join(", ", UNSOLVED_REASONS) + ".");
        }
        // 归属+角色：非本人/非 assistant/不存在 → 同一 404 形态（DB CHECK 的 API 面）
        List<Map<String, Object>> hit = jdbc.query(
                "SELECT cm.role, cs.userId FROM chat_messages cm JOIN chat_sessions cs ON cs.id = cm.sessionId"
                        + " WHERE cm.id = ?",
                (rs, i) -> Map.of("role", String.valueOf(rs.getString(1)), "userId", String.valueOf(rs.getString(2))),
                messageId);
        if (hit.isEmpty() || !hit.get(0).get("userId").equals(userId)
                || !"assistant".equals(hit.get(0).get("role"))) {
            throw new ApiException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND", "Message not found.");
        }
        // S6.3 一次性：NULL 守卫的原子写，0 行=已判过（并发双发也只有一个 204）
        int updated = jdbc.update("UPDATE chat_messages SET solvedStatus = ?, unsolvedReason = ?"
                        + " WHERE id = ? AND solvedStatus IS NULL",
                solved.asBoolean() ? "solved" : "unsolved", solved.asBoolean() ? null : reason, messageId);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "FEEDBACK_LOCKED",
                    "Feedback for this answer has already been recorded.");
        }
    }

    // ---- 内部 ----

    private void requireSession(String userId, String sessionId) {
        List<String> owners = jdbc.query("SELECT userId FROM chat_sessions WHERE id = ?",
                (rs, i) -> rs.getString(1), sessionId);
        if (owners.isEmpty() || !owners.get(0).equals(userId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session not found.");
        }
    }

    /** MALFORMED + UNKNOWN_FIELD（S8.3）手解判例同 AskService.validateAndPrepare。 */
    private static JsonNode parseObject(String rawBody, List<String> allowed) {
        JsonNode body;
        try {
            body = OM.readTree(rawBody);
        } catch (RuntimeException e) {
            body = null;
        }
        if (body == null || !body.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST",
                    "Request body is missing or not readable.");
        }
        for (String name : (Iterable<String>) body.propertyNames()::iterator) {
            if (!allowed.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return body;
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Field '" + field + "' is invalid.", List.of(new ApiException.FieldError(field, message)));
    }
}

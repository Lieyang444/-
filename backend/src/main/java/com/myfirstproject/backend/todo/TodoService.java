package com.myfirstproject.backend.todo;

import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.BodyFields;
import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.common.Uuid7;

/**
 * todo 五面的业务裁决单源（spec §2 全部规则在这里落地；控制器只做限流与 64KB 闸门）。
 * 判定顺序链（D10，spec §2 B3）自上而下：429 → 413 → MALFORMED → INVALID_TODO_ID →
 * 404 → IMMUTABLE → UNKNOWN → VALIDATION(全量收集) → 409(+data.current) → NO_UPDATES。
 */
@Service
public class TodoService {

    static final int MAX_TITLE_CP = 200;
    static final int MAX_NOTES_CP = 2000;
    static final int QUOTA_PER_USER = 5000;

    /** 小写闭集（D3 修订）：大写混排按"形状不符"归 400，与 PostAccessGate 的宽形状刻意不同。 */
    private static final Pattern UUID_SHAPE = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** 固定 ISO 8601 UTC 毫秒格式（R6）：不跟 JVM 默认时区/区域走。 */
    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);

    private static final Set<String> IMMUTABLE_KEYS = Set.of("id", "createdAt", "userId");
    private static final Set<String> PATCH_KEYS = Set.of("title", "notes", "done", "version");
    private static final Set<String> STATUSES = Set.of("all", "active", "done");

    private static final String NOT_FOUND_MSG = "Todo not found.";

    private final JdbcTemplate jdbc;
    private final CursorService cursors;

    public TodoService(JdbcTemplate jdbc, CursorService cursors) {
        this.jdbc = jdbc;
        this.cursors = cursors;
    }

    // ===== 公共面 =====

    public TodoView create(String userId, String raw) {
        JsonNode body = BodyFields.parse(raw, Set.of("title", "notes"));
        List<ApiException.FieldError> errors = new ArrayList<>();
        String title = null;
        String notes = null;
        boolean notesPresent = body.has("notes");
        if (!body.has("title") || !body.path("title").isString()) {
            errors.add(new ApiException.FieldError("title", "title is required and must be a string."));
        } else {
            title = sanitize(body.path("title").asString());
            if (!withinLimit(title, MAX_TITLE_CP)) {
                errors.add(new ApiException.FieldError("title", "title must be 1-" + MAX_TITLE_CP + " characters after trimming."));
            }
        }
        if (notesPresent && !body.path("notes").isNull()) {
            if (!body.path("notes").isString()) {
                errors.add(new ApiException.FieldError("notes", "notes must be a string or null."));
            } else {
                notes = sanitize(body.path("notes").asString());
                if (!withinLimit(notes, MAX_NOTES_CP)) {
                    errors.add(new ApiException.FieldError("notes", "notes must not exceed " + MAX_NOTES_CP + " characters."));
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed.", errors);
        }
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM todo WHERE userId = ?", Long.class, userId);
        if (count != null && count >= QUOTA_PER_USER) {
            throw new ApiException(HttpStatus.CONFLICT, "QUOTA_EXCEEDED",
                    "Todo quota of " + QUOTA_PER_USER + " items per user exceeded.");
        }
        LocalDateTime now = nowUtc();
        String id = Uuid7.next();
        jdbc.update("INSERT INTO todo (id, userId, title, notes, done, version, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, 0, 0, ?, ?)",
                id, userId, title, notes, now, now);
        String stamp = FMT.format(now);
        return new TodoView(id, title, notes, false, 0L, stamp, stamp);
    }

    public TodoListPage list(String userId, String status, String limitRaw, String cursor) {
        String st = status == null ? "all" : status;
        if (!STATUSES.contains(st)) {
            throw validation("status", "status must be one of all|active|done.");
        }
        int limit = 20;
        if (limitRaw != null && !limitRaw.isEmpty()) {
            try {
                limit = Integer.parseInt(limitRaw);
            } catch (NumberFormatException e) {
                throw validation("limit", "limit must be an integer between 1 and 100.");
            }
            if (limit < 1 || limit > 100) {
                throw validation("limit", "limit must be an integer between 1 and 100.");
            }
        }
        StringBuilder sql = new StringBuilder(
                "SELECT id, title, notes, done, version, createdAt, updatedAt FROM todo WHERE userId = ?");
        List<Object> args = new ArrayList<>();
        args.add(userId);
        if ("active".equals(st)) {
            sql.append(" AND done = 0");
        } else if ("done".equals(st)) {
            sql.append(" AND done = 1");
        }
        if (cursor != null && !cursor.isEmpty()) {
            CursorService.CursorPoint p = cursors.parse(userId, "todo", cursor);
            sql.append(" AND (createdAt < ? OR (createdAt = ? AND id < ?))");
            args.add(p.sortKey());
            args.add(p.sortKey());
            args.add(p.id());
        }
        sql.append(" ORDER BY createdAt DESC, id DESC LIMIT ").append(limit + 1); // limit 已裁 1..100，内联无注入面
        List<Row> rows = jdbc.query(sql.toString(), ROW_MAPPER, args.toArray());
        String nextCursor = null;
        if (rows.size() > limit) {
            Row last = rows.get(limit - 1);
            rows = rows.subList(0, limit);
            nextCursor = cursors.create(userId, "todo", last.createdAt(), last.view().id());
        }
        return new TodoListPage(rows.stream().map(Row::view).toList(), nextCursor);
    }

    public TodoView get(String userId, String id) {
        return fetchOwned(userId, id).view();
    }

    public void delete(String userId, String id) {
        requireShape(id);
        if (jdbc.update("DELETE FROM todo WHERE id = ? AND userId = ?", id, userId) == 0) {
            throw notFound();
        }
    }

    // ===== 工具（尾部续：patch 见下） =====

    /** 剔除 \u0000-\u001F 中除 \n、\t 外的控制字符，再 strip 首尾空白（spec 存储与转义条款）。 */
    static String sanitize(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        int i = 0;
        while (i < raw.length()) {
            int cp = raw.codePointAt(i);
            if (cp >= 0x20 || cp == '\n' || cp == '\t') {
                sb.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return sb.toString().strip();
    }

    /** 长度按 Unicode 码点计（R5：200 个 emoji = 400 UTF-16 单位必须放行）。 */
    private static boolean withinLimit(String s, int max) {
        int cp = s.codePointCount(0, s.length());
        return cp >= 1 && cp <= max;
    }

    private static LocalDateTime nowUtc() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static void requireShape(String id) {
        if (!UUID_SHAPE.matcher(id).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TODO_ID",
                    "Todo id must be a lowercase UUID.");
        }
    }

    /** 404 三面对此逐字节同构：文案常量、不回显 id、不带 data。 */
    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TODO_NOT_FOUND", NOT_FOUND_MSG);
    }

    private static ApiException validation(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed.",
                List.of(new ApiException.FieldError(field, message)));
    }

    private static final class Row {
        private final TodoView view;
        private final LocalDateTime createdAt;

        private Row(TodoView view, LocalDateTime createdAt) {
            this.view = view;
            this.createdAt = createdAt;
        }

        private TodoView view() {
            return view;
        }

        private LocalDateTime createdAt() {
            return createdAt;
        }
    }

    private static final RowMapper<Row> ROW_MAPPER = (ResultSet rs, int n) -> {
        LocalDateTime createdAt = rs.getObject("createdAt", LocalDateTime.class);
        return new Row(new TodoView(rs.getString("id"), rs.getString("title"), rs.getString("notes"),
                rs.getBoolean("done"), rs.getLong("version"), FMT.format(createdAt),
                FMT.format(rs.getObject("updatedAt", LocalDateTime.class))), createdAt);
    };

    private Row fetchOwned(String userId, String id) {
        requireShape(id); // 形状闸单点：GET/PATCH/DELETE 三面的 INVALID_TODO_ID 永远同一次判定
        List<Row> rows = jdbc.query("SELECT id, title, notes, done, version, createdAt, updatedAt"
                + " FROM todo WHERE id = ? AND userId = ?", ROW_MAPPER, id, userId);
        if (rows.isEmpty()) {
            throw notFound();
        }
        return rows.get(0);
    }

    // ===== PATCH：判定顺序链的唯一落点（D10） =====

    public TodoView patch(String userId, String id, String raw) {
        JsonNode body = BodyFields.parseObject(raw);                 // ③ MALFORMED
        requireShape(id);                                            // ④ INVALID_TODO_ID
        Row row = fetchOwned(userId, id);                            // ⑤ 404（他人有无都不透出差别）
        for (String name : body.propertyNames()) {                   // ⑥ IMMUTABLE 赢 UNKNOWN
            if (IMMUTABLE_KEYS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "IMMUTABLE_FIELD",
                        "Field '" + name + "' cannot be modified.",
                        List.of(new ApiException.FieldError(name, "This field is immutable.")));
            }
        }
        for (String name : body.propertyNames()) {                   // ⑦ UNKNOWN
            if (!PATCH_KEYS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        boolean hasTitle = body.has("title");
        boolean hasNotes = body.has("notes");
        boolean hasDone = body.has("done");
        boolean hasUpdatable = hasTitle || hasNotes || hasDone;
        List<ApiException.FieldError> errors = new ArrayList<>();    // ⑧ 全量收集（title→notes→done→version）
        String newTitle = null;
        String newNotes = null;
        boolean notesCleared = false;
        boolean newDone = false;
        if (hasTitle) {
            if (!body.path("title").isString()) {
                errors.add(new ApiException.FieldError("title", "title must be a string."));
            } else {
                newTitle = sanitize(body.path("title").asString());
                if (!withinLimit(newTitle, MAX_TITLE_CP)) {
                    errors.add(new ApiException.FieldError("title",
                            "title must be 1-" + MAX_TITLE_CP + " characters after trimming."));
                }
            }
        }
        if (hasNotes) {
            if (body.path("notes").isNull()) {
                notesCleared = true;
            } else if (!body.path("notes").isString()) {
                errors.add(new ApiException.FieldError("notes", "notes must be a string or null."));
            } else {
                newNotes = sanitize(body.path("notes").asString());
                if (newNotes.codePointCount(0, newNotes.length()) > MAX_NOTES_CP) {
                    errors.add(new ApiException.FieldError("notes",
                            "notes must not exceed " + MAX_NOTES_CP + " characters."));
                }
            }
        }
        if (hasDone) {
            if (!body.path("done").isBoolean()) {
                errors.add(new ApiException.FieldError("done", "done must be a boolean."));
            } else {
                newDone = body.path("done").asBoolean();
            }
        }
        Long version = null;
        if (body.has("version")) {
            JsonNode v = body.path("version");
            if (!v.isIntegralNumber() || v.asLong() < 0) {
                errors.add(new ApiException.FieldError("version", "version must be a non-negative integer."));
            } else {
                version = v.asLong();
            }
        } else if (hasUpdatable) {
            errors.add(new ApiException.FieldError("version", "version is required for updates."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Request validation failed.", errors);
        }
        TodoView current = row.view();
        if (version != null && version != current.version()) {      // ⑨ 409 + data.current（不论大小）
            throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT",
                    "Version conflict: submit the latest version of the todo.").withData(
                    java.util.Map.of("current", current));
        }
        if (!hasUpdatable) {                                         // ⑩ NO_UPDATES 垫底
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_UPDATES",
                    "No updatable field (title/notes/done) in the request body.");
        }
        String titleOut = hasTitle ? newTitle : current.title();
        String notesOut = !hasNotes ? current.notes() : (notesCleared ? null : newNotes);
        boolean doneOut = hasDone ? newDone : current.done();
        if (Objects.equals(titleOut, current.title()) && Objects.equals(notesOut, current.notes())
                && doneOut == current.done()) {                     // 幂等无操作：200 且 version/updatedAt 冻结
            return current;
        }
        LocalDateTime now = nowUtc();
        int affected = jdbc.update("UPDATE todo SET title = ?, notes = ?, done = ?, version = version + 1,"
                        + " updatedAt = ? WHERE id = ? AND userId = ? AND version = ?",
                titleOut, notesOut, doneOut, now, id, userId, current.version());
        if (affected == 0) {                                         // 并发抢写：重读裁决 404 或 409(最新快照)
            List<Row> fresh;
            try {
                fresh = List.of(fetchOwned(userId, id));
            } catch (ApiException e) {
                throw e; // 已被删 → 404 TODO_NOT_FOUND
            }
            throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT",
                    "Version conflict: submit the latest version of the todo.").withData(
                    java.util.Map.of("current", fresh.get(0).view()));
        }
        return new TodoView(id, titleOut, notesOut, doneOut, current.version() + 1,
                current.createdAt(), FMT.format(now));
    }
}

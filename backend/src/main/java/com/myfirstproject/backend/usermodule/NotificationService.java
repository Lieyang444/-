package com.myfirstproject.backend.usermodule;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.common.Uuid7;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * specs/users R2：互动通知的唯一落点与读面。emit 捕获一切异常仅记日志，
 * 使九个参与面写钩子零新增失败模式；收件人归属由调用方按确定性规则裁定。
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final String UUID_SHAPE = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";

    private final JdbcTemplate jdbc;

    public NotificationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 单收件人投递；自己给自己不通知，失败只记日志。 */
    public void emit(String recipientId, String actorId, String type, String targetType, String targetId) {
        if (recipientId == null || recipientId.isBlank() || recipientId.equals(actorId)) {
            return;
        }
        try {
            jdbc.update("INSERT INTO notifications (id, recipientId, actorId, type, targetType, targetId, createdAt)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    Uuid7.next(), recipientId, actorId, type, targetType, targetId, LocalDateTime.now());
        } catch (Exception e) {
            log.warn("notification emit failed type={} recipient={} exceptionType={}",
                    type, recipientId, e.getClass().getSimpleName());
        }
    }

    /** 多收件人去重投递（景点关联帖作者场景）。 */
    public void emitMany(List<String> recipients, String actorId, String type, String targetType, String targetId) {
        if (recipients == null) {
            return;
        }
        for (String recipient : recipients.stream().distinct().limit(20).toList()) {
            emit(recipient, actorId, type, targetType, targetId);
        }
    }

    public Map<String, Object> list(String userId, String pageRaw, String sizeRaw, String unreadOnlyRaw) {
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        boolean unreadOnly = parseUnreadOnly(unreadOnlyRaw);
        String extra = unreadOnly ? " AND n.readAt IS NULL" : "";
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM notifications n WHERE n.recipientId = ?" + extra,
                Long.class, userId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT n.id, n.type, n.actorId, u.nickname AS actorNickname, u.avatarUrl AS actorAvatarUrl,"
                        + " n.targetType, n.targetId, n.readAt, n.createdAt FROM notifications n"
                        + " JOIN users u ON u.id = n.actorId WHERE n.recipientId = ?" + extra
                        + " ORDER BY n.createdAt DESC, n.id DESC LIMIT ? OFFSET ?",
                userId, window.size(), window.offset());
        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("type", row.get("type"));
            item.put("actorId", row.get("actorId"));
            item.put("actorNickname", row.get("actorNickname"));
            item.put("actorAvatarUrl", row.get("actorAvatarUrl"));
            item.put("targetType", row.get("targetType"));
            item.put("targetId", row.get("targetId"));
            item.put("read", row.get("readAt") != null);
            item.put("createdAt", isoMillis(row.get("createdAt")));
            items.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", items);
        out.put("total", total == null ? 0L : total);
        out.put("page", window.page());
        out.put("size", window.size());
        return out;
    }

    public Map<String, Object> unreadCount(String userId) {
        return Map.of("unreadCount", jdbc.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipientId = ? AND readAt IS NULL",
                Long.class, userId));
    }

    /** 幂等：本人已读也 204；他人/不存在/非法形状同形 404 NOTIFICATION_NOT_FOUND。 */
    public void markRead(String userId, String id) {
        if (id == null || !id.matches(UUID_SHAPE)
                || jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE id = ? AND recipientId = ?",
                        Integer.class, id, userId) == 0) {
            throw notFound();
        }
        jdbc.update("UPDATE notifications SET readAt = ? WHERE id = ? AND recipientId = ? AND readAt IS NULL",
                LocalDateTime.now(), id, userId);
    }

    public void markAllRead(String userId) {
        jdbc.update("UPDATE notifications SET readAt = ? WHERE recipientId = ? AND readAt IS NULL",
                LocalDateTime.now(), userId);
    }

    private static boolean parseUnreadOnly(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        if ("true".equals(raw)) {
            return true;
        }
        if ("false".equals(raw)) {
            return false;
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                List.of(new FieldError("unreadOnly", "Must be true or false.")));
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", "Notification not found.");
    }

    private static String isoMillis(Object v) {
        if (v instanceof java.time.LocalDateTime ldt) {
            return ldt.atZone(java.time.ZoneOffset.UTC)
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"));
        }
        return null;
    }
}

package com.myfirstproject.backend.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * R9 状态闸门：数据库现读最新 status（不缓存签发时刻快照），按四态映射 200/423/401/403。
 * deleted 复用调用方既有的 401 code 与消息，保持防探测字节同形（S9.3）；
 * locked/email_unverified 分别映射 423 ACCOUNT_LOCKED / 403 EMAIL_UNVERIFIED。
 */
@Service
public class AuthStatusGate {

    public static final String INVALID_CREDENTIALS_MSG = "Email or password is incorrect.";
    public static final String AUTH_REQUIRED_MSG = "Authentication is required.";
    public static final String TOKEN_INVALID_MSG = "Session is no longer valid. Please sign in again.";

    /** 供过滤器与 @RestControllerAdvice 两条出口共用的裁决结果。 */
    public record Rejection(HttpStatus status, String code, String message) {}

    /**
     * R9 + R13 一次读到的凭据裁决输入：状态与凭据代次同源于同一条 SQL，
     * 避免受保护请求上"状态查一次、代次再查一次"多出一次 DB 往返（delta S13.4）。
     * passwordChangedAt 为 null 表示该账户从未改密——只有一个凭据代次，代次闸门不加严。
     */
    public record Gate(UserStatus status, Instant passwordChangedAt) {}

    private final JdbcTemplate jdbc;

    public AuthStatusGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 账户不存在与已注销同形为 DELETED（401 防探测）。DB 故障向上抛，fail-closed。 */
    public UserStatus statusOf(String userId) {
        return gateOf(userId).status();
    }

    /**
     * R9 状态 + R13 凭据代次，同一条 SQL 取回（受保护请求每次现读，不缓存签发时刻快照）。
     * 行缺席同形为 DELETED 且代次为 null——DELETED 已决定要 401，代次不再参与裁决。
     */
    public Gate gateOf(String userId) {
        record Row(String status, Instant passwordChangedAt) {}
        List<Row> rows = jdbc.query("SELECT status, passwordChangedAt FROM users WHERE id = ?", (rs, i) -> {
            Timestamp changedAt = rs.getTimestamp("passwordChangedAt");
            return new Row(rs.getString("status"), changedAt == null ? null : changedAt.toInstant());
        }, userId);
        if (rows.isEmpty()) return new Gate(UserStatus.DELETED, null);
        Row row = rows.get(0);
        return new Gate(UserStatus.fromDb(row.status()), row.passwordChangedAt());
    }

    public static Rejection rejectionFor(UserStatus status, String deletedCode, String deletedMessage) {
        return switch (status) {
            case ACTIVE -> null;
            case LOCKED -> new Rejection(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                    "This account is temporarily locked.");
            case EMAIL_UNVERIFIED -> new Rejection(HttpStatus.FORBIDDEN, "EMAIL_UNVERIFIED",
                    "Please verify your email before continuing.");
            case DELETED -> new Rejection(HttpStatus.UNAUTHORIZED, deletedCode, deletedMessage);
        };
    }

    public void assertActive(String userId, String deletedCode, String deletedMessage) {
        Rejection r = rejectionFor(statusOf(userId), deletedCode, deletedMessage);
        if (r != null) {
            throw new ApiException(r.status(), r.code(), r.message());
        }
    }
}

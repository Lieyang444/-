package com.myfirstproject.backend.auth;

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

    private final JdbcTemplate jdbc;

    public AuthStatusGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 账户不存在与已注销同形为 DELETED（401 防探测）。DB 故障向上抛，fail-closed。 */
    public UserStatus statusOf(String userId) {
        List<String> rows = jdbc.query("SELECT status FROM users WHERE id = ?",
                (rs, i) -> rs.getString("status"), userId);
        if (rows.isEmpty()) return UserStatus.DELETED;
        return UserStatus.fromDb(rows.get(0));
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

package com.myfirstproject.backend.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.OptionalLong;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * register/login 业务核（account spec R1/R2）。判定顺序（spec §2 全局）：
 * 限流 429 → MALFORMED → UNKNOWN_FIELD → 业务校验 → 认证类——前两层在 Controller（无 email 无从谈起限流键），
 * 本类承接业务校验之后的部分；login 的 email 键限流必须在凭据校验之前（S2.5：429 不泄露"密码其实对了"）。
 * 响应封套不含 passwordHash/jti/familyId（R7）；返回体里的 token 是契约要求，仅此出口。
 */
@Service
public class AuthService {

    /** 签发结果：user 对外三字段 + 双 token。createdAt 由调用方格式化。 */
    public record IssuedSession(String id, String email, Instant createdAt,
                                String accessToken, String refreshToken) {}

    private record UserRow(String id, String email, String passwordHash, Instant createdAt) {}

    private static final String PASSWORD_FIELD = "password";

    private final JdbcTemplate jdbc;
    private final PasswordHasher hasher;
    private final JwtService jwt;
    private final SlidingWindowRateLimiter loginFailLimiter;

    public AuthService(JdbcTemplate jdbc, PasswordHasher hasher, JwtService jwt,
                       @Qualifier("loginFailLimiter") SlidingWindowRateLimiter loginFailLimiter) {
        this.jdbc = jdbc;
        this.hasher = hasher;
        this.jwt = jwt;
        this.loginFailLimiter = loginFailLimiter;
    }

    /** R1：email 规范化 → 校验 → Argon2id → 查重（并发撞 UNIQUE 由 DuplicateKey 兜底同封套）→ 开新族即登即登录（S1.1）。 */
    public IssuedSession register(String rawEmail, String rawPassword) {
        String email = validateEmail(rawEmail);
        validatePassword(rawPassword);
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        if (exists != null && exists > 0) {
            throw emailTaken();
        }
        String id = Uuid7.next();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String hash = hasher.hash(rawPassword);
        try {
            jdbc.update("INSERT INTO users (id, email, passwordHash, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                    id, email, hash, Timestamp.from(now), Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw emailTaken(); // 并发双注册：唯一索引裁决，S1.2 同封套
        }
        return issueSession(new UserRow(id, email, null, now));
    }

    /**
     * R2：规范化 → 爆破限流 → 密码格式 → 凭据 → 双路径同封套 401（S2.2）→ 成功清零计数并开新族（S2.4/S2.6）。
     * 限流只排在 email 规范化之后（键需要先算出来），其余一律在密码校验之前——S2.4"该 email 所有登录尝试一律 429"。
     */
    public IssuedSession login(String rawEmail, String rawPassword) {
        String email = validateEmail(rawEmail);
        OptionalLong limited = loginFailLimiter.checkLimit(email);
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
        validatePassword(rawPassword);
        List<UserRow> rows = jdbc.query("SELECT id, email, passwordHash, createdAt FROM users WHERE email = ?",
                (rs, i) -> new UserRow(rs.getString("id"), rs.getString("email"),
                        rs.getString("passwordHash"), rs.getTimestamp("createdAt").toInstant()),
                email);
        if (rows.isEmpty()) {
            hasher.dummyVerify(rawPassword); // S2.2：未知 email 也烧一次 Argon2，抹平枚举时间差
            loginFailLimiter.record(email);
            throw invalidCredentials();
        }
        UserRow user = rows.get(0);
        if (!hasher.verify(rawPassword, user.passwordHash())) {
            loginFailLimiter.record(email);
            throw invalidCredentials();
        }
        loginFailLimiter.reset(email); // S2.4：一次成功登录清零失败计数
        return issueSession(user);
    }

    /** 一次登录 = 一个新 refresh 族（S2.6 多设备并行；族吊销在 R3/R4 语义里）。 */
    private IssuedSession issueSession(UserRow user) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String familyId = Uuid7.next();
        String jti = Uuid7.next();
        Instant expiresAt = now.plusSeconds(JwtService.REFRESH_TTL_SECONDS);
        jdbc.update("INSERT INTO refresh_tokens (id, userId, jti, familyId, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?, ?)",
                Uuid7.next(), user.id(), jti, familyId, Timestamp.from(expiresAt), Timestamp.from(now));
        return new IssuedSession(user.id(), user.email(), user.createdAt(),
                jwt.issueAccessToken(user.id()),
                jwt.issueRefreshToken(user.id(), jti, familyId));
    }

    private String validateEmail(String rawEmail) {
        if (rawEmail == null) {
            throw fieldInvalid("email", "Email is required.");
        }
        String email = EmailNormalizer.normalize(rawEmail);
        if (!EmailNormalizer.isValid(email)) {
            throw fieldInvalid("email", "Email format is invalid.");
        }
        return email;
    }

    /** S1.4：8–72 个 Unicode 码点（按码点计，代理对不算两个）；不强制复杂度（NIST 800-63B）。 */
    private void validatePassword(String rawPassword) {
        if (rawPassword == null) {
            throw fieldInvalid(PASSWORD_FIELD, "Password is required.");
        }
        int codePoints = rawPassword.codePointCount(0, rawPassword.length());
        if (codePoints < 8 || codePoints > 72) {
            throw fieldInvalid(PASSWORD_FIELD, "Password must be 8 to 72 characters.");
        }
    }

    private ApiException fieldInvalid(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Some fields need attention.", List.of(new ApiException.FieldError(field, message)));
    }

    private ApiException emailTaken() {
        return new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN", "This email is already registered.",
                List.of(new ApiException.FieldError("email", "Email already in use.")));
    }

    /** S2.2：唯一出口——email 不存在与密码错误共用这一份封套，字节一致（无 fieldErrors、无额外头）。 */
    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect.");
    }
}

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

    /** refresh 轮换响应：只有双 token（S3.1——不重复回 user，BFF 只换 Cookie）。 */
    public record Tokens(String accessToken, String refreshToken) {}

    private record UserRow(String id, String email, String passwordHash, Instant createdAt, UserStatus status) {}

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
        return issueSession(new UserRow(id, email, null, now, UserStatus.ACTIVE));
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
        List<UserRow> rows = jdbc.query("SELECT id, email, passwordHash, createdAt, status FROM users WHERE email = ?",
                (rs, i) -> new UserRow(rs.getString("id"), rs.getString("email"),
                        rs.getString("passwordHash"), rs.getTimestamp("createdAt").toInstant(),
                        UserStatus.fromDb(rs.getString("status"))),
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
        // R9 S9.5：凭据校验通过后才裁决状态，错密码恒 401 INVALID_CREDENTIALS（防账户状态枚举）
        AuthStatusGate.Rejection rejected = AuthStatusGate.rejectionFor(user.status(),
                "INVALID_CREDENTIALS", AuthStatusGate.INVALID_CREDENTIALS_MSG);
        if (rejected != null) {
            throw new ApiException(rejected.status(), rejected.code(), rejected.message());
        }
        loginFailLimiter.reset(email); // S2.4：一次成功登录清零失败计数
        return issueSession(user);
    }

    /**
     * R3 一次性轮换（S3.1/S3.2/S3.5）：UPDATE ... WHERE revokedAt IS NULL 的 affected-rows 就是
     * 原子裁决点——同 jti 并发双发恰一个抢到（A3"成功数==1"）；抢不到的先整族吊销再 401 REFRESH_REUSED
     * （宁可误伤要求重登，S3.5 裁决原文）。jti 签名有效但库里不存在（伪造/清理过的旧 token）同样走 REUSED，
     * 不给"这枚签名是不是真的"任何反馈面。
     * 已知灰带：双发场景下若败者吊销先于胜者 INSERT 提交，胜者新行可幸存——语义仍是"该族至多一枚活票"，
     * 攻击者拿不到活票；反向（胜者票被败者吊销）按 S3.5"宁可误伤"接受。
     * 逐语句 autocommit 而非 @Transactional：败者路径"吊销+抛 401"若共事务，抛出即回滚吊销（反向失效）；
     * 胜者路径最坏"claim 提交而 INSERT 失败"= 该族全灭强制重登——fail-closed 方向可接受。
     */
    public Tokens rotateRefresh(String sub, String jti, String familyId) {
        int claimed = jdbc.update(
                "UPDATE refresh_tokens SET revokedAt = NOW(3) WHERE jti = ? AND revokedAt IS NULL", jti);
        if (claimed == 0) {
            jdbc.update("UPDATE refresh_tokens SET revokedAt = NOW(3) WHERE familyId = ? AND revokedAt IS NULL",
                    familyId);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_REUSED",
                    "This session has been signed out. Please sign in again.");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String newJti = Uuid7.next();
        jdbc.update("INSERT INTO refresh_tokens (id, userId, jti, familyId, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?, ?)",
                Uuid7.next(), sub, newJti, familyId,
                Timestamp.from(now.plusSeconds(JwtService.REFRESH_TTL_SECONDS)), Timestamp.from(now));
        return new Tokens(jwt.issueAccessToken(sub), jwt.issueRefreshToken(sub, newJti, familyId));
    }

    /** R4 登出：该用户全部族一次吊销（S4.1 全端下线）；调用方保证无有效凭据时不进这里（S4.2 no-op）。 */
    public void logoutAllFor(String userId) {
        jdbc.update("UPDATE refresh_tokens SET revokedAt = NOW(3) WHERE userId = ? AND revokedAt IS NULL", userId);
    }

    /** R5 me：{id,email,createdAt} 平铺（S5.1）。sub 必有点查得到（FK 保证），查不到按 AUTH_REQUIRED 防御性收敛。 */
    public record PublicUser(String id, String email, Instant createdAt) {}

    public PublicUser me(String userId) {
        record MeRow(String id, String email, Instant createdAt, UserStatus status) {}
        List<MeRow> rows = jdbc.query("SELECT id, email, createdAt, status FROM users WHERE id = ?",
                (rs, i) -> new MeRow(rs.getString("id"), rs.getString("email"),
                        rs.getTimestamp("createdAt").toInstant(), UserStatus.fromDb(rs.getString("status"))),
                userId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        }
        MeRow row = rows.get(0);
        AuthStatusGate.Rejection rejected = AuthStatusGate.rejectionFor(row.status(),
                "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        if (rejected != null) {
            throw new ApiException(rejected.status(), rejected.code(), rejected.message());
        }
        return new PublicUser(row.id(), row.email(), row.createdAt());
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

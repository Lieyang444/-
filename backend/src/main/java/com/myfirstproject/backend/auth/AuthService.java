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
import org.springframework.beans.factory.annotation.Value;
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

    /**
     * 签发结果：user 对外三字段 + 双 token。createdAt 由调用方格式化。
     * 两个 token 可为 null = "注册成功但没有会话"（R12 S12.7 待验证分支），调用方据此省略响应键。
     */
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
    private final SlidingWindowRateLimiter loginIpFailLimiter;
    private final SlidingWindowRateLimiter loginAttemptsLimiter;
    private final EmailVerificationService emailVerification;
    private final boolean emailVerificationRequired;

    public AuthService(JdbcTemplate jdbc, PasswordHasher hasher, JwtService jwt,
                       @Qualifier("loginFailLimiter") SlidingWindowRateLimiter loginFailLimiter,
                       @Qualifier("loginIpFailLimiter") SlidingWindowRateLimiter loginIpFailLimiter,
                       @Qualifier("loginAttemptsLimiter") SlidingWindowRateLimiter loginAttemptsLimiter,
                       EmailVerificationService emailVerification,
                       @Value("${app.email-verification.required:false}") boolean emailVerificationRequired) {
        this.jdbc = jdbc;
        this.hasher = hasher;
        this.jwt = jwt;
        this.loginFailLimiter = loginFailLimiter;
        this.loginIpFailLimiter = loginIpFailLimiter;
        this.loginAttemptsLimiter = loginAttemptsLimiter;
        this.emailVerification = emailVerification;
        this.emailVerificationRequired = emailVerificationRequired;
    }

    /**
     * R1：email 规范化 → 校验 → Argon2id → 查重（并发撞 UNIQUE 由 DuplicateKey 兜底同封套）→ 开新族即登即登录（S1.1）。
     * {@code app.email-verification.required=true} 时走 R12 S12.7 分支：状态落 {@code email_unverified}、
     * <b>不签 token</b>（待验证账户按 R9 也用不了，签了只是多一枚会被闸门拒的凭据）、自动发一次链接。
     * 默认 false：与 S1.1 逐字节一致，既有注册测试零修改（S12.6）。
     */
    public IssuedSession register(String rawEmail, String rawPassword) {
        String email = validateEmail(rawEmail);
        validatePassword(rawPassword);
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        if (exists != null && exists > 0) {
            throw emailTaken();   // S12.7：待验证不是"可以假装注册成功"的理由——重复邮箱恒 409，不做存在性 oracle
        }
        String id = Uuid7.next();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String hash = hasher.hash(rawPassword);
        String status = emailVerificationRequired ? UserStatus.EMAIL_UNVERIFIED.dbValue() : UserStatus.ACTIVE.dbValue();
        try {
            jdbc.update("INSERT INTO users (id, email, passwordHash, status, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?)",
                    id, email, hash, status, Timestamp.from(now), Timestamp.from(now));
        } catch (DuplicateKeyException e) {
            throw emailTaken(); // 并发双注册：唯一索引裁决，S1.2 同封套
        }
        if (!emailVerificationRequired) {
            return issueSession(new UserRow(id, email, null, now, UserStatus.ACTIVE));
        }
        try {
            emailVerification.issue(id);
        } catch (RuntimeException e) {
            // 补偿：发信失败不能留下"已注册但永远验证不了"的死行——没有会话就连 send 都调不动，
            // 只能删掉让人重试注册。发信通道（默认日志通道）本身不抛，这条只在 SMTP 故障时生效。
            jdbc.update("DELETE FROM users WHERE id = ?", id);
            throw e;
        }
        return new IssuedSession(id, email, now, null, null);
    }

    /**
     * R2 + R5（H-4）：三面预算 → 密码格式 → 凭据 → 双路径同封套 401（S2.2）→ 成功清零 email 计数并开新族（S2.4/S2.6）。
     * 判定序 = 全局尝试桶（计全部）→ 连接地址失败桶（只计失败）→ email 失败桶（语义不变）→ Argon2。
     * 前两道先于 email 规范化与密码散列：超限尝试连 Argon2 都烧不到（S5.3），
     * 同出口对多邮箱喷洒在 email 桶各未触顶时就被地址桶截断（S5.1）。
     */
    public IssuedSession login(String rawEmail, String rawPassword, String clientIp) {
        String ipKey = "ip:" + clientIp;
        OptionalLong globalLimited = loginAttemptsLimiter.tryAcquire("login:attempts");
        if (globalLimited.isPresent()) {
            throw new RateLimitedException(globalLimited.getAsLong());
        }
        OptionalLong ipLimited = loginIpFailLimiter.checkLimit(ipKey);
        if (ipLimited.isPresent()) {
            throw new RateLimitedException(ipLimited.getAsLong());
        }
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
            loginIpFailLimiter.record(ipKey);   // R5：地址桶只计失败
            throw invalidCredentials();
        }
        UserRow user = rows.get(0);
        if (!hasher.verify(rawPassword, user.passwordHash())) {
            loginFailLimiter.record(email);
            loginIpFailLimiter.record(ipKey);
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

    /**
     * R11 改密的限流前置（spec R11 判定序第一项）：桶必须在 body 解析之前被问，而桶的键是 email
     * ——与 login 同桶（爆破改密 = 爆破密码），access 只给 sub，故这里用一次 PK 点查换判定序成立。
     * 改密是极低频操作，多这一次点查可接受；紧随其后的 changePassword 本就要点查取 passwordHash。
     */
    public void assertChangeAllowed(String userId) {
        List<String> emails = jdbc.queryForList("SELECT email FROM users WHERE id = ?", String.class, userId);
        if (emails.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        }
        OptionalLong limited = loginFailLimiter.checkLimit(emails.get(0));
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
    }

    /**
     * R11 改密（S11.1–S11.4）。判定序：旧密码 → 新密码字段（S11.3"双错"时给 401 不给 400）。
     * 失败一律计入 login 桶；缺席的 currentPassword 走同一 invalidCredentials 出口并烧一次 dummy Argon2——
     * 不新增错误字段名、不产生"你还没填旧密码"这种可区分信号（tasks 2.4 的与 S2.2 字节一致由此保证）。
     * 成功：换 hash → 复用 logoutAllFor 吊销全部未吊销 refresh（S11.1 全端下线）→ 清失败计数（与登录成功同语义）。
     * 密码明文不进日志/响应/错误 message（R8）：本方法抛出的封套只带字段名，从不带值。
     */
    public void changePassword(String userId, String currentPassword, String newPassword) {
        record Row(String email, String passwordHash) {}
        List<Row> rows = jdbc.query("SELECT email, passwordHash FROM users WHERE id = ?",
                (rs, i) -> new Row(rs.getString("email"), rs.getString("passwordHash")), userId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        }
        Row user = rows.get(0);
        if (currentPassword == null) {
            hasher.dummyVerify("");
            loginFailLimiter.record(user.email());
            throw invalidCredentials();
        }
        if (!hasher.verify(currentPassword, user.passwordHash())) {
            loginFailLimiter.record(user.email());
            throw invalidCredentials();
        }
        validatePassword(newPassword);
        if (newPassword.equals(currentPassword)) {
            throw fieldInvalid(PASSWORD_FIELD, "New password must be different from the current one.");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // R13：passwordChangedAt 与 hash 同一个 now 落地——代次时刻即新凭据生效时刻。
        // 注册路径刻意不写这列（NULL = 从未改密，只有一个凭据代次）：注册当场就签的 access 其 iat
        // 与 createdAt 同秒，写了就是让自己刚返回的 token 立刻失效（design D2）。
        jdbc.update("UPDATE users SET passwordHash = ?, passwordChangedAt = ?, updatedAt = ? WHERE id = ?",
                hasher.hash(newPassword), Timestamp.from(now), Timestamp.from(now), userId);
        logoutAllFor(userId);
        loginFailLimiter.reset(user.email());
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

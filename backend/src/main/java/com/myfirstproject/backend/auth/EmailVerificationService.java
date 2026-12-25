package com.myfirstproject.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.mail.MailSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * R12 验证凭据的签发与消费。三条不可让的语义：
 * <ul>
 *   <li><b>库里只有摘要</b>：token 由 {@link SecureRandom} 给 32 字节，落库的是 SHA-256(hex64)，
 *       明文只出现在 {@link Issued} 里一次并交给发信通道——所以"重发同一枚 token"物理上做不到，
 *       send 的幂等只能以"不再新增凭据、不再触发发信"的可观察形式兑现（R12 S12.2 措辞据此校准）。</li>
 *   <li><b>一次性</b>：消费是 {@code UPDATE ... WHERE consumedAt IS NULL AND expiresAt > NOW(3)} 的
 *       affected-rows 裁决，与 refresh 轮换同一手法——并发双花恰一个成功。</li>
 *   <li><b>三类失败同形</b>：过期 / 已用 / 不存在一律 400 {@code VERIFICATION_INVALID} 同一份文案，
 *       不给这个匿名可达端点留任何凭据探测面。</li>
 * </ul>
 * 逐语句 autocommit（与 {@link AuthService#rotateRefresh} 同一取舍）：consume 的"烧票"与"迁状态"
 * 不同事务，最坏情况是票烧掉而状态未迁——用户按 S12.4 的提示重新申请即可，方向是 fail-closed。
 */
@Service
public class EmailVerificationService {

    /** R12：TTL 30 分钟，唯一出处（邮件正文里的分钟数由它渲染，不重抄）。 */
    public static final Duration TTL = Duration.ofMinutes(30);

    static final String VERIFICATION_INVALID = "VERIFICATION_INVALID";
    static final String VERIFICATION_INVALID_MSG =
            "This verification link is no longer usable. Please request a new one.";

    /** send 的可观察结果：三种都不报错，Controller 一律回 204（客户端无须分辨，也就无探测面）。 */
    public enum SendOutcome { SENT, ALREADY_VERIFIED, VALID_TOKEN_PENDING }

    /** 明文 token 的唯一出口。 */
    public record Issued(String plainText, Instant expiresAt) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 32;
    /** 形态判据与签发口径同源：32 字节的小写 hex。 */
    private static final Pattern TOKEN_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private final JdbcTemplate jdbc;
    private final MailSender mail;
    private final String linkBase;

    public EmailVerificationService(JdbcTemplate jdbc, MailSender mail,
            @Value("${app.email-verification.link-base:http://localhost:3000/verify-email}") String linkBase) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.linkBase = linkBase;
    }

    /**
     * send 的幂等判据（S12.1/S12.2）。"已验证"只看 {@code emailVerifiedAt} 非空——它是这件事的
     * 唯一事实源；{@code status} 可能因锁定等原因不是 active，那与"邮箱是否已验证"无关。
     */
    public SendOutcome requestSend(String userId) {
        record Row(Instant emailVerifiedAt) {}
        List<Row> rows = jdbc.query("SELECT emailVerifiedAt FROM users WHERE id = ?",
                (rs, i) -> new Row(rs.getTimestamp("emailVerifiedAt") == null
                        ? null : rs.getTimestamp("emailVerifiedAt").toInstant()), userId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        }
        if (rows.get(0).emailVerifiedAt() != null) {
            return SendOutcome.ALREADY_VERIFIED;
        }
        Integer pending = jdbc.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE userId = ? AND consumedAt IS NULL AND expiresAt > NOW(3)",
                Integer.class, userId);
        if (pending != null && pending > 0) {
            return SendOutcome.VALID_TOKEN_PENDING;
        }
        issue(userId);
        return SendOutcome.SENT;
    }

    /**
     * 签一枚新凭据并发信。先发信后落行的顺序是有意的：落行先发信失败会把用户锁死 30 分钟
     * （有效凭据存在 → 重发是 no-op，可他又没收到链接）；反过来最坏是"链接指向一枚还不存在的票"，
     * 用户按 S12.4 提示重新申请就能拿到真票。发信异常向上抛（5xx），不吞。
     */
    public Issued issue(String userId) {
        List<String> emails = jdbc.queryForList("SELECT email FROM users WHERE id = ?", String.class, userId);
        if (emails.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
        }
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String plainText = HexFormat.of().formatHex(bytes);

        mail.send(MailSender.VerificationMail.forVerification(
                emails.get(0), linkBase + "?token=" + plainText, TTL));

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant expiresAt = now.plus(TTL);
        jdbc.update("INSERT INTO email_verifications (id, userId, tokenHash, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?)",
                Uuid7.next(), userId, sha256Hex(plainText), Timestamp.from(expiresAt), Timestamp.from(now));
        return new Issued(plainText, expiresAt);
    }

    /**
     * 消费凭据：迁 {@code email_unverified→active} 并写 {@code emailVerifiedAt}，返回该票归属的 userId。
     * CASE 只把 email_unverified 抬到 active——R9 S9.7 只承认这一条迁移，locked 不得被一次验证解锁；
     * 其余状态（active 补记、deleted 终态）只补 emailVerifiedAt，不动 status。
     */
    public String consume(String plainText) {
        if (plainText == null || !TOKEN_HEX.matcher(plainText).matches()) {
            throw invalidVerification(); // 形态不对也走同一封套：连"这像不像一枚票"都不回答
        }
        String tokenHash = sha256Hex(plainText);
        int claimed = jdbc.update("UPDATE email_verifications SET consumedAt = NOW(3) "
                + "WHERE tokenHash = ? AND consumedAt IS NULL AND expiresAt > NOW(3)", tokenHash);
        if (claimed == 0) {
            throw invalidVerification();
        }
        String userId = jdbc.queryForList(
                "SELECT userId FROM email_verifications WHERE tokenHash = ?", String.class, tokenHash).get(0);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.update("UPDATE users SET status = CASE WHEN status = 'email_unverified' THEN 'active' ELSE status END, "
                + "emailVerifiedAt = ?, updatedAt = ? WHERE id = ?", Timestamp.from(now), Timestamp.from(now), userId);
        return userId;
    }

    /** 包级可见：让测试能核对"库里那串就是这枚明文的 SHA-256"，而实现本身不对外暴露摘要口径。 */
    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e); // JVM 必备算法，缺失即环境损坏
        }
    }

    private ApiException invalidVerification() {
        return new ApiException(HttpStatus.BAD_REQUEST, VERIFICATION_INVALID, VERIFICATION_INVALID_MSG);
    }
}

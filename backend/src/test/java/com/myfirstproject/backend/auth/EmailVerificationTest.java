package com.myfirstproject.backend.auth;

import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-account-security R12 / tasks 3.3：send / verify 两端点的接口语义（S12.1–S12.6）。
 *
 * <p>测试要拿到"邮件里的那枚 token"，而库里只有摘要——于是只能走 R12 给本地留的唯一出口：
 * 默认发信通道的日志。用 logger <b>名字</b>（不是类字面量）挂 appender，是为了不去放宽
 * {@code LogMailSender} 的可见性；改名会让这里以"未捕获到发信日志"明确红，不会静默漏断言。
 */
class EmailVerificationTest extends AbstractIntegrationTest {

    private static final String SEND = "/api/v1/auth/email-verification/send";
    private static final String VERIFY = "/api/v1/auth/email-verification/verify";
    private static final String MAIL_LOGGER = "com.myfirstproject.backend.mail.LogMailSender";
    private static final Pattern LINK_TOKEN = Pattern.compile("[?&]token=([0-9a-f]{64})");
    private static final String PASSWORD = "correct-horse-9";

    private record Session(String userId, String accessToken, String refreshToken) {}

    private Session register(String email) throws Exception {
        var reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(reg.status()).as("register body=%s", reg.body()).isEqualTo(201);
        return new Session(json(reg.body()).path("user").path("id").asText(),
                json(reg.body()).path("accessToken").asText(),
                json(reg.body()).path("refreshToken").asText());
    }

    /** 调 send（断 204）并回收本次发信日志——token 只可能从这里来。 */
    private List<String> sendAndCaptureMail(String accessToken) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(MAIL_LOGGER);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            var r = sendBody("POST", SEND, "{}", "Authorization", "Bearer " + accessToken);
            assertThat(r.status()).as("send body=%s", r.body()).isEqualTo(204);
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private String sendAndExtractToken(String accessToken) throws Exception {
        List<String> logged = sendAndCaptureMail(accessToken);
        assertThat(logged).as("默认发信通道必须产出日志，否则测试与本地都拿不到链接").isNotEmpty();
        String joined = String.join("\n", logged);
        Matcher m = LINK_TOKEN.matcher(joined);
        assertThat(m.find()).as("日志里应有一次性链接：%s", joined).isTrue();
        return m.group(1);
    }

    private record UserState(String status, String emailVerifiedAt) {}

    private UserState userState(String userId) {
        return jdbc.query("SELECT status, emailVerifiedAt FROM users WHERE id = ?",
                (rs, i) -> new UserState(rs.getString("status"), rs.getString("emailVerifiedAt")), userId).get(0);
    }

    @Test
    @DisplayName("S12.1 已验证账户重复请求发送：204、不新增凭据、不触发发信通道")
    void sendIsNoOpOnceVerified() throws Exception {
        Session s = register("s12-1@x.com");
        jdbc.update("UPDATE users SET emailVerifiedAt = NOW(3) WHERE id = ?", s.userId());

        List<String> logged = sendAndCaptureMail(s.accessToken());

        assertThat(logged).as("已验证后不得再发信").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE userId = ?",
                Integer.class, s.userId())).isZero();
    }

    @Test
    @DisplayName("S12.2 有效期内重复 send：凭据行数不增长、TTL 不被延长、不重发")
    void repeatSendDoesNotStackCredentials() throws Exception {
        Session s = register("s12-2@x.com");

        String first = sendAndExtractToken(s.accessToken());
        record Cred(Instant createdAt, Instant expiresAt) {}
        Cred before = jdbc.query("SELECT createdAt, expiresAt FROM email_verifications WHERE userId = ?",
                (rs, i) -> new Cred(rs.getTimestamp("createdAt").toInstant(),
                        rs.getTimestamp("expiresAt").toInstant()), s.userId()).get(0);

        List<String> secondLog = sendAndCaptureMail(s.accessToken());

        assertThat(secondLog).as("有效期内不得重复触发发送通道").isEmpty();
        List<Cred> rows = jdbc.query("SELECT createdAt, expiresAt FROM email_verifications WHERE userId = ?",
                (rs, i) -> new Cred(rs.getTimestamp("createdAt").toInstant(),
                        rs.getTimestamp("expiresAt").toInstant()), s.userId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).createdAt()).isEqualTo(before.createdAt());
        assertThat(rows.get(0).expiresAt()).isEqualTo(before.expiresAt());

        // 第一枚票仍然可用来完成验证（"复用既有凭据"的可观察形式）
        assertThat(userState(s.userId()).status()).isEqualTo("active");
        var v = sendBody("POST", VERIFY, "{\"token\":\"" + first + "\"}");
        assertThat(v.status()).as("verify body=%s", v.body()).isEqualTo(204);
    }

    @Test
    @DisplayName("S12.3 verify 完成状态迁移并烧票；二次使用落入 S12.4 同形拒绝")
    void verifyMigratesStatusAndBurnsToken() throws Exception {
        Session s = register("s12-3@x.com");
        String token = sendAndExtractToken(s.accessToken());
        jdbc.update("UPDATE users SET status = 'email_unverified' WHERE id = ?", s.userId());
        assertThat(userState(s.userId()).emailVerifiedAt()).isNull();

        var v = sendBody("POST", VERIFY, "{\"token\":\"" + token + "\"}");
        assertThat(v.status()).as("verify body=%s", v.body()).isEqualTo(204);
        assertThat(v.body()).isEmpty();

        UserState after = userState(s.userId());
        assertThat(after.status()).isEqualTo("active");
        assertThat(after.emailVerifiedAt()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE userId = ? AND consumedAt IS NULL",
                Integer.class, s.userId())).isZero();

        // 同一枚票二次使用 → 与"过期/未知"同形的 400
        var again = sendBody("POST", VERIFY, "{\"token\":\"" + token + "\"}");
        assertThat(again.status()).isEqualTo(400);
        assertThat(json(again.body()).path("code").asText()).isEqualTo("VERIFICATION_INVALID");

        // 验证完成后 login 放行并签发新 token 族
        var login = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"s12-3@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).as("login body=%s", login.body()).isEqualTo(200);
        assertThat(json(login.body()).path("accessToken").asText()).isNotBlank();
    }

    @Test
    @DisplayName("S12.4 过期 / 已用 / 不存在 三类 token 同形 400（响应体逐字节一致）")
    void threeInvalidKindsShareOneEnvelope() throws Exception {
        Session s = register("s12-4@x.com");

        String expired = sendAndExtractToken(s.accessToken());
        jdbc.update("UPDATE email_verifications SET expiresAt = DATE_SUB(NOW(3), INTERVAL 1 MINUTE) WHERE userId = ?",
                s.userId());
        String used = sendAndExtractToken(s.accessToken());
        assertThat(sendBody("POST", VERIFY, "{\"token\":\"" + used + "\"}").status()).isEqualTo(204);

        var r1 = sendBody("POST", VERIFY, "{\"token\":\"" + expired + "\"}");
        var r2 = sendBody("POST", VERIFY, "{\"token\":\"" + used + "\"}");
        var r3 = sendBody("POST", VERIFY, "{\"token\":\"" + "d".repeat(64) + "\"}");
        var r4 = sendBody("POST", VERIFY, "{\"token\":\"not-a-token\"}");

        assertThat(r1.status()).isEqualTo(400);
        assertThat(r2.body()).as("已用 vs 过期").isEqualTo(r1.body());
        assertThat(r3.body()).as("未知 vs 过期").isEqualTo(r1.body());
        assertThat(r4.body()).as("形态非法 vs 过期").isEqualTo(r1.body());
        assertThat(json(r1.body()).path("code").asText()).isEqualTo("VERIFICATION_INVALID");
        assertThat(json(r1.body()).path("fieldErrors").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("S12.5 email_unverified 被状态闸门拦住：login/refresh/me/受保护端点一律 403，不签新 token")
    void unverifiedAccountIsGatedWith403() throws Exception {
        Session s = register("s12-5@x.com");
        jdbc.update("UPDATE users SET status = 'email_unverified' WHERE id = ?", s.userId());

        var login = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"s12-5@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).isEqualTo(403);
        assertThat(json(login.body()).path("code").asText()).isEqualTo("EMAIL_UNVERIFIED");
        assertThat(json(login.body()).has("accessToken")).isFalse();

        var refresh = sendBody("POST", "/api/v1/auth/refresh", "{}",
                "Authorization", "Bearer " + s.refreshToken());
        assertThat(refresh.status()).isEqualTo(403);
        assertThat(json(refresh.body()).has("accessToken")).isFalse();

        assertThat(send("GET", "/api/v1/auth/me", "Authorization", "Bearer " + s.accessToken()).status())
                .isEqualTo(403);
        assertThat(send("GET", "/api/v1/users/me/trip-profile", "Authorization", "Bearer " + s.accessToken()).status())
                .isEqualTo(403);
        // 改密也在闸门之后：未验证账户改不了密码（send 是唯一例外，见 sendIsExemptForUnverifiedOnly）
        assertThat(sendBody("POST", "/api/v1/auth/password/change",
                "{\"currentPassword\":\"x\",\"newPassword\":\"y\"}",
                "Authorization", "Bearer " + s.accessToken()).status()).isEqualTo(403);
    }

    /**
     * R12 对 R9 闸门的唯一例外（实现期裁决，已回写 delta S12.5）：send 对 {@code email_unverified} 放行。
     * 理由：未验证账户手上那枚 access 是注册时签的，闸门把它对**所有**端点 403，就连"再要一封验证邮件"
     * 也没法做——提示条上的重发按钮会是一个永远点不动的控件。豁免只这一条、只这一态：
     * send 仍要求有效 access（不是匿名端点，不新增账号存在性探测面），locked/deleted 一律照旧全拦。
     */
    @Test
    @DisplayName("S12.5 例外：email_unverified 可 send（拿回链接），locked 仍 423")
    void sendIsExemptForUnverifiedOnly() throws Exception {
        Session s = register("s12-5b@x.com");
        jdbc.update("UPDATE users SET status = 'email_unverified' WHERE id = ?", s.userId());

        // 闸门本身没被削弱：同一个 token 打 login 仍 403
        var login = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"s12-5b@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).isEqualTo(403);

        var sent = sendBody("POST", SEND, "{}", "Authorization", "Bearer " + s.accessToken());
        assertThat(sent.status()).as("body=%s", sent.body()).isEqualTo(204);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE userId = ? AND consumedAt IS NULL",
                Integer.class, s.userId())).isEqualTo(1);

        // locked 不享豁免：状态裁决不能被一个端点整体让路
        jdbc.update("UPDATE users SET status = 'locked' WHERE id = ?", s.userId());
        var locked = sendBody("POST", SEND, "{}", "Authorization", "Bearer " + s.accessToken());
        assertThat(locked.status()).as("body=%s", locked.body()).isEqualTo(423);
        assertThat(json(locked.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    @DisplayName("S12.6 send 独立桶按用户计；verify 匿名侧另有 IP 桶")
    void sendAndVerifyHaveTheirOwnBuckets() throws Exception {
        Session s = register("s12-6@x.com");
        Session other = register("s12-6b@x.com");

        int triggeredAt = -1;
        for (int i = 1; i <= 30; i++) {
            var r = sendBody("POST", SEND, "{}", "Authorization", "Bearer " + s.accessToken());
            if (r.status() == 429) {
                triggeredAt = i;
                assertThat(json(r.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
                assertThat(Integer.parseInt(r.header("Retry-After"))).isBetween(1, 900);
                break;
            }
            assertThat(r.status()).as("第 %d 次 send".formatted(i)).isEqualTo(204);
        }
        assertThat(triggeredAt).as("send 桶必须在 30 次内触发").isPositive();

        // 键是 userId 而非 IP/全局：同一时刻另一个用户的 send 仍放行
        assertThat(sendBody("POST", SEND, "{}", "Authorization", "Bearer " + other.accessToken()).status())
                .isEqualTo(204);

        // verify 匿名桶（键 = IP）：连打到 429，且不用凭据就能触发，说明它独立于认证写桶
        int verifyTriggeredAt = -1;
        for (int i = 1; i <= 40; i++) {
            var r = sendBody("POST", VERIFY, "{\"token\":\"" + "e".repeat(64) + "\"}");
            if (r.status() == 429) {
                verifyTriggeredAt = i;
                assertThat(json(r.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
                break;
            }
            assertThat(r.status()).as("第 %d 次 verify".formatted(i)).isEqualTo(400);
        }
        assertThat(verifyTriggeredAt).as("verify 桶必须在 40 次内触发").isPositive();
    }
}

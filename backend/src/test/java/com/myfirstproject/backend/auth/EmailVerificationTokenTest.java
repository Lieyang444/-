package com.myfirstproject.backend.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * add-account-security R12 / tasks 3.2：验证凭据的签发与消费（服务层，不经 HTTP）。
 * 三条硬语义：明文凭据只出现在签发返回值里一次、库里只有单向摘要、消费是一次性的；
 * 并且"过期 / 已用 / 根本不存在"必须给出**同一份**拒绝，否则这个端点就成了凭据探测面。
 */
class EmailVerificationTokenTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";

    @Autowired
    EmailVerificationService service;

    /** 注册（默认开关 = active）后按需把状态改成用例要的前置态，与本仓库既有状态机测试同一手法。 */
    private String registerAndStatus(String email, String status) throws Exception {
        var reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(reg.status()).isEqualTo(201);
        String userId = json(reg.body()).path("user").path("id").asText();
        if (!"active".equals(status)) {
            jdbc.update("UPDATE users SET status = ? WHERE id = ?", status, userId);
        }
        return userId;
    }

    @Test
    @DisplayName("签发的 token：32 字节随机、库中只存 SHA-256、TTL 恰 30 分钟")
    void issuedTokenIsOpaqueAndOnlyItsDigestIsStored() throws Exception {
        String userId = registerAndStatus("token-shape@x.com", "email_unverified");
        EmailVerificationService.Issued issued = service.issue(userId);

        assertThat(issued.plainText()).matches("^[0-9a-f]{64}$");
        List<String> stored = jdbc.queryForList(
                "SELECT tokenHash FROM email_verifications WHERE userId = ?", String.class, userId);
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0)).isEqualTo(EmailVerificationService.sha256Hex(issued.plainText()));
        assertThat(stored.get(0)).isNotEqualTo(issued.plainText());

        record Window(Instant createdAt, Instant expiresAt) {}
        Window w = jdbc.query("SELECT createdAt, expiresAt FROM email_verifications WHERE userId = ?",
                (rs, i) -> new Window(rs.getTimestamp("createdAt").toInstant(),
                        rs.getTimestamp("expiresAt").toInstant()), userId).get(0);
        assertThat(Duration.between(w.createdAt(), w.expiresAt())).isEqualTo(EmailVerificationService.TTL);
        assertThat(w.expiresAt()).isAfter(Instant.now().minusSeconds(60));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE consumedAt IS NOT NULL",
                Integer.class)).isZero();
    }

    @Test
    @DisplayName("两次签发的明文互不相同（无确定性可预测性）")
    void twoIssuancesAreIndependent() throws Exception {
        String a = registerAndStatus("token-a@x.com", "email_unverified");
        String b = registerAndStatus("token-b@x.com", "email_unverified");
        String ta = service.issue(a).plainText();
        String tb = service.issue(b).plainText();
        assertThat(ta).isNotEqualTo(tb);
    }

    @Test
    @DisplayName("消费成功：email_unverified→active、写 emailVerifiedAt、该票即刻失效")
    void consumeMigratesStatusAndBurnsTheToken() throws Exception {
        String userId = registerAndStatus("consume@x.com", "email_unverified");
        String token = service.issue(userId).plainText();
        Instant before = Instant.now().minusSeconds(5);

        assertThat(service.consume(token)).isEqualTo(userId);

        record User(String status, Instant emailVerifiedAt) {}
        User user = jdbc.query("SELECT status, emailVerifiedAt FROM users WHERE id = ?",
                (rs, i) -> new User(rs.getString("status"),
                        rs.getTimestamp("emailVerifiedAt") == null ? null : rs.getTimestamp("emailVerifiedAt").toInstant()),
                userId).get(0);
        assertThat(user.status()).isEqualTo("active");
        assertThat(user.emailVerifiedAt()).isBetween(before, Instant.now().plusSeconds(5));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE userId = ? AND consumedAt IS NULL",
                Integer.class, userId)).isZero();

        // 同一枚票二次使用：落入与"过期/未知"同形的拒绝
        assertThatThrownBy(() -> service.consume(token))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status().value()).isEqualTo(400));
    }

    @Test
    @DisplayName("locked 账户完成验证只补 emailVerifiedAt，不得被抬回 active")
    void consumeDoesNotUnlockALockedAccount() throws Exception {
        String userId = registerAndStatus("locked-verify@x.com", "locked");
        String token = service.issue(userId).plainText();

        service.consume(token);

        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId))
                .isEqualTo("locked");
        assertThat(jdbc.queryForObject("SELECT emailVerifiedAt FROM users WHERE id = ?", String.class, userId))
                .isNotNull();
    }

    @Test
    @DisplayName("过期 / 已用 / 不存在 三类失败返回同一份 400 封套（凭据探测面为零）")
    void threeInvalidKindsAreIndistinguishable() throws Exception {
        String userId = registerAndStatus("three-kinds@x.com", "email_unverified");

        String expired = service.issue(userId).plainText();
        jdbc.update("UPDATE email_verifications SET expiresAt = DATE_SUB(NOW(3), INTERVAL 1 MINUTE) WHERE tokenHash = ?",
                EmailVerificationService.sha256Hex(expired));

        String used = service.issue(userId).plainText();
        service.consume(used);   // 这一次是合法消费（S12.3），状态迁到 active——下面要比的是"三次失败之后仍是它"
        String statusBeforeFailures =
                jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId);

        String unknown = "c".repeat(64);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE tokenHash = ?",
                Integer.class, EmailVerificationService.sha256Hex(unknown))).isZero();

        ApiException e1 = capture(() -> service.consume(expired));
        ApiException e2 = capture(() -> service.consume(used));
        ApiException e3 = capture(() -> service.consume(unknown));

        // 状态码、code、文案、fieldErrors 有无全部一致
        assertThat(e2.status()).isEqualTo(e1.status()).isEqualTo(e3.status());
        assertThat(e2.code()).isEqualTo(e1.code()).isEqualTo(e3.code()).isEqualTo("VERIFICATION_INVALID");
        assertThat(e2.getMessage()).isEqualTo(e1.getMessage()).isEqualTo(e3.getMessage());
        assertThat(e2.fieldErrors()).isEqualTo(e1.fieldErrors()).isEqualTo(e3.fieldErrors());
        // 失败不改账户状态（S12.4 末句）：与三次失败之前逐字相同
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId))
                .isEqualTo(statusBeforeFailures).isEqualTo("active");
    }

    private static ApiException capture(Runnable action) {
        ApiException[] caught = new ApiException[1];
        try {
            action.run();
        } catch (ApiException e) {
            caught[0] = e;
        }
        assertThat(caught[0]).as("未抛出 ApiException").isNotNull();
        return caught[0];
    }
}

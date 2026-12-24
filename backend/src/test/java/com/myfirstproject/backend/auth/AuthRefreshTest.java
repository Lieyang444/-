package com.myfirstproject.backend.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R3 刷新（spec S3.1–S3.5 同名场景；A3 重放矩阵在此）。同包故可用 JwtService 的 (secret, clock) 测试缝伪造过期票。 */
class AuthRefreshTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String PASSWORD = "correct-horse-9";
    private static final String TEST_SECRET = "test-secret-only-for-interface-tests";

    private String registerAndGet(String field) throws Exception {
        Resp r = sendBody("POST", REGISTER, "{\"email\":\"r3-" + field + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).isEqualTo(201);
        return json(r.body()).path(field).asText();
    }

    private Resp refresh(String token) throws Exception {
        return send("POST", REFRESH, "authorization", "Bearer " + token);
    }

    @Test
    @DisplayName("S3.1 正常轮换：200 新双 token；旧 jti 即吊销；新票同 familyId 续族")
    void s3_1_normalRotation() throws Exception {
        String rt1 = registerAndGet("refreshToken");
        Resp r = refresh(rt1);
        assertThat(r.status()).isEqualTo(200);
        JsonNode n = json(r.body());
        String rt2 = n.path("refreshToken").asText();
        assertThat(rt2).isNotEqualTo(rt1);
        assertThat(n.path("accessToken").asText()).isNotBlank();
        // 注册族 1 行已吊销 + 新行同族存活：总数 2、吊销 1、族数 1
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE revokedAt IS NOT NULL", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT familyId) FROM refresh_tokens", Long.class)).isEqualTo(1);
        // 新票可继续轮换（链式）
        assertThat(refresh(rt2).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S3.2 重放即族吊销：已使用 jti → 401 REFRESH_REUSED + 全族吊销，族内其余票同死")
    void s3_2_reuseRevokesFamily() throws Exception {
        String rt1 = registerAndGet("refreshToken");
        String rt2 = json(refresh(rt1).body()).path("refreshToken").asText();
        Resp replay = refresh(rt1); // rt1 已使用 → 重放
        assertThat(replay.status()).isEqualTo(401);
        assertThat(json(replay.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) = COUNT(revokedAt) FROM refresh_tokens", Boolean.class))
                .isTrue(); // 全族无活票
        Resp poisoned = refresh(rt2); // 同族幸存票也被吊销
        assertThat(poisoned.status()).isEqualTo(401);
        assertThat(json(poisoned.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
    }

    @Test
    @DisplayName("S3.3 类型错配：access 打 refresh 端点 / 无凭据 / 非 Bearer → 401 TOKEN_INVALID（永不 AUTH_REQUIRED）")
    void s3_3_wrongType() throws Exception {
        Resp r = sendBody("POST", REGISTER, "{\"email\":\"r3-3@x.com\",\"password\":\"" + PASSWORD + "\"}");
        String accessToken = json(r.body()).path("accessToken").asText();
        Resp mistyped = refresh(accessToken);
        assertThat(mistyped.status()).isEqualTo(401);
        assertThat(json(mistyped.body()).path("code").asText()).isEqualTo("TOKEN_INVALID");

        Resp none = send("POST", REFRESH);
        assertThat(none.status()).isEqualTo(401);
        assertThat(json(none.body()).path("code").asText()).isEqualTo("TOKEN_INVALID");

        Resp basic = send("POST", REFRESH, "authorization", "Basic Zm9vOmJhcg==");
        assertThat(basic.status()).isEqualTo(401);
    }

    @Test
    @DisplayName("S3.4 rt 过期：签名有效但 exp 已过 → 401 TOKEN_INVALID（用同密钥+过去时钟缝伪造）")
    void s3_4_expiredRefresh() throws Exception {
        Resp reg = sendBody("POST", REGISTER, "{\"email\":\"r3-4@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(reg.status()).isEqualTo(201);
        String userId = json(reg.body()).path("user").path("id").asText();

        Clock past = Clock.fixed(Instant.now().minusSeconds(2_678_400), ZoneOffset.UTC); // 31 天前
        JwtService forger = new JwtService(TEST_SECRET, past);
        String expiredRt = forger.issueRefreshToken(userId, "00000000-0000-7000-8000-000000000000",
                "00000000-0000-7000-8000-000000000001");
        Resp r = refresh(expiredRt);
        assertThat(r.status()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("TOKEN_INVALID");
    }

    @Test
    @DisplayName("S3.5/A3 并发双发：同一 rt 同时打两枪 → 恰一个 200、另一个 REFRESH_REUSED（DB 原子裁决）")
    void s3_5_concurrentDoubleSpend() throws Exception {
        String rt = registerAndGet("refreshToken");
        CountDownLatch go = new CountDownLatch(1);
        CompletableFuture<Resp> a = CompletableFuture.supplyAsync(() -> {
            try { go.await(); return refresh(rt); } catch (Exception e) { throw new RuntimeException(e); }
        });
        CompletableFuture<Resp> b = CompletableFuture.supplyAsync(() -> {
            try { go.await(); return refresh(rt); } catch (Exception e) { throw new RuntimeException(e); }
        });
        go.countDown();
        long ok = java.util.stream.Stream.of(a.get(), b.get()).filter(r -> r.status() == 200).count();
        long reused = java.util.stream.Stream.of(a.get(), b.get())
                .filter(r -> r.status() == 401 && r.body().contains("REFRESH_REUSED")).count();
        assertThat(ok).isEqualTo(1);   // A3：成功数==1
        assertThat(reused).isEqualTo(1);
    }

    @Test
    @DisplayName("签名有效但库内无此 jti（伪造）→ 同样 REFRESH_REUSED，不泄露'签名是不是真的'")
    void forgedJtiAlsoTreatedAsReused() throws Exception {
        Resp reg = sendBody("POST", REGISTER, "{\"email\":\"r3-fake@x.com\",\"password\":\"" + PASSWORD + "\"}");
        String userId = json(reg.body()).path("user").path("id").asText();
        JwtService forger = new JwtService(TEST_SECRET, Clock.systemUTC());
        String fake = forger.issueRefreshToken(userId, "ffffffff-0000-7000-8000-000000000000",
                "ffffffff-0000-7000-8000-000000000001");
        Resp r = refresh(fake);
        assertThat(r.status()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
    }
}

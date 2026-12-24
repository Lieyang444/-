package com.myfirstproject.backend.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 16B：手写 HS256 的完整攻击面回归（alg 混淆/签名篡改/过期/typ 错配/iss 错/畸形）。 */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789abcdef-0123456789abcdef"; // ≥32B

    private MutableClock clock = new MutableClock(Instant.parse("2026-12-24T00:00:00Z"));
    private JwtService jwt = new JwtService(SECRET, clock);

    static class MutableClock extends Clock {
        private Instant now;
        MutableClock(Instant start) { now = start; }
        void advanceSeconds(long s) { now = now.plusSeconds(s); }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void accessRoundTripWithSpecPayload() {
        String token = jwt.issueAccessToken("user-1");
        JwtService.Claims c = jwt.verify(token, JwtService.TYPE_ACCESS);
        assertThat(c.sub()).isEqualTo("user-1");
        assertThat(c.typ()).isEqualTo("access");
        assertThat(c.exp() - c.iat()).isEqualTo(JwtService.ACCESS_TTL_SECONDS); // +900s
    }

    @Test
    void refreshRoundTripCarriesJtiAndFamily() {
        String token = jwt.issueRefreshToken("user-1", "jti-9", "fam-3");
        JwtService.Claims c = jwt.verify(token, JwtService.TYPE_REFRESH);
        assertThat(c.jti()).isEqualTo("jti-9");
        assertThat(c.fid()).isEqualTo("fam-3");
        assertThat(c.exp() - c.iat()).isEqualTo(JwtService.REFRESH_TTL_SECONDS); // +30d
    }

    @Test
    void accessOnRefreshEndpointRejectedByTypeCheck() {
        // spec S3.3：accessToken 打 refresh 端点 → 类型错配
        String access = jwt.issueAccessToken("user-1");
        assertReason(access, JwtService.TYPE_REFRESH, JwtException.Reason.WRONG_TYPE);
    }

    @Test
    void tamperedSignatureRejected() {
        String token = jwt.issueAccessToken("user-1");
        String[] p = token.split("\\.");
        String forged = p[0] + "." + b64(("{\"sub\":\"admin\",\"typ\":\"access\",\"iat\":1,\"exp\":9999999999,\"iss\":\"" + JwtService.ISSUER + "\"}").getBytes(StandardCharsets.UTF_8)) + "." + p[2];
        assertReasonRaw(forged, JwtService.TYPE_ACCESS, JwtException.Reason.BAD_SIGNATURE);
    }

    @Test
    void algNoneRejected() throws Exception {
        String header = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64(("{\"sub\":\"x\",\"typ\":\"access\",\"iat\":1,\"exp\":9999999999,\"iss\":\"" + JwtService.ISSUER + "\"}").getBytes(StandardCharsets.UTF_8));
        assertReasonRaw(header + "." + payload + ".", JwtService.TYPE_ACCESS, JwtException.Reason.ALG_UNSUPPORTED);
    }

    @Test
    void tokenFromDifferentSecretRejected() {
        JwtService attacker = new JwtService("attacker-secret-0123456789abcdef-0123456789XYZ", clock);
        String forged = attacker.issueAccessToken("victim");
        assertReasonRaw(forged, JwtService.TYPE_ACCESS, JwtException.Reason.BAD_SIGNATURE);
    }

    @Test
    void expiredTokenRejectedAfterClockPassesExp() {
        String token = jwt.issueAccessToken("user-1");
        clock.advanceSeconds(JwtService.ACCESS_TTL_SECONDS); // exp <= now
        assertReason(token, JwtService.TYPE_ACCESS, JwtException.Reason.EXPIRED);
    }

    @Test
    void wrongIssuerRejected() {
        String payload = b64(("{\"sub\":\"x\",\"typ\":\"access\",\"iat\":1,\"exp\":9999999999,\"iss\":\"evil\"}").getBytes(StandardCharsets.UTF_8));
        String signed = signWithKnownSecret(payload);
        assertReasonRaw(signed, JwtService.TYPE_ACCESS, JwtException.Reason.WRONG_ISSUER);
    }

    @Test
    void malformedTokensRejected() {
        for (String bad : new String[] { null, "", "abc", "a.b", "a.b.c", "a!b.c.d.e" }) {
            assertReasonRaw(bad, JwtService.TYPE_ACCESS, JwtException.Reason.MALFORMED);
        }
    }

    @Test
    void shortSecretRefusedAtConstruction() {
        assertThatThrownBy(() -> new JwtService("too-short", clock))
                .isInstanceOf(IllegalStateException.class);
    }

    private void assertReason(String token, String typ, JwtException.Reason reason) {
        assertReasonRaw(token, typ, reason);
    }

    private void assertReasonRaw(String token, String typ, JwtException.Reason reason) {
        assertThatThrownBy(() -> jwt.verify(token, typ))
                .isInstanceOfSatisfying(JwtException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    private static String b64(byte[] raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private String signWithKnownSecret(String payloadB64) {
        try {
            String input = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8)) + "." + payloadB64;
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return input + "." + b64(m.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

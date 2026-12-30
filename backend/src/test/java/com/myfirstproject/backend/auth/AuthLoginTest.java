package com.myfirstproject.backend.auth;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R2 登录（spec S2.1–S2.6 同名场景）。 */
class AuthLoginTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String PASSWORD = "correct-horse-9";

    /** 连接地址序号：R5（H-4）新添 ip: 失败桶（10/15min），S2.4 的 email 桶用例须把 IP 维度隔离出去。 */
    private int ipSeq;

    private Resp request(String url, String email, String password) throws Exception {
        String ip = "198.51.100." + (++ipSeq % 200 + 1);
        return sendBody("POST", url, "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}",
                "x-forwarded-for", ip);
    }

    private void register(String email) throws Exception {
        assertThat(request(REGISTER, email, PASSWORD).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("S2.1 正常：200 {user,accessToken,refreshToken}；新族入库 rt 30d 后到期")
    void s2_1_normal() throws Exception {
        register("alice@x.com");
        Resp r = request(LOGIN, "alice@x.com", PASSWORD);
        assertThat(r.status()).isEqualTo(200);
        JsonNode n = json(r.body());
        assertThat(n.path("user").path("email").asText()).isEqualTo("alice@x.com");
        assertThat(n.path("user").path("id").asText()).isNotBlank();
        assertThat(n.path("accessToken").asText()).isNotBlank();
        assertThat(n.path("refreshToken").asText()).isNotBlank();
        assertThat(r.body()).doesNotContain("passwordHash").doesNotContain("familyId");
        // register 一族 + login 一族；最新族 expiresAt ≈ +30d
        Long seconds = jdbc.queryForObject(
                "SELECT TIMESTAMPDIFF(SECOND, NOW(), MAX(expiresAt)) FROM refresh_tokens", Long.class);
        assertThat(seconds).isBetween(2_591_000L, 2_592_000L);
    }

    @Test
    @DisplayName("S2.2 探测防护：email 不存在 与 密码错误 的 401 封套字节一致（dummy Argon2 抹平时间——单测已断言恒执行）")
    void s2_2_identicalUnauthorized() throws Exception {
        register("alice@x.com");
        Resp wrongPassword = request(LOGIN, "alice@x.com", "wrong-horse-999");
        Resp unknownEmail = request(LOGIN, "nobody@x.com", PASSWORD);
        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(unknownEmail.body()).isEqualTo(wrongPassword.body());
        assertThat(json(wrongPassword.body()).path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(json(wrongPassword.body()).path("fieldErrors").isMissingNode()).isTrue();
    }

    @Test
    @DisplayName("S2.3 大小写归一：Alice@X.com 命中 alice@x.com")
    void s2_3_caseInsensitive() throws Exception {
        register("alice@x.com");
        Resp r = request(LOGIN, "Alice@X.com", PASSWORD);
        assertThat(r.status()).isEqualTo(200);
        assertThat(json(r.body()).path("user").path("email").asText()).isEqualTo("alice@x.com");
    }

    @Test
    @DisplayName("S2.4 爆破限流：同 email 5 次失败/15min 后一律 429+Retry-After；一次成功登录清零计数")
    void s2_4_bruteForceLimitAndReset() throws Exception {
        register("brute@x.com");
        for (int i = 0; i < 5; i++) {
            assertThat(request(LOGIN, "brute@x.com", "wrong-" + i + "-pass").status()).isEqualTo(401);
        }
        Resp blocked = request(LOGIN, "brute@x.com", PASSWORD); // 密码正确也 429
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 900);

        // 清零语义：3 次失败后成功登录，再来 5 次失败仍逐条 401（未清零的话第 3 次后就 429 了）
        register("reset@x.com");
        for (int i = 0; i < 3; i++) {
            assertThat(request(LOGIN, "reset@x.com", "nope-" + i + "-pass").status()).isEqualTo(401);
        }
        assertThat(request(LOGIN, "reset@x.com", PASSWORD).status()).isEqualTo(200);
        for (int i = 0; i < 5; i++) {
            assertThat(request(LOGIN, "reset@x.com", "late-" + i + "-pass").status()).isEqualTo(401);
        }
        assertThat(request(LOGIN, "reset@x.com", PASSWORD).status()).isEqualTo(429);
    }

    @Test
    @DisplayName("S2.5 顺序裁决：限流先于凭据校验，429 响应不泄露\"密码其实对了\"")
    void s2_5_limitPrecedesCredentials() throws Exception {
        register("order@x.com");
        for (int i = 0; i < 5; i++) {
            request(LOGIN, "order@x.com", "wrong-" + i + "-pass");
        }
        Resp r = request(LOGIN, "order@x.com", PASSWORD);
        assertThat(r.status()).isEqualTo(429);
        assertThat(r.body()).doesNotContain("accessToken").doesNotContain("refreshToken").doesNotContain("\"user\"");
    }

    @Test
    @DisplayName("S2.6 重复登录允许：每次登录新 refresh 族，旧族保持有效（多设备并行）")
    void s2_6_repeatLoginNewFamily() throws Exception {
        String rt1 = json(request(REGISTER, "multi@x.com", PASSWORD).body()).path("refreshToken").asText();
        JsonNode second = json(request(LOGIN, "multi@x.com", PASSWORD).body());
        JsonNode third = json(request(LOGIN, "multi@x.com", PASSWORD).body());
        assertThat(second.path("refreshToken").asText()).isNotEqualTo(rt1);
        assertThat(third.path("refreshToken").asText()).isNotEqualTo(second.path("refreshToken").asText());
        // register(1) + 两次登录(2) = 3 族，且无一被旧登录牵连吊销
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT familyId) FROM refresh_tokens", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE revokedAt IS NULL", Long.class)).isEqualTo(3);
    }
}

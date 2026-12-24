package com.myfirstproject.backend.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R4 登出（S4.1/S4.2）+ R5 me（S5.1/S5.2）。 */
class AuthLogoutMeTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String LOGOUT = "/api/v1/auth/logout";
    private static final String ME = "/api/v1/auth/me";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String PASSWORD = "correct-horse-9";

    private record Session(String registerRefreshToken, String accessToken, String refreshToken) {}

    /** 注册 + 登录 = 两个族；返回登录会话 + 注册族的 rt（验证"全端下线"要用）。 */
    private Session sessionWithTwoFamilies(String email) throws Exception {
        Resp register = sendBody("POST", REGISTER, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(register.status()).isEqualTo(201);
        String registerRt = json(register.body()).path("refreshToken").asText();
        Resp login = sendBody("POST", LOGIN, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).isEqualTo(200);
        JsonNode n = json(login.body());
        return new Session(registerRt, n.path("accessToken").asText(), n.path("refreshToken").asText());
    }

    @Test
    @DisplayName("S4.1 正常登出：204 + 该用户全部族吊销（全端下线），任何旧 rt 立刻 REFRESH_REUSED")
    void s4_1_logoutRevokesAllFamilies() throws Exception {
        Session s = sessionWithTwoFamilies("s41@x.com");
        Resp out = send("POST", LOGOUT, "authorization", "Bearer " + s.accessToken());
        assertThat(out.status()).isEqualTo(204);
        assertThat(out.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE revokedAt IS NULL", Long.class)).isZero();

        Resp dead1 = send("POST", REFRESH, "authorization", "Bearer " + s.registerRefreshToken());
        assertThat(dead1.status()).isEqualTo(401);
        assertThat(json(dead1.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
        Resp dead2 = send("POST", REFRESH, "authorization", "Bearer " + s.refreshToken());
        assertThat(dead2.status()).isEqualTo(401);
        assertThat(json(dead2.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
    }

    @Test
    @DisplayName("S4.2 幂等：无凭据/坏凭据/重复登出全部 204——登出永不因'未登录'报错")
    void s4_2_idempotent() throws Exception {
        assertThat(send("POST", LOGOUT).status()).isEqualTo(204);
        assertThat(send("POST", LOGOUT, "authorization", "Bearer not-even-a-jwt").status()).isEqualTo(204);
        Session s = sessionWithTwoFamilies("s42@x.com");
        assertThat(send("POST", LOGOUT, "authorization", "Bearer " + s.refreshToken()).status()).isEqualTo(204); // refresh 票同样可执行登出
        assertThat(send("POST", LOGOUT, "authorization", "Bearer " + s.accessToken()).status()).isEqualTo(204);  // 重复登出
    }

    @Test
    @DisplayName("S5.1 me：有效 access → 200 {id,email,createdAt} 平铺")
    void s5_1_me() throws Exception {
        Resp reg = sendBody("POST", REGISTER, "{\"email\":\"s51@x.com\",\"password\":\"" + PASSWORD + "\"}");
        JsonNode registered = json(reg.body()).path("user");
        String at = json(reg.body()).path("accessToken").asText();
        Resp me = send("GET", ME, "authorization", "Bearer " + at);
        assertThat(me.status()).isEqualTo(200);
        JsonNode n = json(me.body());
        assertThat(n.path("id").asText()).isEqualTo(registered.path("id").asText());
        assertThat(n.path("email").asText()).isEqualTo("s51@x.com");
        assertThat(n.path("createdAt").asText()).isEqualTo(registered.path("createdAt").asText());
        assertThat(n.path("user").isMissingNode()).isTrue(); // 平铺不回嵌
    }

    @Test
    @DisplayName("S5.2 me 未认证：缺失/refresh typ/过期 access → 统一 401 AUTH_REQUIRED（不细分原因）")
    void s5_2_meUnauthorized() throws Exception {
        Resp reg = sendBody("POST", REGISTER, "{\"email\":\"s52@x.com\",\"password\":\"" + PASSWORD + "\"}");
        JsonNode n = json(reg.body());

        assertThat(send("GET", ME).status()).isEqualTo(401);
        Resp wrongType = send("GET", ME, "authorization", "Bearer " + n.path("refreshToken").asText());
        assertThat(wrongType.status()).isEqualTo(401);
        assertThat(json(wrongType.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Clock past = Clock.fixed(Instant.now().minusSeconds(901), ZoneOffset.UTC); // 签发时刻=过期时刻已到
        JwtService forger = new JwtService("test-secret-only-for-interface-tests", past);
        String expiredAt = forger.issueAccessToken(n.path("user").path("id").asText());
        Resp expired = send("GET", ME, "authorization", "Bearer " + expiredAt);
        assertThat(expired.status()).isEqualTo(401);
        assertThat(json(expired.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");
    }

}

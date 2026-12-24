package com.myfirstproject.backend.auth;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** add-auth-security-and-status R9 / S9.1–S9.7：四态 → 200/423/401/403 + 防探测判定序。 */
class AuthStatusStateMachineTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String ME = "/api/v1/auth/me";
    private static final String PROFILE = "/api/v1/users/me/trip-profile";
    private static final String LOGOUT = "/api/v1/auth/logout";
    private static final String PASSWORD = "correct-horse-9";

    private Resp credentialRequest(String url, String email, String password) throws Exception {
        return sendBody("POST", url, "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private JsonNode register(String email) throws Exception {
        Resp r = credentialRequest(REGISTER, email, PASSWORD);
        assertThat(r.status()).isEqualTo(201);
        return json(r.body());
    }

    private void setStatus(String email, String status) {
        jdbc.update("UPDATE users SET status = ? WHERE email = ?", status, email);
    }

    @Test
    @DisplayName("S9.1 active 默认态：注册/登录/me/受保护端点按既有契约放行")
    void s9_1_activeNormal() throws Exception {
        JsonNode session = register("active@x.com");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = ?", String.class, "active@x.com"))
                .isEqualTo("active");
        assertThat(credentialRequest(LOGIN, "active@x.com", PASSWORD).status()).isEqualTo(200);
        String at = session.path("accessToken").asText();
        assertThat(send("GET", ME, "Authorization", "Bearer " + at).status()).isEqualTo(200);
        assertThat(send("GET", PROFILE, "Authorization", "Bearer " + at).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S9.2 locked → 423 ACCOUNT_LOCKED（不签发 token；logout 恒 204）")
    void s9_2_locked423() throws Exception {
        JsonNode session = register("locked@x.com");
        setStatus("locked@x.com", "locked");
        String at = session.path("accessToken").asText();
        String rt = session.path("refreshToken").asText();

        Resp login = credentialRequest(LOGIN, "locked@x.com", PASSWORD);
        assertThat(login.status()).isEqualTo(423);
        assertThat(json(login.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");
        assertThat(login.body()).doesNotContain("accessToken").doesNotContain("refreshToken");

        Resp me = send("GET", ME, "Authorization", "Bearer " + at);
        assertThat(me.status()).isEqualTo(423);
        assertThat(json(me.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");

        Resp refresh = sendBody("POST", REFRESH, "{}", "Authorization", "Bearer " + rt);
        assertThat(refresh.status()).isEqualTo(423);
        assertThat(json(refresh.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");

        assertThat(send("POST", LOGOUT, "Authorization", "Bearer " + at).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("S9.3 deleted → 401 同形（不泄露注销事实；me/refresh 沿用既有 401 码）")
    void s9_3_deleted401NoLeak() throws Exception {
        JsonNode session = register("deleted@x.com");
        setStatus("deleted@x.com", "deleted");
        String at = session.path("accessToken").asText();
        String rt = session.path("refreshToken").asText();

        Resp wrongPassword = credentialRequest(LOGIN, "active@x.com", "wrong-pass-999");
        Resp deletedLogin = credentialRequest(LOGIN, "deleted@x.com", PASSWORD);
        assertThat(deletedLogin.status()).isEqualTo(401);
        assertThat(deletedLogin.body()).isEqualTo(wrongPassword.body());
        assertThat(json(deletedLogin.body()).path("code").asText()).isEqualTo("INVALID_CREDENTIALS");

        Resp me = send("GET", ME, "Authorization", "Bearer " + at);
        assertThat(me.status()).isEqualTo(401);
        assertThat(json(me.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp refresh = sendBody("POST", REFRESH, "{}", "Authorization", "Bearer " + rt);
        assertThat(refresh.status()).isEqualTo(401);
        assertThat(json(refresh.body()).path("code").asText()).isEqualTo("TOKEN_INVALID");
    }

    @Test
    @DisplayName("S9.4 email_unverified → 403 EMAIL_UNVERIFIED（BFF 不触发静默刷新）")
    void s9_4_emailUnverified403() throws Exception {
        JsonNode session = register("unverified@x.com");
        setStatus("unverified@x.com", "email_unverified");
        String at = session.path("accessToken").asText();
        String rt = session.path("refreshToken").asText();

        for (Resp r : new Resp[] {
                credentialRequest(LOGIN, "unverified@x.com", PASSWORD),
                send("GET", ME, "Authorization", "Bearer " + at),
                send("GET", PROFILE, "Authorization", "Bearer " + at),
                sendBody("POST", REFRESH, "{}", "Authorization", "Bearer " + rt)
        }) {
            assertThat(r.status()).isEqualTo(403);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("EMAIL_UNVERIFIED");
        }
    }

    @Test
    @DisplayName("S9.5 判定序与防状态探测：429/400 前置、凭据先于状态，错密码恒 401 字节一致")
    void s9_5_orderAndNoStatusOracle() throws Exception {
        register("oracle@x.com");
        String[] statuses = {"locked", "deleted", "email_unverified"};
        for (String status : statuses) {
            setStatus("oracle@x.com", status);
            Resp wrong = credentialRequest(LOGIN, "oracle@x.com", "wrong-pass-999");
            Resp unknown = credentialRequest(LOGIN, "nobody@x.com", PASSWORD);
            assertThat(wrong.status()).isEqualTo(401);
            assertThat(wrong.body()).isEqualTo(unknown.body());
            assertThat(json(wrong.body()).path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        }
        // 400 MALFORMED / UNKNOWN_FIELD 先于状态判定（auth 入口）
        setStatus("oracle@x.com", "locked");
        assertThat(sendBody("POST", LOGIN, "{bad", "x-bff-client", "1").status()).isEqualTo(400);
        assertThat(credentialRequest(LOGIN, "oracle@x.com", PASSWORD).status()).isEqualTo(423);

        // 429 限流先于状态判定
        for (int i = 0; i < 5; i++) {
            credentialRequest(LOGIN, "oracle@x.com", "bad-" + i + "-pass");
        }
        Resp limited = credentialRequest(LOGIN, "oracle@x.com", PASSWORD);
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.header("Retry-After")).isNotBlank();
    }

    @Test
    @DisplayName("S9.6 既有 token 按最新 status 裁决（不冻结签发时快照）")
    void s9_6_existingTokenFollowsLatestStatus() throws Exception {
        JsonNode session = register("drift@x.com");
        String at = session.path("accessToken").asText();
        assertThat(send("GET", ME, "Authorization", "Bearer " + at).status()).isEqualTo(200);

        setStatus("drift@x.com", "locked");
        assertThat(send("GET", ME, "Authorization", "Bearer " + at).status()).isEqualTo(423);
        assertThat(send("GET", PROFILE, "Authorization", "Bearer " + at).status()).isEqualTo(423);

        setStatus("drift@x.com", "email_unverified");
        assertThat(send("GET", ME, "Authorization", "Bearer " + at).status()).isEqualTo(403);

        setStatus("drift@x.com", "deleted");
        assertThat(send("GET", ME, "Authorization", "Bearer " + at).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("S9.7 四态 ENUM 完备：非法/空值被 DB 拒绝")
    void s9_7_enumConstraint() throws Exception {
        register("enum@x.com");
        assertThatThrownBy(() -> setStatus("enum@x.com", "suspended"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> setStatus("enum@x.com", ""))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

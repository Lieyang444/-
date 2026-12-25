package com.myfirstproject.backend.auth;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-account-security R11 改密（S11.1–S11.6 同名场景）。
 * 判定序（spec R11 原文）：限流 → MALFORMED/UNKNOWN_FIELD → 旧密码 → 新密码字段；
 * 入口点的 access 认证与 R9 状态映射由 JwtAuthFilter 施加，故 S11.6 只需断"沿用"，不在此重复实现。
 */
class PasswordChangeTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String CHANGE = "/api/v1/auth/password/change";
    private static final String OLD = "old-correct-horse-9";
    private static final String NEW = "new-correct-horse-9";
    private static final String CHANGE_BODY = "{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"" + NEW + "\"}";

    private JsonNode register(String email) throws Exception {
        Resp r = sendBody("POST", REGISTER, "{\"email\":\"" + email + "\",\"password\":\"" + OLD + "\"}");
        assertThat(r.status()).isEqualTo(201);
        return json(r.body());
    }

    /** null = 该字段缺席（S11.3 缺失分支）；测试值一律 ASCII，不做 JSON 转义。 */
    private Resp change(String accessToken, String current, String next) throws Exception {
        StringBuilder body = new StringBuilder("{");
        if (current != null) {
            body.append("\"currentPassword\":\"").append(current).append('"');
        }
        if (next != null) {
            if (current != null) {
                body.append(',');
            }
            body.append("\"newPassword\":\"").append(next).append('"');
        }
        body.append('}');
        return sendBody("POST", CHANGE, body.toString(), "authorization", "Bearer " + accessToken);
    }

    private String hashOf(String email) {
        return jdbc.queryForObject("SELECT passwordHash FROM users WHERE email = ?", String.class, email);
    }

    private long liveFamilies() {
        return jdbc.queryForObject("SELECT COUNT(DISTINCT familyId) FROM refresh_tokens WHERE revokedAt IS NULL",
                Long.class);
    }

    private void setStatus(String email, String status) {
        jdbc.update("UPDATE users SET status = ? WHERE email = ?", status, email);
    }

    @Test
    @DisplayName("S11.1 正常改密：204 + 全部 refresh 族吊销；旧密码登录 401、新密码登录 200、改密前 rt 重放 401")
    void s11_1_changeRevokesAllFamilies() throws Exception {
        JsonNode reg = register("s111@x.com");
        String at = reg.path("accessToken").asText();
        String registerRt = reg.path("refreshToken").asText();
        Resp login = sendBody("POST", LOGIN, "{\"email\":\"s111@x.com\",\"password\":\"" + OLD + "\"}");
        assertThat(login.status()).isEqualTo(200);
        String loginRt = json(login.body()).path("refreshToken").asText();
        assertThat(liveFamilies()).isEqualTo(2);

        Resp r = change(at, OLD, NEW);
        assertThat(r.status()).isEqualTo(204);
        assertThat(r.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE revokedAt IS NULL", Long.class))
                .as("全族吊销（复用 logout 的按 userId 批量 UPDATE）").isZero();

        for (String rt : new String[] {registerRt, loginRt}) {
            Resp reused = send("POST", REFRESH, "authorization", "Bearer " + rt);
            assertThat(reused.status()).isEqualTo(401);
            assertThat(json(reused.body()).path("code").asText()).isEqualTo("REFRESH_REUSED");
        }
        // 已签发的 access 到 exp 前仍可用是既有无状态语义（与 logout 同）：真正的"全端下线"由 BFF 改密成功后清 Cookie 达成（tasks 2.5）
        Resp withOld = sendBody("POST", LOGIN, "{\"email\":\"s111@x.com\",\"password\":\"" + OLD + "\"}");
        assertThat(withOld.status()).isEqualTo(401);
        Resp withNew = sendBody("POST", LOGIN, "{\"email\":\"s111@x.com\",\"password\":\"" + NEW + "\"}");
        assertThat(withNew.status()).isEqualTo(200);
        assertThat(json(withNew.body()).path("accessToken").asText()).isNotBlank();
        assertThat(liveFamilies()).as("只有重登这一族活着").isEqualTo(1);
    }

    @Test
    @DisplayName("S11.2（含 tasks 2.4）旧密码错：401 INVALID_CREDENTIALS 且响应体与登录 401 字节一致，哈希不动")
    void s11_2_wrongCurrentMatchesLoginEnvelope() throws Exception {
        JsonNode reg = register("s112@x.com");
        String at = reg.path("accessToken").asText();
        String hashBefore = hashOf("s112@x.com");

        Resp r = change(at, "wrong-old-horse-9", NEW);
        assertThat(r.status()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(json(r.body()).path("fieldErrors").isMissingNode()).isTrue();

        Resp loginFail = sendBody("POST", LOGIN, "{\"email\":\"s112@x.com\",\"password\":\"wrong-old-horse-9\"}");
        assertThat(loginFail.status()).isEqualTo(401);
        assertThat(r.body()).as("与 S2.2 封套字节一致（无 403/404、不透露账号状态）").isEqualTo(loginFail.body());

        // 缺席的 currentPassword 落同一出口：不新增字段名，也不给"你还没填旧密码"这种可区分反馈面
        Resp missing = change(at, null, NEW);
        assertThat(missing.status()).isEqualTo(401);
        assertThat(missing.body()).isEqualTo(loginFail.body());
        assertThat(hashOf("s112@x.com")).isEqualTo(hashBefore);
    }

    @Test
    @DisplayName("S11.3 新密码越界/缺失/同值 → 400 VALIDATION_FAILED(field=password)；哈希与会话不变；旧密码校验在先")
    void s11_3_newPasswordBoundaries() throws Exception {
        JsonNode reg = register("s113@x.com");
        String at = reg.path("accessToken").asText();
        String hashBefore = hashOf("s113@x.com");
        long familiesBefore = liveFamilies();

        for (String bad : new String[] {"p".repeat(7), "p".repeat(73), null, OLD}) {
            Resp r = change(at, OLD, bad);
            assertThat(r.status()).as("newPassword=" + bad).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("password");
        }
        assertThat(hashOf("s113@x.com")).isEqualTo(hashBefore);
        assertThat(liveFamilies()).isEqualTo(familiesBefore);

        Resp bothWrong = change(at, "wrong-old-horse-9", "short"); // 双错：旧密码校验先 → 401 不是 400
        assertThat(bothWrong.status()).isEqualTo(401);
    }

    @Test
    @DisplayName("S11.4 未知字段/坏 JSON 先于旧密码校验：400 UNKNOWN_FIELD / MALFORMED_REQUEST，且不进凭据路径")
    void s11_4_unknownFieldAndMalformedPrecedeCredentials() throws Exception {
        JsonNode reg = register("s114@x.com");
        String at = reg.path("accessToken").asText();
        String hashBefore = hashOf("s114@x.com");

        Resp unknown = sendBody("POST", CHANGE,
                "{\"currentPassword\":\"totally-wrong-horse\",\"newPassword\":\"" + NEW + "\",\"userId\":\"hack\"}",
                "authorization", "Bearer " + at);
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).as("未知字段先于旧密码校验（否则会是 401）").isEqualTo("UNKNOWN_FIELD");
        assertThat(json(unknown.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("userId");

        Resp malformed = sendBody("POST", CHANGE, "{not json", "authorization", "Bearer " + at);
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");

        assertThat(hashOf("s114@x.com")).isEqualTo(hashBefore);
        Resp stillCredentialCheck = change(at, "totally-wrong-horse", NEW); // 上面两次未被计入失败桶
        assertThat(stillCredentialCheck.status()).isEqualTo(401);
    }

    @Test
    @DisplayName("S11.5 与 login 同桶：改密失败打满 → 第 6 次（旧密码正确）也 429，同 email 登录一并 429")
    void s11_5_sharesLoginBucket() throws Exception {
        JsonNode reg = register("s115@x.com");
        String at = reg.path("accessToken").asText();
        String hashBefore = hashOf("s115@x.com");

        for (int i = 0; i < 5; i++) {
            assertThat(change(at, "wrong-" + i + "-horse-9", NEW).status()).isEqualTo(401);
        }
        Resp blocked = change(at, OLD, NEW);
        assertThat(blocked.status()).as("429 先于凭据校验").isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 900);
        assertThat(hashOf("s115@x.com")).isEqualTo(hashBefore);

        assertThat(sendBody("POST", LOGIN, "{\"email\":\"s115@x.com\",\"password\":\"" + OLD + "\"}").status())
                .as("同桶证据：改密的失败已把该 email 的登录额度用光（爆破改密=爆破密码）").isEqualTo(429);
    }

    @Test
    @DisplayName("S11.6 无 access / refresh 打错端点 / 非 active 状态：沿用入口点 401 与 R9 映射，密码零写入")
    void s11_6_credentialAndStatusGates() throws Exception {
        JsonNode reg = register("s116@x.com");
        String at = reg.path("accessToken").asText();
        String rt = reg.path("refreshToken").asText();
        String hashBefore = hashOf("s116@x.com");

        Resp anonymous = sendBody("POST", CHANGE, CHANGE_BODY);
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(json(anonymous.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp wrongType = sendBody("POST", CHANGE, CHANGE_BODY, "authorization", "Bearer " + rt);
        assertThat(wrongType.status()).isEqualTo(401);
        assertThat(json(wrongType.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        setStatus("s116@x.com", "locked");
        Resp locked = change(at, OLD, NEW);
        assertThat(locked.status()).isEqualTo(423);
        assertThat(json(locked.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");

        setStatus("s116@x.com", "email_unverified");
        Resp unverified = change(at, OLD, NEW);
        assertThat(unverified.status()).isEqualTo(403);
        assertThat(json(unverified.body()).path("code").asText()).isEqualTo("EMAIL_UNVERIFIED");

        setStatus("s116@x.com", "deleted");
        Resp deleted = change(at, OLD, NEW);
        assertThat(deleted.status()).isEqualTo(401);

        assertThat(hashOf("s116@x.com")).as("四种拒绝都没写密码").isEqualTo(hashBefore);
    }
}

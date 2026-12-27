package com.myfirstproject.backend.auth;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;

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
        // 改密前签发的 access 已在 R13 代次闸门下当场作废（旧注释"到 exp 前仍可用"是修复前的事实）；
        // 这里的"全端下线"仍由两条通道共同兑现：rt 全族吊销 + passwordChangedAt 推进（见 s13_1）。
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

    // ===================== R13 凭据代次闸门（add-credential-epoch-gate）=====================

    private static final String ME = "/api/v1/auth/me";
    private static final String LOGOUT = "/api/v1/auth/logout";
    /** 与 JwtAuthFilter 手写封套逐字节对齐：R13 不新增顶层错误码，只新增一条产生该码的路径。 */
    private static final String TOKEN_INVALID_BODY =
            "{\"code\":\"TOKEN_INVALID\",\"message\":\"Session is no longer valid. Please sign in again.\"}";

    private Instant epochOf(String email) {
        Timestamp v = jdbc.queryForObject("SELECT passwordChangedAt FROM users WHERE email = ?",
                Timestamp.class, email);
        return v == null ? null : v.toInstant();
    }

    /** 解 JWT 载荷取 iat（秒）：D3 的 <= 边界必须用票自己的签发时刻来摆，不能靠 sleep 撞秒。 */
    private long iatOf(String jwt) {
        String payload = jwt.split("\\.")[1];
        String padded = payload + "=".repeat((4 - payload.length() % 4) % 4);
        return json(new String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8))
                .path("iat").asLong();
    }

    private void setEpoch(String email, long epochSecond) {
        jdbc.update("UPDATE users SET passwordChangedAt = ? WHERE email = ?",
                Timestamp.from(Instant.ofEpochSecond(epochSecond)), email);
    }

    @Test
    @DisplayName("S13.1 改密后旧 access 立即 401（体与既有失效凭据字节同形）；S13.5 同一张旧票打 logout 仍恒 204")
    void s13_1_oldAccessDiesImmediately() throws Exception {
        JsonNode reg = register("s131@x.com");
        String at = reg.path("accessToken").asText();
        assertThat(send("GET", ME, "authorization", "Bearer " + at).status())
                .as("前置事实：改密前这张票是好的").isEqualTo(200);
        assertThat(epochOf("s131@x.com")).as("D2：注册路径不写代次列").isNull();

        assertThat(change(at, OLD, NEW).status()).isEqualTo(204);
        assertThat(epochOf("s131@x.com")).as("改密成功即推进代次").isNotNull();

        Resp dead = send("GET", ME, "authorization", "Bearer " + at);
        assertThat(dead.status())
                .as("本轮修复的验收点：修复前实测 200，旧 access 还能撑到 exp").isEqualTo(401);
        assertThat(dead.body()).as("不新增顶层错误码，也不对外区分\"被改密废\"与\"自己过期\"")
                .isEqualTo(TOKEN_INVALID_BODY);

        assertThat(send("POST", LOGOUT, "authorization", "Bearer " + at).status())
                .as("S13.5：logout 恒 204 的幂等豁免不因代次判定收缩").isEqualTo(204);
    }

    @Test
    @DisplayName("S13.2 改密后重登的新 access 不被误伤：连打两次 me 均 200")
    void s13_2_newAccessSurvivesAfterChange() throws Exception {
        JsonNode reg = register("s132@x.com");
        String oldAt = reg.path("accessToken").asText();
        assertThat(change(oldAt, OLD, NEW).status()).isEqualTo(204);
        Instant epoch = epochOf("s132@x.com");

        // 越过一个秒边界再重登：iat 只有秒精度，"改密与重登同秒"是 D3 登记在案的误杀边界，
        // 本用例要证的是当代次票可用，不该拿撞秒的运气当证据。同秒方向另有 s13_4 钉死。
        while (Instant.now().getEpochSecond() <= epoch.getEpochSecond()) {
            Thread.onSpinWait();
        }
        Resp login = sendBody("POST", LOGIN, "{\"email\":\"s132@x.com\",\"password\":\"" + NEW + "\"}");
        assertThat(login.status()).isEqualTo(200);
        String newAt = json(login.body()).path("accessToken").asText();

        for (int i = 0; i < 2; i++) {
            assertThat(send("GET", ME, "authorization", "Bearer " + newAt).status())
                    .as("闸门只作废上一代票，不得把当代次票变成周期性 401").isEqualTo(200);
        }
    }

    @Test
    @DisplayName("S13.3 代次列为 NULL（从未改密 / V21 前存量行）的账户行为逐字节不变")
    void s13_3_neverChangedAccountUnaffected() throws Exception {
        JsonNode reg = register("s133@x.com");
        String at = reg.path("accessToken").asText();
        assertThat(epochOf("s133@x.com")).isNull();

        for (int i = 0; i < 2; i++) {
            assertThat(send("GET", ME, "authorization", "Bearer " + at).status())
                    .as("闸门对 NULL 一律不加严").isEqualTo(200);
        }
        // 存量行的等价形状：直连 SQL 造一行没有该列值的账户（insertUser 式漏列已由 SchemaMigrationTest 钉）
        jdbc.update("UPDATE users SET passwordChangedAt = NULL WHERE email = ?", "s133@x.com");
        assertThat(send("GET", ME, "authorization", "Bearer " + at).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("D3 边界取证：代次列落在票的同一秒即判废（<= 而非 <），早一秒则放行（无偏移错误）")
    void s13_4_epochBoundaryIsInclusiveNotExclusive() throws Exception {
        JsonNode reg = register("s134@x.com");
        String at = reg.path("accessToken").asText();
        long iat = iatOf(at);

        setEpoch("s134@x.com", iat);   // 现实场景：改密与这张票的签发落在同一秒
        Resp sameSecond = send("GET", ME, "authorization", "Bearer " + at);
        assertThat(sameSecond.status())
                .as("<= 的取舍方向：宁可误杀一次重登，也不让同秒签发的旧票活到 exp（那是整整 15 分钟）")
                .isEqualTo(401);
        assertThat(sameSecond.body()).isEqualTo(TOKEN_INVALID_BODY);

        setEpoch("s134@x.com", iat - 1);   // 代次早于这张票一秒 = 票是当代次的
        assertThat(send("GET", ME, "authorization", "Bearer " + at).status())
                .as("写成 iat < epoch - 1 之类的偏移错误会在这里红").isEqualTo(200);
    }

    @Test
    @DisplayName("R13 判定顺序：状态码不被代次闸抢先（locked 仍 423），deleted 仍出 AUTH_REQUIRED 同形")
    void s13_5_statusGateStillWinsOrder() throws Exception {
        JsonNode reg = register("s135@x.com");
        String at = reg.path("accessToken").asText();
        long iat = iatOf(at);
        setEpoch("s135@x.com", iat);   // 先让代次闸也判废，看状态裁决是否仍排在前面

        jdbc.update("UPDATE users SET status = 'locked' WHERE email = ?", "s135@x.com");
        Resp locked = send("GET", ME, "authorization", "Bearer " + at);
        assertThat(locked.status()).as("locked 的专属状态码不得被一个更通用的 401 抹掉（R9 S9.5 同构）")
                .isEqualTo(423);
        assertThat(json(locked.body()).path("code").asText()).isEqualTo("ACCOUNT_LOCKED");

        jdbc.update("UPDATE users SET status = 'deleted' WHERE email = ?", "s135@x.com");
        Resp deleted = send("GET", ME, "authorization", "Bearer " + at);
        assertThat(deleted.status()).isEqualTo(401);
        assertThat(json(deleted.body()).path("code").asText())
                .as("S9.3 防探测：deleted 复用入口点 AUTH_REQUIRED 字节，不得改写成 TOKEN_INVALID")
                .isEqualTo("AUTH_REQUIRED");
    }
}

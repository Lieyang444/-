package com.myfirstproject.backend.auth;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R1 注册（spec S1.1–S1.6 同名场景）。 */
class AuthRegisterTest extends AbstractIntegrationTest {

    private static final String URL = "/api/v1/auth/register";

    private Resp register(String emailJson, String password) throws Exception {
        return sendBody("POST", URL, "{\"email\":\"" + emailJson + "\",\"password\":\"" + password + "\"}");
    }

    @Test
    @DisplayName("S1.1 正常：201 {user{id,email,createdAt},accessToken,refreshToken}；trim→lowercase→NFC；无内部字段")
    void s1_1_normal() throws Exception {
        Resp r = register("  Alice@Example.COM ", "correct-horse-9");
        assertThat(r.status()).isEqualTo(201);
        JsonNode n = json(r.body());
        assertThat(n.path("user").path("id").asText()).matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        assertThat(n.path("user").path("email").asText()).isEqualTo("alice@example.com");
        assertThat(n.path("user").path("createdAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        assertThat(n.path("accessToken").asText()).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
        assertThat(n.path("refreshToken").asText()).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
        assertThat(r.body()).doesNotContain("passwordHash").doesNotContain("jti").doesNotContain("familyId");

        // NFC：组合字符 é 规范化为预组合存储与回显
        Resp nfc = register("n\u006F\u0301de@example.com", "correct-horse-9");
        assertThat(nfc.status()).isEqualTo(201);
        assertThat(json(nfc.body()).path("user").path("email").asText()).isEqualTo("n\u00F3de@example.com");
        String stored = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class,
                json(nfc.body()).path("user").path("id").asText());
        assertThat(stored).isEqualTo("n\u00F3de@example.com");
    }

    @Test
    @DisplayName("S1.2 重复：规范化后同 email（大小写/空白差异）→ 409 EMAIL_TAKEN + fieldErrors.email")
    void s1_2_duplicate() throws Exception {
        assertThat(register("alice@x.com", "correct-horse-9").status()).isEqualTo(201);
        Resp dup = register("  ALICE@X.com  ", "another-pass-1");
        assertThat(dup.status()).isEqualTo(409);
        JsonNode n = json(dup.body());
        assertThat(n.path("code").asText()).isEqualTo("EMAIL_TAKEN");
        assertThat(n.path("fieldErrors").get(0).path("field").asText()).isEqualTo("email");
    }

    @Test
    @DisplayName("S1.3 email 非法：格式不符或 >254 → 400 VALIDATION_FAILED（field=email）")
    void s1_3_invalidEmail() throws Exception {
        Resp bad = register("not-an-email", "correct-horse-9");
        assertThat(bad.status()).isEqualTo(400);
        JsonNode n = json(bad.body());
        assertThat(n.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(n.path("fieldErrors").get(0).path("field").asText()).isEqualTo("email");

        Resp longEmail = register("a".repeat(248) + "@ex.com", "correct-horse-9"); // 255 字符 > 254
        assertThat(longEmail.status()).isEqualTo(400);
        assertThat(json(longEmail.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("email");
    }

    @Test
    @DisplayName("S1.4 密码 8–72 Unicode 码点（代理对计 1）；不强制复杂度；越界 400 field=password")
    void s1_4_passwordBounds() throws Exception {
        assertThat(register("pw@x.com", "åbcdefg").status()).isEqualTo(400);   // 7 码点
        assertThat(json(register("pw@x.com", "p".repeat(73)).body()).path("fieldErrors").get(0)
                .path("field").asText()).isEqualTo("password");               // 73 ASCII 越界
        assertThat(register("pw@x.com", "abcdefgh").status()).isEqualTo(201);  // 8 码点下界 + 零复杂度
        // 码点语义（length()>72 的 UTF-16 单元数不得算越界）：37 枚 emoji = 74 UTF-16 单元、37 码点
        assertThat(register("emoji@x.com", "🧭".repeat(37)).status()).isEqualTo(201);
        // 72 码点（36 emoji + 36 ASCII = 108 UTF-16 单元）恰在界内；73 码点越界
        assertThat(register("edge@x.com", "🧭".repeat(36) + "p".repeat(36)).status()).isEqualTo(201);
        assertThat(register("edge@x.com", "🧭".repeat(37) + "p".repeat(36)).status()).isEqualTo(400);
    }

    @Test
    @DisplayName("S1.5 未知字段（userId/role）→ 400 UNKNOWN_FIELD（全局契约，越权注入由设计拒绝）")
    void s1_5_unknownField() throws Exception {
        Resp r = sendBody("POST", URL,
                "{\"email\":\"u@x.com\",\"password\":\"correct-horse-9\",\"role\":\"admin\"}");
        assertThat(r.status()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(n.path("fieldErrors").get(0).path("field").asText()).isEqualTo("role");

        Resp byUserId = sendBody("POST", URL,
                "{\"userId\":\"00000000-0000-7000-8000-000000000000\",\"email\":\"u@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(byUserId.status()).isEqualTo(400);
        assertThat(json(byUserId.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
    }

    @Test
    @DisplayName("S1.6 同 IP >10 次/小时 → 429 + Retry-After；限流先于体解析（垃圾体也 429，全局判定序）")
    void s1_6_registerRateLimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(register("flood" + i + "@x.com", "correct-horse-9").status()).isEqualTo(201);
        }
        Resp blocked = register("flood11@x.com", "correct-horse-9");
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 3600);

        Resp garbageWhileLimited = sendBody("POST", URL, "{not json");
        assertThat(garbageWhileLimited.status()).isEqualTo(429); // 判定序：限流 429 先于 MALFORMED
    }

    @Test
    @DisplayName("坏 JSON/空体 → 400 MALFORMED_REQUEST（同一封套）")
    void malformedBodyEnvelope() throws Exception {
        Resp garbage = sendBody("POST", URL, "{oops");
        assertThat(garbage.status()).isEqualTo(400);
        assertThat(json(garbage.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");

        Resp empty = send("POST", URL, "content-type", "application/json");
        assertThat(empty.status()).isEqualTo(400);
        assertThat(json(empty.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
    }
}

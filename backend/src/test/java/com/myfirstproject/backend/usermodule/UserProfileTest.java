package com.myfirstproject.backend.usermodule;

import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** add-user-module R1：个人中心 GET|PATCH /api/v1/users/me/profile 与 GET /api/v1/users/search。 */
class UserProfileTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register(String prefix) throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-um" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static ArrayList<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    private void seedTag(String slug) {
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, ?, ?)",
                UUID.randomUUID().toString(), slug, slug);
    }

    @Test
    void s1_1_profileUpsertAndClear() throws Exception {
        Session a = register("profile");
        seedTag("museums");
        seedTag("landmarks");
        String url = "/api/v1/users/me/profile";
        String auth = "authorization", bearer = "Bearer " + a.accessToken();

        Resp initial = send("GET", url, auth, bearer);
        assertThat(initial.status()).as(initial.body()).isEqualTo(200);
        assertThat(keys(json(initial.body()))).containsExactly("nickname", "bio", "avatarUrl", "interestTags");
        assertThat(json(initial.body()).path("interestTags")).isEmpty();

        Resp put = sendBody("PATCH", url,
                "{\"nickname\":\"  阿岚  \",\"bio\":\"爱逛博物馆\",\"avatarUrl\":\"https://example.com/a.png\","
                        + "\"interestTags\":[\"landmarks\",\"museums\"]}", auth, bearer);
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        JsonNode saved = json(put.body());
        assertThat(keys(saved)).containsExactly("nickname", "bio", "avatarUrl", "interestTags");
        assertThat(saved.path("nickname").asString()).isEqualTo("阿岚");
        assertThat(saved.path("bio").asString()).isEqualTo("爱逛博物馆");
        assertThat(saved.path("avatarUrl").asString()).isEqualTo("https://example.com/a.png");
        assertThat(saved.path("interestTags")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_interest_tags WHERE userId = ?",
                Integer.class, a.userId())).isEqualTo(2);

        Resp cleared = sendBody("PATCH", url, "{\"bio\":null,\"interestTags\":[]}", auth, bearer);
        assertThat(cleared.status()).as(cleared.body()).isEqualTo(200);
        assertThat(json(cleared.body()).path("bio").isNull()).isTrue();
        assertThat(json(cleared.body()).path("interestTags")).isEmpty();
        assertThat(json(cleared.body()).path("nickname").asString()).isEqualTo("阿岚");
        assertThat(json(cleared.body()).path("avatarUrl").asString()).isEqualTo("https://example.com/a.png");
        assertThat(json(send("GET", url, auth, bearer).body())).isEqualTo(json(cleared.body()));
    }

    @Test
    void s1_2_validationAndOwnership() throws Exception {
        Session a = register("valid");
        String url = "/api/v1/users/me/profile";
        String auth = "authorization", bearer = "Bearer " + a.accessToken();

        String[] badBodies = {
                "{\"nickname\":\"   \"}",
                "{\"bio\":\"" + "x".repeat(301) + "\"}",
                "{\"avatarUrl\":\"http://example.com/a.png\"}",
                "{\"interestTags\":[\"unknown-tag\"]}",
                "{\"userId\":\"" + a.userId() + "\"}",
                "{bad"
        };
        String[] expected = {
                "VALIDATION_FAILED", "VALIDATION_FAILED", "VALIDATION_FAILED",
                "VALIDATION_FAILED", "UNKNOWN_FIELD", "MALFORMED_REQUEST"
        };
        for (int i = 0; i < badBodies.length; i++) {
            Resp r = sendBody("PATCH", url, badBodies[i], auth, bearer);
            assertThat(r.status()).as(r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo(expected[i]);
        }
        assertThat(json(sendBody("PATCH", url, "{\"interestTags\":[\"unknown-tag\"]}", auth, bearer).body())
                .path("fieldErrors").toString()).contains("TAG_UNKNOWN");
        assertThat(send("GET", url).status()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/users/search?q=a").status()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE nickname IS NOT NULL",
                Integer.class)).isZero();
    }

    @Test
    void s1_3_userSearchExcludesSelfAndCapsAtTwenty() throws Exception {
        Session me = register("searchme");
        seedTag("museums");
        assertThat(sendBody("PATCH", "/api/v1/users/me/profile", "{\"nickname\":\"阿岚本人\"}",
                "authorization", "Bearer " + me.accessToken()).status()).isEqualTo(200);
        for (int i = 0; i < 25; i++) {
            java.time.LocalDateTime now = java.time.LocalDateTime.now();
            jdbc.update("INSERT INTO users (id, email, passwordHash, nickname, avatarUrl, createdAt, updatedAt)"
                            + " VALUES (?, ?, '$argon2id$x$y$stub', ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), "peer-um" + i + "@x.com",
                    "阿岚旅伴" + i, "https://example.com/" + i + ".png", now, now);
        }
        Resp found = send("GET", "/api/v1/users/search?q=" + java.net.URLEncoder.encode("阿岚",
                java.nio.charset.StandardCharsets.UTF_8), "authorization", "Bearer " + me.accessToken());
        assertThat(found.status()).as(found.body()).isEqualTo(200);
        JsonNode items = json(found.body()).path("items");
        assertThat(items).hasSize(20);
        assertThat(keys(json(found.body()))).containsExactly("items");
        assertThat(keys(items.get(0))).containsExactly("id", "nickname", "avatarUrl");
        assertThat(items.toString()).doesNotContain(me.userId());
        assertThat(send("GET", "/api/v1/users/search?q=", "authorization", "Bearer " + me.accessToken()).status())
                .isEqualTo(400);
    }
}

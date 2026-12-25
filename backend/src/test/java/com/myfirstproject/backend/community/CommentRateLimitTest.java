package com.myfirstproject.backend.community;

import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * community spec R6 的成本护栏：评论是唯一能灌内容的面，故单独一把桶、键=userId（design D9）。
 * 独立类 + 小阈值覆盖，不污染默认阈值（WaitlistRateLimitTest 同法）。
 * 键是凭证而不是 IP，所以"换 token 就能绕"这件事不存在——同用户换 IP 也照样挡。
 */
@TestPropertySource(properties = "app.rate-limit.comment-per-min=2")
class CommentRateLimitTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";

    private String register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("accessToken").asString();
    }

    private String insertPost() {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, 't', 'b', 'open', 0, ?, ?, ?)", id, now, now, now);
        return id;
    }

    @Test
    @DisplayName("每用户 2 条/分（覆盖值）→ 第 3 条 429 RATE_LIMITED + Retry-After，且被拒不落库")
    void userBucketGuardsCommentWrites() throws Exception {
        String token = register("c-rl@x.com");
        String postId = insertPost();

        for (int i = 1; i <= 2; i++) {
            Resp ok = sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"c" + i + "\"}",
                    "authorization", "Bearer " + token);
            assertThat(ok.status()).as(ok.body()).isEqualTo(201);
        }
        Resp blocked = sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"c3\"}",
                "authorization", "Bearer " + token);
        assertThat(blocked.status()).isEqualTo(429);
        JsonNode body = json(blocked.body());
        assertThat(body.path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments", Integer.class))
                .as("限流在解析与入库之前发生：被拒的评论不留痕").isEqualTo(2);

        // 桶键是 userId 不是 IP：换 IP（伪造 XFF）换帖都仍在同一把桶里
        Resp spoofed = sendBody("POST", "/api/v1/posts/" + insertPost() + "/comments", "{\"content\":\"c4\"}",
                "authorization", "Bearer " + token, "x-forwarded-for", "203.0.113.9");
        assertThat(spoofed.status()).as(spoofed.body()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("读侧不挂新桶：写侧被限流后，游客与作者仍能读评论列表（限流只挡灌入）")
    void readsStayOpenThroughWriteThrottle() throws Exception {
        String token = register("c-rl-read@x.com");
        String postId = insertPost();
        sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"a\"}",
                "authorization", "Bearer " + token);
        sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"b\"}",
                "authorization", "Bearer " + token);
        assertThat(sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"c\"}",
                "authorization", "Bearer " + token).status()).isEqualTo(429);

        Resp list = send("GET", "/api/v1/posts/" + postId + "/comments");
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        assertThat(json(list.body()).path("data").path("total").asLong()).isEqualTo(2);
    }
}

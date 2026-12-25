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
 * community spec R9/R10 的成本护栏：vote 与 favorite <b>共用一把</b> engagement 桶（design D9）。
 * 共用不是省事——要刷的人两面轮着用，分桶等于把额度翻倍，还顺便教会他轮换。
 * 独立类 + 小阈值覆盖，不动默认 60（CommentRateLimitTest 同法）。
 */
@TestPropertySource(properties = "app.rate-limit.engagement-per-min=3")
class EngagementRateLimitTest extends AbstractIntegrationTest {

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

    private Resp vote(String token, String postId, String value) throws Exception {
        return sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"" + value + "\"}",
                "authorization", "Bearer " + token);
    }

    private Resp fav(String token, String postId) throws Exception {
        return send("POST", "/api/v1/posts/" + postId + "/favorite", "authorization", "Bearer " + token);
    }

    @Test
    @DisplayName("vote 与 favorite 同桶：三个面用完配额后第四个 429，被拒不落库；换 IP 仍在同一把桶")
    void voteAndFavoriteShareOneUserBucket() throws Exception {
        String token = register("e-rl@x.com");
        String p1 = insertPost();
        String p2 = insertPost();

        assertThat(vote(token, p1, "up").status()).isEqualTo(200);      // 桶 1/3
        assertThat(fav(token, p2).status()).isEqualTo(201);             // 桶 2/3
        assertThat(vote(token, p2, "down").status()).isEqualTo(200);    // 桶 3/3

        Resp blocked = fav(token, p1);
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        JsonNode body = json(blocked.body());
        assertThat(body.path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_favorites", Integer.class))
                .as("限流在写库之前发生：被拒的收藏不留痕").isEqualTo(1);

        // 撤回侧同门：限流须覆盖四个写面，否则"删了再投"就是现成的绕过口
        Resp blockedWithdraw = send("DELETE", "/api/v1/posts/" + p1 + "/vote", "authorization", "Bearer " + token);
        assertThat(blockedWithdraw.status()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isEqualTo(2);

        // 键是 userId 不是 IP：伪造 XFF 换不了桶
        Resp spoofed = sendBody("PUT", "/api/v1/posts/" + p1 + "/vote", "{\"value\":\"up\"}",
                "authorization", "Bearer " + token, "x-forwarded-for", "203.0.113.9");
        assertThat(spoofed.status()).as(spoofed.body()).isEqualTo(429);

        // 桶按用户分，不是全局一把：别人此刻照常参与
        String other = register("e-rl-other@x.com");
        assertThat(vote(other, p1, "up").status()).as("同帖不同人不共享配额").isEqualTo(200);
    }

    @Test
    @DisplayName("读侧不挂新桶：写侧被限流后仍可读自己的收藏（护栏只挡写，不惩罚已经在读的人）")
    void readsStayOpenThroughWriteThrottle() throws Exception {
        String token = register("e-rl-read@x.com");
        String p1 = insertPost();
        String p2 = insertPost();
        assertThat(fav(token, p1).status()).isEqualTo(201);
        assertThat(fav(token, p2).status()).isEqualTo(201);
        assertThat(vote(token, p1, "up").status()).isEqualTo(200);
        assertThat(fav(token, p1).status()).as("配额已尽").isEqualTo(429);

        Resp list = send("GET", "/api/v1/users/me/favorites", "authorization", "Bearer " + token);
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        assertThat(json(list.body()).path("data").path("total").asLong()).isEqualTo(2);
    }
}

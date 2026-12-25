package com.myfirstproject.backend.community;

import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-community-engagement tasks 4.3：{@code GET /api/v1/posts/{id}/engagement}（R10 我的状态）。
 * 这条读面存在的理由是<b>把"我"与"帖"分离</b>：详情 {@code GET /posts/{id}} 匿名可缓存
 * （带 s-maxage=60），一旦把 myVote/favorited 塞进去，CDN 就会把别人的状态发给所有人；
 * 拆成带 Bearer 的独立端点，才能既缓存公共计数又让前端精确回填当前用户的按钮态。
 */
class EngagementTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private record Session(String userId, String accessToken) {
    }

    private Session register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private String insertPost() {
        return insertPost("open");
    }

    private String insertPost(String status) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', ?, 0, ?, ?, ?)", id, status, now, now, now);
        return id;
    }

    private Resp engagement(Session s, String postId) throws Exception {
        return send("GET", "/api/v1/posts/" + postId + "/engagement",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private void vote(Session s, String postId, String value) throws Exception {
        Resp r = sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"" + value + "\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    private void fav(Session s, String postId) throws Exception {
        Resp r = send("POST", "/api/v1/posts/" + postId + "/favorite",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isBetween(200, 201);
    }

    @Test
    @DisplayName("R10 我的状态：精确键集 {myVote,favorited}；未参与时为 null/false；改票与撤回实时反映")
    void reflectsOnlyMyOwnEngagementState() throws Exception {
        Session me = register("e-me@x.com");
        Session other = register("e-other@x.com");
        String postId = insertPost();

        JsonNode initial = json(engagement(me, postId).body());
        assertThat(initial.propertyNames()).containsExactly("code", "message", "data");
        assertThat(initial.path("data").propertyNames()).containsExactly("myVote", "favorited");
        assertThat(initial.path("data").path("myVote").isNull()).isTrue();
        assertThat(initial.path("data").path("favorited").asBoolean()).isFalse();

        // 别人的参与不串到我这里
        vote(other, postId, "down");
        fav(other, postId);
        assertThat(json(engagement(me, postId).body()).path("data").path("myVote").isNull()).isTrue();
        assertThat(json(engagement(me, postId).body()).path("data").path("favorited").asBoolean()).isFalse();

        vote(me, postId, "up");
        fav(me, postId);
        JsonNode both = json(engagement(me, postId).body()).path("data");
        assertThat(both.path("myVote").asString()).isEqualTo("up");
        assertThat(both.path("favorited").asBoolean()).isTrue();

        vote(me, postId, "down");
        Resp unf = send("DELETE", "/api/v1/posts/" + postId + "/favorite",
                AUTHORIZATION, "Bearer " + me.accessToken());
        assertThat(unf.status()).isEqualTo(204);
        JsonNode switched = json(engagement(me, postId).body()).path("data");
        assertThat(switched.path("myVote").asString()).isEqualTo("down");
        assertThat(switched.path("favorited").asBoolean()).isFalse();

        assertThat(send("DELETE", "/api/v1/posts/" + postId + "/vote",
                AUTHORIZATION, "Bearer " + me.accessToken()).status()).isEqualTo(204);
        assertThat(json(engagement(me, postId).body()).path("data").path("myVote").isNull()).isTrue();
    }

    @Test
    @DisplayName("凭据与帖子门：无 Bearer 401 AUTH_REQUIRED；三态 404 与详情字节同形")
    void requiresBearerAndSharesPostGate() throws Exception {
        Session me = register("e-gate@x.com");
        String postId = insertPost();

        Resp anon = send("GET", "/api/v1/posts/" + postId + "/engagement");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");

        String offline = insertPost("offline");
        Resp off = engagement(me, offline);
        Resp ghost = engagement(me, UUID.randomUUID().toString());
        Resp junk = engagement(me, "not-a-uuid");
        assertThat(off.status()).isEqualTo(ghost.status()).isEqualTo(junk.status()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("POST_NOT_FOUND");
        assertThat(send("GET", "/api/v1/posts/" + offline).body())
                .as("与公开详情 404 字节同形（D7）").isEqualTo(ghost.body());
        assertThat(ghost.body()).isEqualTo(junk.body());
    }
}

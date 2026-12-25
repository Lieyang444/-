package com.myfirstproject.backend.community;

import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-community-engagement tasks 3.1：投票（community spec R9）。
 * 一条主线：<b>"一人一票"的事实源是复合主键 (userId, postId) 本身</b>，不是"先查后写"——
 * 所以赞踩互斥切换是同一行的 value 覆盖（S9.2），并发/重复提交长不出第二行（design D3）。
 */
class VoteTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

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

    private Resp vote(String token, String postId, String jsonBody) throws Exception {
        return sendBody("PUT", "/api/v1/posts/" + postId + "/vote", jsonBody, AUTHORIZATION, "Bearer " + token);
    }

    @Test
    @DisplayName("S9.1 首次点赞：200 {value:up} 且明细恰一行")
    void firstUpVote() throws Exception {
        String token = register("v-up@x.com");
        String postId = insertPost();

        Resp r = vote(token, postId, "{\"value\":\"up\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(body.propertyNames()).containsExactly("code", "message", "data");
        assertThat(body.path("data").propertyNames()).containsExactly("value");
        assertThat(body.path("data").path("value").asString()).isEqualTo("up");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM post_votes WHERE postId = ?", String.class, postId))
                .isEqualTo("up");
    }

    @Test
    @DisplayName("S9.2 改点踩：仍只有一行且 value=down（互斥切换由同一行覆盖，不出现 up+down 两行）")
    void switchingIsExclusive() throws Exception {
        String token = register("v-switch@x.com");
        String postId = insertPost();
        assertThat(vote(token, postId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        String firstCreatedAt = jdbc.queryForObject("SELECT createdAt FROM post_votes WHERE postId = ?",
                String.class, postId);

        Resp down = vote(token, postId, "{\"value\":\"down\"}");
        assertThat(down.status()).as(down.body()).isEqualTo(200);
        assertThat(json(down.body()).path("data").path("value").asString()).isEqualTo("down");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes WHERE postId = ?", Integer.class, postId))
                .as("改票不是插新行").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM post_votes WHERE postId = ?", String.class, postId))
                .isEqualTo("down");
        assertThat(jdbc.queryForObject("SELECT createdAt FROM post_votes WHERE postId = ?", String.class, postId))
                .as("createdAt 语义是首次投票时间，改票不刷新（V14 注释）").isEqualTo(firstCreatedAt);

        assertThat(vote(token, postId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes WHERE postId = ?", Integer.class, postId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("S9.3 撤回幂等：投过删一次 204、再删仍 204；从没投过删也 204")
    void withdrawIsIdempotent() throws Exception {
        String token = register("v-wd@x.com");
        String postId = insertPost();
        assertThat(vote(token, postId, "{\"value\":\"up\"}").status()).isEqualTo(200);

        Resp first = send("DELETE", "/api/v1/posts/" + postId + "/vote", AUTHORIZATION, "Bearer " + token);
        assertThat(first.status()).as(first.body()).isEqualTo(204);
        assertThat(first.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isZero();

        Resp second = send("DELETE", "/api/v1/posts/" + postId + "/vote", AUTHORIZATION, "Bearer " + token);
        assertThat(second.status()).as("不因'本来没有票'而报错").isEqualTo(204);

        Resp neverVoted = send("DELETE", "/api/v1/posts/" + insertPost() + "/vote", AUTHORIZATION, "Bearer " + token);
        assertThat(neverVoted.status()).isEqualTo(204);
    }

    @Test
    @DisplayName("票是按 (用户,帖) 各自一行：换帖换人都不互相覆盖")
    void votesArePerUserPerPost() throws Exception {
        String a = register("v-a@x.com");
        String b = register("v-b@x.com");
        String p1 = insertPost();
        String p2 = insertPost();

        assertThat(vote(a, p1, "{\"value\":\"up\"}").status()).isEqualTo(200);
        assertThat(vote(a, p2, "{\"value\":\"down\"}").status()).isEqualTo(200);
        assertThat(vote(b, p1, "{\"value\":\"down\"}").status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes WHERE postId = ? AND value = 'up'",
                Integer.class, p1)).isEqualTo(1);
    }

    @Test
    @DisplayName("S9.4 取值与凭据：value 缺失/非法/非串 → 400 field=value；非对象、白名单外字段、无 Bearer")
    void validatesValueAndCredentials() throws Exception {
        String token = register("v-bad@x.com");
        String postId = insertPost();

        for (String body : new String[] {"{}", "{\"value\":\"maybe\"}", "{\"value\":1}", "{\"value\":null}",
                "{\"value\":\"UP\"}"}) {
            Resp r = vote(token, postId, body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("value");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isZero();

        Resp unknown = vote(token, postId, "{\"value\":\"up\",\"userId\":\"injected\"}");
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        Resp malformed = vote(token, postId, "{");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
        Resp notObject = vote(token, postId, "\"up\"");
        assertThat(notObject.status()).isEqualTo(400);
        assertThat(json(notObject.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        Resp anonPut = vote(null, postId, "{\"value\":\"up\"}");
        assertThat(anonPut.status()).isEqualTo(401);
        assertThat(json(anonPut.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        assertThat(send("DELETE", "/api/v1/posts/" + postId + "/vote").status()).isEqualTo(401);
    }

    @Test
    @DisplayName("S9.4/S6.5 帖子三态（offline/不存在/非法 id）→ 与详情端点字节同形 404 POST_NOT_FOUND")
    void postStatesAreIndistinguishable() throws Exception {
        String token = register("v-gate@x.com");
        String offline = insertPost();
        jdbc.update("UPDATE posts SET status = 'offline' WHERE id = ?", offline);

        String offlineBody = vote(token, offline, "{\"value\":\"up\"}").body();
        Resp ghost = vote(token, UUID.randomUUID().toString(), "{\"value\":\"up\"}");
        Resp junk = vote(token, "not-a-uuid", "{\"value\":\"up\"}");
        assertThat(offlineBody).isEqualTo(ghost.body()).isEqualTo(junk.body());
        for (Resp r : new Resp[] {ghost, junk}) {
            assertThat(r.status()).isEqualTo(404);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("POST_NOT_FOUND");
        }
        assertThat(send("DELETE", "/api/v1/posts/" + offline + "/vote", AUTHORIZATION, "Bearer " + token).body())
                .as("撤回侧同门").isEqualTo(ghost.body());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes", Integer.class)).isZero();
    }
}

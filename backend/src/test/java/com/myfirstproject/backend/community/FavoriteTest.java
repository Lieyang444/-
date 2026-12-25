package com.myfirstproject.backend.community;

import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-community-engagement tasks 3.3：收藏（community spec R10）。
 * 两条主线：① 幂等由复合 PK 撞键得出（首次 201、重复 200，表内恒一行）；
 * ② "我的收藏"的 {@code total} 与列表同一条 JOIN——下线帖既不出现也不计数，
 * 不允许出现"分页说 21 条、列表只出 20 条"的错觉（design D11）。
 */
class FavoriteTest extends AbstractIntegrationTest {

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

    private String insertPost(String title, String bodyMd) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'open', 7, ?, ?, ?)", id, title, bodyMd, now, now, now);
        return id;
    }

    private String insertPost() {
        return insertPost("t", "b");
    }

    private Resp fav(Session s, String postId) throws Exception {
        return send("POST", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, "Bearer " + s.accessToken());
    }

    @Test
    @DisplayName("S10.1 首次 201 alreadyFavorited:false、重复 200 true，表内仍一行（幂等由 PK 给出）")
    void firstThenRepeatIsIdempotent() throws Exception {
        Session token = register("f-idx@x.com");
        String postId = insertPost();

        Resp first = fav(token, postId);
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        JsonNode body = json(first.body());
        assertThat(body.propertyNames()).containsExactly("code", "message", "data");
        assertThat(body.path("data").propertyNames()).containsExactly("alreadyFavorited");
        assertThat(body.path("data").path("alreadyFavorited").asBoolean()).isFalse();

        Resp again = fav(token, postId);
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(json(again.body()).path("data").propertyNames()).containsExactly("alreadyFavorited");
        assertThat(json(again.body()).path("data").path("alreadyFavorited").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_favorites", Integer.class))
                .as("重复收藏不是第二行").isEqualTo(1);
    }

    @Test
    @DisplayName("S10.2 取消收藏幂等：删一次 204、再删仍 204；从没收藏过也 204")
    void unfavoriteIsIdempotent() throws Exception {
        Session token = register("f-unf@x.com");
        String postId = insertPost();
        assertThat(fav(token, postId).status()).isEqualTo(201);

        Resp first = send("DELETE", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, "Bearer " + token.accessToken());
        assertThat(first.status()).as(first.body()).isEqualTo(204);
        assertThat(first.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_favorites", Integer.class)).isZero();
        assertThat(send("DELETE", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, "Bearer " + token.accessToken()).status())
                .isEqualTo(204);
        assertThat(send("DELETE", "/api/v1/posts/" + insertPost() + "/favorite", AUTHORIZATION, "Bearer " + token.accessToken())
                .status()).isEqualTo(204);
    }

    @Test
    @DisplayName("S10.3 我的收藏：投影键集恰好、favoritedAt DESC，下线帖不出现在列表也不计入 total")
    void myListDropsOfflinePostsWithMatchingTotal() throws Exception {
        Session token = register("f-list@x.com");
        String p1 = insertPost("第一帖", "一".repeat(200));
        String p2 = insertPost("第二帖", "短正文");
        String p3 = insertPost("下线帖", "b");

        assertThat(fav(token, p1).status()).isEqualTo(201);
        assertThat(fav(token, p2).status()).isEqualTo(201);
        assertThat(fav(token, p3).status()).isEqualTo(201);
        assertThat(fav(register("f-other@x.com"), p1).status()).isEqualTo(201); // 别人的收藏不串
        // 时间线必须是"先收着、后下线"（D11：下线不删收藏行）——反过来根本收不了（写侧有门，S10.4）
        jdbc.update("UPDATE posts SET status = 'offline' WHERE id = ?", p3);

        // DATETIME(3) 同毫秒会让 DESC 失去确定性：显式钉收藏时刻（p1 最早、p3 最新）
        LocalDateTime t0 = LocalDateTime.of(2026, 3, 1, 0, 0, 0);
        String[] order = {p1, p2, p3};
        for (int i = 0; i < order.length; i++) {
            jdbc.update("UPDATE post_favorites SET createdAt = ? WHERE userId = ? AND postId = ?",
                    t0.plusMinutes(i), token.userId(), order[i]);
        }

        Resp list = send("GET", "/api/v1/users/me/favorites?page=1&size=20", AUTHORIZATION, "Bearer " + token.accessToken());
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode data = json(list.body()).path("data");
        assertThat(data.propertyNames()).containsExactly("list", "total", "page", "size");
        assertThat(data.path("total").asLong()).as("下线帖不计入 total（同一条 JOIN）").isEqualTo(2);
        assertThat(data.path("list")).hasSize(2);
        assertThat(data.path("list").get(0).propertyNames()).containsExactly("postId", "title", "excerpt",
                "replyCount", "publishedAt", "favoritedAt");
        assertThat(data.path("list").get(0).path("postId").asString()).as("favoritedAt DESC").isEqualTo(p2);
        assertThat(data.path("list").get(1).path("postId").asString()).isEqualTo(p1);
        assertThat(data.path("list").get(1).path("title").asString()).isEqualTo("第一帖");
        assertThat(data.path("list").get(1).path("replyCount").asInt()).isEqualTo(7);
        assertThat(data.path("list").get(1).path("excerpt").asString())
                .as("excerpt 复用 home 热帖流口径：前 160 码点 + 省略号").endsWith("…").hasSize(161);
        assertThat(data.path("list").get(1).path("favoritedAt").asString())
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        assertThat(data.path("list").toString()).doesNotContain(p3);

        Resp page2 = send("GET", "/api/v1/users/me/favorites?page=2&size=1", AUTHORIZATION, "Bearer " + token.accessToken());
        JsonNode p2data = json(page2.body()).path("data");
        assertThat(p2data.path("total").asLong()).isEqualTo(2);
        assertThat(p2data.path("list")).hasSize(1);
        assertThat(p2data.path("list").get(0).path("postId").asString()).isEqualTo(p1);

        assertThat(json(send("GET", "/api/v1/users/me/favorites?size=999", AUTHORIZATION, "Bearer " + token.accessToken()).body())
                .path("data").path("size").asInt()).isEqualTo(50);
        Resp junk = send("GET", "/api/v1/users/me/favorites?page=abc", AUTHORIZATION, "Bearer " + token.accessToken());
        assertThat(junk.status()).isEqualTo(400);
        assertThat(json(junk.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("page");
    }

    @Test
    @DisplayName("空收藏返回空列表而不是 404；帖子三态同形 404 POST_NOT_FOUND")
    void emptyListAndPostGate() throws Exception {
        Session token = register("f-empty@x.com");
        Resp empty = send("GET", "/api/v1/users/me/favorites", AUTHORIZATION, "Bearer " + token.accessToken());
        assertThat(empty.status()).as(empty.body()).isEqualTo(200);
        JsonNode data = json(empty.body()).path("data");
        assertThat(data.path("list")).isEmpty();
        assertThat(data.path("total").asLong()).isZero();

        String offline = insertPost();
        jdbc.update("UPDATE posts SET status = 'offline' WHERE id = ?", offline);
        String offlineBody = fav(token, offline).body();
        Resp ghost = fav(token, UUID.randomUUID().toString());
        Resp junkShape = fav(token, "not-a-uuid");
        assertThat(offlineBody).isEqualTo(ghost.body()).isEqualTo(junkShape.body());
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("POST_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_favorites", Integer.class)).isZero();
    }

    @Test
    @DisplayName("三个面都要 Bearer：无 token 的 POST/DELETE/GET me 一律 401 AUTH_REQUIRED")
    void allThreeFacesRequireBearer() throws Exception {
        String postId = insertPost();
        Resp post = send("POST", "/api/v1/posts/" + postId + "/favorite");
        assertThat(post.status()).isEqualTo(401);
        assertThat(json(post.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        assertThat(send("DELETE", "/api/v1/posts/" + postId + "/favorite").status()).isEqualTo(401);
        Resp me = send("GET", "/api/v1/users/me/favorites");
        assertThat(me.status()).isEqualTo(401);
        assertThat(json(me.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

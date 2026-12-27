package com.myfirstproject.backend.usermodule;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** add-user-module R2：通知读面与三类参与面九个写钩子的端到端集成。 */
class NotificationTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register(String prefix) throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-nt" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static ArrayList<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    private String post(String ownerId) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, userId, authorType, status, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, 'title', 'body', ?, 'user', 'open', ?, ?, ?)",
                id, ownerId, now, now, now);
        return id;
    }

    private String article(String ownerId) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO articles (id, authorId, title, content, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'title', 'body', 'published', ?, ?)",
                id, ownerId, now, now);
        return id;
    }

    private String[] attraction(String slug) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Spot', ?, 'CN-BJ', 'published', ?, ?)", id, slug, now, now);
        return new String[]{id, slug};
    }

    @Test
    void s2_1_eightInteractionTypesAndNoSelfNotification() throws Exception {
        Session a = register("owner");
        Session b = register("actor");
        String aa = "authorization", ba = "Bearer " + a.accessToken();
        String bb = "authorization", bearerB = "Bearer " + b.accessToken();
        String postId = post(a.userId());
        String articleId = article(a.userId());
        String[] spot = attraction("notify-spot");
        jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                        + " VALUES (?, ?, 0, ?)", spot[0], postId, LocalDateTime.now());

        assertThat(sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}", bb, bearerB).status())
                .isEqualTo(200);
        assertThat(sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"nice\"}",
                bb, bearerB).status()).isEqualTo(201);
        assertThat(send("POST", "/api/v1/posts/" + postId + "/favorite", bb, bearerB).status()).isEqualTo(201);
        assertThat(sendBody("PUT", "/api/v1/articles/" + articleId + "/vote", "{\"value\":\"up\"}",
                bb, bearerB).status()).isEqualTo(200);
        assertThat(sendBody("POST", "/api/v1/articles/" + articleId + "/comments", "{\"content\":\"nice\"}",
                bb, bearerB).status()).isEqualTo(201);
        assertThat(send("POST", "/api/v1/articles/" + articleId + "/favorite", bb, bearerB).status()).isEqualTo(201);
        assertThat(sendBody("POST", "/api/v1/attractions/" + spot[1] + "/comments", "{\"content\":\"nice\"}",
                bb, bearerB).status()).isEqualTo(201);
        assertThat(send("POST", "/api/v1/attractions/" + spot[1] + "/favorite", bb, bearerB).status())
                .isEqualTo(201);
        // 自己给自己点赞不产生通知
        assertThat(sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}", aa, ba).status())
                .isEqualTo(200);

        Resp count = send("GET", "/api/v1/notifications/unread-count", aa, ba);
        assertThat(count.status()).as(count.body()).isEqualTo(200);
        assertThat(keys(json(count.body()))).containsExactly("unreadCount");
        assertThat(json(count.body()).path("unreadCount").asInt()).isEqualTo(8);

        Resp list = send("GET", "/api/v1/notifications", aa, ba);
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode body = json(list.body());
        assertThat(keys(body)).containsExactly("list", "total", "page", "size");
        assertThat(body.path("total").asInt()).isEqualTo(8);
        assertThat(body.path("list")).hasSize(8);
        assertThat(keys(body.path("list").get(0))).containsExactly("id", "type", "actorId", "actorNickname",
                "actorAvatarUrl", "targetType", "targetId", "read", "createdAt");
        assertThat(body.path("list").toString()).contains("POST_VOTE", "POST_COMMENT", "POST_FAVORITE",
                "ARTICLE_VOTE", "ARTICLE_COMMENT", "ARTICLE_FAVORITE", "ATTRACTION_COMMENT", "ATTRACTION_FAVORITE");
        assertThat(body.path("list").toString()).doesNotContain("\"actorId\":\"" + a.userId() + "\"");
        assertThat(send("GET", "/api/v1/notifications?unreadOnly=true", aa, ba).status()).isEqualTo(200);
        assertThat(json(send("GET", "/api/v1/notifications?unreadOnly=true", aa, ba).body())
                .path("total").asInt()).isEqualTo(8);
    }

    @Test
    void s2_2_and_s2_3_readIdempotenceOwnershipAndValidation() throws Exception {
        Session a = register("reader");
        Session b = register("intruder");
        String aa = "authorization", ba = "Bearer " + a.accessToken();
        String bb = "authorization", bearerB = "Bearer " + b.accessToken();
        String postId = post(a.userId());
        assertThat(sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}",
                bb, bearerB).status()).isEqualTo(200);
        String notifId = json(send("GET", "/api/v1/notifications", aa, ba).body())
                .path("list").get(0).path("id").asString();

        assertThat(send("POST", "/api/v1/notifications/" + notifId + "/read", aa, ba).status()).isEqualTo(204);
        assertThat(send("POST", "/api/v1/notifications/" + notifId + "/read", aa, ba).status()).isEqualTo(204);
        assertThat(json(send("GET", "/api/v1/notifications/unread-count", aa, ba).body())
                .path("unreadCount").asInt()).isZero();
        assertThat(sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}",
                bb, bearerB).status()).isEqualTo(200);
        assertThat(send("POST", "/api/v1/notifications/read-all", aa, ba).status()).isEqualTo(204);
        assertThat(send("POST", "/api/v1/notifications/read-all", aa, ba).status()).isEqualTo(204);
        assertThat(json(send("GET", "/api/v1/notifications/unread-count", aa, ba).body())
                .path("unreadCount").asInt()).isZero();

        Resp foreign = send("POST", "/api/v1/notifications/" + notifId + "/read", bb, bearerB);
        Resp ghost = send("POST", "/api/v1/notifications/" + UUID.randomUUID() + "/read", bb, bearerB);
        Resp malformed = send("POST", "/api/v1/notifications/not-a-uuid/read", bb, bearerB);
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(json(foreign.body()).path("code").asString()).isEqualTo("NOTIFICATION_NOT_FOUND");
        assertThat(ghost.body()).isEqualTo(foreign.body());
        assertThat(malformed.body()).isEqualTo(foreign.body());
        assertThat(send("GET", "/api/v1/notifications?unreadOnly=yes", aa, ba).status()).isEqualTo(400);
        assertThat(send("GET", "/api/v1/notifications?page=abc", aa, ba).status()).isEqualTo(400);
        assertThat(send("GET", "/api/v1/notifications").status()).isEqualTo(401);
    }
}

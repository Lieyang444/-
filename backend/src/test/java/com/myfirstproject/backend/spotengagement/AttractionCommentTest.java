package com.myfirstproject.backend.spotengagement;

import java.util.ArrayList;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** connect-spots-to-backend S8.2/S8.3：景点评论的顶层分页、回复、软删与归属/输入门。 */
class AttractionCommentTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ac-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static ArrayList<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    @Test
    void topLevelReplyPaginationAndSoftDelete() throws Exception {
        Session author = register();
        String[] spot = AttractionEngagementFixture.attraction(jdbc, "comment-spot", "published");
        String listUrl = "/api/v1/attractions/comment-spot/comments";

        Resp created = sendBody("POST", listUrl, "{\"content\":\"first visit\"}",
                "authorization", "Bearer " + author.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode c = json(created.body());
        assertThat(keys(c)).containsExactly("id", "postId", "parentCommentId", "content",
                "authorId", "createdAt", "updatedAt");
        assertThat(c.path("postId").asText()).isEqualTo(spot[0]); // 与 CommentDto 同形，attractionId 填 postId
        assertThat(c.path("content").asText()).isEqualTo("first visit");
        assertThat(c.path("authorId").asText()).isEqualTo(author.userId());
        assertThat(c.path("parentCommentId").isNull()).isTrue();
        String topId = c.path("id").asText();

        Resp reply = sendBody("POST", listUrl,
                "{\"content\":\"agree\",\"parentCommentId\":\"" + topId + "\"}",
                "authorization", "Bearer " + author.accessToken());
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        assertThat(json(reply.body()).path("parentCommentId").asText()).isEqualTo(topId);

        Resp top = send("GET", listUrl);
        assertThat(top.status()).as(top.body()).isEqualTo(200);
        assertThat(keys(json(top.body()))).containsExactly("list", "total", "page", "size");
        assertThat(json(top.body()).path("total").asInt()).isEqualTo(1);
        assertThat(json(top.body()).path("list")).hasSize(1);

        Resp replies = send("GET", listUrl + "/" + topId + "/replies");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        assertThat(keys(json(replies.body()))).containsExactly("list", "total", "page", "size");
        assertThat(json(replies.body()).path("total").asInt()).isEqualTo(1);

        assertThat(json(send("GET", "/api/v1/attractions/comment-spot/engagement").body())
                .path("commentCount").asInt()).isEqualTo(2);

        Resp del = send("DELETE", "/api/v1/attraction-comments/" + topId,
                "authorization", "Bearer " + author.accessToken());
        assertThat(del.status()).as(del.body()).isEqualTo(204);
        assertThat(json(send("GET", listUrl).body()).path("total").asInt()).isZero();
        assertThat(json(send("GET", "/api/v1/attractions/comment-spot/engagement").body())
                .path("commentCount").asInt()).isEqualTo(1); // 软删只排除该条，回复仍可经回复面读取
        assertThat(json(send("GET", listUrl + "/" + topId + "/replies").body()).path("total").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_comments WHERE id = ? AND deletedAt IS NOT NULL",
                Integer.class, topId)).isEqualTo(1);
    }

    @Test
    void authOwnershipAndValidationGates() throws Exception {
        Session author = register();
        Session other = register();
        AttractionEngagementFixture.attraction(jdbc, "gate-spot", "published");
        AttractionEngagementFixture.attraction(jdbc, "other-spot", "published");
        String url = "/api/v1/attractions/gate-spot/comments";

        Resp anon = sendBody("POST", url, "{\"content\":\"hi\"}");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp malformed = sendBody("POST", url, "{bad",
                "authorization", "Bearer " + author.accessToken());
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
        Resp unknownField = sendBody("POST", url, "{\"content\":\"hi\",\"authorId\":\"fake\"}",
                "authorization", "Bearer " + author.accessToken());
        assertThat(unknownField.status()).isEqualTo(400);
        assertThat(json(unknownField.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        Resp blank = sendBody("POST", url, "{\"content\":\"   \"}",
                "authorization", "Bearer " + author.accessToken());
        assertThat(blank.status()).isEqualTo(400);
        assertThat(json(blank.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");

        String topId = json(sendBody("POST", url, "{\"content\":\"mine\"}",
                "authorization", "Bearer " + author.accessToken()).body()).path("id").asText();
        String otherTopId = json(sendBody("POST", "/api/v1/attractions/other-spot/comments",
                "{\"content\":\"theirs\"}", "authorization", "Bearer " + author.accessToken()).body())
                .path("id").asText();
        Resp cross = sendBody("POST", url, "{\"content\":\"bad parent\",\"parentCommentId\":\"" + otherTopId + "\"}",
                "authorization", "Bearer " + author.accessToken());
        assertThat(cross.status()).isEqualTo(400);
        assertThat(json(cross.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(cross.body()).path("fieldErrors").toString()).contains("parentCommentId");

        Resp forbidden = send("DELETE", "/api/v1/attraction-comments/" + topId,
                "authorization", "Bearer " + other.accessToken());
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(json(forbidden.body()).path("code").asText()).isEqualTo("FORBIDDEN");
        Resp missing = send("DELETE", "/api/v1/attraction-comments/00000000-0000-4000-8000-000000000000",
                "authorization", "Bearer " + other.accessToken());
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("COMMENT_NOT_FOUND");
    }

    @Test
    void repliesRejectForeignOrMissingParent() throws Exception {
        Session author = register();
        AttractionEngagementFixture.attraction(jdbc, "own-spot", "published");
        AttractionEngagementFixture.attraction(jdbc, "foreign-spot", "published");
        String ownId = json(sendBody("POST", "/api/v1/attractions/own-spot/comments",
                "{\"content\":\"own\"}", "authorization", "Bearer " + author.accessToken()).body())
                .path("id").asText();
        String foreignId = json(sendBody("POST", "/api/v1/attractions/foreign-spot/comments",
                "{\"content\":\"foreign\"}", "authorization", "Bearer " + author.accessToken()).body())
                .path("id").asText();

        String ownReplies = "/api/v1/attractions/own-spot/comments/";
        Resp cross = send("GET", ownReplies + foreignId + "/replies");
        Resp ghost = send("GET", ownReplies + "00000000-0000-4000-8000-000000000000/replies");
        Resp malformed = send("GET", ownReplies + "not-a-uuid/replies");
        assertThat(cross.status()).as(cross.body()).isEqualTo(404);
        assertThat(ghost.status()).as(ghost.body()).isEqualTo(404);
        assertThat(malformed.status()).as(malformed.body()).isEqualTo(404);
        assertThat(json(cross.body()).path("code").asText()).isEqualTo("COMMENT_NOT_FOUND");
        assertThat(ghost.body()).isEqualTo(cross.body());
        assertThat(malformed.body()).isEqualTo(cross.body());

        // 同景点父体软删后回复仍可读（S8.2）
        assertThat(send("DELETE", "/api/v1/attraction-comments/" + ownId,
                "authorization", "Bearer " + author.accessToken()).status()).isEqualTo(204);
        assertThat(json(send("GET", ownReplies + ownId + "/replies").body()).path("total").asInt()).isZero();
    }

    @Test
    void commentWriteRateLimitSharesTenPerMinuteBucket() throws Exception {
        Session s = register();
        AttractionEngagementFixture.attraction(jdbc, "rate-spot", "published");
        String url = "/api/v1/attractions/rate-spot/comments";
        for (int i = 0; i < 10; i++) {
            assertThat(sendBody("POST", url, "{\"content\":\"c" + i + "\"}",
                    "authorization", "Bearer " + s.accessToken()).status()).isEqualTo(201);
        }
        Resp limited = sendBody("POST", url, "{\"content\":\"c11\"}",
                "authorization", "Bearer " + s.accessToken());
        assertThat(limited.status()).isEqualTo(429);
        assertThat(json(limited.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(limited.header("retry-after")).isNotBlank();
    }
}

package com.myfirstproject.backend.usermodule;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** add-user-module R3：双人唯一会话、文字私信、已读与归属防探测。 */
class DirectMessageTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register(String prefix) throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-dm" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static ArrayList<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    @Test
    void s3_1_uniqueConversationMessagesAndReadReceipts() throws Exception {
        Session a = register("alice");
        Session b = register("bob");
        String aa = "authorization", ba = "Bearer " + a.accessToken();
        String bb = "authorization", bearerB = "Bearer " + b.accessToken();

        String createBody = "{\"recipientId\":\"" + b.userId() + "\"}";
        Resp first = sendBody("POST", "/api/v1/dm/conversations", createBody, aa, ba);
        Resp second = sendBody("POST", "/api/v1/dm/conversations", createBody, aa, ba);
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        assertThat(second.status()).as(second.body()).isEqualTo(200);
        JsonNode conv = json(first.body());
        assertThat(keys(conv)).containsExactly("id", "peerId", "peerNickname", "peerAvatarUrl",
                "lastMessagePreview", "lastMessageAt", "unreadCount");
        assertThat(conv.path("id").asString()).isEqualTo(json(second.body()).path("id").asString());
        assertThat(conv.path("peerId").asString()).isEqualTo(b.userId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dm_conversations", Integer.class)).isEqualTo(1);
        String convId = conv.path("id").asString();

        Resp m1 = sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"你好，一起逛吗\"}", aa, ba);
        Resp m2 = sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"好呀\"}", bb, bearerB);
        assertThat(m1.status()).as(m1.body()).isEqualTo(201);
        assertThat(m2.status()).as(m2.body()).isEqualTo(201);
        assertThat(keys(json(m1.body()))).containsExactly("id", "conversationId", "senderId",
                "body", "readAt", "createdAt");
        assertThat(json(m1.body()).path("body").asString()).isEqualTo("你好，一起逛吗");

        Resp listA = send("GET", "/api/v1/dm/conversations", aa, ba);
        Resp listB = send("GET", "/api/v1/dm/conversations", bb, bearerB);
        assertThat(keys(json(listA.body()))).containsExactly("list", "total", "page", "size");
        assertThat(json(listA.body()).path("list").get(0).path("unreadCount").asInt()).isEqualTo(1);
        assertThat(json(listA.body()).path("list").get(0).path("lastMessagePreview").asString()).isEqualTo("好呀");
        assertThat(json(listB.body()).path("list").get(0).path("unreadCount").asInt()).isEqualTo(1);

        Resp history = send("GET", "/api/v1/dm/conversations/" + convId + "/messages", aa, ba);
        assertThat(history.status()).as(history.body()).isEqualTo(200);
        assertThat(json(history.body()).path("list")).hasSize(2);
        assertThat(json(history.body()).path("list").get(0).path("body").asString()).isEqualTo("你好，一起逛吗");
        assertThat(json(history.body()).path("list").get(1).path("body").asString()).isEqualTo("好呀");

        assertThat(send("POST", "/api/v1/dm/conversations/" + convId + "/read", aa, ba).status()).isEqualTo(204);
        assertThat(send("POST", "/api/v1/dm/conversations/" + convId + "/read", aa, ba).status()).isEqualTo(204);
        assertThat(json(send("GET", "/api/v1/dm/conversations", aa, ba).body())
                .path("list").get(0).path("unreadCount").asInt()).isZero();
        assertThat(json(send("GET", "/api/v1/dm/conversations", bb, bearerB).body())
                .path("list").get(0).path("unreadCount").asInt()).isEqualTo(1);
    }

    @Test
    void s3_2_validationAndOwnership() throws Exception {
        Session a = register("val-a");
        Session b = register("val-b");
        Session c = register("val-c");
        String aa = "authorization", ba = "Bearer " + a.accessToken();
        String bb = "authorization", bearerB = "Bearer " + b.accessToken();
        String cc = "authorization", bearerC = "Bearer " + c.accessToken();
        String convId = json(sendBody("POST", "/api/v1/dm/conversations",
                "{\"recipientId\":\"" + b.userId() + "\"}", aa, ba).body()).path("id").asString();

        Resp unknownUser = sendBody("POST", "/api/v1/dm/conversations",
                "{\"recipientId\":\"" + UUID.randomUUID() + "\"}", aa, ba);
        Resp selfUser = sendBody("POST", "/api/v1/dm/conversations",
                "{\"recipientId\":\"" + a.userId() + "\"}", aa, ba);
        assertThat(unknownUser.status()).isEqualTo(400);
        assertThat(json(unknownUser.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(unknownUser.body()).path("fieldErrors").toString()).contains("USER_UNKNOWN");
        assertThat(selfUser.status()).isEqualTo(400);

        assertThat(sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"   \"}", aa, ba).status()).isEqualTo(400);
        assertThat(sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"" + "x".repeat(2001) + "\"}", aa, ba).status()).isEqualTo(400);
        assertThat(sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"" + "x".repeat(70000) + "\"}", aa, ba).status()).isEqualTo(413);
        assertThat(sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{bad", aa, ba).status()).isEqualTo(400);
        assertThat(sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"hi\",\"senderId\":\"" + a.userId() + "\"}", aa, ba).status()).isEqualTo(400);

        Resp foreignHistory = send("GET", "/api/v1/dm/conversations/" + convId + "/messages", cc, bearerC);
        Resp foreignSend = sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"hi\"}", cc, bearerC);
        Resp foreignRead = send("POST", "/api/v1/dm/conversations/" + convId + "/read", cc, bearerC);
        Resp ghost = send("GET", "/api/v1/dm/conversations/" + UUID.randomUUID() + "/messages", aa, ba);
        assertThat(foreignHistory.status()).isEqualTo(404);
        assertThat(json(foreignHistory.body()).path("code").asString()).isEqualTo("CONVERSATION_NOT_FOUND");
        assertThat(foreignSend.body()).isEqualTo(foreignHistory.body());
        assertThat(foreignRead.body()).isEqualTo(foreignHistory.body());
        assertThat(ghost.body()).isEqualTo(foreignHistory.body());
        assertThat(send("GET", "/api/v1/dm/conversations").status()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dm_messages", Integer.class)).isZero();
    }
}

package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R6 反馈（tasks 2.4）：S6.1 solved/unsolved+原因枚举、S6.3 一次性（改判 409）；
 * 非 assistant/非本人/不存在同一 404 形态（防探测）；S8.3 未知字段 400。
 */
class ChatFeedbackTest extends AbstractIntegrationTest {

    @BeforeEach
    void setUp() {
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", "http://127.0.0.1:1", // 反馈不经 LLM：占位即防误配
                "app.ai.chat.api-key", "k",
                "app.embed.model", "stub-embed",
                "app.embed.base-url", "http://127.0.0.1:1",
                "app.embed.api-key", "k",
                "app.ai.moderation.model", "stub-mod",
                "app.ai.moderation.base-url", "http://127.0.0.1:1",
                "app.ai.moderation.api-key", "k")));
    }

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("aiTestProps");
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register(String prefix) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    /** 直插一条会话+消息；返回消息 id。 */
    String seedMessage(String userId, String role) {
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 't', ?, ?)",
                sessionId, userId, now, now);
        String messageId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, createdAt) VALUES (?, ?, ?, 'ans', ?)",
                messageId, sessionId, role, now);
        return messageId;
    }

    Resp feedback(String messageId, String body) throws Exception {
        return sendBody("POST", "/api/v1/chat/messages/" + messageId + "/feedback", body,
                "authorization", "Bearer " + access.get());
    }

    Map<String, Object> fbRow(String messageId) {
        return jdbc.queryForMap("SELECT solvedStatus, unsolvedReason FROM chat_messages WHERE id = ?", messageId);
    }

    // ---- S6.1 solved 轨道 + S6.3 一次性 ----

    @Test
    void solvedFeedbackReturns204ThenSecondAttemptLocks409() throws Exception {
        String user = register("fb");
        String mid = seedMessage(user, "assistant");
        Resp r = feedback(mid, "{\"solved\":true}");
        assertThat(r.status()).isEqualTo(204);
        assertThat(fbRow(mid)).containsEntry("solvedStatus", "solved").containsEntry("unsolvedReason", null);

        Resp again = feedback(mid, "{\"solved\":false,\"unsolvedReason\":\"WRONG_INFO\"}");
        assertThat(again.status()).isEqualTo(409);
        assertThat(json(again.body()).path("code").asText()).isEqualTo("FEEDBACK_LOCKED");
        assertThat(fbRow(mid)).containsEntry("solvedStatus", "solved"); // 改判零生效
    }

    @Test
    void unsolvedWithoutOrWithIllegalReasonIs400Validated() throws Exception {
        String user = register("fb");
        String mid = seedMessage(user, "assistant");

        Resp missing = feedback(mid, "{\"solved\":false}");
        assertThat(missing.status()).isEqualTo(400);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(missing.body()).path("fieldErrors").toString()).contains("unsolvedReason");

        Resp illegal = feedback(mid, "{\"solved\":false,\"unsolvedReason\":\"MAGIC_WORDS\"}");
        assertThat(illegal.status()).isEqualTo(400);
        assertThat(json(illegal.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fbRow(mid)).containsEntry("solvedStatus", null); // 失败写零

        Resp ok = feedback(mid, "{\"solved\":false,\"unsolvedReason\":\"WRONG_INFO\"}");
        assertThat(ok.status()).isEqualTo(204);
        assertThat(fbRow(mid)).containsEntry("solvedStatus", "unsolved").containsEntry("unsolvedReason", "WRONG_INFO");
    }

    @Test
    void solvedTrueMustNotCarryUnsolvedReason() throws Exception {
        String user = register("fb");
        String mid = seedMessage(user, "assistant");
        Resp r = feedback(mid, "{\"solved\":true,\"unsolvedReason\":\"WRONG_INFO\"}");
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fbRow(mid)).containsEntry("solvedStatus", null);
    }

    @Test
    void unknownFieldIsRejectedPerS8() throws Exception {
        String user = register("fb");
        String mid = seedMessage(user, "assistant");
        Resp r = feedback(mid, "{\"solved\":true,\"isAdmin\":true}");
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
    }

    // ---- 防探测同形 404：user 消息 / 他人消息 / 随机 id ----

    @Test
    void userMessageForeignMessageAndUnknownIdShareOneNotFoundShape() throws Exception {
        String user = register("fb");
        String userToken = access.get();
        String userMsg = seedMessage(user, "user"); // ck_cm_feedback_only_assistant 的 API 面
        Resp r1 = feedback(userMsg, "{\"solved\":true}");
        assertThat(r1.status()).isEqualTo(404);
        assertThat(json(r1.body()).path("code").asText()).isEqualTo("MESSAGE_NOT_FOUND");

        String other = register("fb2"); // register 会切换 access——回拨成本人再伸手
        String theirs = seedMessage(other, "assistant");
        access.set(userToken);
        Resp r2 = feedback(theirs, "{\"solved\":true}");
        assertThat(r2.status()).isEqualTo(404);
        assertThat(json(r2.body()).path("code").asText()).isEqualTo("MESSAGE_NOT_FOUND");

        Resp r3 = feedback(UUID.randomUUID().toString(), "{\"solved\":true}");
        assertThat(r3.status()).isEqualTo(404);
        assertThat(json(r3.body()).path("code").asText()).isEqualTo("MESSAGE_NOT_FOUND");
    }
}

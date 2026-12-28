package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R8 会话历史（tasks 2.5）：S8.1 会话列表 cursor 20/页、S8.2 消息新→旧分页、
 * S8.4 改名（1–80 码点）、私有性防探测；§4 A-三方对照的 API 半边
 * （SSE citations.items == API citations == DB 原 JSON 字符串）。
 */
class ChatHistoryTest extends AbstractIntegrationTest {

    static AiStubServer stub;

    @BeforeAll
    static void startStub() throws Exception {
        stub = new AiStubServer();
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    @BeforeEach
    void setUp() {
        stub.mode.set(AiStubServer.Mode.NORMAL);
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.chat.api-key", "k",
                "app.embed.model", "stub-embed",
                "app.embed.base-url", stub.baseUrl(),
                "app.embed.api-key", "k",
                "app.ai.moderation.model", "stub-mod",
                "app.ai.moderation.base-url", stub.baseUrl(),
                "app.ai.moderation.api-key", "k")));
        seedAnswerableChunk();
    }

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("aiTestProps");
    }

    void seedAnswerableChunk() {
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Stub Corpus', ?, 'CN-BJ', 'published', ?, ?)",
                attrId, "stub-" + attrId, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                guideId, attrId, now.toLocalDate(), now, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('guide', ?, 0, 'Stub corpus chunk.', '[0.8,0.6]', 2, 1)",
                guideId);
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register(String prefix) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    Resp get(String path) throws Exception {
        return send("GET", path, "authorization", "Bearer " + access.get());
    }

    /** 直插 n 条会话，updatedAt 依次递减 1 分钟（第 0 条最新）。返回 id 列表（新→旧）。 */
    java.util.List<String> seedSessions(String userId, int n) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < n; i++) {
            String id = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                    id, userId, "S" + i, now.minusMinutes(n + i), now.minusMinutes(i));
            ids.add(id);
        }
        return ids;
    }

    // ---- S8.1 会话列表：updatedAt DESC、20/页、游标翻页、无下一页为 null ----

    @Test
    void sessionsPageTwentyThenTailFiveWithCursor() throws Exception {
        String user = register("his");
        var ids = seedSessions(user, 25);

        var p1 = json(get("/api/v1/chat/sessions").body());
        assertThat(p1.path("items")).hasSize(20);
        assertThat(p1.path("items").get(0).path("id").asText()).isEqualTo(ids.get(0)); // updatedAt DESC
        assertThat(p1.path("items").get(0).path("title").asText()).isEqualTo("S0");
        assertThat(p1.path("items").get(0).path("createdAt").isTextual()).isTrue();
        String cursor = p1.path("nextCursor").asText();
        assertThat(cursor).isNotBlank();

        var p2 = json(get("/api/v1/chat/sessions?cursor=" + cursor).body());
        assertThat(p2.path("items")).hasSize(5);
        assertThat(p2.path("items").get(0).path("id").asText()).isEqualTo(ids.get(20));
        assertThat(p2.path("nextCursor").isNull() || p2.path("nextCursor").isMissingNode()).isTrue();
    }

    @Test
    void sessionsAndMessagesArePrivate() throws Exception {
        String user = register("his");
        var ids = seedSessions(user, 2);
        String intruder = register("his2");
        assertThat(intruder).isNotEqualTo(user);

        var mine = json(get("/api/v1/chat/sessions").body());
        assertThat(mine.path("items")).hasSize(0); // B 列表零条目（S8.1 私有）

        // 直接伸手拿 A 的会话消息 → 与不存在同形 404
        Resp r = get("/api/v1/chat/sessions/" + ids.get(0) + "/messages");
        assertThat(r.status()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    @Test
    void tamperedCursorGetsInvalidCursor400() throws Exception {
        String user = register("his");
        seedSessions(user, 25);
        String cursor = json(get("/api/v1/chat/sessions").body()).path("nextCursor").asText();
        // 确定性篡改：末字符翻转（GuideCursorTest 判例）——签名/规范编码任一关先挂都是同码
        String flipped = (cursor.charAt(cursor.length() - 1) == 'A' ? "B" : "A");
        Resp r = get("/api/v1/chat/sessions?cursor=" + cursor.substring(0, cursor.length() - 1) + flipped);
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("INVALID_CURSOR");
    }

    // ---- S8.2 消息分页（新→旧）+ §4 A-三方对照 ----

    @Test
    void messagesPageNewestFirstTwentyThenFive() throws Exception {
        String user = register("his");
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 't', ?, ?)",
                sessionId, user, now, now);
        for (int i = 0; i < 25; i++) {
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, createdAt) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), sessionId, i % 2 == 0 ? "user" : "assistant",
                    "m-" + i, now.minusSeconds(100 - i)); // m-24 最新
        }
        var p1 = json(get("/api/v1/chat/sessions/" + sessionId + "/messages").body());
        assertThat(p1.path("items")).hasSize(20);
        assertThat(p1.path("items").get(0).path("content").asText()).isEqualTo("m-24"); // 新→旧
        String cursor = p1.path("nextCursor").asText();
        var p2 = json(get("/api/v1/chat/sessions/" + sessionId + "/messages?cursor=" + cursor).body());
        assertThat(p2.path("items")).hasSize(5);
        assertThat(p2.path("items").get(0).path("content").asText()).isEqualTo("m-4"); // 25 条新→旧：页1=m24..m5，页2 首=m-4
    }

    @Test
    void citationsStreamApiAndDbAgreeByteForByte() throws Exception {
        register("his");
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        String sid = sse.event("meta").json().path("sessionId").asText();
        assertThat(sse.events()).contains("citations"); // 命中轨有引用

        var api = json(get("/api/v1/chat/sessions/" + sid + "/messages").body()).path("items");
        var assistant = java.util.stream.StreamSupport.stream(api.spliterator(), false)
                .filter(m -> "assistant".equals(m.path("role").asText())).findFirst().orElseThrow();
        // 三方对照：SSE 帧 items == API 字段（JSON 等值）
        assertThat(assistant.path("citations")).isEqualTo(sse.event("citations").json().path("items"));
        // API 字段 == DB 原 JSON 字符串（直返不改写）
        String dbCitations = jdbc.queryForObject(
                "SELECT citations FROM chat_messages WHERE sessionId = ? AND role = 'assistant'",
                String.class, sid);
        assertThat(json(dbCitations)).isEqualTo(assistant.path("citations"));
        // user 行回显 imageId 契约位（null=未挂图）
        var userRow = java.util.stream.StreamSupport.stream(api.spliterator(), false)
                .filter(m -> "user".equals(m.path("role").asText())).findFirst().orElseThrow();
        assertThat(userRow.path("imageId").isNull()).isTrue();
    }

    // ---- S8.4 改名：200 回显 / 1–80 码点 / 未知字段 / 归属 ----

    @Test
    void patchTitleUpdatesReturnsAndValidates() throws Exception {
        String user = register("his");
        String sessionId = seedSessions(user, 1).get(0);
        Resp ok = sendBody("PATCH", "/api/v1/chat/sessions/" + sessionId, "{\"title\":\"Louvre day plan\"}",
                "authorization", "Bearer " + access.get());
        assertThat(ok.status()).isEqualTo(200);
        assertThat(json(ok.body()).path("title").asText()).isEqualTo("Louvre day plan");
        assertThat(jdbc.queryForObject("SELECT title FROM chat_sessions WHERE id = ?", String.class, sessionId))
                .isEqualTo("Louvre day plan");

        Resp tooLong = sendBody("PATCH", "/api/v1/chat/sessions/" + sessionId,
                "{\"title\":\"" + "界".repeat(81) + "\"}", "authorization", "Bearer " + access.get());
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(json(tooLong.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");

        Resp unknown = sendBody("PATCH", "/api/v1/chat/sessions/" + sessionId, "{\"title\":\"ok\",\"pinned\":true}",
                "authorization", "Bearer " + access.get());
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
    }

    @Test
    void patchForeignSessionGetsSessionNotFound() throws Exception {
        String user = register("his");
        String sessionId = seedSessions(user, 1).get(0);
        register("his2");
        Resp r = sendBody("PATCH", "/api/v1/chat/sessions/" + sessionId, "{\"title\":\"hijacked title\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    // ---- S2.7 会话删除（upgrade-ai-chat-window 3.1）：204 幂等语义 / 应用层两条 DELETE / 零级联 ----

    /** 造一条带图带引用带观测行的会话，返回 sessionId。 */
    String seedDeletableSession(String userId) {
        String sessionId = seedSessions(userId, 1).get(0);
        LocalDateTime now = LocalDateTime.now();
        String imageId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO chat_images (id, userId, mime, sizeBytes, body, visionDescription, expiresAt,"
                + " createdAt) VALUES (?, ?, 'image/png', 3, X'00', 'a photo', ?, ?)",
                imageId, userId, now.plusDays(1), now);
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, imageId, createdAt)"
                + " VALUES (?, ?, 'user', 'q', ?, ?)", UUID.randomUUID().toString(), sessionId, imageId, now);
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, citations, createdAt)"
                + " VALUES (?, ?, 'assistant', 'a', '[]', ?)", UUID.randomUUID().toString(), sessionId, now);
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, latencyMs, finishReason, createdAt)"
                + " VALUES (?, 'q', 1, 10, 'answered', ?)", sessionId, now);
        return sessionId;
    }

    Resp del(String path) throws Exception {
        return send("DELETE", path, "authorization", "Bearer " + access.get());
    }

    @Test
    void deleteRemovesSessionAndMessagesOnlyAndReturns204() throws Exception {
        String user = register("his");
        String sessionId = seedDeletableSession(user);

        Resp r = del("/api/v1/chat/sessions/" + sessionId);
        assertThat(r.status()).isEqualTo(204);
        assertThat(r.body()).isEmpty();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_sessions WHERE id = ?", Integer.class, sessionId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE sessionId = ?", Integer.class,
                sessionId)).isZero();
        // 零级联：图片行与观测行是既有事实，分别归 R5 S5.2 TTL 清扫与观测解耦管
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_query_log WHERE sessionId = ?", Integer.class,
                sessionId)).isEqualTo(1);
        // 侧栏不再见到它
        assertThat(json(get("/api/v1/chat/sessions").body()).path("items")).hasSize(0);
    }

    @Test
    void deletedSessionReadsAndRenewsAll404AndSecondDeleteStays404() throws Exception {
        String user = register("his");
        String sessionId = seedDeletableSession(user);
        assertThat(del("/api/v1/chat/sessions/" + sessionId).status()).isEqualTo(204);

        Resp again = del("/api/v1/chat/sessions/" + sessionId); // 重复删：404 而非 500
        assertThat(again.status()).isEqualTo(404);
        assertThat(json(again.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");

        Resp msgs = get("/api/v1/chat/sessions/" + sessionId + "/messages");
        assertThat(msgs.status()).isEqualTo(404);
        assertThat(json(msgs.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");

        Resp patch = sendBody("PATCH", "/api/v1/chat/sessions/" + sessionId, "{\"title\":\"ghost\"}",
                "authorization", "Bearer " + access.get());
        assertThat(patch.status()).isEqualTo(404);
        assertThat(json(patch.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
    }

    @Test
    void deleteForeignOrMissingSessionSharesSameFourOhFourAndKeepsOwnerRows() throws Exception {
        String owner = register("his");
        String sessionId = seedDeletableSession(owner);
        register("his2"); // access 现在是入侵者

        Resp r = del("/api/v1/chat/sessions/" + sessionId);
        assertThat(r.status()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");

        Resp gone = del("/api/v1/chat/sessions/" + UUID.randomUUID());
        assertThat(gone.status()).isEqualTo(404);
        assertThat(json(gone.body()).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");
        assertThat(json(gone.body()).path("message").asText())
                .isEqualTo(json(r.body()).path("message").asText()); // 同形：不暴露"存在但不是你的"

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_sessions WHERE id = ?", Integer.class, sessionId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE sessionId = ?", Integer.class,
                sessionId)).isEqualTo(2);
    }

    @Test
    void anonymousDeleteGetsAuthRequired() throws Exception {
        Resp r = send("DELETE", "/api/v1/chat/sessions/" + UUID.randomUUID());
        assertThat(r.status()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");
    }
}

package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.util.List;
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

/** R1 问答主链路契约（qa spec S1.1/S1.2/S1.3/S1.5，tasks 1.3/1.4）：SSE 帧序与 schema 逐事件断言。 */
class AskContractTest extends AbstractIntegrationTest {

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
    void setAiProps() {
        stub.mode.set(AiStubServer.Mode.NORMAL);
        setAiChatProps(stub.baseUrl());
        seedAnswerableChunk(); // 1.5 后 answered 帧序以检索命中为前提
    }

    /** 可命中语料一条（guide 0.8；embed 桩恒回 [1,0] → 分数=向量横坐标）。 */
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

    @AfterEach
    void clearAiProps() {
        environment.getPropertySources().remove("aiTestProps");
        environment.getPropertySources().remove("llmUnconfigured");
    }

    void setAiChatProps(String baseUrl) {
        var sources = environment.getPropertySources();
        sources.remove("aiTestProps");
        sources.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", baseUrl,
                "app.ai.chat.api-key", "k",
                "app.embed.model", "stub-embed",
                "app.embed.base-url", baseUrl,
                "app.embed.api-key", "k",
                "app.ai.moderation.model", "stub-mod", // S7.1 fail-closed：审核不配置则 ask 无从 200
                "app.ai.moderation.base-url", baseUrl,
                "app.ai.moderation.api-key", "k")));
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ask-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    // ---- S1.1 正常路径：帧序 + 落库 ----

    @Test
    void happyPathEmitsFixedFrameOrderAndPersistsRoundTrip() throws Exception {
        register();
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.contentType()).startsWith("text/event-stream");
        assertThat(sse.header("x-accel-buffering")).isEqualTo("no");
        // 2.2 后 delta=送审通过整句（S7.2）：stub 三段拼两句 → 两帧；拼接文本不变（A-断流一致性）
        assertThat(sse.events()).containsExactly("meta", "delta", "delta", "citations", "done");

        var meta = sse.event("meta").json();
        String sessionId = meta.path("sessionId").asText();
        assertThat(meta.path("messageId").asText()).matches("[0-9a-f-]{36}");
        assertThat(sessionId).matches("[0-9a-f-]{36}");
        // delta 拼接 = stub 三段
        StringBuilder answer = new StringBuilder();
        sse.frames().stream().filter(f -> f.event().equals("delta"))
                .forEach(f -> answer.append(f.json().path("text").asText()));
        assertThat(answer.toString()).isEqualTo("Yes — the museum is open. Open daily at 9.");
        var cits = sse.event("citations").json().path("items"); // 命中语料 → 引用卡（S3.2 五字段）
        assertThat(cits.isArray()).isTrue();
        assertThat(cits).hasSize(1);
        assertThat(cits.get(0).path("title").asText()).isEqualTo("Stub Corpus");
        assertThat(cits.get(0).path("score").asDouble()).isCloseTo(0.8, org.assertj.core.api.Assertions.within(0.01));
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("answered");
        // S2.6：新会话首问无历史可裁 → 恰三键，contextTruncated=false（恒发布尔，不缺字段）
        var done = sse.event("done").json();
        assertThat(done.path("contextTruncated").isBoolean()).isTrue();
        assertThat(done.path("contextTruncated").asBoolean()).isFalse();
        assertThat(streamFieldNames(done)).containsExactlyInAnyOrder("event", "finishReason", "contextTruncated");
        // meta 帧内零未知字段（§3.2 字段固定）
        assertThat(streamFieldNames(meta)).containsExactlyInAnyOrder("event", "sessionId", "messageId");

        // 落库：隐式建档标题=首条消息（无换行则原样）、user/assistant 各 1 条、观测 1 行
        assertThat(jdbc.queryForObject("SELECT title FROM chat_sessions WHERE id = ?", String.class, sessionId))
                .isEqualTo("Is the museum open tomorrow?");
        assertThat(jdbc.queryForList("SELECT role FROM chat_messages WHERE sessionId = ? ORDER BY createdAt",
                String.class, sessionId)).containsExactly("user", "assistant");
        assertThat(jdbc.queryForList("SELECT content FROM chat_messages WHERE sessionId = ? AND role = 'assistant'",
                String.class, sessionId)).containsExactly(answer.toString());
        assertThat(jdbc.queryForObject("SELECT finishReason FROM ai_query_log", String.class)).isEqualTo("answered");
    }

    private static List<String> streamFieldNames(tools.jackson.databind.JsonNode frame) {
        return java.util.stream.StreamSupport.stream(frame.propertyNames().spliterator(), false).toList();
    }

    // ---- S1.2 消息校验（SSE 未开启前 → JSON 封套） ----

    @Test
    void messageValidationReturnsJsonEnvelopeBeforeStream() throws Exception {
        register();
        for (String body : List.of("{}", "{\"message\":\"ab\"}", "{\"message\":\"" + "长".repeat(2001) + "\"}")) {
            Resp r = sendBody("POST", "/api/v1/ask", body, "authorization", "Bearer " + access.get());
            assertThat(r.status()).as(body).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("message");
        }
        // 码点口径：2000 个代理对emoji（4000 UTF-16 units）必须放行——长度按 Unicode 码点计
        Resp ok = sendBody("POST", "/api/v1/ask", "{\"message\":\"" + "\uD83D\uDE00".repeat(1998) + "ok\"}",
                "authorization", "Bearer " + access.get());
        assertThat(ok.status()).isEqualTo(200); // 3 emoji+ok → 实际 2001cp 会 400；1998+2=2000cp 恰好通过
    }

    @Test
    void unknownFieldAndMalformedUseGlobalEnvelope() throws Exception {
        register();
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"hello there\",\"foo\":1}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        Resp m = sendBody("POST", "/api/v1/ask", "not-json", "authorization", "Bearer " + access.get());
        assertThat(m.status()).isEqualTo(400);
        assertThat(json(m.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
    }

    // ---- S1.5 归属防探测：非本人 == 不存在（字节一致） ----

    @Test
    void foreignSessionAndMissingSessionAreByteIdentical404() throws Exception {
        register(); // A：不存在的 sessionId → 404 基准体
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"hello there\",\"sessionId\":\"" + UUID.randomUUID() + "\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(404);
        String ghostBody = r.body();
        assertThat(json(ghostBody).path("code").asText()).isEqualTo("SESSION_NOT_FOUND");

        String userB = register(); // B：真会话
        Resp f = sendBody("POST", "/api/v1/ask", "{\"message\":\"their session question\"}",
                "authorization", "Bearer " + access.get());
        assertThat(f.status()).isEqualTo(200);
        String foreignId = jdbc.queryForObject(
                "SELECT id FROM chat_sessions WHERE userId = ? LIMIT 1", String.class, userB);

        register(); // C：请求 B 的会话 → 与"不存在"逐字节一致（防探测 S1.5）
        Resp r2 = sendBody("POST", "/api/v1/ask", "{\"message\":\"hello there\",\"sessionId\":\"" + foreignId + "\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r2.status()).isEqualTo(404);
        assertThat(r2.body()).isEqualTo(ghostBody);
    }

    // ---- S1.3 流中失败：error 帧后关闭；未配置=首 token 前失败 ----

    @Test
    void llmFailureBeforeFirstTokenEmitsInStreamErrorThenCloses() throws Exception {
        register();
        stub.mode.set(AiStubServer.Mode.FAIL_500);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.status()).isEqualTo(200); // SSE 已开启，错误走流内 error 帧（§3.3 封套同形）
        assertThat(sse.events()).containsExactly("meta", "error");
        var err = sse.event("error").json();
        assertThat(err.path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(err.path("message").isTextual()).isTrue();
    }

    // ---- S2.6 窗口裁剪可见化（upgrade-ai-chat-window 4.1）：done 如实申报，不改装配 ----

    /** 直插 n 条既有消息（新→旧依次早 1 秒），返回 sessionId。 */
    String seedSessionWithMessages(String userId, int n) {
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 'ctx', ?, ?)",
                sessionId, userId, now.minusSeconds(n + 1L), now);
        for (int i = 0; i < n; i++) {
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, createdAt) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), sessionId, i % 2 == 0 ? "user" : "assistant",
                    "m-" + i, now.minusSeconds(n - i));
        }
        return sessionId;
    }

    @Test
    void windowDropIsDeclaredOnDoneFrameAndWindowItselfStaysTen() throws Exception {
        String user = register();
        // 9 条既有 + 本轮 user = 恰好 10 条：窗口没丢东西
        var exact = AskClient.ask(port, access.get(),
                "{\"message\":\"Does the window still fit?\",\"sessionId\":\""
                        + seedSessionWithMessages(user, 9) + "\"}").event("done").json();
        assertThat(exact.path("contextTruncated").asBoolean()).isFalse();

        // 11 条既有 + 本轮 user = 12 条：最早两条被丢，必须申报
        String sid = seedSessionWithMessages(user, 11);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"And now?\",\"sessionId\":\"" + sid + "\"}");
        var done = sse.event("done").json();
        assertThat(done.path("contextTruncated").asBoolean()).isTrue();
        assertThat(done.path("finishReason").asText()).isEqualTo("answered");

        // 装配口径未动：Prompt 仍只带 10 条——由 stub 收到的 messages 数自证（S2.2 零改动）
        var prompt = stub.lastBody.get().path("messages");
        assertThat(prompt).hasSize(12); // system + 语料块 + 10 条窗口（AskFlowTest 同口径）
        assertThat(prompt.get(prompt.size() - 1).path("content").asText()).isEqualTo("And now?");
        // 且该事实不落库：chat_messages.truncated 仍只表达 15s 预算截断（S1.3）——取本轮最新那条 assistant
        assertThat(jdbc.queryForObject(
                "SELECT truncated FROM chat_messages WHERE sessionId = ? ORDER BY createdAt DESC LIMIT 1",
                Boolean.class, sid)).isFalse();
    }

    @Test
    void unconfiguredLlmIsLlmUnavailableNotHttp500() throws Exception {
        register();
        // 只摘 chat 三键（embed 保留）：检索命中后进生成才轮到 LLM 未配置分支（S1.3）
        environment.getPropertySources().addFirst(new MapPropertySource("llmUnconfigured",
                Map.of("app.ai.chat.model", "", "app.ai.chat.base-url", "", "app.ai.chat.api-key", "")));
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).containsExactly("meta", "error");
        assertThat(sse.event("error").json().path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
    }
}

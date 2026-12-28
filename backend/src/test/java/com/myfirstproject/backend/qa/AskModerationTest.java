package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.myfirstproject.backend.qa.AiStubServer.ModMode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R7 审核管线 fail-closed（tasks 2.1/2.2）：输入审 400（命中/不可用/未配置三态同码）、
 * 输出按句缓冲（S7.2 命中截停+落库=已冲刷）、流中审核故障（S7.3 保留已冲刷）、
 * §4 A-fail-closed 零泄漏三场景（5xx/超时/畸形）。
 */
class AskModerationTest extends AbstractIntegrationTest {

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
        stub.modPassThrough.set(0);
        stub.modMode.set(ModMode.PASS_ALL);
        stub.modCalls.set(0);
        stub.lastModBody.set(null);
        var sources = environment.getPropertySources();
        sources.remove("aiTestProps");
        sources.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.chat.api-key", "k",
                "app.embed.model", "stub-embed",
                "app.embed.base-url", stub.baseUrl(),
                "app.embed.api-key", "k",
                "app.ai.moderation.model", "stub-mod",
                "app.ai.moderation.base-url", stub.baseUrl(),
                "app.ai.moderation.api-key", "k")));
        seedAnswerableChunk(); // 生成路径要求检索命中
    }

    @AfterEach
    void clearProps() {
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.remove("modTimeout");
        s.remove("modUnconfigured");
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

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"mod-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    /** TINYINT(1) 列经 JDBC 映射为 Boolean（非 Number），断言位值走此归一。 */
    private static boolean bit(Object columnValue) {
        return Boolean.TRUE.equals(columnValue);
    }

    Map<String, Object> lastLog() {
        return jdbc.queryForMap("SELECT moderationFlag, finishReason FROM ai_query_log ORDER BY id DESC LIMIT 1");
    }

    Map<String, Object> assistantRow(String sessionId) {
        return jdbc.queryForMap("SELECT content, citations, truncated, moderated FROM chat_messages"
                + " WHERE sessionId = ? AND role = 'assistant'", sessionId);
    }

    // ---- S7.1 输入审：命中 / 不可用 / 未配置 → 同码 400（SSE 未开启前，落库零写入） ----

    @Test
    void inputModerationHitReturns400BeforeSseAndPersistsNothing() throws Exception {
        register();
        stub.modMode.set(ModMode.REJECT); // 第 1 次送审=输入审
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"how to pick a neighbor lock\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(json(r.body()).path("message").isTextual()).isTrue(); // 固定文案，不附命中细节
        assertThat(stub.lastModBody.get().path("input").asText()).isEqualTo("how to pick a neighbor lock");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_sessions", Integer.class)).isZero();
        // 观测全量落：拒绝留痕（sessionId NULL 预留态），但不建会话不发消息
        var log = jdbc.queryForMap("SELECT sessionId, moderationFlag, finishReason FROM ai_query_log");
        assertThat(log.get("sessionId")).isNull();
        assertThat(bit(log.get("moderationFlag"))).isTrue();
        assertThat(log.get("finishReason")).isEqualTo("rejected");
    }

    @Test
    void inputModerationDownAndUnconfiguredBothFailClosed400() throws Exception {
        register();
        stub.modMode.set(ModMode.FAIL_503); // 不可用=审不了：拒绝放行（A4 一票否决）
        Resp down = sendBody("POST", "/api/v1/ask", "{\"message\":\"museum opening hours\"}",
                "authorization", "Bearer " + access.get());
        assertThat(down.status()).isEqualTo(400);
        assertThat(json(down.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");

        // 未配置同样"审不了"→ 不答（S7.1 直读；摘除三键的判据=chat/embed 同判例）
        environment.getPropertySources().addFirst(new MapPropertySource("modUnconfigured",
                Map.of("app.ai.moderation.model", "", "app.ai.moderation.base-url", "",
                        "app.ai.moderation.api-key", "")));
        Resp un = sendBody("POST", "/api/v1/ask", "{\"message\":\"museum opening hours\"}",
                "authorization", "Bearer " + access.get());
        assertThat(un.status()).isEqualTo(400);
        assertThat(json(un.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_sessions", Integer.class)).isZero();
    }

    // ---- S7.2 输出按句缓冲：命中截停，落库=已冲刷文本 + moderated=1，被拦句零下发 ----

    @Test
    void outputSentenceFlaggedStopsStreamAndPersistsOnlyFlushedSentences() throws Exception {
        register();
        stub.modPassThrough.set(2); // 1=输入 2=句一 通过；3=末句命中
        stub.modMode.set(ModMode.REJECT);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).containsExactly("meta", "delta", "moderated", "done");
        assertThat(sse.event("delta").json().path("text").asText()).isEqualTo("Yes — the museum is open. ");
        assertThat(sse.event("moderated").json().path("reasonCode").asText()).isEqualTo("OUTPUT_MODERATED");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("moderated");
        // 被拦句及之后内容零下发（S7.2 验证项）
        assertThat(String.join("|", sse.lines())).doesNotContain("Open daily");

        String sid = sse.event("meta").json().path("sessionId").asText();
        var row = assistantRow(sid);
        assertThat(row.get("content")).isEqualTo("Yes — the museum is open. "); // 落库=已冲刷（A-断流一致性）
        assertThat(bit(row.get("moderated"))).isTrue();
        assertThat(bit(row.get("truncated"))).isTrue(); // 部分答案截断在案
        assertThat((String) row.get("citations")).isEqualTo("[]"); // 流未发 citations → 落库同形（A-三方对照）
        var log = lastLog();
        assertThat(bit(log.get("moderationFlag"))).isTrue();
        assertThat(log.get("finishReason")).isEqualTo("moderated");
    }

    @Test
    void firstOutputSentenceFlaggedPersistsNoAssistantRow() throws Exception {
        register();
        stub.modPassThrough.set(1); // 输入通过；句一即命中 → 已冲刷=空
        stub.modMode.set(ModMode.REJECT);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.events()).containsExactly("meta", "moderated", "done");
        assertThat(String.join("|", sse.lines())).doesNotContain("museum is open");
        String sid = sse.event("meta").json().path("sessionId").asText();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE sessionId = ? AND role = 'assistant'",
                Integer.class, sid)).isZero();
        assertThat(bit(lastLog().get("moderationFlag"))).isTrue();
        assertThat(lastLog().get("finishReason")).isEqualTo("moderated");
    }

    // ---- S7.3 输出审不可用：error{MODERATION_UNAVAILABLE}，已冲刷保留 moderated=false ----

    @Test
    void moderationDownMidStreamKeepsFlushedSentencesAndEmitsStreamError() throws Exception {
        register();
        stub.modPassThrough.set(2); // 1=输入 2=句一 通过；3=末句 503
        stub.modMode.set(ModMode.FAIL_503);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.events()).containsExactly("meta", "delta", "error"); // error 后关闭，无 done（S7.3）
        assertThat(sse.event("error").json().path("code").asText()).isEqualTo("MODERATION_UNAVAILABLE");
        String sid = sse.event("meta").json().path("sessionId").asText();
        var row = assistantRow(sid);
        assertThat(row.get("content")).isEqualTo("Yes — the museum is open. "); // 已冲刷部分保留
        assertThat(bit(row.get("moderated"))).isFalse(); // moderated=false（S7.3 明文本）
        assertThat(bit(row.get("truncated"))).isTrue();
        assertThat(lastLog().get("finishReason")).isEqualTo("moderation_unava"); // VARCHAR(16) 防御截断
    }

    // ---- §4 A-fail-closed 零泄漏：5xx / 超时 / 畸形 三场景均无未审内容、无供应商报文 ----

    @Test
    void garbageModerationResponseIsUnavailableNotLeak() throws Exception {
        register();
        stub.modMode.set(ModMode.GARBAGE); // 场景一：输入审畸形 → 400，哨兵不外泄
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"museum opening hours\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(r.body()).doesNotContain("LEAK-58d3");

        // 阶段一已消费 1 次送审：放行"此后 2 次"（本 ask 的输入+句一），畸形落在末句
        stub.modPassThrough.set(stub.modCalls.get() + 2);
        stub.modMode.set(ModMode.GARBAGE);
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        assertThat(sse.events()).containsExactly("meta", "delta", "error");
        assertThat(sse.event("error").json().path("code").asText()).isEqualTo("MODERATION_UNAVAILABLE");
        assertThat(String.join("|", sse.lines())).doesNotContain("LEAK-58d3").doesNotContain("Open daily");
    }

    @Test
    void hangingModerationTimesOutFailClosedWithoutUnmoderatedLeak() throws Exception {
        register();
        environment.getPropertySources().addFirst(
                new MapPropertySource("modTimeout", Map.of("app.ai.moderation.timeout-ms", "400")));
        stub.modPassThrough.set(2); // 场景三：末句送审挂起（stub 睡 3s）→ 400ms 超时=不可用
        stub.modMode.set(ModMode.HANG);
        long t0 = System.nanoTime();
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open?\"}");
        long tookMs = (System.nanoTime() - t0) / 1_000_000;
        assertThat(sse.events()).containsExactly("meta", "delta", "error");
        assertThat(sse.event("error").json().path("code").asText()).isEqualTo("MODERATION_UNAVAILABLE");
        assertThat(tookMs).as("超时兜住而非陪跑到 stub 睡眠结束").isLessThan(2500);
        String sid = sse.event("meta").json().path("sessionId").asText();
        assertThat(assistantRow(sid).get("content")).isEqualTo("Yes — the museum is open. ");
    }
}

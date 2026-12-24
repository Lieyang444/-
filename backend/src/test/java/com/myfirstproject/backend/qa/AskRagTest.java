package com.myfirstproject.backend.qa;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * RAG 检索 + 引用卡 + 兜底双轨（qa spec R3/R4，tasks 1.5/1.6）。
 * embed 桩恒回 [1,0]，cosine 分数=测试播种的 chunk 向量横坐标（单位向量口径），全序可控。
 */
class AskRagTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();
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
    void setProps() {
        stub.mode.set(AiStubServer.Mode.NORMAL);
        stub.failEmbeds.set(false);
        stub.embedCalls.set(0);
        stub.lastBody.set(null); // 捕获体跨用例归零，"未发起调用"断言才可信
        stub.lastEmbedBody.set(null);
        var sources = environment.getPropertySources();
        sources.remove("aiTestProps");
        sources.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.chat.api-key", "k",
                "app.embed.model", "stub-embed",
                "app.embed.base-url", stub.baseUrl(),
                "app.embed.api-key", "k",
                "app.ai.moderation.model", "stub-mod", // S7.1 fail-closed：审核不配置则 ask 无从 200
                "app.ai.moderation.base-url", stub.baseUrl(),
                "app.ai.moderation.api-key", "k")));
    }

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("aiTestProps");
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rag-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    // ---- 造数：发布态 guide/card + 定分 chunk（[x,√(1-x²)] 单位向量，查询向量 [1,0] → 分数=x） ----

    String seedGuideDoc(String slug, String title) {
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'CN-BJ', 'published', ?, ?)", attrId, title, slug, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                guideId, attrId, LocalDate.now().minusDays(1), now, now, now);
        return guideId;
    }

    String seedCardDoc(String slug, String title) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'b', 'payment', '[]', ?, 'published', ?, ?, ?)",
                id, slug, title, LocalDate.now().minusDays(1), now, now, now);
        return id;
    }

    void seedChunk(String type, String sourceId, String text, double x, int version) {
        double y = Math.sqrt(1 - x * x);
        Integer idx = jdbc.queryForObject("SELECT COALESCE(MAX(chunkIndex) + 1, 0) FROM doc_embeddings"
                        + " WHERE sourceType = ? AND sourceId = ? AND indexVersion = ?",
                Integer.class, type, sourceId, version); // uq_chunk 让同文档多 chunk 需递增号
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                        + " indexVersion) VALUES (?, ?, ?, ?, ?, ?)",
                type, sourceId, idx, text, "[" + x + "," + y + "]", version);
    }

    Map<String, Object> lastLog() {
        return jdbc.queryForMap("SELECT hit, topScore, offTopic, finishReason, firstTokenMs"
                + " FROM ai_query_log ORDER BY id DESC LIMIT 1");
    }

    /** TINYINT(1) 列经 JDBC 映射为 Boolean（非 Number），断言位值走此归一。 */
    private static boolean bit(Object columnValue) {
        return Boolean.TRUE.equals(columnValue);
    }

    String assistantCitationsJson(String sessionId) {
        return jdbc.queryForObject("SELECT citations FROM chat_messages WHERE sessionId = ?"
                + " AND role = 'assistant'", String.class, sessionId);
    }

    // ---- S3 RAG answered 路径 ----

    @Test
    void answeredPathCitationsDedupRankedAndPersisted() throws Exception {
        register();
        String g1 = seedGuideDoc("gong-ye-museum", "Gong Ye Museum");
        String g2 = seedGuideDoc("west-lake", "West Lake");
        String g3 = seedGuideDoc("zoo", "Beijing Zoo");
        String c1 = seedCardDoc("pay-alipay", "Alipay Guide");
        seedChunk("guide", g1, "GONG_TEXT_A", 0.8, 1);
        seedChunk("guide", g1, "GONG_TEXT_B", 0.6, 1); // 同文档次高分 → 去重只留 0.8（S3.2）
        seedChunk("guide", g2, "LAKE_TEXT", 0.7, 1);
        seedChunk("guide", g3, "ZOO_TEXT", 0.55, 1);
        seedChunk("card", c1, "CARD_BELOW_HALF", 0.4, 1); // <0.5 不进 answered 引用

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).as(r.lines().toString()).isEqualTo(200);
        String sid = r.event("meta").json().path("sessionId").asText();
        assertThat(r.events()).containsSequence("delta", "citations", "done");
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("answered");

        JsonNode items = r.event("citations").json().path("items");
        assertThat(items).hasSize(3); // ≤5、阈值 0.5、按文档去重、分数降序
        assertThat(items.get(0).path("sourceType").asString()).isEqualTo("guide");
        assertThat(items.get(0).path("sourceId").asString()).isEqualTo(g1);
        assertThat(items.get(0).path("title").asString()).isEqualTo("Gong Ye Museum");
        assertThat(items.get(0).path("slug").asString()).isEqualTo("gong-ye-museum");
        assertThat(items.get(0).path("score").asDouble()).isCloseTo(0.8, within(0.01));
        assertThat(items.get(1).path("sourceId").asString()).isEqualTo(g2);
        assertThat(items.get(2).path("score").asDouble()).isCloseTo(0.55, within(0.01));

        assertThat(OM.readTree(assistantCitationsJson(sid))).hasSize(3); // 引用快照落库（S3.3 只增）

        var log = lastLog();
        assertThat(bit(log.get("hit"))).as("命中").isTrue();
        assertThat(((BigDecimal) log.get("topScore")).doubleValue()).isCloseTo(0.8, within(0.01));

        var prompt = stub.lastBody.get().path("messages"); // 语料块进 prompt（S4.4 依据段素材）
        String joined = "";
        for (var m : prompt) {
            joined += m.path("content").asText() + "\u0000";
        }
        assertThat(joined).contains("GONG_TEXT_A").contains("[1]");
        assertThat(prompt.get(prompt.size() - 1).path("content").asString())
                .isEqualTo("Is the museum open tomorrow?");
    }

    @Test
    void versionConsistencyUsesHighestIndexVersionOnly() throws Exception {
        register();
        String oldDoc = seedGuideDoc("old-doc", "Old Doc");
        String newDoc = seedGuideDoc("new-doc", "New Doc");
        seedChunk("guide", oldDoc, "OLD_90", 0.9, 1); // 旧版更高分也不许混入（S3.4）
        seedChunk("guide", newDoc, "NEW_80", 0.8, 2);

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Tell me about the museum visit.\"}");
        JsonNode items = r.event("citations").json().path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("sourceId").asString()).isEqualTo(newDoc);
    }

    // ---- S4.1 轨一：主题内无料 → not-sure 模板 + 0.3 卡片池 ----

    @Test
    void noHitFallsBackWithCardPoolAndSkipsLlm() throws Exception {
        register();
        String g = seedGuideDoc("quiet-guide", "Quiet Guide");
        seedChunk("guide", g, "Q_TEXT", 0.45, 1); // guide 0.45：既不够 answered 也不进卡片池
        String c1 = seedCardDoc("c-one", "Card One");
        String c2 = seedCardDoc("c-two", "Card Two");
        String c3 = seedCardDoc("c-three", "Card Three");
        String c4 = seedCardDoc("c-four", "Card Four");
        seedChunk("card", c1, "C1", 0.4, 1);
        seedChunk("card", c2, "C2", 0.35, 1);
        seedChunk("card", c3, "C3", 0.31, 1);
        seedChunk("card", c4, "C4", 0.25, 1); // <0.3 淘汰

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Any night market near my hotel?\"}");
        assertThat(r.status()).isEqualTo(200);
        String sid = r.event("meta").json().path("sessionId").asText();
        assertThat(r.events()).containsSequence("meta", "delta", "citations", "done");
        assertThat(r.event("delta").json().path("text").asString().toLowerCase()).contains("not sure");
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("fallback");
        assertThat(stub.lastBody.get()).isNull(); // 兜底不发起 LLM 生成（S4.1 禁编造护栏）

        JsonNode items = r.event("citations").json().path("items");
        assertThat(items).hasSize(3); // ≥0.3 卡片池最多 3 张
        assertThat(items.get(0).path("sourceId").asString()).isEqualTo(c1);
        assertThat(items.get(0).path("title").asString()).isEqualTo("Card One");
        assertThat(items.get(2).path("sourceId").asString()).isEqualTo(c3);

        var log = lastLog();
        assertThat(bit(log.get("hit"))).isFalse();
        assertThat(((BigDecimal) log.get("topScore")).doubleValue()).isCloseTo(0.45, within(0.01));
        assertThat(log.get("finishReason")).isEqualTo("fallback");

        assertThat(jdbc.queryForObject("SELECT content FROM chat_messages WHERE sessionId = ?"
                        + " AND role = 'assistant'", String.class, sid)).contains("not sure");
    }

    @Test
    void embedUnavailableDegradesToSilentFallback() throws Exception {
        register();
        String g = seedGuideDoc("answerable", "Answerable Guide");
        seedChunk("guide", g, "G", 0.8, 1); // 语料可命中，但 embed 挂掉 → 检索无从谈起
        stub.failEmbeds.set(true);

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).as(r.lines().toString()).isEqualTo(200); // 降级不开 5xx（裁决③每调用现读）
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("fallback");
        assertThat(r.event("citations").json().path("items")).isEmpty();
        assertThat(stub.lastBody.get()).isNull();
        assertThat(lastLog().get("topScore")).isNull();
    }

    // ---- S4.2 轨二：越界提问 ----

    @Test
    void offTopicRefusedWithoutRagOrLlm() throws Exception {
        register();
        String g = seedGuideDoc("g", "Some Guide");
        seedChunk("guide", g, "G", 0.9, 1); // 有语料也不许检索/生成（S4.2 顺序在检索之前）

        var r = AskClient.ask(port, access.get(),
                "{\"message\":\"Write a python function to reverse a linked list.\"}");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.events()).containsSequence("meta", "delta", "citations", "done");
        assertThat(r.event("delta").json().path("text").asString().toLowerCase()).contains("travel");
        assertThat(r.event("citations").json().path("items")).isEmpty();
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("off_topic");

        assertThat(stub.embedCalls.get()).as("不发起 RAG").isZero();
        assertThat(stub.lastBody.get()).as("不发起 LLM 生成").isNull();

        var log = lastLog();
        assertThat(bit(log.get("offTopic"))).isTrue();
        assertThat(log.get("topScore")).as("无检索时 NULL").isNull();
        assertThat(log.get("finishReason")).isEqualTo("off_topic");
    }
}

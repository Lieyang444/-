package com.myfirstproject.backend.guides.index;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R7 索引管道（S7.1–S7.4，tasks 2.3）。嵌入端用测试内嵌 HttpServer 桩（真 HTTP，
 * 与仓库"真 bean+真链路"风格一致；A6 的 mock embedding 5xx 即 failMode）。
 * 调度在 test profile 停摆（1h 首跳），用例手动驱动 drainBatch；退避已归零可同秒连败。
 */
class IndexPipelineTest extends AbstractIntegrationTest {

    private static HttpServer stub;
    private static final AtomicBoolean FAIL_MODE = new AtomicBoolean();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final List<Integer> LAST_INPUT_SIZES = new ArrayList<>();

    @Autowired
    private IndexConsumer consumer;

    private String access;

    @BeforeAll
    static void startStub() throws Exception {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/embeddings", ex -> {
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int inputs = json(req).path("input").size();
            CALLS.incrementAndGet();
            if (FAIL_MODE.get()) {
                ex.sendResponseHeaders(500, -1);
                ex.close();
                return;
            }
            LAST_INPUT_SIZES.add(inputs);
            StringBuilder sb = new StringBuilder("{\"data\":[");
            for (int i = 0; i < inputs; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"index\":").append(i).append(",\"embedding\":[0.1,0.2,0.3]}");
            }
            byte[] out = (sb + "]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        stub.start();
    }

    @AfterAll
    static void stopStub() {
        stub.stop(0);
    }

    @BeforeEach
    void resetStub() {
        FAIL_MODE.set(false);
        CALLS.set(0);
        LAST_INPUT_SIZES.clear();
    }

    @AfterEach
    void clearEmbedProps() {
        environment.getPropertySources().remove("embedTestProps");
    }

    private void setEmbedProps() {
        var sources = environment.getPropertySources();
        sources.remove("embedTestProps");
        sources.addFirst(new MapPropertySource("embedTestProps", Map.of(
                "app.embed.model", "stub-embed",
                "app.embed.base-url", "http://127.0.0.1:" + stub.getAddress().getPort(),
                "app.embed.api-key", "k")));
    }

    // ---- 造数据 helpers（与 AdminGuidesTest 同款最小集） ----

    private String admin(String method, String path, String body) throws Exception {
        Resp r = body == null
                ? send(method, "/api/v1/admin" + path, "authorization", "Bearer " + access)
                : sendBody(method, "/api/v1/admin" + path, body, "authorization", "Bearer " + access);
        assertThat(r.status()).as("%s %s -> %s", method, path, r.body())
                .isEqualTo(method.equals("POST") ? 201 : 200);
        return r.body();
    }

    private void expectOk(String method, String path) throws Exception {
        Resp r = send(method, "/api/v1/admin" + path, "authorization", "Bearer " + access);
        assertThat(r.status()).as(path + " -> " + r.body()).isEqualTo(200);
    }

    /** 注册 operator + 建"published 景点 + published 攻略"；返回 [attrId, guideId, slug]。 */
    private String[] publishedGuide() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ix-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
        String slug = "ix-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = json(admin("POST", "/attractions", "{\"slug\":\"" + slug + "\",\"nameEn\":\"T\","
                + "\"cityCode\":\"CN-BJ\",\"lat\":39.8,\"lng\":116.4}")).path("id").asText();
        String guideId = json(admin("POST", "/guides", "{\"attractionId\":\"" + attrId + "\","
                + "\"bodyMd\":\"# Visit\\n\\nBring docs.\",\"sourceLinks\":[{\"title\":\"o\","
                + "\"url\":\"https://o.test\"}],\"lastVerifiedAt\":\"2026-12-24\"}")).path("id").asText();
        expectOk("POST", "/attractions/" + attrId + "/publish");
        expectOk("POST", "/guides/" + guideId + "/publish");
        return new String[]{attrId, guideId, slug};
    }

    private Map<String, Object> outboxRow(int version) {
        return jdbc.queryForMap("SELECT * FROM index_outbox WHERE version = ? ORDER BY id DESC LIMIT 1", version);
    }

    private List<Map<String, Object>> vectorsOf(String sourceId) {
        return jdbc.queryForList("SELECT * FROM doc_embeddings WHERE sourceId = ? ORDER BY chunkIndex", sourceId);
    }

    // ---- S7.1 ----

    @Test
    void s7_1_publishEnqueuesAndConsumerIndexesChunks() throws Exception {
        String[] ids = publishedGuide();
        Map<String, Object> row = outboxRow(1);
        assertThat(row.get("op")).isEqualTo("UPSERT");
        assertThat(row.get("status")).isEqualTo("PENDING");

        setEmbedProps();
        assertThat(consumer.drainBatch()).isEqualTo(1);

        assertThat(outboxRow(1).get("status")).isEqualTo("DONE");
        List<Map<String, Object>> rows = vectorsOf(ids[1]);
        assertThat(rows).hasSize(1);
        assertThat((String) rows.get(0).get("chunkText")).contains("Bring docs.");
        assertThat(json((String) rows.get(0).get("embedding"))).isEqualTo(json("[0.1,0.2,0.3]"));
        assertThat(LAST_INPUT_SIZES).containsExactly(rows.size());   // 一次批量调用、块数一致
    }

    @Test
    void s7_1_hotPatchSwapsToSingleVersion() throws Exception {
        String[] ids = publishedGuide();
        setEmbedProps();
        consumer.drainBatch();
        assertThat(vectorsOf(ids[1])).allSatisfy(r -> assertThat(((Number) r.get("indexVersion")).intValue())
                .isEqualTo(1));

        admin("PATCH", "/guides/" + ids[1], "{\"bodyMd\":\"# Visit v2\\n\\nNew hours.\"}");
        assertThat(outboxRow(2).get("status")).isEqualTo("PENDING");
        consumer.drainBatch();

        List<Map<String, Object>> rows = vectorsOf(ids[1]);
        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(r ->
                assertThat(((Number) r.get("indexVersion")).intValue()).isEqualTo(2));   // 旧版已删，只见单一版本
        assertThat((String) rows.get(0).get("chunkText")).contains("New hours.");
    }

    // ---- S7.2 ----

    @Test
    void s7_2_offlineDeletesVectorsPerDocument() throws Exception {
        String[] ids = publishedGuide();
        String cardId = json(admin("POST", "/scene-cards", "{\"slug\":\"ix-c\","
                + "\"title\":\"Paying in China\",\"bodyMd\":\"Cash still works.\",\"scenarioTag\":\"payment\","
                + "\"sourceLinks\":[{\"title\":\"b\",\"url\":\"https://b.test\"}],\"lastVerifiedAt\":\"2026-12-24\"}"))
                .path("id").asText();
        expectOk("POST", "/scene-cards/" + cardId + "/publish");

        setEmbedProps();
        consumer.drainBatch();   // guide v1 + card v1
        assertThat(vectorsOf(ids[1])).isNotEmpty();
        assertThat(vectorsOf(cardId)).isNotEmpty();

        expectOk("POST", "/guides/" + ids[1] + "/offline");
        consumer.drainBatch();
        assertThat(vectorsOf(ids[1])).isEmpty();        // DELETE 生效
        assertThat(vectorsOf(cardId)).isNotEmpty();     // 其他文档不受影响

        expectOk("POST", "/scene-cards/" + cardId + "/offline");
        consumer.drainBatch();
        assertThat(vectorsOf(cardId)).isEmpty();
    }

    // ---- S7.3 ----

    @Test
    void s7_3_embedFailuresBackoffThenDeadLetterWithReadsUnaffected() throws Exception {
        String[] ids = publishedGuide();
        Resp pub = send("GET", "/api/v1/attractions/" + ids[2]);
        assertThat(pub.status()).isEqualTo(200);       // 已可公开读（嵌入宕前基线）

        setEmbedProps();
        FAIL_MODE.set(true);
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(consumer.drainBatch()).isEqualTo(1);
            Map<String, Object> row = outboxRow(1);
            assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(attempt);
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat((String) row.get("lastError")).contains("HTTP 500");
        }
        assertThat(consumer.drainBatch()).isEqualTo(1);   // 第 6 次=重试 #5 → 死信
        Map<String, Object> row = outboxRow(1);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(6);
        assertThat(consumer.drainBatch()).isZero();       // FAILED 不再触达

        assertThat(send("GET", "/api/v1/attractions/" + ids[2]).status()).isEqualTo(200);  // 全程公开读无恙
    }

    // ---- S7.4 ----

    @Test
    void s7_4_backlogHarmlessWithoutEmbeddingThenAutoDrains() throws Exception {
        String[] ids = publishedGuide();
        admin("PATCH", "/guides/" + ids[1], "{\"bodyMd\":\"# Visit v2\\n\\nLate config.\"}");

        assertThat(consumer.drainBatch()).isZero();     // 未配置：不动行、不计数、不报错
        List<Map<String, Object>> pending = jdbc.queryForList("SELECT * FROM index_outbox");
        assertThat(pending).hasSize(2);
        for (Map<String, Object> r : pending) {
            assertThat(r.get("status")).isEqualTo("PENDING");
            assertThat(((Number) r.get("attempts")).intValue()).isZero();
        }
        assertThat(jdbc.queryForList("SELECT * FROM doc_embeddings")).isEmpty();

        setEmbedProps();                                 // 配置就绪 → 自动排空
        assertThat(consumer.drainBatch()).isEqualTo(2);
        for (Map<String, Object> r : jdbc.queryForList("SELECT status FROM index_outbox")) {
            assertThat(r.get("status")).isEqualTo("DONE");
        }
        List<Map<String, Object>> rows = vectorsOf(ids[1]);
        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(r ->
                assertThat(((Number) r.get("indexVersion")).intValue()).isEqualTo(2));   // 终态=最新版本
    }
}

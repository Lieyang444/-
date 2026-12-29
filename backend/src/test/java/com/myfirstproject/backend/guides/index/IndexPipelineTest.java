package com.myfirstproject.backend.guides.index;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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

    /** 攻略侧那一行（expand-rag 2.4 后 publishAttraction 也入队 ⇒ 光按 version 查会撞行）。 */
    private Map<String, Object> outboxRow(int version) {
        return jdbc.queryForMap("SELECT * FROM index_outbox WHERE sourceType = 'guide' AND version = ?"
                + " ORDER BY id DESC LIMIT 1", version);
    }

    private List<Map<String, Object>> vectorsOf(String sourceId) {
        return jdbc.queryForList("SELECT * FROM doc_embeddings WHERE sourceId = ? ORDER BY chunkIndex", sourceId);
    }

    /** 只注册 operator（事实卡/文章用例不需要攻略在场）。 */
    private void operator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"op-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    /** 文章面入队断言用：以 owner 身份写 articles（写门在 test profile 关）。 */
    private String article(String title, String content, String status, String token) throws Exception {
        String body = "{\"title\":\"" + title + "\",\"content\":\"" + content + "\""
                + (status == null ? "" : ",\"status\":\"" + status + "\"") + "}";
        Resp r = sendBody("POST", "/api/v1/articles", body, "authorization", "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private List<String> linesOf(String sourceId) {
        List<Map<String, Object>> rows = vectorsOf(sourceId);
        assertThat(rows).as("doc_embeddings rows of " + sourceId).hasSize(1);
        return List.of(((String) rows.get(0).get("chunkText")).split("\n", -1));
    }

    // ---- S7.6 景点事实卡装配（expand-rag-knowledge-base 2.1 / 2.6） ----

    @Test
    void s7_6_attractionFactCardRendersFieldLinesInFixedOrder() throws Exception {
        operator();
        String slug = "fc-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = json(admin("POST", "/attractions", "{\"slug\":\"" + slug + "\",\"nameEn\":\"Shenzhen Bay"
                + " Park\",\"nameZh\":\"深圳湾公园\",\"cityCode\":\"CN-BJ\",\"addressEn\":\"3006 Binhai Blvd\","
                + "\"description\":\"A 13 km seaside promenade.\","
                + "\"openHours\":[{\"day\":\"Mon\",\"open\":\"06:00\",\"close\":\"23:00\"},"
                + "{\"day\":\"Sun\",\"open\":\"06:00\",\"close\":\"23:00\"}],"
                + "\"transport\":[{\"mode\":\"metro\",\"line\":\"Line 9\",\"station\":\"Shenzhen Bay Park Stn\","
                + "\"note\":\"exit D2 walk 5 min\"},{\"mode\":\"bus\",\"line\":\"37\","
                + "\"station\":\"Bay Park Stop\"}],\"ticketPriceNote\":\"Free\"}")).path("id").asText();
        expectOk("POST", "/attractions/" + attrId + "/publish");

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM index_outbox WHERE sourceType = 'attraction'"
                + " AND sourceId = ?", attrId);
        assertThat(row.get("op")).isEqualTo("UPSERT");
        assertThat(((Number) row.get("version")).intValue()).isEqualTo(1);

        setEmbedProps();
        consumer.drainBatch();

        assertThat(linesOf(attrId)).containsExactly(
                "# Shenzhen Bay Park（深圳湾公园）",
                "City: CN-BJ",
                "Open: Mon 06:00–23:00 · Sun 06:00–23:00",
                "Getting in: metro Line 9 → Shenzhen Bay Park Stn, exit D2 walk 5 min",
                "Getting in: bus 37 → Bay Park Stop",
                "Ticket: Free",
                "About: A 13 km seaside promenade.",
                "Address: 3006 Binhai Blvd");
        // 事实卡由结构化字段派生：攻略正文一行都不参与（本例压根没有攻略）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_guides WHERE attractionId = ?",
                Integer.class, attrId)).isZero();
        // S7.8：dimension 即桩向量长度，写入时取
        assertThat(((Number) vectorsOf(attrId).get(0).get("dimension")).intValue()).isEqualTo(3);
    }

    @Test
    void s7_6_sparseAttractionSkipsWholeLinesWithoutEmptyResidue() throws Exception {
        operator();
        String slug = "sp-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = json(admin("POST", "/attractions", "{\"slug\":\"" + slug + "\",\"nameEn\":\"Sparse Site\","
                + "\"cityCode\":\"CN-BJ\",\"ticketPriceNote\":\"Free\"}")).path("id").asText();
        expectOk("POST", "/attractions/" + attrId + "/publish");
        setEmbedProps();
        consumer.drainBatch();

        assertThat(linesOf(attrId)).containsExactly("# Sparse Site", "City: CN-BJ", "Ticket: Free");
        assertThat(((Number) vectorsOf(attrId).get(0).get("dimension")).intValue())
                .as("稀疏文档同样落 dimension（S7.8 无豁免分支）").isEqualTo(3);
    }

    // ---- S7.7 文章装配（tasks 2.2） ----

    @Test
    void s7_7_articleCorpusIsTitlePlusRawMarkdownOnlyWhenPublished() throws Exception {
        operator();
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"au-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        String token = json(r.body()).path("accessToken").asText();

        String draftId = article("Draft lede", "hidden **body**", null, token);
        assertThat(jdbc.queryForList("SELECT * FROM index_outbox WHERE sourceType = 'article'")).isEmpty();

        String pubId = article("First 48 Hours", "Start at **the bay**.", "published", token);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM index_outbox WHERE sourceType = 'article'"
                + " AND sourceId = ?", pubId);
        assertThat(row.get("op")).isEqualTo("UPSERT");

        setEmbedProps();
        consumer.drainBatch();

        assertThat(jdbc.queryForList("SELECT * FROM doc_embeddings WHERE sourceId = ?", draftId)).isEmpty();
        assertThat(linesOf(pubId)).containsExactly("# First 48 Hours", "Start at **the bay**.");
    }

    // ---- S7.2 空装配等价 DELETE（tasks 2.3） ----

    @Test
    void s7_2_emptyAssemblyDropsOldVectorsAndMarksDone() throws Exception {
        String[] ids = publishedGuide();
        setEmbedProps();
        consumer.drainBatch();
        assertThat(vectorsOf(ids[1])).isNotEmpty();          // v1 在场

        jdbc.update("UPDATE attraction_guides SET bodyMd = '' WHERE id = ?", ids[1]);
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, status, attempts, updatedAt)"
                + " VALUES ('guide', ?, 'UPSERT', 2, 'PENDING', 0, NOW(3))", ids[1]);

        assertThat(consumer.drainBatch()).isPositive();
        assertThat(vectorsOf(ids[1])).as("空装配 ⇒ 旧行不再可检索").isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM index_outbox WHERE sourceType = 'guide'"
                + " AND sourceId = ? AND version = 2", String.class, ids[1])).isEqualTo("DONE");
    }

    @Test
    void s7_2_hardDeletedSourceRowIsNotDeadLetter() throws Exception {
        operator();
        // articles 是硬删表：源行消失是正常态（S7.2 明文 SHALL NOT 一律按死信处理）
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, status, attempts, updatedAt)"
                + " VALUES ('article', ?, 'UPSERT', 1, 'PENDING', 0, NOW(3))", UUID.randomUUID().toString());
        setEmbedProps();
        assertThat(consumer.drainBatch()).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM index_outbox WHERE sourceType = 'article'");
        assertThat(row.get("status")).isEqualTo("DONE");
        assertThat(jdbc.queryForList("SELECT * FROM doc_embeddings")).isEmpty();
    }


    // ---- S7.1 ----

    @Test
    void s7_1_publishEnqueuesAndConsumerIndexesChunks() throws Exception {
        String[] ids = publishedGuide();
        Map<String, Object> row = outboxRow(1);
        assertThat(row.get("op")).isEqualTo("UPSERT");
        assertThat(row.get("status")).isEqualTo("PENDING");

        setEmbedProps();
        // 2.4 之后 publishAttraction 也入队：一次 publishGuide 现场 = guide + attraction 两个文档
        assertThat(consumer.drainBatch()).isEqualTo(2);

        assertThat(outboxRow(1).get("status")).isEqualTo("DONE");
        List<Map<String, Object>> rows = vectorsOf(ids[1]);
        assertThat(rows).hasSize(1);
        assertThat((String) rows.get(0).get("chunkText")).contains("Bring docs.");
        assertThat(json((String) rows.get(0).get("embedding"))).isEqualTo(json("[0.1,0.2,0.3]"));
        assertThat(LAST_INPUT_SIZES).containsExactly(1, 1);   // 每文档一次批量调用、块数一致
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
            assertThat(consumer.drainBatch()).isEqualTo(2);   // guide + attraction 同 tick 连败
            Map<String, Object> row = outboxRow(1);
            assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(attempt);
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat((String) row.get("lastError")).contains("HTTP 500");
        }
        assertThat(consumer.drainBatch()).isEqualTo(2);   // 第 6 次=重试 #5 → 死信
        Map<String, Object> row = outboxRow(1);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(6);
        assertThat(consumer.drainBatch()).isZero();       // FAILED 不再触达

        assertThat(send("GET", "/api/v1/attractions/" + ids[2]).status()).isEqualTo(200);  // 全程公开读无恙
    }

    /**
     * S7.3 死信可观测性：spec 写的是"error 日志含 MDC traceId"。MDC 里 put/remove 过不构成观测——
     * 值必须出现在发射面（本仓 logging pattern 不含 %X{traceId}，故只能由消息自带），
     * 否则运维拿到一条 dead-letter 行无从关联同一次尝试的其余日志。
     */
    @Test
    void s7_3_deadLetterErrorLog_carriesMdcTraceId() throws Exception {
        publishedGuide();
        setEmbedProps();
        FAIL_MODE.set(true);

        ListAppender<ILoggingEvent> events = watchLogs(IndexConsumer.class);
        try {
            for (int round = 1; round <= 6; round++) {
                assertThat(consumer.drainBatch()).as("round %s", round).isEqualTo(2);
            }
        } finally {
            ((Logger) LoggerFactory.getLogger(IndexConsumer.class)).detachAppender(events);
        }
        assertThat(outboxRow(1).get("status")).isEqualTo("FAILED");

        assertThat(events.list)
                .filteredOn(e -> e.getLevel() == Level.ERROR)
                .anySatisfy(e -> assertThat(e.getFormattedMessage())
                        .containsPattern("traceId=[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}"
                                + "-[89ab][0-9a-f]{3}-[0-9a-f]{12}"));
    }

    /** 挂一个 ListAppender 收某类的日志（沿用 AskRagTest/MailSenderTest 判例；用例内自解绑）。 */
    private static ListAppender<ILoggingEvent> watchLogs(Class<?> target) {
        Logger logger = (Logger) LoggerFactory.getLogger(target);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    // ---- S7.4 ----

    @Test
    void s7_4_backlogHarmlessWithoutEmbeddingThenAutoDrains() throws Exception {
        String[] ids = publishedGuide();
        admin("PATCH", "/guides/" + ids[1], "{\"bodyMd\":\"# Visit v2\\n\\nLate config.\"}");

        assertThat(consumer.drainBatch()).isZero();     // 未配置：不动行、不计数、不报错
        List<Map<String, Object>> pending = jdbc.queryForList("SELECT * FROM index_outbox");
        assertThat(pending).as("guide v1 + guide v2 + attraction v1").hasSize(3);
        for (Map<String, Object> r : pending) {
            assertThat(r.get("status")).isEqualTo("PENDING");
            assertThat(((Number) r.get("attempts")).intValue()).isZero();
        }
        assertThat(jdbc.queryForList("SELECT * FROM doc_embeddings")).isEmpty();

        setEmbedProps();                                 // 配置就绪 → 自动排空
        assertThat(consumer.drainBatch()).isEqualTo(3);
        for (Map<String, Object> r : jdbc.queryForList("SELECT status FROM index_outbox")) {
            assertThat(r.get("status")).isEqualTo("DONE");
        }
        List<Map<String, Object>> rows = vectorsOf(ids[1]);
        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(r ->
                assertThat(((Number) r.get("indexVersion")).intValue()).isEqualTo(2));   // 终态=最新版本
    }
}

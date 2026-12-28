package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * expand-rag-knowledge-base tasks 4.1/4.2（guides R12 / S12.1–S12.2）：索引运维面。
 *
 * <p>本轮的立项理由就是"RAG 静默空转了 57 篇也没人知道"，所以这里的重点不是端点能返 200，
 * 而是<b>没料/没配置/维度混用三种难堪状态都必须如实写在响应里</b>——观测面一旦为了好看而
 * 5xx 或省略字段，就又回到翻日志的老路上。造数一律直连 jdbc（outbox 需要指定历史时刻，
 * 经业务接口造不出来），入队点本身由 AdminGuidesTest/ArticleIndexTest 钉。
 */
class IndexAdminHealthTest extends AbstractIntegrationTest {

    private static final String HEALTH = "/api/v1/admin/index/health";
    private static final String REINDEX = "/api/v1/admin/index/reindex";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;

    @AfterEach
    void clearEmbedProps() {
        environment.getPropertySources().remove("healthTestProps");
    }

    /** isConfigured() 只看 model + base-url 是否齐备（不发请求），故无需真端点。 */
    private void setEmbedConfigured() {
        var sources = environment.getPropertySources();
        sources.remove("healthTestProps");
        sources.addFirst(new MapPropertySource("healthTestProps", Map.of(
                "app.embed.model", "stub-embed",
                "app.embed.base-url", "http://127.0.0.1:1",
                "app.embed.api-key", "k")));
    }

    private String operator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ih-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
        return access;
    }

    private Resp health() throws Exception {
        return send("GET", HEALTH, "authorization", "Bearer " + access);
    }

    private Resp reindex() throws Exception {
        return sendBody("POST", REINDEX, "{}", "authorization", "Bearer " + access);
    }

    // ---- 造数：published 四类文档 + outbox 行 + 向量行 ----

    private void seedPublishedGuide(String id) {
        String attrId = UUID.randomUUID().toString();
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Seed Site', ?, 'CN-BJ', 'published', ?, ?)",
                attrId, "seed-" + attrId, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                id, attrId, TODAY.minusDays(1), now, now, now);
    }

    private void seedPublishedCard(String id) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'Seed Card', 'b', 'payment', '[]', ?, 'published', ?, ?, ?)",
                id, "seed-" + id, TODAY.minusDays(1), now, now, now);
    }

    /** 景点本体（事实卡的可索引面）；status 传 draft 用来验证 reindex 不捞未上架的。 */
    private String seedAttraction(String status) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, ticketPriceNote,"
                        + " createdAt, updatedAt) VALUES (?, 'Bare Site', ?, 'CN-BJ', ?, '30 CNY', ?, ?)",
                id, "bare-" + id, status, now, now);
        return id;
    }

    /** articles 无 publishedAt 列（V12 只给 status + 时间戳对），故状态就是唯一判据。 */
    private String seedArticle(String status) {
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO articles (id, authorId, title, content, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'Seed Article', 'body', ?, ?, ?)",
                id, seedAuthor(), status, now, now);
        return id;
    }

    private String seedAuthor() {
        String id = UUID.randomUUID().toString();
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        // users.id 是 CHAR(36)，加前缀会 1406 Data too long
        jdbc.update("INSERT INTO users (id, email, passwordHash, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'x', 'active', ?, ?)", id, "ih-" + id + "@x.com", now, now);
        return id;
    }

    private void seedOutbox(String type, String id, String op, int version, String status,
                            int attempts, String lastError, int ageSeconds) {
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, status, attempts,"
                        + " lastError, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?,"
                        + " TIMESTAMPADD(SECOND, ?, UTC_TIMESTAMP()))",
                type, id, op, version, status, attempts, lastError, -ageSeconds);
    }

    private void seedVector(String type, String id, String text, String vector, int version) {
        int idx = jdbc.queryForObject("SELECT COUNT(*) FROM doc_embeddings WHERE sourceType = ?"
                + " AND sourceId = ? AND indexVersion = ?", Integer.class, type, id, version);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                        + " dimension, indexVersion) VALUES (?, ?, ?, ?, ?, ?, ?)",
                type, id, idx, text, vector, json(vector).size(), version);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // ---- S12.1 health ----

    @Test
    @DisplayName("S12.1 空库 + 未配置：仍 200，可观测项一律 null/0（观测面不得因没料而 5xx）")
    void s12_1_emptyIndexIs200WithNulls() throws Exception {
        operator();
        Resp r = health();
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode b = json(r.body());
        assertThat(b.path("configured").asBoolean()).as("未配 AI_EMBED_* ⇒ false").isFalse();
        assertThat(b.path("indexVersion").isNull()).isTrue();
        assertThat(b.path("dimension").isNull()).isTrue();
        assertThat(b.path("documents").asInt()).isZero();
        assertThat(b.path("chunks").asInt()).isZero();
        assertThat(b.path("lastError").isNull()).as("没失败过就别编一条").isTrue();
        JsonNode o = b.path("outbox");
        assertThat(o.path("pending").asInt()).isZero();
        assertThat(o.path("done").asInt()).isZero();
        assertThat(o.path("failed").asInt()).isZero();
        assertThat(o.path("oldestPendingSeconds").isNull()).as("无积压 ⇒ null，不是 0").isTrue();
        assertThat(o.path("maxAttempts").asInt()).isZero();
    }

    @Test
    @DisplayName("S12.1 计数取当前单一版本：documents/chunks/dimension 与库内实况对账，旧版行不计入")
    void s12_1_countsReflectCurrentVersionOnly() throws Exception {
        operator();
        setEmbedConfigured();
        String g1 = UUID.randomUUID().toString();
        String g2 = UUID.randomUUID().toString();
        seedPublishedGuide(g1);
        seedPublishedGuide(g2);
        seedVector("guide", g1, "A", "[0.1,0.2]", 7);
        seedVector("guide", g1, "B", "[0.1,0.2]", 7);   // 同文档次 chunk ⇒ documents 不重复计
        seedVector("guide", g2, "C", "[0.1,0.2]", 7);
        seedVector("guide", g2, "STALE", "[0.1,0.2]", 6); // 旧版残留（S3.4）不得进计数
        seedOutbox("guide", g1, "UPSERT", 1, "DONE", 0, null, 10);
        seedOutbox("guide", g2, "UPSERT", 1, "PENDING", 0, null, 130);
        seedOutbox("card", "c-x", "UPSERT", 1, "FAILED", 3, "embed endpoint returned HTTP 500", 60);

        JsonNode b = json(health().body());
        assertThat(b.path("configured").asBoolean()).isTrue();
        assertThat(b.path("indexVersion").asInt()).isEqualTo(7);
        assertThat(b.path("dimension").asInt()).as("快照内单一维度").isEqualTo(2);
        assertThat(b.path("documents").asInt()).isEqualTo(2);
        assertThat(b.path("chunks").asInt()).isEqualTo(3);
        JsonNode o = b.path("outbox");
        assertThat(o.path("pending").asInt()).isEqualTo(1);
        assertThat(o.path("done").asInt()).isEqualTo(1);
        assertThat(o.path("failed").asInt()).isEqualTo(1);
        assertThat(o.path("maxAttempts").asInt()).as("未消化行的最大 attempts（退避第几档一眼可见）")
                .isEqualTo(3);
        assertThat(o.path("oldestPendingSeconds").asLong())
                .as("最老 PENDING 的等待秒数").isBetween(125L, 140L);
    }

    @Test
    @DisplayName("S12.1 维度混用：dimension 报 null 且 lastError 位置给 mixed-dimension（运维据此触发 reindex）")
    void s12_1_mixedDimensionSurfacesMarker() throws Exception {
        operator();
        String g = UUID.randomUUID().toString();
        seedPublishedGuide(g);
        seedVector("guide", g, "NEW_MODEL", "[0.1,0.2,0.3,0.4]", 3);
        seedVector("guide", g, "OLD_MODEL", "[0.1,0.2]", 3);

        JsonNode b = json(health().body());
        assertThat(b.path("dimension").isNull()).as("混用 ⇒ 不给单一假维度").isTrue();
        assertThat(b.path("lastError").asText()).isEqualTo("mixed-dimension");
        assertThat(b.path("documents").asInt()).isEqualTo(1);
        assertThat(b.path("chunks").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("S12.1 最近一条 FAILED 的 lastError 直接可见（S7.3 死信从只进日志变成有仪表盘）")
    void s12_1_lastErrorFromMostRecentFailedRow() throws Exception {
        operator();
        seedOutbox("card", "old", "UPSERT", 1, "FAILED", 6, "HTTP 500", 600);
        seedOutbox("card", "new", "UPSERT", 1, "FAILED", 6, "HTTP 401 unauthorized", 30);

        assertThat(json(health().body()).path("lastError").asText())
                .as("取最近的那条，不是最早的那条").isEqualTo("HTTP 401 unauthorized");
    }

    @Test
    @DisplayName("S12.1 门：匿名 401、登录但非 operator 403（复用 /api/v1/admin/** 既有门，零新错误码）")
    void s12_1_gateRejectsAnonymousAndNonOperator() throws Exception {
        assertThat(send("GET", HEALTH).status()).isEqualTo(401);
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ih-nope-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        String t = json(r.body()).path("accessToken").asText();
        assertThat(send("GET", HEALTH, "authorization", "Bearer " + t).status()).isEqualTo(403);
        assertThat(sendBody("POST", REINDEX, "{}", "authorization", "Bearer " + t).status()).isEqualTo(403);
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).as("被拒的 reindex 零副作用").isZero();
    }

    // ---- S12.2 reindex ----

    @Test
    @DisplayName("S12.2 reindex 覆盖四类可索引文档、跳过 draft 与已有待消化行，连点第二次为 0")
    void s12_2_reindexCoversFourSourcesAndIsIdempotent() throws Exception {
        operator();
        String g = UUID.randomUUID().toString();
        String c = UUID.randomUUID().toString();
        seedPublishedGuide(g);
        seedPublishedCard(c);
        String attrPublished = seedAttraction("published");
        seedAttraction("draft");                                  // 未上架 ⇒ 不得入队
        String artPublished = seedArticle("published");
        seedArticle("draft");                                     // draft 零泄漏 ⇒ 不得入队
        seedOutbox("guide", g, "UPSERT", 1, "PENDING", 0, null, 5); // 已在队列里 ⇒ 跳过，不重复计费
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).isEqualTo(1);

        Resp first = reindex();
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        JsonNode b = json(first.body());
        assertThat(b.path("enqueued").asInt())
                .as("card 1 + attraction 2（含攻略自己那个景点——2.4 之后景点本体也是独立文档）"
                        + " + article 1；guide 已有 PENDING 被跳过、两个 draft 不算")
                .isEqualTo(4);

        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'card'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'attraction'"
                + " AND sourceId = ?", attrPublished)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'article'"
                + " AND sourceId = ?", artPublished)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE op = 'DELETE'"))
                .as("重灌全是 UPSERT").isZero();

        Resp second = reindex();
        assertThat(json(second.body()).path("enqueued").asInt())
                .as("连点幂等：已有 PENDING 的文档不重复入队").isZero();
        assertThat(count("SELECT COUNT(*) FROM index_outbox"))
                .as("原有 1 行 PENDING + 本轮 4 行，一行不多").isEqualTo(5);
    }

    @Test
    @DisplayName("S12.2 未配置 embed 时 reindex 仍 200 且确实入队（补配后自动排空是既有正确行为，不是 4xx）")
    void s12_2_reindexWithUnconfiguredEmbedStillEnqueues() throws Exception {
        operator();
        seedPublishedCard(UUID.randomUUID().toString());
        Resp r = reindex();
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode b = json(r.body());
        assertThat(b.path("configured").asBoolean()).isFalse();
        assertThat(b.path("enqueued").asInt()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE status = 'PENDING'")).isEqualTo(1);
        assertThat(json(health().body()).path("outbox").path("pending").asInt())
                .as("入队后 health 能看到积压，这才是可诊断的闭环").isEqualTo(1);
    }
}

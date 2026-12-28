package com.myfirstproject.backend.qa;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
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

    /** 端到端用例要真驱动索引管道（其余用例手播 doc_embeddings，图快且分数可控）。 */
    @org.springframework.beans.factory.annotation.Autowired
    com.myfirstproject.backend.common.IndexOutbox outbox;

    @org.springframework.beans.factory.annotation.Autowired
    com.myfirstproject.backend.guides.index.IndexConsumer consumer;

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

    /** S7.1：景点本体自己进索引（事实卡），引用面要能给出它的对外 slug。 */
    String seedAttractionDoc(String slug, String nameEn) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'CN-BJ', 'published', ?, ?)", id, nameEn, slug, now, now);
        return id;
    }

    /** S7.7：文章进索引；`articles` 无 slug 列（specs/articles §1 一期不做），故对外定位符就是 id。 */
    String seedArticleDoc(String title) {
        String id = UUID.randomUUID().toString();
        String author = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO users (id, email, passwordHash, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'x', 'active', ?, ?)", author, "rag-au-" + author + "@x.com",
                now, now);
        jdbc.update("INSERT INTO articles (id, authorId, title, content, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'body', 'published', ?, ?)", id, author, title, now, now);
        return id;
    }

    void seedChunk(String type, String sourceId, String text, double x, int version) {
        double y = Math.sqrt(1 - x * x);
        seedChunk(type, sourceId, text, "[" + x + "," + y + "]", version);
    }

    /** S7.8：`dimension` 由向量字面量实算（与 IndexConsumer 同口径），播种面也不许手填。 */
    void seedChunk(String type, String sourceId, String text, String vector, int version) {
        Integer idx = jdbc.queryForObject("SELECT COALESCE(MAX(chunkIndex) + 1, 0) FROM doc_embeddings"
                        + " WHERE sourceType = ? AND sourceId = ? AND indexVersion = ?",
                Integer.class, type, sourceId, version); // uq_chunk 让同文档多 chunk 需递增号
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                        + " dimension, indexVersion) VALUES (?, ?, ?, ?, ?, ?, ?)",
                type, sourceId, idx, text, vector, OM.readTree(vector).size(), version);
    }

    /** n 维桩向量：首分量 x、其余均分余量，仍为单位向量（查询 [1,0] 时分数=x）。 */
    static String unitVector(int n, double x) {
        double rest = Math.sqrt((1 - x * x) / (n - 1));
        StringBuilder sb = new StringBuilder("[").append(x);
        for (int i = 1; i < n; i++) {
            sb.append(',').append(rest);
        }
        return sb.append(']').toString();
    }

    Map<String, Object> lastLog() {
        return jdbc.queryForMap("SELECT hit, topScore, offTopic, finishReason, firstTokenMs"
                + " FROM ai_query_log ORDER BY id DESC LIMIT 1");
    }

    /** TINYINT(1) 列经 JDBC 映射为 Boolean（非 Number），断言位值走此归一。 */
    private static boolean bit(Object columnValue) {
        return Boolean.TRUE.equals(columnValue);
    }

    /** 挂一个 ListAppender 收某类的日志（沿用 MailSenderTest 判例；用例内自解绑）。 */
    static ListAppender<ILoggingEvent> watchLogs(Class<?> target) {
        Logger logger = (Logger) LoggerFactory.getLogger(target);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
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

    // ---- S3.1 四类来源齐全（expand-rag-knowledge-base 5.1） ----

    @Test
    @DisplayName("S3.1 命中跨四类来源：citations 四条齐全，attraction 给 slug、article 的 slug 位就是 id")
    void citationsCoverAllFourSourceTypes() throws Exception {
        register();
        String g = seedGuideDoc("g-attr-slug", "Guide Owner Site");
        String c = seedCardDoc("c-slug", "Card Title");
        String a = seedAttractionDoc("attr-slug", "Attraction Name En");
        String ar = seedArticleDoc("Article Title");
        seedChunk("guide", g, "G_TEXT", 0.9, 1);
        seedChunk("card", c, "C_TEXT", 0.8, 1);
        seedChunk("attraction", a, "A_TEXT", 0.7, 1);
        seedChunk("article", ar, "AR_TEXT", 0.6, 1);

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).as(r.lines().toString()).isEqualTo(200);
        JsonNode items = r.event("citations").json().path("items");
        // 「漏一类即静默少一条」：来源值域从 2 扩到 4，标题查询循环漏改时分数照样命中、只是引用不见
        assertThat(items).as("四条齐全，且按分数降序").hasSize(4);
        List<String> types = new java.util.ArrayList<>();
        for (JsonNode n : items) {
            types.add(n.path("sourceType").asString());
        }
        assertThat(types).containsExactly("guide", "card", "attraction", "article");

        JsonNode attr = items.get(2);
        assertThat(attr.path("title").asString()).isEqualTo("Attraction Name En");
        assertThat(attr.path("slug").asString()).isEqualTo("attr-slug");
        JsonNode art = items.get(3);
        assertThat(art.path("title").asString()).isEqualTo("Article Title");
        assertThat(art.path("slug").asString()).as("articles 无 slug 列 ⇒ 对外定位符取 id")
                .isEqualTo(art.path("sourceId").asString()).isEqualTo(ar);

        assertThat(OM.readTree(assistantCitationsJson(r.event("meta").json().path("sessionId").asText())))
                .as("引用快照落库同步四类").hasSize(4);
    }

    // ---- 端到端：装配→索引→检索→引用（expand-rag-knowledge-base 6.2，桩嵌入、CI 必跑） ----

    @Test
    @DisplayName("端到端：两类新来源从装配到引用五字段齐全（真索引行，不手播 doc_embeddings）")
    void newSourcesSurviveAssemblyThroughCitation() throws Exception {
        register();
        String attr = seedAttractionDoc("e2e-attraction", "E2E Attraction");
        String art = seedArticleDoc("E2E Article");
        outbox.enqueue("attraction", attr, "UPSERT");
        outbox.enqueue("article", art, "UPSERT");
        assertThat(consumer.drainBatch()).as("两类各排空一次").isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM doc_embeddings WHERE sourceType = ?"
                        + " AND sourceId = ?", Integer.class, "attraction", attr))
                .as("装配确实落了向量行（空装配会被当 DELETE 蒙过去）").isPositive();

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).as(r.lines().toString()).isEqualTo(200);
        JsonNode items = r.event("citations").json().path("items");
        List<String> types = new java.util.ArrayList<>();
        for (JsonNode n : items) {
            types.add(n.path("sourceType").asString());
            // itemsOf 用 Map.of 组帧 ⇒ 键序无定义，只能校"恰好这五个"
            assertThat(new java.util.ArrayList<>(n.propertyNames()))
                    .as("引用五字段零增删（S3.2）").containsExactlyInAnyOrder(
                            "sourceType", "sourceId", "title", "slug", "score");
        }
        assertThat(types).containsExactlyInAnyOrder("attraction", "article");

        for (JsonNode n : items) {
            if ("attraction".equals(n.path("sourceType").asString())) {
                assertThat(n.path("title").asString()).isEqualTo("E2E Attraction");
                assertThat(n.path("slug").asString()).isEqualTo("e2e-attraction");
            } else {
                assertThat(n.path("title").asString()).isEqualTo("E2E Article");
                assertThat(n.path("slug").asString()).isEqualTo(n.path("sourceId").asString());
            }
        }
    }

    // ---- S7.8 维度守卫（expand-rag-knowledge-base 3.1） ----

    @Test
    @DisplayName("S7.8 查询向量维度≠库内维度：降级为空结果走兜底，绝不再给截断出来的高分")
    void dimensionMismatchDegradesToFallbackInsteadOfGarbageScores() throws Exception {
        register();
        String g = seedGuideDoc("wide-corpus", "Wide Corpus");
        // 换模型后的真实形状：库内 8 维、查询向量仍是桩的 2 维。守卫前 cosine 以 min(2,8) 截断
        // ⇒ x=0.9 照旧进 answered 引用（错乱高分、且分母只算了前两个分量）；守卫后必须整体降级。
        seedChunk("guide", g, "WIDE_90", unitVector(8, 0.9), 1);

        var warned = watchLogs(RagSearchService.class);
        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).as(r.lines().toString()).isEqualTo(200); // 降级不开 5xx（裁决③）
        assertThat(r.event("citations").json().path("items")).as("不再有错乱命中").isEmpty();
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("fallback");
        assertThat(stub.lastBody.get()).as("兜底不发起 LLM 生成").isNull();

        var log = lastLog();
        assertThat(log.get("topScore")).as("未发生检索 ⇒ NULL，不得记截断分数").isNull();
        assertThat(bit(log.get("hit"))).isFalse();

        assertThat(warned.list.stream().map(e -> e.getFormattedMessage()).reduce("", (a, b) -> a + "\n" + b))
                .as("warn 须同时给出两个维度，否则运维无从判断是查询侧还是库侧变了")
                .contains("2").contains("8");
    }

    @Test
    @DisplayName("S7.8 同一版本内维度混用：整个快照判为不可信，全部降级（不得只信其中一维）")
    void mixedDimensionsInSnapshotDegradeWholeSnapshot() throws Exception {
        register();
        String ok = seedGuideDoc("dim-2", "Dim Two Guide");
        String wide = seedGuideDoc("dim-8", "Dim Eight Guide");
        seedChunk("guide", ok, "NARROW_95", 0.95, 1); // 与查询同维的一条也不放行
        seedChunk("guide", wide, "WIDE_90", unitVector(8, 0.9), 1);

        var r = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.event("citations").json().path("items")).isEmpty();
        assertThat(r.event("done").json().path("finishReason").asString()).isEqualTo("fallback");
        assertThat(lastLog().get("topScore")).isNull();
    }
}

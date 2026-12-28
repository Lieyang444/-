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

/** R1/R2 流程侧（S1.4 同会话并发、S1.6 每分钟配额、S2.1 标题、S2.2 窗口、S1.1 ping 帧与流式性）。 */
class AskFlowTest extends AbstractIntegrationTest {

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
        setAiProps(stub.baseUrl());
        seedAnswerableChunk(); // 1.5 后 answered 路径以检索命中为前提，各用例统一备料
    }

    /** 可命中语料一条（guide 0.8，embed 桩恒回 [1,0] → 分数=横坐标）。 */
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
    void clearProps() {
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.remove("aiFlowProps");
        s.remove("quotaProps");
    }

    private void setAiProps(String baseUrl) {
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.addFirst(new MapPropertySource("aiTestProps", Map.of(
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

    /** ping 间隔压到 60ms（生产默认 15000）：慢桩下必然落进流窗口。 */
    private void setFastPing() {
        var s = environment.getPropertySources();
        s.remove("aiFlowProps");
        s.addFirst(new MapPropertySource("aiFlowProps", Map.of("app.ai.ping-ms", 60)));
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"fl-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    @Test
    void sameSessionConcurrentAskGets409DifferentSessionProceeds() throws Exception {
        register();
        // 先 NORMAL 快问建立共享会话：隐式建档每题一新会话，不显式共用 sessionId 锁互不冲突
        var seed = AskClient.ask(port, access.get(), "{\"message\":\"seed question to open session\"}");
        String sid = seed.event("meta").json().path("sessionId").asText();
        stub.mode.set(AiStubServer.Mode.SLOW); // ~750ms 流窗口
        Thread first = new Thread(() -> {
            try {
                AskClient.ask(port, access.get(),
                        "{\"sessionId\":\"" + sid + "\",\"message\":\"first in progress question\"}");
            } catch (Exception ignored) {
            }
        });
        first.start();
        Thread.sleep(150); // 确保第一请求已过 meta 进入生成

        Resp busy = sendBody("POST", "/api/v1/ask",
                "{\"sessionId\":\"" + sid + "\",\"message\":\"second same session\"}",
                "authorization", "Bearer " + access.get());
        assertThat(busy.status()).isEqualTo(409);
        assertThat(json(busy.body()).path("code").asText()).isEqualTo("ASK_IN_PROGRESS");

        // 同用户不同会话可并发（S1.4 括注）
        var other = AskClient.ask(port, access.get(), "{\"message\":\"other session goes through\"}");
        assertThat(other.status()).isEqualTo(200);
        first.join();
        // 完成后锁释放：可再次提问同一会话
        var after = AskClient.ask(port, access.get(),
                "{\"sessionId\":\"" + sid + "\",\"message\":\"follow-up after release\"}");
        assertThat(after.events()).endsWith("done");
    }

    @Test
    void slowStreamEmitsPingCommentsAndFlushesFrameByFrame() throws Exception {
        register();
        setFastPing();
        stub.mode.set(AiStubServer.Mode.SLOW);
        long t0 = System.nanoTime();
        var sse = AskClient.askTimed(port, access.get(), "{\"message\":\"streaming evidence question\"}");
        assertThat(sse.hasPing()).as("lines=%s", sse.lines()).isTrue();
        // §4 A-时延（mock 口径，CI 断言）：客户端首帧（meta 帧，链路不挂死护栏）≤3s；
        // 服务端首 token 观测列=ai_query_log.firstTokenMs（S7.2 裁决②），真实供应商 P95 见 4.2 报告
        assertThat(sse.firstFrameMs()).isBetween(0L, 3000L);
        // 流式性：末帧到达 ≈ 3×250ms；若被缓冲聚合，firstFrameMs 会≈totalMs
        long total = sse.lastFrameMs();
        assertThat(sse.firstFrameMs()).as("first frame must arrive well before stream end (total=%d)", total)
                .isLessThan(total - 300);
        assertThat(total).isGreaterThan(400);
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5000);
    }

    @Test
    void implicitSessionTitleTruncatesTo60CodePointsWithoutNewlines() throws Exception {
        register();
        // 换行必须是 JSON 转义量（\n 两个字符），裸 0x0A 会让请求体 MALFORMED，测不到标题逻辑
        String msg = "Line one\\n" + "界".repeat(80) + "\\ntail"; // >60 码点且含换行
        var sse = AskClient.ask(port, access.get(), "{\"message\":\"" + msg + "\"}");
        String sessionId = sse.event("meta").json().path("sessionId").asText();
        String title = jdbc.queryForObject("SELECT title FROM chat_sessions WHERE id = ?", String.class, sessionId);
        assertThat(title).doesNotContain("\n").hasSize(60) // 码点截断（中文 1 字符=1 码点）
                .startsWith("Line one界界界");
    }

    @Test
    void promptCarriesOnlyLastTenMessagesWindow() throws Exception {
        String user = register();
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 'old', ?, ?)",
                sessionId, user, now, now);
        for (int i = 0; i < 25; i++) { // 25 条历史 + 本次 user = 26，窗口应取最近 10
            // 历史必须早于"现在"（本次消息=now）：未来时刻会让本次提问跌出 DESC 前 10
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, createdAt) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), sessionId, i % 2 == 0 ? "user" : "assistant",
                    "hist-" + i, now.minusSeconds(30 - i));
        }
        var sse = AskClient.ask(port, access.get(), "{\"sessionId\":\"" + sessionId + "\",\"message\":\"latest question here\"}");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("answered");
        var prompt = stub.lastBody.get().path("messages");
        // system + 语料块 + 10 条窗口；窗口含本次提问（先落库后取窗，S2.2 全量落库不受窗口限制）
        assertThat(prompt.get(0).path("role").asText()).isEqualTo("system");
        assertThat(prompt).hasSize(12);
        assertThat(prompt.get(1).path("content").asText()).startsWith("Context snippets:"); // S3 语料段
        assertThat(prompt.get(2).path("content").asText()).isEqualTo("hist-16"); // 26 条取后 10 → 从 idx16 起
        assertThat(prompt.get(11).path("content").asText()).isEqualTo("latest question here");
        // 全量落库不受窗口限制
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE sessionId = ?", Integer.class, sessionId))
                .isEqualTo(27); // 25 历史 + 本次 user + assistant
    }

    @Test
    void sameSessionFollowUpPromptCarriesPreviousTurn() throws Exception {
        // 1.4 验收：指代消解可行性=前轮问答必须进第二轮 prompt（mock 下语义由桩外推，载体在此验证）
        register();
        var first = AskClient.ask(port, access.get(), "{\"message\":\"Is the museum open tomorrow?\"}");
        String sid = first.event("meta").json().path("sessionId").asText();
        var second = AskClient.ask(port, access.get(),
                "{\"sessionId\":\"" + sid + "\",\"message\":\"And is that museum open on Mondays?\"}");
        assertThat(second.event("meta").json().path("sessionId").asText()).isEqualTo(sid); // 同会话不新建
        var prompt = stub.lastBody.get().path("messages");
        String joined = "";
        for (var m : prompt) {
            joined += m.path("content").asText() + "|";
        }
        assertThat(joined)
                .contains("Is the museum open tomorrow?")          // 前轮 user
                .contains("the museum is open")                    // 前轮 assistant（桩应答）
                .endsWith("And is that museum open on Mondays?|"); // 本轮最新且置末
    }

    @Test
    void eleventhAskWithinMinuteGets429WithRetryAfter() throws Exception {
        register();
        for (int i = 1; i <= 10; i++) {
            var sse = AskClient.ask(port, access.get(), "{\"message\":\"quota probe " + i + " ok\"}");
            assertThat(sse.status()).as("ask #%d", i).isEqualTo(200);
        }
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"eleventh ask here\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(429);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("ASK_RATE_LIMITED");
        assertThat(r.header("Retry-After")).isNotNull();
    }

    @Test
    void dailyQuotaBlocksAfterCountReachedWithRetryUntilUtcMidnight() throws Exception {
        // S1.6 日配额 100/UTC-日（tasks 2.5）：阈值可配小以测；计数源=user 消息行（拒绝天然不计）
        environment.getPropertySources().addFirst(new MapPropertySource("quotaProps",
                Map.of("app.ai.daily-quota", 2)));
        register();
        assertThat(AskClient.ask(port, access.get(), "{\"message\":\"daily quota one ok!\"}").status()).isEqualTo(200);
        assertThat(AskClient.ask(port, access.get(), "{\"message\":\"daily quota two ok!\"}").status()).isEqualTo(200);
        Resp r = sendBody("POST", "/api/v1/ask", "{\"message\":\"daily quota third blocked\"}",
                "authorization", "Bearer " + access.get());
        assertThat(r.status()).isEqualTo(429);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("ASK_QUOTA_EXCEEDED");
        assertThat(Integer.parseInt(r.header("Retry-After"))).isPositive().isLessThanOrEqualTo(86_400);

        // UTC 昨日行不计今日额（S1.6"每日"以 UTC 判窗）：把两条 user 行挪到昨日 → 放行
        jdbc.update("UPDATE chat_messages SET createdAt = DATE_SUB(createdAt, INTERVAL 1 DAY) WHERE role = 'user'");
        var again = AskClient.ask(port, access.get(), "{\"message\":\"fresh day first ask goes\"}");
        assertThat(again.status()).isEqualTo(200);
    }
}

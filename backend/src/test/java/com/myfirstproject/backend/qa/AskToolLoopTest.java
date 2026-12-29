package com.myfirstproject.backend.qa;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * specs/qa R10 S10.3–S10.7：对话侧接工具（resolve pass）的对外可见面。
 *
 * <p>断言一律走 SSE 帧与桩侧请求体，不断言内部方法——工具循环是本 change 塞进问答内部的一段腿，
 * 它对外的承诺只有三条：帧序不变（S10.3/S10.6）、引用不变（S10.4）、预算与限流归属不变（S10.5/S10.7）。
 */
class AskToolLoopTest extends AbstractIntegrationTest {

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
        stub.mode.set(AiStubServer.Mode.TOOL_THEN_ANSWER);
        stub.toolCallsBody.set(TOOL_CALL_CN_BJ);
        // TOOL_THEN_ANSWER 的"第一态回 tool_calls"按全局非流式序号判，跨用例会漂到 3、4；
        // 归零它才能每条用例都从"第 1 次要工具"起算（轮次断言因此是绝对数，不是相对数）。
        stub.nonStreamCalls.set(0);
        stub.modPassThrough.set(0);
        stub.modMode.set(AiStubServer.ModMode.PASS_ALL);
        setAiChatProps(stub.baseUrl());
        seedAnswerableChunk(); // 帧序断言以"检索命中→进生成"为前提（AskContractTest:38 同判例）
    }

    @AfterEach
    void clearAiProps() {
        environment.getPropertySources().remove("aiTestProps");
        environment.getPropertySources().remove("budgetTestProps");
        environment.getPropertySources().remove("llmUnconfigured");
    }

    /** 合法工具调用（cityCode 过 list() 的白名单）：这样"工具回灌了内容"才可被证明，而不是一句错误 JSON。 */
    static final String TOOL_CALL_CN_BJ = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,"
            + "\"tool_calls\":[{\"id\":\"call_9\",\"type\":\"function\",\"function\":"
            + "{\"name\":\"search_attractions\",\"arguments\":\"{\\\"cityCode\\\":\\\"CN-BJ\\\"}\"}}]},"
            + "\"finish_reason\":\"tool_calls\"}]}";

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
                "app.ai.moderation.model", "stub-mod",
                "app.ai.moderation.base-url", baseUrl,
                "app.ai.moderation.api-key", "k")));
    }

    /** 覆盖总预算（S10.5：resolve 段与生成段共用同一枚 app.ai.budget-ms）。 */
    void setBudgetMs(long ms) {
        environment.getPropertySources().addFirst(new MapPropertySource("budgetTestProps",
                Map.of("app.ai.budget-ms", String.valueOf(ms))));
    }

    /** 可命中语料一条（CN-BJ 的 published 景点 + published 攻略，工具也查得到它）。 */
    String seedAnswerableChunk() {
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        String slug = "stub-" + attrId;
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Stub Corpus', ?, 'CN-BJ', 'published', ?, ?)",
                attrId, slug, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                guideId, attrId, now.toLocalDate(), now, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('guide', ?, 0, 'Stub corpus chunk.', '[0.8,0.6]', 2, 1)",
                guideId);
        return slug;
    }

    /** S10.7：公开读桶（120/min）——工具侧若误用它，本类的 ask 用例就会一起变 429。 */
    @Autowired
    @Qualifier("contentReadLimiter")
    SlidingWindowRateLimiter readLimiter;

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"toollup-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    // ===== S10.3 工具循环位置与轮次 =====

    @Test
    @DisplayName("S10.3 模型要一次工具：帧序仍恰为 meta,delta,delta,citations,done；resolve 腿 2 次 + 生成腿 1 次")
    void s10_3_oneToolRoundKeepsTheFrameProtocolAndResolvesBeforeStreaming() throws Exception {
        String slug = seedExtraAttraction("forbidden-city");
        register();
        int chatBefore = stub.chatCalls.get();
        int nonStreamBefore = stub.nonStreamCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).as("帧序逐帧同形（§3.2 定版，工具不得新增帧名）")
                .containsExactly("meta", "delta", "delta", "citations", "done");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("answered");
        // resolve 腿：①要工具 ②拿到工具结果后不再要（正常出口）；生成腿：③流式。
        assertThat(stub.nonStreamCalls.get() - nonStreamBefore).as("resolve pass 至多 tool-rounds 轮").isEqualTo(2);
        assertThat(stub.chatCalls.get() - chatBefore).as("resolve 2 + 生成 1").isEqualTo(3);

        // 回灌形状：第二次 resolve 请求里必须能看到 assistant.tool_calls + 对应 tool_call_id 的工具结果
        JsonNode resolveBody = stub.lastNonStreamBody.get();
        assertThat(resolveBody.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(names(resolveBody.path("tools"))).containsExactlyInAnyOrder("search_attractions", "get_attraction");
        JsonNode assistantTurn = messageWithRole(resolveBody.path("messages"), "assistant");
        assertThat(assistantTurn.path("tool_calls").get(0).path("id").asString()).isEqualTo("call_9");
        JsonNode toolTurn = messageWithRole(resolveBody.path("messages"), "tool");
        assertThat(toolTurn.path("tool_call_id").asString()).isEqualTo("call_9");
        assertThat(toolTurn.path("content").asString()).as("工具结果原样回灌给模型").contains(slug);

        // 素材进语料槽（design D4）：流式腿的 context system 消息里带着工具事实，而不是新增一条消息形状
        JsonNode genBody = stub.lastBody.get();
        assertThat(systemTextsContaining(genBody.path("messages"), "Context snippets:"))
                .as("工具事实复用 RAG 的注入位").anyMatch(text -> text.contains(slug));
    }

    // ===== S10.4 工具结果不进引用 =====

    @Test
    @DisplayName("S10.4 工具命中的景点不进 citations：条数与键集与\"模型没要工具\"基线逐字段一致")
    void s10_4_toolHitNeverEntersCitations() throws Exception {
        seedExtraAttraction("forbidden-city"); // 工具查得到它——正因查得到，"没进引用"才有内容
        register();

        // 基线轨：同一份语料、同一条提问，区别只是模型不回工具（resolve pass 走正常出口、零素材）
        stub.mode.set(AiStubServer.Mode.ANSWER);
        var baseline = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");
        assertThat(baseline.events()).containsExactly("meta", "delta", "delta", "citations", "done");

        stub.mode.set(AiStubServer.Mode.TOOL_THEN_ANSWER);
        var hit = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");
        assertThat(hit.status()).isEqualTo(200);
        assertThat(hit.event("done").json().path("finishReason").asText()).isEqualTo("answered");

        JsonNode baseItems = baseline.event("citations").json().path("items");
        JsonNode hitItems = hit.event("citations").json().path("items");
        assertThat(hitItems).as("引用条数不因工具命中而增减（引用只来自 RAG 检索）").hasSameSizeAs(baseItems);
        assertThat(hitItems.get(0)).isEqualTo(baseItems.get(0)); // 逐字段同值：连 score 都不许飘
        assertThat(keysOf(hitItems.get(0))).as("五字段键集既没扩也没缩")
                .containsExactlyInAnyOrder("sourceType", "sourceId", "title", "slug", "score");
        assertThat(hitItems.get(0).path("score").isNumber()).as("引用必带检索分数，而工具命中没有分数").isTrue();
        assertThat(slugsOf(hitItems)).as("工具命中的 slug 没混进引用卡").doesNotContain("forbidden-city");
        assertThat(titlesOf(hitItems)).doesNotContain("Tool Hit");
    }

    @Test
    @DisplayName("S10.4 citations 为空数组时不得因工具变非空——兜底轨压根不发工具请求")
    void s10_4_emptyCitationsStayEmptyAndTemplateTrackNeverTouchesTools() throws Exception {
        jdbc.update("DELETE FROM doc_embeddings"); // 无检索命中 ⇒ 兜底轨（citations 恰为空数组）
        seedExtraAttraction("forbidden-city");
        register();
        int nonStreamBefore = stub.nonStreamCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).containsExactly("meta", "delta", "citations", "done");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("fallback");
        assertThat(sse.event("citations").json().path("items")).isEmpty();
        assertThat(stub.nonStreamCalls.get() - nonStreamBefore)
                .as("resolve pass 挂在双轨 return 之后：模板轨没有可查的事实，一次工具也不该发").isZero();
    }

    // ===== S10.5 预算共享 =====

    @Test
    @DisplayName("S10.5 慢解析计入同一枚 budget-ms：截断发生在生成开始前，done 仍只有两字段")
    void s10_5_slowResolveSharesTheBudget() throws Exception {
        setBudgetMs(500);
        stub.mode.set(AiStubServer.Mode.HANG); // 解析腿挂 3s（客户端 timeout 12s 不到期），让预算先到期
        register();
        int chatBefore = stub.chatCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).as("预算在生成开始前就判掉：生成腿一次也没启动")
                .containsExactly("meta", "citations", "done");
        JsonNode done = sse.event("done").json();
        assertThat(done.path("finishReason").asText()).as("不新增 finishReason 取值").isEqualTo("truncated");
        assertThat(keysOf(done)).containsExactlyInAnyOrder("event", "finishReason", "contextTruncated");
        assertThat(stub.chatCalls.get() - chatBefore).as("整轮只花了 resolve 腿那一次 HTTP").isEqualTo(1);
    }

    // ===== S10.6 降级不变 =====

    @Test
    @DisplayName("S10.6 未配置 ⇒ 解析段被跳过而非\"发了再失败\"：帧与错误码逐字不变、桩零请求")
    void s10_6_unconfiguredToolClientSkipsTheResolvePass() throws Exception {
        register();
        // 两条腿的"已配置"判据同源（S10.6 明文：缺 AI_CHAT_MODEL/AI_CHAT_BASE_URL），
        // 因此这里不存在"流式腿可用而工具腿不可用"的中间态——摘掉三键即整条 chat 腿未配置。
        environment.getPropertySources().addFirst(new MapPropertySource("llmUnconfigured",
                Map.of("app.ai.chat.model", "", "app.ai.chat.base-url", "", "app.ai.chat.api-key", "")));
        int chatBefore = stub.chatCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).as("与本能力之前逐帧一致（AskContractTest 同形断言）")
                .containsExactly("meta", "error");
        assertThat(sse.event("error").json().path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(stub.chatCalls.get() - chatBefore).as("跳过=不发请求，解析段不得先打一枪").isZero();
    }

    @Test
    @DisplayName("S10.6 解析段被供应商 5xx 打断 ⇒ 按无工具素材继续：200 + answered，无 error 帧")
    void s10_6_resolveLeg5xxDoesNotEscalateTheWholeAnswer() throws Exception {
        stub.mode.set(AiStubServer.Mode.RESOLVE_FAIL_500); // 只炸非流式腿
        register();
        int nonStreamBefore = stub.nonStreamCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).as("解析段故障不得放大成 5xx/502").isEqualTo(200);
        assertThat(sse.events()).as("不得新增错误帧码").containsExactly("meta", "delta", "delta", "citations", "done");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("answered");
        assertThat(sse.event("citations").json().path("items")).as("引用轨照常").hasSize(1);
        assertThat(stub.nonStreamCalls.get() - nonStreamBefore)
                .as("解析腿确实挨了一枪 500（否则本用例什么都没测到）").isEqualTo(1);
    }

    // ===== S10.7 限流归属 =====

    @Test
    @DisplayName("S10.7 工具不抢公开读预算：contentReadLimiter 两把键打满后 ask 触发工具仍正常出帧")
    void s10_7_toolsDoNotCompeteForThePublicReadBucket() throws Exception {
        String userId = register();
        seedExtraAttraction("forbidden-city");
        stub.mode.set(AiStubServer.Mode.TOOL_THEN_ANSWER);
        for (int i = 0; i < 200; i++) { // 登录键 + 游客键各打满（桶 120/min）
            readLimiter.tryAcquire("u:" + userId);
            readLimiter.tryAcquire("ip:127.0.0.1");
        }
        int nonStreamBefore = stub.nonStreamCalls.get();

        var sse = AskClient.ask(port, access.get(), "{\"message\":\"What is open in Beijing?\"}");

        assertThat(sse.status()).isEqualTo(200);
        assertThat(sse.events()).containsExactly("meta", "delta", "delta", "citations", "done");
        assertThat(stub.nonStreamCalls.get() - nonStreamBefore).as("工具确实被调用了两轮").isEqualTo(2);

        // 对照：桶真被打满——公开读此刻必 429，否则上面那个 200 什么都没证明
        Resp asUser = send("GET", "/api/v1/attractions?city=CN-BJ", "authorization", "Bearer " + access.get());
        assertThat(asUser.status()).as("登录键 u:* 已打满").isEqualTo(429);
        Resp asGuest = send("GET", "/api/v1/attractions?city=CN-BJ");
        assertThat(asGuest.status()).as("游客键 ip:* 已打满").isEqualTo(429);
    }

    // ===== 小工具 =====

    private String seedExtraAttraction(String slug) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Tool Hit', ?, 'CN-BJ', 'published', ?, ?)", attrId, slug, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# t', 0, '[]', ?, 'published', ?, ?, ?)",
                UUID.randomUUID().toString(), attrId, now.toLocalDate(), now, now, now);
        return slug;
    }

    private static List<String> keysOf(JsonNode frame) {
        return java.util.stream.StreamSupport.stream(frame.propertyNames().spliterator(), false).toList();
    }

    private static List<String> slugsOf(JsonNode items) {
        List<String> out = new java.util.ArrayList<>();
        items.forEach(item -> out.add(item.path("slug").asString("")));
        return out;
    }

    private static List<String> titlesOf(JsonNode items) {
        List<String> out = new java.util.ArrayList<>();
        items.forEach(item -> out.add(item.path("title").asString("")));
        return out;
    }

    private static List<String> names(JsonNode arrayOfTools) {
        List<String> out = new java.util.ArrayList<>();
        for (JsonNode t : arrayOfTools) {
            out.add(t.path("function").path("name").asString(""));
        }
        return out;
    }

    private static JsonNode messageWithRole(JsonNode messages, String role) {
        for (JsonNode m : messages) {
            if (role.equals(m.path("role").asString(""))) {
                return m;
            }
        }
        throw new AssertionError("no message with role=" + role + " in " + messages);
    }

    private static List<String> systemTextsContaining(JsonNode messages, String marker) {
        List<String> out = new java.util.ArrayList<>();
        for (JsonNode m : messages) {
            String content = m.path("content").asString("");
            if (content.contains(marker)) {
                out.add(content);
            }
        }
        return out;
    }
}

package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * articles R9 发帖 AI 写作辅助契约（S9.1–S9.8，tasks 3.x）。
 * 三条硬门在测试里逐条可证伪：响应键集按 kind 分四套（S9.2）、长度守卫在产出侧（S9.1/S9.4）、
 * 零落库（S9.7）。生成物内容由 {@link AiStubServer.Mode#ASSIST} 的 assistContent 逐用例自定。
 *
 * <p>第四 kind {@code summary}（{@code add-summary-and-inline-writing-hints}）不另开一组用例：
 * 它与三条既有腿共用同一条流水线，因此每条腿上的门都在这里按四值复跑一遍——摘要若绕过了
 * 值域、产出守卫、输出审或零落库任一环节，红的是这一类里那条既有的名字，而不是新增的孤立用例。
 */
class AssistContractTest extends AbstractIntegrationTest {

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
        stub.mode.set(AiStubServer.Mode.ASSIST);
        stub.assistContent.set("[\"Sunrise at the Forbidden City\"]");
        stub.modPassThrough.set(0);
        stub.modMode.set(AiStubServer.ModMode.PASS_ALL);
        setAiChatProps(stub.baseUrl());
    }

    @AfterEach
    void clearAiProps() {
        environment.getPropertySources().remove("aiTestProps");
    }

    void setAiChatProps(String baseUrl) {
        var sources = environment.getPropertySources();
        sources.remove("aiTestProps");
        sources.addFirst(new MapPropertySource("aiTestProps", Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", baseUrl,
                "app.ai.chat.api-key", "k",
                "app.ai.moderation.model", "stub-mod", // R9 生成物必须过审：不配置则无从 200
                "app.ai.moderation.base-url", baseUrl,
                "app.ai.moderation.api-key", "k")));
    }

    final AtomicReference<String> access = new AtomicReference<>();

    String register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"assist-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    /** 带 access 的 assist 调用（未登录面另有 3.2 的用例）。 */
    Resp assist(String body) throws Exception {
        return sendBody("POST", "/api/v1/ai/assist", body, "Authorization", "Bearer " + access.get());
    }

    /** 标签字典播种（S9.8 取值域=字典 name；测试库不重放 db/seed，故自建）。 */
    void seedTag(String name) {
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, ?, ?)",
                UUID.randomUUID().toString(), name, name.toLowerCase().replace(' ', '-'));
    }

    /** 对象键集（断言"恰好这些"，顺序无关）。 */
    static List<String> keys(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.propertyNames().forEach(out::add);
        return out;
    }

    static int cps(String s) {
        return s.codePointCount(0, s.length());
    }

    // ---- S9.1 生成标题：条数与单条长度守卫在产出侧 ----

    @Test
    void s9_1_titleCandidatesAreGuardedBeforeLeavingServer() throws Exception {
        register();
        String over = "LEAK-" + "x".repeat(235); // 240 码点：与 R1 title 上限 200 不符
        assertThat(cps(over)).isEqualTo(240);
        stub.assistContent.set("[\"Sunrise at the Forbidden City\",\"Hutongs on foot\","
                + "\"Three days in Beijing\",\"" + over + "\"]");

        Resp r = assist("{\"kind\":\"title\",\"content\":\"I walked around Beijing last week.\"}");

        assertThat(r.status()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(keys(data)).containsExactlyInAnyOrder("kind", "titles");
        assertThat(data.path("kind").asText()).isEqualTo("title");
        JsonNode titles = data.path("titles");
        assertThat(titles.isArray()).isTrue();
        assertThat(titles).hasSizeLessThanOrEqualTo(3);
        titles.forEach(t -> assertThat(cps(t.asText())).isLessThanOrEqualTo(200));
        assertThat(r.body()).doesNotContain("LEAK-"); // 超限条丢弃，不是截断回传
    }

    // ---- S9.2 四种 kind 的响应形状各自固定 ----

    // ---- S9.3 校验失败零生成调用 ----

    @Test
    void s9_3_unregisteredField_isRejectedBeforeGeneration() throws Exception {
        register();
        int before = stub.chatCalls.get();

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\",\"model\":\"gpt-9\"}");

        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(json(r.body()).path("fieldErrors").path(0).path("field").asText()).isEqualTo("model");
        assertThat(stub.chatCalls).hasValue(before); // 白名单判定先于业务校验，更先于生成
    }

    /**
     * 值域扩到四值后，反例从 {@code summarize} 换成 {@code tone}：钉的是"未登记值必拒"这一层，
     * 不是那个字符串本身（S9.3）。{@code summarize} 留在循环里是有意的第二例——它与新合法值
     * {@code summary} 只差两个字符，命中它就等于证明值域是精确匹配而非前缀/近似匹配。
     */
    @Test
    void s9_3_kindOutsideFourValues_isValidationFailedOnKind() throws Exception {
        register();
        int before = stub.chatCalls.get();

        for (String kind : List.of("tone", "summarize")) {
            Resp r = assist("{\"kind\":\"" + kind + "\",\"content\":\"Draft body.\"}");
            assertThat(r.status()).as("kind=%s", kind).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").path(0).path("field").asText())
                    .isEqualTo("kind");
            // 拒收时必须把四个合法值一次说全：只列三个等于把作者往"根本不存在的那个值"上再引一次
            String message = json(r.body()).path("fieldErrors").path(0).path("message").asText();
            assertThat(message).as("kind=%s message", kind)
                    .contains("title", "tags", "polish", "summary");
        }
        assertThat(stub.chatCalls).hasValue(before);
    }

    /** {@code kind} 缺失与 {@code kind:null} 与非法值同判（S9.3 末句），不得退化成"没传就不校验"。 */
    @Test
    void s9_3_missingKind_isValidationFailedOnKind() throws Exception {
        register();
        int before = stub.chatCalls.get();

        for (String body : List.of("{\"content\":\"Draft body.\"}", "{\"kind\":null,\"content\":\"Draft body.\"}")) {
            Resp r = assist(body);
            assertThat(r.status()).as(body).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").path(0).path("field").asText())
                    .isEqualTo("kind");
        }
        assertThat(stub.chatCalls).hasValue(before);
    }

    /** 缺失 / 纯空白 / 8001 码点 三种正文都走同一码同一字段；8000 码点是合法边界。 */
    @Test
    void s9_3_missingBlankOrOverLongContent_isValidationFailedOnContent() throws Exception {
        register();
        int before = stub.chatCalls.get();

        for (String body : List.of("{\"kind\":\"title\"}", "{\"kind\":\"title\",\"content\":\"   \"}",
                "{\"kind\":\"title\",\"content\":\"" + "😀".repeat(8001) + "\"}")) {
            Resp r = assist(body);
            assertThat(r.status()).as("body length " + body.length()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").path(0).path("field").asText())
                    .isEqualTo("content");
        }
        assertThat(stub.chatCalls).hasValue(before); // 三次拒收一次生成都不该发起

        stub.assistContent.set("[\"Boundary title\"]");
        Resp boundary = assist("{\"kind\":\"title\",\"content\":\"" + "😀".repeat(8000) + "\"}");
        assertThat(boundary.status()).isEqualTo(200); // ≤8000 码点是合法侧（按码点计，不是 UTF-16 长度）
    }

    // ---- S9.4 生成物全部超限按不可用处理，不回传超限文本 ----

    @Test
    void s9_4_everyTitleOverLimit_isUnavailableAndNothingIsEchoed() throws Exception {
        register();
        stub.assistContent.set("[\"LEAK-A-" + "x".repeat(200) + "\",\"LEAK-B-" + "y".repeat(200) + "\"]");

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(502);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(r.body()).doesNotContain("LEAK-"); // 超限文本不回给表单，由表单报错让用户去猜
        // 边界：恰好 200 码点是合法侧（与 S9.1 的"240 丢弃"配对）
        stub.assistContent.set("[\"LEAD-" + "z".repeat(195) + "\"]");
        Resp ok = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");
        assertThat(ok.status()).isEqualTo(200);
        assertThat(json(ok.body()).path("data").path("titles").path(0).asText()).startsWith("LEAD-");
    }

    @Test
    void s9_4_polishOutputOverInputLimitPlusTolerance_isUnavailable() throws Exception {
        register();
        stub.assistContent.set("LEAK-POLISH-" + "y".repeat(8200)); // 上限=8000+200

        Resp r = assist("{\"kind\":\"polish\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(502);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(r.body()).doesNotContain("LEAK-POLISH");

        stub.assistContent.set("OK-POLISH-" + "y".repeat(8190)); // 前缀 10 + 8190 = 恰好 8200 码点
        Resp ok = assist("{\"kind\":\"polish\",\"content\":\"Draft body.\"}");
        assertThat(ok.status()).isEqualTo(200);
        assertThat(cps(json(ok.body()).path("data").path("content").asText())).isEqualTo(8200);
    }

    /**
     * 摘要超限走的是与标题/润色同一个出口：502，而不是"截到 200 码点回传"。
     * 截断回传交出去的是半句话，作者贴到站外摘要位时看不出它缺了什么（S9.4 明令禁止）。
     */
    @Test
    void s9_4_summaryOverLimit_isUnavailableAndNeverTruncated() throws Exception {
        register();
        stub.assistContent.set("LEAK-SUMMARY-" + "x".repeat(195)); // 前缀 13 + 195 = 208 码点 > 200
        assertThat(cps(stub.assistContent.get())).isEqualTo(208);

        Resp r = assist("{\"kind\":\"summary\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(502);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(r.body()).doesNotContain("LEAK-SUMMARY"); // 不回传，也不截一段回来
        assertThat(json(r.body()).path("data").isMissingNode()).isTrue();

        // 边界配对：恰好 200 码点是合法侧（与 S9.1 的"240 丢弃"、S9.4 标题的"恰好 200 通过"同判例）
        stub.assistContent.set("LEAD-" + "z".repeat(195));
        assertThat(cps(stub.assistContent.get())).isEqualTo(200);
        Resp ok = assist("{\"kind\":\"summary\",\"content\":\"Draft body.\"}");
        assertThat(ok.status()).isEqualTo(200);
        assertThat(cps(json(ok.body()).path("data").path("summary").asText())).isEqualTo(200);
    }

    /** 摘要腿不得对空正文开后门：第四条腿共用第三条腿的输入门（S9.3 / design 边界表）。 */
    @Test
    void s9_3_summaryWithBlankOrOverLongContent_isValidationFailedOnContent() throws Exception {
        register();
        int before = stub.chatCalls.get();

        for (String body : List.of("{\"kind\":\"summary\"}", "{\"kind\":\"summary\",\"content\":\"  \"}",
                "{\"kind\":\"summary\",\"content\":\"" + "😀".repeat(8001) + "\"}")) {
            Resp r = assist(body);
            assertThat(r.status()).as(body.length() > 60 ? "over-long content" : body).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").path(0).path("field").asText())
                    .isEqualTo("content");
        }
        assertThat(stub.chatCalls).hasValue(before);
    }

    // ---- S9.5 审核 fail-closed 四态，均未审文本零回显 ----

    @Test
    void s9_5_bothSidesAreModerated_exactlyTwoCalls() throws Exception {
        register();
        stub.assistContent.set("[\"A quiet morning\"]");
        int before = stub.modCalls.get();

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(200);
        assertThat(stub.modCalls).hasValue(before + 2); // 输入一次 + 生成物一次：只审输入=生成物免审
    }

    @Test
    void s9_5_inputRejected_isRejectedBeforeAnyGeneration() throws Exception {
        register();
        stub.modMode.set(AiStubServer.ModMode.REJECT);
        int chat = stub.chatCalls.get();

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(stub.chatCalls).hasValue(chat);
    }

    @Test
    void s9_5_inputModerationUnavailable_isServiceUnavailable() throws Exception {
        register();
        stub.modMode.set(AiStubServer.ModMode.FAIL_503);
        int chat = stub.chatCalls.get();

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(503);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_UNAVAILABLE");
        assertThat(stub.chatCalls).hasValue(chat); // 审不了就不生成：fail-closed，不降级放行
    }

    @Test
    void s9_5_generatedOutputRejected_isRejectedWithoutEcho() throws Exception {
        register();
        stub.modPassThrough.set(1); // 输入这一关放行，生成物那关被裁
        stub.modMode.set(AiStubServer.ModMode.REJECT);
        stub.assistContent.set("[\"SENTINEL-GENERATED\"]");

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(r.body()).doesNotContain("SENTINEL-GENERATED", "titles");
    }

    /**
     * S9.5 ③ 的四值复跑：四类建议共用输出审，摘要不得因"只是摘要"而拿到免审通行证。
     * {@code modPassThrough=1} 让输入那关放行、生成物那关被裁，四值各自命中同一个 400。
     * tags 面要先把哨兵词种进字典——字典外会被丢弃成空数组，空产出根本没东西可审，
     * 那样绿的是"没调用审核"而不是"审了并被拒"，正是要避免的假绿。
     */
    @Test
    void s9_5_generatedOutputRejected_isRejectedWithoutEcho_forAllFourKinds() throws Exception {
        register();
        seedTag("SENTINEL-GENERATED");
        stub.modPassThrough.set(1);
        stub.modMode.set(AiStubServer.ModMode.REJECT);

        for (Map.Entry<String, String> leg : Map.of(
                "title", "[\"SENTINEL-GENERATED\"]",
                "tags", "[\"SENTINEL-GENERATED\"]",
                "polish", "SENTINEL-GENERATED",
                "summary", "SENTINEL-GENERATED").entrySet()) {
            stub.assistContent.set(leg.getValue());
            Resp r = assist("{\"kind\":\"" + leg.getKey() + "\",\"content\":\"Draft body.\"}");
            assertThat(r.status()).as("kind=%s", leg.getKey()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
            assertThat(r.body()).as("kind=%s echo", leg.getKey())
                    .doesNotContain("SENTINEL-GENERATED", "\"titles\"", "\"tags\"", "\"summary\"", "content\":");
        }
    }

    @Test
    void s9_5_generatedOutputModerationUnavailable_carriesNoSuggestion() throws Exception {
        register();
        stub.modPassThrough.set(1);
        stub.modMode.set(AiStubServer.ModMode.FAIL_503);
        stub.assistContent.set("[\"SENTINEL-GENERATED\"]");

        Resp r = assist("{\"kind\":\"polish\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(503);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_UNAVAILABLE");
        assertThat(r.body()).doesNotContain("SENTINEL-GENERATED", "content\":", "titles", "tags");
    }

    // ---- S9.6 专属桶与写面预算互不挤占（并如实暴露全局耦合） ----

    /**
     * 全局写桶在这里直接烧：本用例要钉的是"assist 与所有写面共享那一格预算"这一结构性事实，
     * 用 30 次真实写请求去凑同一个数只会把 0.1 秒的用例变成 30 个端点的耦合。
     */
    @Autowired
    @Qualifier("authWriteLimiter")
    SlidingWindowRateLimiter authWriteLimiter;

    @Autowired
    @Qualifier("aiAssistLimiter")
    SlidingWindowRateLimiter aiAssistLimiter;

    @Test
    void s9_6_twentyFirstCall_isRateLimited_andArticleWriteStillPasses() throws Exception {
        register();
        stub.assistContent.set("[\"A quiet morning\"]");
        for (int i = 1; i <= 20; i++) {
            assertThat(assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}").status())
                    .as("call %s", i).isEqualTo(200);
        }

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(429);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(r.header("Retry-After"))).isBetween(1, 60);

        // 专属桶满了不许外溢：同一用户紧接着发文章仍须成功
        Resp article = sendBody("POST", "/api/v1/articles",
                "{\"title\":\"a\",\"content\":\"c\",\"status\":\"published\"}",
                "Authorization", "Bearer " + access.get());
        assertThat(article.status()).isEqualTo(201);
    }

    @Test
    void s9_6_exhaustedGlobalWriteBudget_alsoBlocksAssist() throws Exception {
        String userId = register();
        int chat = stub.chatCalls.get();
        for (int i = 0; i < 30; i++) {
            assertThat(authWriteLimiter.tryAcquire(userId)).as("burn %s", i).isEmpty();
        }

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(429); // filter 层先拒：这是既有结构，本能力如实呈现而非声称隔离
        assertThat(json(r.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(stub.chatCalls).hasValue(chat);
    }

    /**
     * S9.6 键形：`specs/articles` R9 S9.6 与 `RateLimitConfig` 注释都写明专属桶"键为登录态
     * `u:<sub>`"，本用例只从外部反证这一点——按规格的键形打满 20 次，assist 就必须 429。
     * 桶阈值/响应/头都不涉及，钉的是"运维在同一键形空间里能认出这个桶"（全站 18 处 per-user 键均带前缀）。
     */
    @Test
    void s9_6_bucketKeyIsUserPrefixed_reachesLimitViaPrefixedKey() throws Exception {
        String userId = register();
        stub.assistContent.set("[\"A quiet morning\"]");
        for (int i = 1; i <= 20; i++) {
            assertThat(aiAssistLimiter.tryAcquire("u:" + userId)).as("burn %s", i).isEmpty();
        }

        Resp r = assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(429);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
    }

    // ---- S9.7 零落库（可证伪） ----

    long count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    @Test
    void s9_7_fourSuccessfulCalls_leaveEveryTableUntouched() throws Exception {
        register();
        seedTag("Views");
        long articles = count("articles");
        long queryLog = count("ai_query_log");
        long outbox = count("index_outbox");
        long listTotal = json(send("GET", "/api/v1/articles?page=1&size=10").body())
                .path("data").path("total").asLong();

        stub.assistContent.set("[\"A quiet morning at Jingshan\"]");
        assertThat(assist("{\"kind\":\"title\",\"content\":\"Draft body.\"}").status()).isEqualTo(200);
        stub.assistContent.set("[\"Views\"]");
        assertThat(assist("{\"kind\":\"tags\",\"content\":\"Draft body.\"}").status()).isEqualTo(200);
        stub.assistContent.set("Polished body text.");
        assertThat(assist("{\"kind\":\"polish\",\"content\":\"Draft body.\"}").status()).isEqualTo(200);
        // 摘要是最容易被"顺手存一下"的一腿：它没有表单落点，存哪儿都是自作主张（S9.10 的前置）
        stub.assistContent.set("A quiet morning at Jingshan, three minutes from the hutongs.");
        assertThat(assist("{\"kind\":\"summary\",\"content\":\"Draft body.\"}").status()).isEqualTo(200);

        assertThat(count("articles")).isEqualTo(articles);
        assertThat(count("ai_query_log")).isEqualTo(queryLog); // 借这张表=污染问答的观测面与配额计数（D8）
        assertThat(count("index_outbox")).isEqualTo(outbox);
        assertThat(json(send("GET", "/api/v1/articles?page=1&size=10").body())
                .path("data").path("total").asLong()).isEqualTo(listTotal);
    }

    // ---- S9.8 推荐标签取值域限定在标签字典内，越界项丢弃而非报错 ----

    static List<String> names(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    @Test
    void s9_8_tagsOutsideDictionary_areDroppedAndTheRestStillShip() throws Exception {
        register();
        seedTag("Views");
        seedTag("Family");
        stub.assistContent.set("[\"views\",\"Family\",\"HashtagNonsense\"]");

        Resp r = assist("{\"kind\":\"tags\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(200);
        // 大小写不敏感匹配、按字典拼法回传（articles 面直接 join 展示，模型随手写的小写会显示成脏串）
        assertThat(names(json(r.body()).path("data").path("tags"))).containsExactly("Views", "Family");
    }

    @Test
    void s9_8_allTagsOutsideDictionary_isHonestEmptyArray() throws Exception {
        register();
        seedTag("Views");
        stub.assistContent.set("[\"SEO\",\"Viral\"]");

        Resp r = assist("{\"kind\":\"tags\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(200);
        JsonNode tags = json(r.body()).path("data").path("tags");
        assertThat(tags.isArray()).isTrue();
        assertThat(tags).isEmpty(); // 空数组是诚实结果：不发 null、不 5xx、更不由服务端自造标签补位
    }

    @Test
    void s9_8_rowAddedToDictionary_becomesRecommendableWithoutCodeChange() throws Exception {
        register();
        seedTag("Nightlife"); // 只加一行数据，零代码改动 ⇒ 可被推荐（证明取值域来自字典而非硬编码）
        stub.assistContent.set("[\"Nightlife\"]");

        Resp r = assist("{\"kind\":\"tags\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).isEqualTo(200);
        assertThat(names(json(r.body()).path("data").path("tags"))).containsExactly("Nightlife");
    }

    @Test
    void s9_2_eachKindHasItsOwnExactResponseShape() throws Exception {
        register();
        seedTag("Landmarks");

        stub.assistContent.set("[\"A quiet morning at Jingshan\"]");
        Resp title = assist("{\"kind\":\"title\",\"content\":\"Some draft body.\"}");
        assertThat(title.status()).isEqualTo(200);
        assertThat(keys(json(title.body()).path("data"))).containsExactlyInAnyOrder("kind", "titles");

        stub.assistContent.set("[\"Landmarks\",\"HashtagNonsense\"]");
        Resp tags = assist("{\"kind\":\"tags\",\"title\":\"A quiet morning\",\"content\":\"Some draft body.\"}");
        assertThat(tags.status()).isEqualTo(200);
        assertThat(keys(json(tags.body()).path("data"))).containsExactlyInAnyOrder("kind", "tags");

        stub.assistContent.set("Polished body text.");
        Resp polish = assist("{\"kind\":\"polish\",\"content\":\"Some draft body.\"}");
        assertThat(polish.status()).isEqualTo(200);
        assertThat(keys(json(polish.body()).path("data"))).containsExactlyInAnyOrder("kind", "content");

        stub.assistContent.set("Four checks fix most card-binding failures.");
        Resp summary = assist("{\"kind\":\"summary\",\"content\":\"Some draft body.\"}");
        assertThat(summary.status()).isEqualTo(200);
        // 恰两键：摘要请求不得顺带回 content（按 kind 混合键集＝前端要猜该读哪一个）
        assertThat(keys(json(summary.body()).path("data"))).containsExactlyInAnyOrder("kind", "summary");
        assertThat(json(summary.body()).path("data").path("summary").asText())
                .isEqualTo("Four checks fix most card-binding failures.");

        // 四条都不得带暗示落库的键（S9.2 明文 + S9.7 零落库的形状面）
        assertThat(title.body()).doesNotContain("createdAt", "\"id\"");
        assertThat(tags.body()).doesNotContain("createdAt", "\"id\"");
        assertThat(polish.body()).doesNotContain("createdAt", "\"id\"");
        assertThat(summary.body()).doesNotContain("createdAt", "\"id\"");
    }

    // ---- 6.4 SecurityConfig 零改动自检 ----

    /**
     * assist 的认证门不是"有人记得给它加了鉴权"，而是"放行表里根本没有它"——
     * 所以这里既钉行为（未登录 401 {@code AUTH_REQUIRED}），也钉源码（{@code SecurityConfig} 全文
     * 不含 {@code assist}）。只有后者挡得住"某天有人给 {@code /api/v1/ai/**} 补了一条 PERMIT_ALL"
     * 这种最坏的顺手（{@code ResponseShapeWhitelistTest} 对 facts 采集面用同一手法）。
     */
    @Test
    void assistRequiresAccessWithoutAnySecurityConfigChange() throws Exception {
        Resp r = sendBody("POST", "/api/v1/ai/assist", "{\"kind\":\"title\",\"content\":\"Draft body.\"}");

        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        java.nio.file.Path p = java.nio.file.Path.of(
                "src/main/java/com/myfirstproject/backend/config/SecurityConfig.java");
        if (!java.nio.file.Files.exists(p)) {
            p = java.nio.file.Path.of("..").resolve(p); // 从仓库根跑 mvn 时的相对位置
        }
        assertThat(java.nio.file.Files.readString(p)).as(p.toString()).doesNotContain("assist");
    }
}

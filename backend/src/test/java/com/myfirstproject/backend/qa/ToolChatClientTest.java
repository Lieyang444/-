package com.myfirstproject.backend.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.qa.LlmChatClient.LlmStreamException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * ToolChatClient 单测（tasks 2.1–2.3）。零 Spring 上下文、零 DB：Environment 现场装配
 * （StandardEnvironment + MapPropertySource），供应商是 AiStubServer 真 HTTP 桩。
 * 判据与流式客户端同源（app.ai.chat.{model,base-url}）——"未配置"与"没回工具是正常出口"
 * 两条都必须钉住，否则 resolve pass 会在真实供应商常态路径上升级成失败。
 */
class ToolChatClientTest {

    private static final List<Map<String, Object>> MSGS =
            List.of(Map.of("role", "user", "content", "北京有哪些不要预约的博物馆？"));

    private AiStubServer stub;
    private StandardEnvironment env;

    @BeforeEach
    void setUp() throws Exception {
        stub = new AiStubServer();
        env = new StandardEnvironment();
    }

    @AfterEach
    void tearDown() {
        stub.close();
    }

    /** 每调用现读的语义在这里表达为"每次都新建客户端"（生产是同一个 Bean 现读 Environment）。 */
    private OpenAiToolChatClient client() {
        return new OpenAiToolChatClient(env);
    }

    private void props(Map<String, Object> values) {
        if (env.getPropertySources().contains("t")) {
            env.getPropertySources().remove("t");
        }
        env.getPropertySources().addFirst(new MapPropertySource("t", values));
    }

    private void configured() {
        props(Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.assist.polish-timeout-ms", "12000"));
    }

    /** 两张 function schema：形状由 AiToolRegistry 给出，这里只验客户端是否把它们原样发出。 */
    private static List<Map<String, Object>> twoTools() {
        return List.of(
                Map.of("type", "function", "function",
                        Map.of("name", "search_attractions", "parameters", Map.of("type", "object"))),
                Map.of("type", "function", "function",
                        Map.of("name", "get_attraction", "parameters", Map.of("type", "object"))));
    }

    @Test
    void missingBaseUrl_isUnconfigured_andFailsBeforeAnyHttpCall() {
        props(Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", "",
                "app.ai.assist.polish-timeout-ms", "12000"));
        OpenAiToolChatClient client = client();

        assertThat(client.isConfigured()).isFalse();
        assertThatThrownBy(() -> client.complete(MSGS, twoTools()))
                .isInstanceOf(LlmStreamException.class)
                .extracting(e -> ((LlmStreamException) e).code())
                .isEqualTo("LLM_UNAVAILABLE");
        assertThat(stub.chatCalls).hasValue(0); // 未配置绝不发请求（S10.6 降级面的前提）
    }

    @Test
    void missingModel_isUnconfigured() {
        props(Map.of(
                "app.ai.chat.model", "",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.assist.polish-timeout-ms", "12000"));

        assertThat(client().isConfigured()).isFalse();
        assertThat(stub.chatCalls).hasValue(0);
    }

    @Test
    void complete_carriesToolsToolChoiceAndNonStreamingBody() throws Exception {
        configured();
        stub.mode.set(AiStubServer.Mode.ANSWER);

        var done = client().complete(MSGS, twoTools());

        assertThat(done.content()).isEqualTo(AiStubServer.TOOL_ANSWER_TEXT);
        assertThat(done.finishReason()).isEqualTo("stop");
        var body = stub.lastBody.get();
        assertThat(body.path("model").asText()).isEqualTo("stub-chat");
        assertThat(body.path("stream").isMissingNode()).isTrue(); // 非流式：绝不发 stream=true
        assertThat(body.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(body.path("tools")).hasSize(2);
        assertThat(body.path("tools").path(0).path("function").path("name").asText())
                .isEqualTo("search_attractions");
        assertThat(stub.toolChoiceSeen.get()).isEqualTo("auto");
    }

    /** S2.3：供应商没回 tool_calls 是常态出口，不是异常——必须是空列表（null 会让调用方 NPE）。 */
    @Test
    void plainAnswer_yieldsEmptyToolCallList_notNull() throws Exception {
        configured();
        stub.mode.set(AiStubServer.Mode.ANSWER);

        var done = client().complete(MSGS, twoTools());

        assertThat(done.toolCalls()).isNotNull().isEmpty();
    }

    @Test
    void toolCallResponse_isParsedWithRawArguments() throws Exception {
        configured();
        stub.mode.set(AiStubServer.Mode.TOOL_CALL);

        var done = client().complete(MSGS, twoTools());

        assertThat(done.finishReason()).isEqualTo("tool_calls");
        assertThat(done.content()).isNull(); // OpenAI 形状：要工具时 content 为 null
        assertThat(done.toolCalls()).hasSize(1);
        var call = done.toolCalls().get(0);
        assertThat(call.id()).isEqualTo("call_1");
        assertThat(call.name()).isEqualTo("search_attractions");
        assertThat(call.arguments()).isEqualTo("{\"cityCode\":\"beijing\"}"); // 原样保留，不预先解析
        assertThat(stub.chatCalls).hasValue(1);
    }

    @Test
    void vendorHttp5xx_mapsToLlmUnavailable() {
        configured();
        stub.mode.set(AiStubServer.Mode.FAIL_500);

        assertThatThrownBy(() -> client().complete(MSGS, twoTools()))
                .isInstanceOf(LlmStreamException.class)
                .extracting(e -> ((LlmStreamException) e).code())
                .isEqualTo("LLM_UNAVAILABLE");
    }

    /**
     * assist 四面（title/tags/polish/summary）一个工具都不给：空 {@code tools: []} 在严格供应商处是 400，
     * 而 {@code tool_choice} 在没有 tools 时无意义 ⇒ 两键一起缺席（tasks 3.2 落地时发现的需求）。
     */
    @Test
    void emptyToolList_omitsToolsAndToolChoiceFromBody() throws Exception {
        configured();
        stub.mode.set(AiStubServer.Mode.ASSIST);
        stub.assistContent.set("[\"A quiet morning\"]");

        var done = client().complete(MSGS, List.of());

        assertThat(done.content()).isEqualTo("[\"A quiet morning\"]");
        var body = stub.lastBody.get();
        assertThat(body.path("tools").isMissingNode()).isTrue();
        assertThat(body.path("tool_choice").isMissingNode()).isTrue();
        assertThat(body.path("model").asText()).isEqualTo("stub-chat"); // 其余三键零位移
    }

    @Test
    void slowVendor_mapsToLlmTimeout() {
        props(Map.of(
                "app.ai.chat.model", "stub-chat",
                "app.ai.chat.base-url", stub.baseUrl(),
                "app.ai.assist.polish-timeout-ms", "200"));
        stub.mode.set(AiStubServer.Mode.HANG);

        assertThatThrownBy(() -> client().complete(MSGS, twoTools()))
                .isInstanceOf(LlmStreamException.class)
                .extracting(e -> ((LlmStreamException) e).code())
                .isEqualTo("LLM_TIMEOUT");
    }
}

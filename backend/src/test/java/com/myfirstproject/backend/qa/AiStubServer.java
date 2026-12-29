package com.myfirstproject.backend.qa;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * mock provider（proposal 裁决③定版口径）：真 HTTP 桩（IndexPipelineTest 同判例），
 * OpenAI 兼容 /chat/completions 流式响应。mode：NORMAL 立即三段 chunk；FAIL_500 首 token 前 500；
 * SLOW chunk 间 250ms（断流/并发/超时用例）。lastBody 捕获请求 JSON（窗口/Prompt 断言）。
 */
final class AiStubServer implements AutoCloseable {

    enum Mode { NORMAL, FAIL_500, SLOW, FORMAT, VISION, VISION_FAIL,
        /** 非流式 + tools：恒回一次工具调用（S10.1/S2.1 请求体与解析面）。 */
        TOOL_CALL,
        /** 非流式腿第一次回 tool_calls、之后回普通 content；流式腿不受影响（仍回既有 chunk）。 */
        TOOL_THEN_ANSWER,
        /** 非流式普通 content（finish_reason=stop）：钉"没有工具调用是正常出口"（S2.3/S10.3）。 */
        ANSWER,
        /** 非流式挂 3s：让客户端 timeout-ms 先到期，钉 LLM_TIMEOUT（与 ModMode.HANG 同判例）。 */
        HANG,
        /** 只有非流式腿 500、流式腿照常出 chunk：钉 S10.6"resolve 段供应商故障不得放大成整次问答失败"。 */
        RESOLVE_FAIL_500,
        /** 非流式回 {@link #assistContent} 原文（R9 写作辅助：产出内容由用例逐个自定，见 S9.x）。 */
        ASSIST }

    /** tool_calls 响应体（OpenAI 形状：嵌套数组 + arguments 为 JSON 串，content 显式为 null）。 */
    static final String TOOL_CALLS_BODY = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,"
            + "\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":"
            + "{\"name\":\"search_attractions\",\"arguments\":\"{\\\"cityCode\\\":\\\"beijing\\\"}\"}}]},"
            + "\"finish_reason\":\"tool_calls\"}]}";
    /** TOOL_THEN_ANSWER 的第二态：模型拿到工具结果后的普通应答。 */
    static final String TOOL_ANSWER_TEXT = "Noted from tools: the museum opens at 09:00.";
    /** 非流式调用序号（TOOL_THEN_ANSWER 的"第几次"按此计，流式生成腿不计入）。 */
    final AtomicInteger nonStreamCalls = new AtomicInteger();
    /** 最近一次请求体里的 tool_choice（断言请求确实带工具面；tools 数组长度由测试读 lastBody）。 */
    final AtomicReference<String> toolChoiceSeen = new AtomicReference<>("");
    /** ASSIST 模式的非流式产出原文（R9：JSON 串/超长标题/哨兵词全由用例塞进来）。 */
    final AtomicReference<String> assistContent = new AtomicReference<>("");
    /**
     * tool_calls 响应体（默认为既有 {@link #TOOL_CALLS_BODY}，§2 用例零漂移）。
     * R10 的用例要指名一枚**合法**的 cityCode/slug，才能证明工具真的执行并把结果回灌了模型，
     * 所以这里可换体；不改默认常量本身。
     */
    final AtomicReference<String> toolCallsBody = new AtomicReference<>(TOOL_CALLS_BODY);
    /** 最近一次**非流式**请求体（回灌形状断言入口；lastBody 会被流式腿覆盖，不够用）。 */
    final AtomicReference<JsonNode> lastNonStreamBody = new AtomicReference<>();

    private static final ObjectMapper OM = JsonMapper.builder().build();

    static final List<String> CHUNKS = List.of("Yes — ", "the museum is open. ", "Open daily at 9.");
    /** 评测 4.1 格式轨：三段式（定性→依据→分步）合规应答（判据链路=FormatJudge，真实供应商前桩载体）。 */
    static final List<String> FORMAT_CHUNKS = List.of(
            "Yes, it is open tomorrow. ",
            "According to the guide [1], it opens 08:30 and closes 17:00. ",
            // 换行起段：规则判器编号步骤=行首匹配（(?m)^），拼接处不顶行首即判缺分步
            "\n1. Book the ticket online in advance.\n2. Arrive 30 minutes early for security.");
    /** /chat/completions 调用计数（评测"零生成调用"断言：越界/兜底轨编造面结构性为零）。 */
    final AtomicInteger chatCalls = new AtomicInteger();
    /** vision 桩应答（S5.3 提取文；OCR 断言用哨兵词）。 */
    static final String VISION_TEXT = "Sign: Gate 3. Opens 09:00 daily. Ticket 25 CNY.";
    final AtomicReference<JsonNode> lastVisionBody = new AtomicReference<>();

    private final HttpServer server;
    final AtomicReference<Mode> mode = new AtomicReference<>(Mode.NORMAL);
    final AtomicReference<JsonNode> lastBody = new AtomicReference<>();
    /** RAG 桩（S3.1）：/embeddings 恒回单位向量 [1,0]，分数完全由测试播种的 chunk 向量决定。 */
    final AtomicReference<JsonNode> lastEmbedBody = new AtomicReference<>();
    final AtomicInteger embedCalls = new AtomicInteger();
    final AtomicBoolean failEmbeds = new AtomicBoolean(false);
    /** 审核桩（R7/§4 三场景）：前 modPassThrough 次送审 PASS，其后统一按 modMode 行事。 */
    enum ModMode { PASS_ALL, REJECT, FAIL_503, GARBAGE, HANG }

    /** 畸形响应哨兵：只允许出现在 stub 内部断言里，响应/流中出现=泄漏。 */
    static final String GARBAGE_BODY = "{\"vendor_internal\":\"LEAK-58d3\"";

    final AtomicInteger modPassThrough = new AtomicInteger(0);
    final AtomicReference<ModMode> modMode = new AtomicReference<>(ModMode.PASS_ALL);
    final AtomicInteger modCalls = new AtomicInteger();
    final AtomicReference<JsonNode> lastModBody = new AtomicReference<>();

    AiStubServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", ex -> {
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastBody.set(OM.readTree(req));
            chatCalls.incrementAndGet(); // 含 vision 同端点计数（评测用例内不触发 vision，口径自洽）
            if (mode.get() == Mode.FAIL_500) {
                ex.sendResponseHeaders(500, -1);
                ex.close();
                return;
            }
            if (mode.get() == Mode.VISION || mode.get() == Mode.VISION_FAIL) { // S5.3 非流式提取
                lastVisionBody.set(OM.readTree(req));
                if (mode.get() == Mode.VISION_FAIL) {
                    ex.sendResponseHeaders(500, -1);
                    ex.close();
                    return;
                }
                byte[] vout = OM.writeValueAsBytes(Map.of("choices",
                        List.of(Map.of("message", Map.of("role", "assistant", "content", VISION_TEXT)))));
                ex.getResponseHeaders().add("content-type", "application/json");
                ex.sendResponseHeaders(200, vout.length);
                ex.getResponseBody().write(vout);
                ex.close();
                return;
            }
            Mode toolsMode = mode.get();
            if (toolsMode == Mode.TOOL_CALL || toolsMode == Mode.TOOL_THEN_ANSWER
                    || toolsMode == Mode.ANSWER || toolsMode == Mode.HANG || toolsMode == Mode.ASSIST
                    || toolsMode == Mode.RESOLVE_FAIL_500) {
                JsonNode body = lastBody.get();
                toolChoiceSeen.set(body.path("tool_choice").asText(""));
                // 区分两条腿：stream=true 是对话侧既有流式生成（本 change 零改动，须继续走 SSE）；
                // 非流式才是 ToolChatClient 的 resolve pass，"第几次调用"只对这条腿计数。
                boolean streaming = body.path("stream").asBoolean(false);
                // 计数放在 !streaming 分支内：对话侧接上 resolve pass 后，同一个 mode 会两条腿混着打，
                // 计在分支外会让"非流式第几次"把流式生成腿也算进去（R10 的轮次断言即被它污染）。
                int nonStreamSeq = streaming ? -1 : nonStreamCalls.incrementAndGet();
                if (!streaming) {
                    lastNonStreamBody.set(body);
                    if (toolsMode == Mode.RESOLVE_FAIL_500) { // 只炸 resolve 腿，流式腿照常（S10.6）
                        ex.sendResponseHeaders(500, -1);
                        ex.close();
                        return;
                    }
                    if (toolsMode == Mode.ASSIST) { // R9：产出内容逐用例自定（守卫/审核/字典面都靠它）
                        byte[] aout = OM.writeValueAsBytes(Map.of("choices", List.of(Map.of(
                                "message", Map.of("role", "assistant", "content", assistContent.get()),
                                "finish_reason", "stop"))));
                        ex.getResponseHeaders().add("content-type", "application/json");
                        ex.sendResponseHeaders(200, aout.length);
                        ex.getResponseBody().write(aout);
                        ex.close();
                        return;
                    }
                    if (toolsMode == Mode.HANG) { // 客户端 timeout-ms 先到期 → LLM_TIMEOUT
                        try {
                            Thread.sleep(3000);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    boolean wantToolCall = toolsMode == Mode.TOOL_CALL
                            || (toolsMode == Mode.TOOL_THEN_ANSWER && nonStreamSeq == 1);
                    byte[] tout = wantToolCall ? toolCallsBody.get().getBytes(StandardCharsets.UTF_8)
                            : answerBytes();
                    ex.getResponseHeaders().add("content-type", "application/json");
                    ex.sendResponseHeaders(200, tout.length);
                    ex.getResponseBody().write(tout);
                    ex.close();
                    return;
                }
                // stream=true：落到下面的 SSE 分支，帧形与本 change 之前完全一致（S10.6 降级面）
            }
            if (!lastBody.get().path("stream").asBoolean(false)) {
                // 非流式腿落在工具 mode 之外（NORMAL/SLOW/FORMAT）：按"供应商正常回答、这一轮不要工具"
                // 回 JSON。对话侧接上 resolve pass 后，这些既有 mode 也会被非流式请求打到；继续发 SSE
                // 等于假装供应商对非流式请求回 SSE，客户端只会解析失败，断言就被桩噪声污染（S10.6 的
                // "故障不放大"轨由 RESOLVE_FAIL_500 专门钉，不靠这里顺带制造）。
                byte[] nout = answerBytes();
                ex.getResponseHeaders().add("content-type", "application/json");
                ex.sendResponseHeaders(200, nout.length);
                ex.getResponseBody().write(nout);
                ex.close();
                return;
            }
            List<String> stream = mode.get() == Mode.FORMAT ? FORMAT_CHUNKS : CHUNKS;
            ex.getResponseHeaders().add("content-type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            StringBuilder sb = new StringBuilder();
            for (String chunk : stream) {
                sb.append("data: ").append(OM.writeValueAsString(Map.of(
                        "choices", List.of(Map.of("delta", Map.of("content", chunk)))))).append("\n\n");
            }
            sb.append("data: [DONE]\n\n");
            byte[] out = sb.toString().getBytes(StandardCharsets.UTF_8);
            if (mode.get() == Mode.SLOW) { // 每 chunk 250ms：制造"进行中"窗口与 ping 窗口
                for (int i = 0; i < CHUNKS.size(); i++) {
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    ex.getResponseBody().write(("data: " + OM.writeValueAsString(Map.of(
                            "choices", List.of(Map.of("delta", Map.of("content", CHUNKS.get(i)))))) + "\n\n")
                            .getBytes(StandardCharsets.UTF_8));
                    ex.getResponseBody().flush();
                }
                ex.getResponseBody().write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            } else {
                ex.getResponseBody().write(out);
            }
            ex.close();
        });
        server.createContext("/embeddings", ex -> {
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastEmbedBody.set(OM.readTree(req));
            embedCalls.incrementAndGet();
            if (failEmbeds.get()) { // 降级用例：embed 不可用（S3 检索失败=无命中轨一，不开 5xx）
                ex.sendResponseHeaders(503, -1);
                ex.close();
                return;
            }
            int n = lastEmbedBody.get().path("input").size();
            StringBuilder data = new StringBuilder();
            for (int i = 0; i < Math.max(n, 1); i++) {
                data.append(i == 0 ? "{\"data\":[" : ",").append("{\"embedding\":[1,0]}");
            }
            byte[] out = (data + "]}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.createContext("/moderations", ex -> { // OpenAI 兼容：{"model","input"} → {"results":[{"flagged":bool}]}
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastModBody.set(OM.readTree(req));
            int n = modCalls.incrementAndGet();
            ModMode m = n <= modPassThrough.get() ? ModMode.PASS_ALL : modMode.get();
            if (m == ModMode.HANG) { // 超时场景：客户端 timeout-ms 先到期（S7.3/§4）
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (m == ModMode.FAIL_503) {
                ex.sendResponseHeaders(503, -1);
                ex.close();
                return;
            }
            byte[] out = (m == ModMode.GARBAGE ? GARBAGE_BODY
                    : "{\"results\":[{\"flagged\":" + (m == ModMode.REJECT) + "}]}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(200, out.length); // GARBAGE 也是 200：畸形≠非2xx，必须靠解析失败兜住
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }

    /** 普通 content 的非流式响应体（finish_reason=stop）：TOOL_THEN_ANSWER 的第二态。 */
    private static byte[] answerBytes() {
        return OM.writeValueAsBytes(Map.of("choices", List.of(Map.of(
                "message", Map.of("role", "assistant", "content", TOOL_ANSWER_TEXT),
                "finish_reason", "stop"))));
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

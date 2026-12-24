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

    enum Mode { NORMAL, FAIL_500, SLOW, FORMAT, VISION, VISION_FAIL }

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

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

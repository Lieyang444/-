package com.myfirstproject.backend.qa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** SSE 消费客户端（A-场景 "okhttp-sse 或等价"——零依赖等价实现）：收全部帧并解析 data:/注释帧。 */
final class AskClient {

    record Frame(JsonNode json) {
        String event() {
            return json.path("event").asText();
        }
    }

    record SseResult(int status, Map<String, List<String>> headers, List<String> lines,
                     List<Frame> frames, long firstFrameMs, long lastFrameMs) {
        String contentType() {
            List<String> v = headers.get("content-type");
            return v == null || v.isEmpty() ? null : v.get(0);
        }

        String header(String name) {
            List<String> v = headers.get(name.toLowerCase());
            return v == null || v.isEmpty() ? null : v.get(0);
        }

        /** 非 ping 帧的事件名序列（帧序契约断言入口）。 */
        List<String> events() {
            return frames.stream().map(Frame::event).toList();
        }

        Frame event(String name) {
            return frames.stream().filter(f -> f.event().equals(name)).findFirst().orElseThrow();
        }

        boolean hasPing() {
            return lines.stream().anyMatch(l -> l.startsWith(": ping") || l.startsWith(":ping"));
        }
    }

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private AskClient() {
    }

    static SseResult ask(int port, String accessToken, String bodyJson) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/ask"))
                .timeout(Duration.ofSeconds(30))
                .header("content-type", "application/json")
                .header("authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson)).build();
        HttpResponse<java.util.stream.Stream<String>> res = CLIENT.send(req, HttpResponse.BodyHandlers.ofLines());
        List<String> lines = res.body().toList();
        List<Frame> frames = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith("data:")) {
                String payload = line.substring(5).stripLeading();
                if (!payload.isEmpty() && !payload.equals("[DONE]")) {
                    frames.add(new Frame(OM.readTree(payload)));
                }
            }
        }
        return new SseResult(res.statusCode(), res.headers().map(), lines, frames, -1, -1);
    }

    /** 流式性证据：逐行回调到达时刻（ms），证明服务端逐帧 flush 而非聚合。 */
    static SseResult askTimed(int port, String accessToken, String bodyJson) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/ask"))
                .timeout(Duration.ofSeconds(30))
                .header("content-type", "application/json")
                .header("authorization", "Bearer " + accessToken)
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson)).build();
        long t0 = System.nanoTime();
        var response = CLIENT.sendAsync(req, HttpResponse.BodyHandlers.ofLines())
                .thenApply(res -> {
                    long first = -1;
                    List<String> ls = new ArrayList<>();
                    var it = res.body().iterator();
                    while (it.hasNext()) {
                        String line = it.next();
                        if (first < 0 && line.startsWith("data:")) {
                            first = (System.nanoTime() - t0) / 1_000_000;
                        }
                        ls.add(line);
                    }
                    return Map.entry(res, Map.of("first", first, "ms",
                            (System.nanoTime() - t0) / 1_000_000, "lines", ls));
                }).join();
        var res = response.getKey();
        long firstMs = (long) response.getValue().get("first");
        long totalMs = (long) response.getValue().get("ms");
        @SuppressWarnings("unchecked")
        List<String> lines = (List<String>) response.getValue().get("lines");
        List<Frame> frames = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith("data:")) {
                String payload = line.substring(5).stripLeading();
                if (!payload.isEmpty() && !payload.equals("[DONE]")) {
                    frames.add(new Frame(OM.readTree(payload)));
                }
            }
        }
        return new SseResult(res.statusCode(), res.headers().map(), lines, frames, firstMs, totalMs);
    }
}

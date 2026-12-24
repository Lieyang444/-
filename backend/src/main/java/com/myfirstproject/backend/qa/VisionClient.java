package com.myfirstproject.backend.qa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * OpenAI 兼容非流式 /chat/completions 图片提取客户端（qa spec S5.3：图片一期只以 vision
 * 提取文参与对话，图片本体不进后续 prompt）。data-URL 内联图（≤10MB 解码后 ≤13.4MB，
 * 免预上传对象存储）。判例同 ModerationService：零 SDK、每调用现读 Environment（裁决③）、
 * 绝不抛——失败=Optional.empty()，由调用方定错误码。
 */
@Component
public class VisionClient {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final String EXTRACT_PROMPT =
            "Extract all visible text and describe the practical information in this travel-related "
            + "photo (signs, prices, opening hours, ticket info) in concise English.";

    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public VisionClient(Environment env) {
        this.env = env;
    }

    public boolean isConfigured() {
        return !env.getProperty("app.ai.vision.model", "").isBlank()
                && !env.getProperty("app.ai.vision.base-url", "").isBlank();
    }

    /** 提取成功=非空文本；未配置/非2xx/畸形/空文本/超时=empty（供应商报文不外传）。 */
    public Optional<String> describe(byte[] bytes, String mime) {
        if (!isConfigured()) {
            return Optional.empty();
        }
        try {
            long timeoutMs = Long.parseLong(env.getProperty("app.ai.vision.timeout-ms", "20000"));
            String dataUrl = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
            String body = OM.writeValueAsString(Map.of(
                    "model", env.getProperty("app.ai.vision.model", ""),
                    "messages", List.of(Map.of(
                            "role", "user",
                            "content", List.of(
                                    Map.of("type", "text", "text", EXTRACT_PROMPT),
                                    Map.of("type", "image_url", "image_url", Map.of("url", dataUrl)))))));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(env.getProperty("app.ai.vision.base-url", "") + "/chat/completions"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("content-type", "application/json");
            String key = env.getProperty("app.ai.vision.api-key", "");
            if (!key.isBlank()) {
                builder.header("authorization", "Bearer " + key);
            }
            HttpResponse<String> res = http.send(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                return Optional.empty();
            }
            JsonNode text = OM.readTree(res.body()).path("choices").path(0).path("message").path("content");
            return text.isString() && !text.asString().isBlank()
                    ? Optional.of(text.asString()) : Optional.empty(); // 200 但无内容=畸形，同归失败
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}

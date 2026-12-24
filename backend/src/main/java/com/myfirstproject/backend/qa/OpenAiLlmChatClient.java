package com.myfirstproject.backend.qa;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * OpenAI 兼容 /chat/completions（stream=true）实现（OpenAiEmbeddingClient 同判例：
 * 零 SDK、每调用现读 Environment）。CI 场景由测试内嵌 HttpServer 桩扮演（mock provider，
 * proposal 裁决③），真实供应商仅评测集离线跑（tasks 4.2）。
 */
@Component
public class OpenAiLlmChatClient implements LlmChatClient {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public OpenAiLlmChatClient(Environment env) {
        this.env = env;
    }

    @Override
    public boolean isConfigured() {
        return !env.getProperty("app.ai.chat.model", "").isBlank()
                && !env.getProperty("app.ai.chat.base-url", "").isBlank();
    }

    @Override
    public void stream(List<Map<String, String>> messages, Consumer<String> onText) throws LlmStreamException {
        long budgetMs = Long.parseLong(env.getProperty("app.ai.budget-ms", "15000"));
        try {
            String body = OM.writeValueAsString(Map.of(
                    "model", env.getProperty("app.ai.chat.model", ""),
                    "messages", messages,
                    "stream", true));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(env.getProperty("app.ai.chat.base-url", "") + "/chat/completions"))
                    .timeout(Duration.ofMillis(budgetMs))
                    .header("content-type", "application/json");
            String key = env.getProperty("app.ai.chat.api-key", "");
            if (!key.isBlank()) {
                builder.header("authorization", "Bearer " + key);
            }
            HttpResponse<java.io.InputStream> res = http.send(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() / 100 != 2) {
                throw new LlmStreamException("LLM_UNAVAILABLE", "chat endpoint returned HTTP " + res.statusCode());
            }
            boolean anyToken = false;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (!line.startsWith("data:")) {
                        continue; // 上游注释帧忽略
                    }
                    String payload = line.substring(5).stripLeading();
                    if (payload.isEmpty()) {
                        continue;
                    }
                    if (payload.equals("[DONE]")) {
                        return;
                    }
                    JsonNode node = OM.readTree(payload);
                    String text = node.path("choices").path(0).path("delta").path("content").asText("");
                    if (!text.isEmpty()) {
                        anyToken = true;
                        onText.accept(text);
                    }
                }
            }
            if (!anyToken) {
                throw new LlmStreamException("LLM_UNAVAILABLE", "chat endpoint produced no tokens");
            }
        } catch (LlmStreamException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmStreamException("LLM_TIMEOUT", "chat generation exceeded budget");
        } catch (RuntimeException e) {
            throw e; // 回调内抛出的控制流（AskService.BudgetExceeded）直通，不得翻译为 LlmStreamException（OpenAiEmbeddingClient 同判例）
        } catch (Exception e) {
            throw new LlmStreamException("LLM_UNAVAILABLE", "chat call failed: " + e.getClass().getSimpleName());
        }
    }
}

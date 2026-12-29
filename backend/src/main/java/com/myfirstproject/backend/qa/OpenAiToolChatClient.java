package com.myfirstproject.backend.qa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.qa.LlmChatClient.LlmStreamException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * OpenAI 兼容 {@code /chat/completions} 的**非流式 + tools** 实现（design D1）。
 * 零 SDK、每调用现读 Environment（OpenAiLlmChatClient / VisionClient 同判例），
 * CI 由 AiStubServer 真 HTTP 桩扮演供应商（proposal 裁决③），真实供应商只在演练段验（tasks §8）。
 *
 * <p>请求体逐字四键：{@code model / messages / tools / tool_choice:"auto"}——不发 {@code stream}，
 * 这条腿的答案是一次性 JSON，不是 SSE。超时用 assist 专属预算（{@code app.ai.assist.polish-timeout-ms}），
 * 不借流式的 {@code app.ai.budget-ms}：那条预算属于整轮对话，混用会让一次润色把对话判成 truncated。
 */
@Component
public class OpenAiToolChatClient implements ToolChatClient {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public OpenAiToolChatClient(Environment env) {
        this.env = env;
    }

    @Override
    public boolean isConfigured() {
        return !env.getProperty("app.ai.chat.model", "").isBlank()
                && !env.getProperty("app.ai.chat.base-url", "").isBlank();
    }

    @Override
    public Completion complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools)
            throws LlmStreamException {
        // 未配置绝不发请求：调用方（AssistService / AskService resolve pass）据此走降级轨
        if (!isConfigured()) {
            throw new LlmStreamException("LLM_UNAVAILABLE", "chat endpoint not configured");
        }
        long timeoutMs = Long.parseLong(env.getProperty("app.ai.assist.polish-timeout-ms", "12000"));
        try {
            // tools 为空（assist 三面一个工具都不给）⇒ 连 tools/tool_choice 一起缺席：
            // 空数组在严格供应商处是 400，而 tool_choice 无 tools 可依也是无效组合。
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("model", env.getProperty("app.ai.chat.model", ""));
            payload.put("messages", messages);
            if (tools != null && !tools.isEmpty()) {
                payload.put("tools", tools);
                payload.put("tool_choice", "auto");
            }
            String body = OM.writeValueAsString(payload);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(env.getProperty("app.ai.chat.base-url", "") + "/chat/completions"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("content-type", "application/json");
            String key = env.getProperty("app.ai.chat.api-key", "");
            if (!key.isBlank()) {
                builder.header("authorization", "Bearer " + key); // 与流式客户端同口径：空 key 不发头
            }
            HttpResponse<String> res = http.send(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() / 100 != 2) {
                throw new LlmStreamException("LLM_UNAVAILABLE", "chat endpoint returned HTTP " + res.statusCode());
            }
            JsonNode choice = OM.readTree(res.body()).path("choices").path(0);
            JsonNode message = choice.path("message");
            JsonNode content = message.path("content");
            List<ToolCall> calls = new ArrayList<>();
            for (JsonNode call : message.path("tool_calls")) {
                calls.add(new ToolCall(
                        call.path("id").asText(""),
                        call.path("function").path("name").asText(""),
                        call.path("function").path("arguments").asText("")));
            }
            return new Completion(
                    content.isMissingNode() || content.isNull() ? null : content.asText(),
                    calls,
                    choice.path("finish_reason").asText(""));
        } catch (LlmStreamException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new LlmStreamException("LLM_TIMEOUT", "tool-assisted completion exceeded timeout");
        } catch (Exception e) {
            // 解析失败也走这里：畸形响应不得外溢成 5xx，也不得把原文带回响应体（R7 GARBAGE 判例）
            throw new LlmStreamException("LLM_UNAVAILABLE", "tool call failed: " + e.getClass().getSimpleName());
        }
    }
}

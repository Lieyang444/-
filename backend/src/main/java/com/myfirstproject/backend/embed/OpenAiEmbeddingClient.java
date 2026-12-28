package com.myfirstproject.backend.embed;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * OpenAI 兼容 /v1/embeddings 实现（一期唯一实现；换供应商时再加实现）。
 *
 * <p>每调用现读 Environment（model/base-url/api-key）：运行中补配 `AI_EMBED_MODEL`
 * 即自动排空积压（S7.4），免重启——与 AdminGate 白名单同判例。
 * 实现裁决登记：spec 只列 AI_EMBED_MODEL，HTTP 端点与密钥是"能调通"推导必需，
 * 登记为 AI_EMBED_BASE_URL / AI_EMBED_API_KEY。
 *
 * <p>"已配置"判据（与 {@link #isConfigured()} 逐字同源，expand-rag-knowledge-base 1.3 把注释改准）：
 * <b>model + base-url 齐备</b>即视为已配置；<b>api-key 可空</b>——本地无鉴权端点（Ollama/bge 类）
 * 本就不该被要求填密钥，把 api-key 纳入判据会把这类可用端点误判成"未配置"而永远空转。
 * 半配置（有 base-url 无 key）打真实请求会得 401，走 S7.3 退避五档后进 FAILED，
 * 由 {@code GET /api/v1/admin/index/health} 的 outbox.failed / lastError 暴露，不靠注释里的口头约束。
 */
@Component
public class OpenAiEmbeddingClient implements EmbeddingClient {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public OpenAiEmbeddingClient(Environment env) {
        this.env = env;
    }

    @Override
    public boolean isConfigured() {
        return !env.getProperty("app.embed.model", "").isBlank()
                && !env.getProperty("app.embed.base-url", "").isBlank();
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        try {
            String body = OM.writeValueAsString(java.util.Map.of("model",
                    env.getProperty("app.embed.model", ""), "input", texts));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(env.getProperty("app.embed.base-url", "") + "/embeddings"))
                    .timeout(Duration.ofSeconds(30))
                    .header("content-type", "application/json");
            String key = env.getProperty("app.embed.api-key", "");
            if (!key.isBlank()) {
                builder.header("authorization", "Bearer " + key);
            }
            HttpResponse<String> res = http.send(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                throw new IllegalStateException("embed endpoint returned HTTP " + res.statusCode());
            }
            JsonNode data = OM.readTree(res.body()).path("data");
            List<float[]> out = new ArrayList<>();
            data.forEach(item -> {
                JsonNode vec = item.path("embedding");
                float[] v = new float[vec.size()];
                for (int i = 0; i < v.length; i++) {
                    v[i] = (float) vec.get(i).asDouble();
                }
                out.add(v);
            });
            if (out.size() != texts.size()) {
                throw new IllegalStateException(
                        "embed endpoint returned " + out.size() + " vectors for " + texts.size() + " inputs");
            }
            return out;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("embed call failed: " + e.getClass().getSimpleName(), e);
        }
    }

}

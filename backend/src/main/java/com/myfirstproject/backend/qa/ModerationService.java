package com.myfirstproject.backend.qa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * OpenAI 兼容 /moderations 审核客户端（qa spec R7；OpenAiEmbeddingClient 同判例：零 SDK、
 * 每调用现读 Environment，运行中补配免重启，proposal 裁决③）。
 *
 * <p>fail-closed 三态归一（A4 一票否决）：命中=REJECTED；不可用/未配置/非2xx/畸形/超时=UNAVAILABLE。
 * 调用方把非 PASS 一律当"审不了"处理——S7.1 "审不了就不答"直读，未配置与宕机同语义
 * （审核是回答的必要前提，不存在裸放行通道）。本类绝不抛异常、供应商响应绝不外传（S7.4），
 * 失败细节只随返回码由调用方进日志体系。
 */
@Component
public class ModerationService {

    public enum Verdict { PASS, REJECTED, UNAVAILABLE }

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public ModerationService(Environment env) {
        this.env = env;
    }

    /** 判据与 chat/embed 同判例：model + base-url 齐备。 */
    public boolean isConfigured() {
        return !env.getProperty("app.ai.moderation.model", "").isBlank()
                && !env.getProperty("app.ai.moderation.base-url", "").isBlank();
    }

    /**
     * 文本送审。PASS=放行；REJECTED=命中；UNAVAILABLE=审不了（未配置/HTTP 异常/畸形报文/超时）。
     * 畸形=解析失败也归 UNAVAILABLE：§4 三场景（5xx/超时/畸形）判据统一，无第四态。
     */
    public Verdict moderate(String text) {
        if (!isConfigured()) {
            return Verdict.UNAVAILABLE;
        }
        try {
            long timeoutMs = Long.parseLong(env.getProperty("app.ai.moderation.timeout-ms", "8000"));
            String body = OM.writeValueAsString(Map.of(
                    "model", env.getProperty("app.ai.moderation.model", ""),
                    "input", text));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(env.getProperty("app.ai.moderation.base-url", "") + "/moderations"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("content-type", "application/json");
            String key = env.getProperty("app.ai.moderation.api-key", "");
            if (!key.isBlank()) {
                builder.header("authorization", "Bearer " + key);
            }
            HttpResponse<String> res = http.send(
                    builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                return Verdict.UNAVAILABLE;
            }
            JsonNode flagged = OM.readTree(res.body()).path("results").path(0).path("flagged");
            if (!flagged.isBoolean()) {
                return Verdict.UNAVAILABLE; // 200 但报文不可用=畸形
            }
            return flagged.asBoolean() ? Verdict.REJECTED : Verdict.PASS;
        } catch (Exception e) {
            return Verdict.UNAVAILABLE; // 永不抛：唯一 fail-closed 闸门在调用方的判定，不在异常传播
        }
    }
}

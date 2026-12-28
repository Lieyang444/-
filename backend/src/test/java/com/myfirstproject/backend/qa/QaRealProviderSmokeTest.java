package com.myfirstproject.backend.qa;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实供应商冒烟（tasks 4.2，spec §4 A-时延真实轨：30 题采样 P95 首帧≤3s / 全答≤15s，
 * **不设卡点，留档对比** → 数字只入报告不落断言）。门控同 QaEvalTest（不进 CI）。
 *
 * 配置来源=部署同款环境变量（AI_CHAT_/AI_EMBED_/AI_MODERATION_ 三对，application.yml 同源判据；
 * vision 缺配只影响 OCR 轨、不拦本轨）。任一缺失 → 报告落"待执行（缺 X）"行后直接通过
 * ——留档语义=报告文件恒存在、缺配置如实登记，不造假数字。
 *
 * 登记：真配分支（下方 sample30）在交付环境无 AI_* 凭据，未经真实运行验证；逻辑与桩轨同
 * AskClient.askTimed 通道（口径=客户端首帧，含审/检索链路开销，与服务端 firstTokenMs 观测列
 * 并行留档）。索引播种用真实 /embeddings 现拉 chunk 向量（否则真 embed 模型对 [0.8,0.6] 假
 * 向量必然无命中→全走模板轨，时延测不到生成）。
 */
@EnabledIfSystemProperty(named = "qa.eval", matches = "on")
class QaRealProviderSmokeTest extends AbstractIntegrationTest {

    static final ObjectMapper OM = JsonMapper.builder().build();
    static final String[] NEEDED = {
            "AI_CHAT_MODEL", "AI_CHAT_BASE_URL", "AI_CHAT_API_KEY",
            "AI_EMBED_MODEL", "AI_EMBED_BASE_URL", "AI_EMBED_API_KEY",
            "AI_MODERATION_MODEL", "AI_MODERATION_BASE_URL", "AI_MODERATION_API_KEY"};
    final HttpClient client = HttpClient.newHttpClient();

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("qaRealProps");
    }

    @Test
    void smokeOrRecordPending() throws Exception {
        List<String> missing = Arrays.stream(NEEDED)
                .filter(v -> System.getenv(v) == null || System.getenv(v).isBlank()).toList();
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        if (!missing.isEmpty()) {
            QaEvalTest.write("qa-real-smoke.md", """
                    # 评测 4.2 真实供应商冒烟 · P95 时延报告

                    - 生成：%s（QaRealProviderSmokeTest，`mvn test -Dtest=QaRealProviderSmokeTest -Dqa.eval=on`）
                    - 判据：spec §4 A-时延真实轨——30 题采样，P95 首 token ≤3s、全答 ≤15s；**不设卡点，
                      留档对比**（mock 轨 CI 断言见 AskFlowTest.slowStream 首帧 ≤3000ms 护栏）。

                    **状态：待执行——缺环境变量 %s（配置注入 application.yml 同源，补齐后重跑本类即出实测表）。**

                    采样口径：AskClient.askTimed 客户端首帧（含审核/检索前置）与全答时长；数据集复用
                    eval/format-30.json；P50/P95 以升序 ⌈0.95n⌉ 位次取值。
                    """.formatted(stamp, missing));
            return;
        }

        // ---- 配置齐备：真供应商 30 题采样（数字只留档，不断言） ----
        Map<String, Object> props = Map.ofEntries(
                Map.entry("app.ai.chat.model", System.getenv("AI_CHAT_MODEL")),
                Map.entry("app.ai.chat.base-url", System.getenv("AI_CHAT_BASE_URL")),
                Map.entry("app.ai.chat.api-key", System.getenv("AI_CHAT_API_KEY")),
                Map.entry("app.embed.model", System.getenv("AI_EMBED_MODEL")),
                Map.entry("app.embed.base-url", System.getenv("AI_EMBED_BASE_URL")),
                Map.entry("app.embed.api-key", System.getenv("AI_EMBED_API_KEY")),
                Map.entry("app.ai.moderation.model", System.getenv("AI_MODERATION_MODEL")),
                Map.entry("app.ai.moderation.base-url", System.getenv("AI_MODERATION_BASE_URL")),
                Map.entry("app.ai.moderation.api-key", System.getenv("AI_MODERATION_API_KEY")),
                Map.entry("app.ai.daily-quota", 1000));
        environment.getPropertySources().addFirst(new MapPropertySource("qaRealProps", props));

        seedRealIndexedChunk(); // 真 embed 拉向量，保 30 题走生成轨
        List<String> questions;
        try (var in = getClass().getClassLoader().getResourceAsStream("eval/format-30.json")) {
            questions = QaEvalTest.strings(OM.readTree(in));
        }
        List<String> tokens = registerUsers(3); // 10/min/用户桶 Bean 期锁死 → 账号轮换（同 QaEvalTest 登记）
        List<String> rows = new ArrayList<>();
        List<Long> firsts = new ArrayList<>();
        List<Long> fulls = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            AskClient.SseResult sse = AskClient.askTimed(port, tokens.get(i % tokens.size()),
                    OM.writeValueAsString(Map.of("message", questions.get(i))));
            firsts.add(sse.firstFrameMs());
            fulls.add(sse.lastFrameMs());
            rows.add("| %d | %s | %d | %d | %s |".formatted(i + 1, QaEvalTest.cell(questions.get(i)),
                    sse.firstFrameMs(), sse.lastFrameMs(), QaEvalTest.doneReason(sse)));
        }
        QaEvalTest.write("qa-real-smoke.md", """
                # 评测 4.2 真实供应商冒烟 · P95 时延报告

                - 生成：%s（真配 model=%s base=%s）
                - 判据：spec §4 A-时延真实轨——30 题采样，P95 首帧 ≤3s、全答 ≤15s；**不设卡点，留档对比**
                  （mock 轨 CI 断言见 AskFlowTest.slowStream 首帧 ≤3000ms 护栏）。
                - 口径：AskClient.askTimed 客户端首数据帧（含审核/检索前置）与全答时长；
                  服务端首 token 观测列 = ai_query_log.firstTokenMs（可另行对账）。

                | # | 题面 | 首帧 ms | 全答 ms | finishReason |
                |---|------|---------|---------|--------------|
                %s

                - 首帧 P50 = %d ms、P95 = %d ms（参考线 3000）
                - 全答 P50 = %d ms、P95 = %d ms（参考线 15000）
                - 位次法：升序 ⌈p·n⌉；n=%d。数字只留档，不作通过卡点（spec §4 A-时延裁决）。
                """.formatted(stamp, System.getenv("AI_CHAT_MODEL"), System.getenv("AI_CHAT_BASE_URL"),
                String.join("\n", rows),
                percentile(firsts, 0.50), percentile(firsts, 0.95),
                percentile(fulls, 0.50), percentile(fulls, 0.95), questions.size()));
    }

    // ---- 辅助 ----

    List<String> registerUsers(int n) throws Exception {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Resp r = sendBody("POST", "/api/v1/auth/register",
                    "{\"email\":\"smoke-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
            assertThat(r.status()).isEqualTo(201);
            tokens.add(json(r.body()).path("accessToken").asText());
        }
        return tokens;
    }

    /** 真 /embeddings 现拉 chunk 向量后播种（真 embed 模型对 [0.8,0.6] 假向量必然无命中→全走模板轨）。 */
    void seedRealIndexedChunk() throws Exception {
        String chunkText = "Stub corpus chunk. The museum is open daily at 9:00 and tickets cost 25 CNY.";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(System.getenv("AI_EMBED_BASE_URL") + "/embeddings"))
                .header("content-type", "application/json")
                .header("authorization", "Bearer " + System.getenv("AI_EMBED_API_KEY"))
                .POST(HttpRequest.BodyPublishers.ofString(OM.writeValueAsString(
                        Map.of("model", System.getenv("AI_EMBED_MODEL"), "input", chunkText)))).build();
        HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        String vector = OM.readTree(res.body()).path("data").path(0).path("embedding").toString();
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Smoke Corpus', ?, 'CN-BJ', 'published', ?, ?)",
                attrId, "smoke-" + attrId, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                guideId, attrId, now.toLocalDate(), now, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                        + " dimension, indexVersion) VALUES ('guide', ?, 0, ?, ?, ?, 1)",
                guideId, chunkText, vector, OM.readTree(vector).size()); // S7.8：维度按真实向量记账
    }

    /** 升序 ⌈p·n⌉ 位次取值（与北极星看板 p95 查询同口径）。 */
    static long percentile(List<Long> values, double p) {
        List<Long> sorted = values.stream().sorted().toList();
        int idx = (int) Math.min(sorted.size() - 1, Math.max(0, Math.ceil(p * sorted.size()) - 1));
        return sorted.get(idx);
    }
}

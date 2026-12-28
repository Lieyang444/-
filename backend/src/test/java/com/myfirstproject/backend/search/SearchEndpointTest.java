package com.myfirstproject.backend.search;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.UUID;

import com.myfirstproject.backend.embed.EmbeddingClient;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * search R1/R6（tasks 2.2/2.3）：{@code GET /api/v1/search} 的匿名放行、
 * 七键响应、{@code q} 字段级 400 与空索引 200。
 */
class SearchEndpointTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    @MockitoBean
    EmbeddingClient embed;

    @org.junit.jupiter.api.BeforeEach
    void unconfiguredVector() {
        given(embed.isConfigured()).willReturn(false);   // 关键词腿即可，桩向量不参与本用例
    }

    @Test
    @DisplayName("S1.1 + S6.1：匿名 GET 200，顶层只有 items、项恰七键")
    void anonymousGetIsPublicAndExposesExactlySevenKeys() throws Exception {
        seedAttractionChunk("故宫门票", "[0.0,1.0]", 1);

        Resp res = search("故宫门票");
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        JsonNode body = json(res.body());
        assertThat(keys(body)).containsExactly("items");
        assertThat(body.path("items")).hasSize(1);
        assertThat(keys(body.path("items").get(0))).containsExactlyInAnyOrder(
                "sourceType", "sourceId", "title", "slug", "excerpt", "score", "matchedBy");
        JsonNode item = body.path("items").get(0);
        assertThat(item.path("sourceType").asString()).isEqualTo("attraction");
        assertThat(item.path("matchedBy").asString()).isEqualTo("keyword");
    }

    @Test
    @DisplayName("S1.2：q 缺 / 空 / 全空白 / 201 码点 → 400 字段级；200 码点仍可用")
    void queryValidationMatrix() throws Exception {
        assertRejected(null);            // 连 q 参数都没有
        assertRejected("");
        assertRejected("%20%20");
        assertRejected(encode("故".repeat(201)));

        Resp ok = search(encode("故".repeat(200)));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
    }

    @Test
    @DisplayName("S1.3：空索引返回 200 items:[]，不报 404/500")
    void emptyIndexReturnsEmptyItems() throws Exception {
        Resp res = search("故宫门票");
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        assertThat(json(res.body()).path("items")).isEmpty();
    }

    @Test
    @DisplayName("S6.1：放行只给 GET——匿名 POST 仍 401 AUTH_REQUIRED")
    void nonGetStillRequiresAuth() throws Exception {
        Resp post = send("POST", "/api/v1/search?q=" + encode("故宫"));
        assertThat(post.status()).as(post.body()).isEqualTo(401);
        assertThat(json(post.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }

    /** encodedQ 为 null 表示连 q 参数都不带（三种非法取值同一条断言链）。 */
    private Resp assertRejected(String encodedQ) throws Exception {
        Resp res = encodedQ == null
                ? send("GET", "/api/v1/search")
                : send("GET", "/api/v1/search?q=" + encodedQ);
        assertThat(res.status()).as(res.body()).isEqualTo(400);
        JsonNode body = json(res.body());
        assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        JsonNode field = body.path("fieldErrors").get(0);
        assertThat(field.path("field").asString()).isEqualTo("q");
        assertThat(field.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(field.path("message").asString()).isEqualTo("Search query must be 1-200 characters.");
        return res;
    }

    private Resp search(String encodedQ) throws Exception {
        return send("GET", "/api/v1/search?q=" + encodedQ);
    }

    private static String encode(String raw) {
        return java.net.URLEncoder.encode(raw, StandardCharsets.UTF_8);
    }

    private static ArrayList<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    /** 景点最省依赖：一条 attractions 行 + 一条 chunk 即可出项。 */
    private void seedAttractionChunk(String text, String vector, int version) {
        LocalDateTime now = LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Endpoint Attraction', ?, 'CN-BJ', 'published', ?, ?)",
                id, "endpoint-" + id, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('attraction', ?, 0, ?, ?, ?, ?)",
                id, text, vector, OM.readTree(vector).size(), version);
    }
}

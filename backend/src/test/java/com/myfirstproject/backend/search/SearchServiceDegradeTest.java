package com.myfirstproject.backend.search;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.embed.EmbeddingClient;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * search R4/tasks 1.5：向量腿四条降级路径（未配置 / 嵌入异常 / 快照维度混用 / 维度不等）
 * 都不得阻断关键词腿，也不得冒泡 5xx；降级项的 {@code matchedBy} 不得标 {@code vector}。
 */
class SearchServiceDegradeTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    @MockitoBean
    EmbeddingClient embed;

    @Autowired
    SearchService searchService;

    @Test
    @DisplayName("S4.1 嵌入未配置：关键词腿照常出项，matchedBy 全为 keyword")
    void keywordSurvivesUnconfiguredEmbed() {
        given(embed.isConfigured()).willReturn(false);
        seedAttractionChunk("故宫门票", "[0.0,1.0]", 1);

        assertThat(searchService.vectorCandidates("故宫门票")).isEmpty();
        List<Map<String, Object>> items = searchService.search("故宫门票");
        assertThat(items).isNotEmpty();
        assertThat(items).extracting(item -> item.get("matchedBy")).containsOnly("keyword");
    }

    @Test
    @DisplayName("S4.2 嵌入调用抛异常：降级为 0 分，不冒泡、只靠关键词腿")
    void keywordSurvivesEmbedFailure() {
        given(embed.isConfigured()).willReturn(true);
        given(embed.embed(any())).willThrow(new IllegalStateException("upstream /embeddings 500"));

        seedAttractionChunk("故宫门票", "[0.0,1.0]", 1);

        assertThatCode(() -> searchService.search("故宫门票")).doesNotThrowAnyException();
        assertThat(searchService.vectorCandidates("故宫门票")).isEmpty();
        List<Map<String, Object>> items = searchService.search("故宫门票");
        assertThat(items).isNotEmpty();
        assertThat(items).extracting(item -> item.get("matchedBy")).doesNotContain("vector", "both");
    }

    @Test
    @DisplayName("S4.2 快照维度混用（snapshotDim == 0）：向量腿为空，关键词腿照常")
    void keywordSurvivesMixedDimensions() {
        given(embed.isConfigured()).willReturn(true);
        given(embed.embed(any())).willReturn(List.of(new float[] {1.0f, 0.0f}));
        seedAttractionChunk("故宫门票", "[0.0,1.0]", 1);
        seedAttractionChunk("故宫开放时间是几点", "[0.0,1.0,0.0]", 1);   // 同版本混维度 ⇒ snapshotDim = 0

        assertThat(searchService.vectorCandidates("故宫门票")).isEmpty();
        List<Map<String, Object>> items = searchService.search("故宫门票");
        assertThat(items).isNotEmpty();
        assertThat(items).extracting(item -> item.get("matchedBy")).doesNotContain("vector", "both");
    }

    @Test
    @DisplayName("S4.2 查询维度与语料不等：向量腿为空，关键词腿照常")
    void keywordSurvivesDimensionMismatch() {
        given(embed.isConfigured()).willReturn(true);
        given(embed.embed(any())).willReturn(List.of(new float[] {1.0f, 0.0f}));   // 2 维查询
        seedAttractionChunk("故宫门票", "[0.0,1.0,0.0]", 1);                      // 3 维语料

        assertThat(searchService.vectorCandidates("故宫门票")).isEmpty();
        List<Map<String, Object>> items = searchService.search("故宫门票");
        assertThat(items).isNotEmpty();
        assertThat(items).extracting(item -> item.get("matchedBy")).doesNotContain("vector", "both");
    }

    /** 景点最省依赖：一条 attractions 行 + 一条 chunk 即可出项（源行缺则被幻影剔除）。 */
    private void seedAttractionChunk(String text, String vector, int version) {
        LocalDateTime now = LocalDateTime.now();
        String id = java.util.UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Degrade Attraction', ?, 'CN-BJ', 'published', ?, ?)",
                id, "degrade-" + id, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('attraction', ?, 0, ?, ?, ?, ?)",
                id, text, vector, OM.readTree(vector).size(), version);
    }
}

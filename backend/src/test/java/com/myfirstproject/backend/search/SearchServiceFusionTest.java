package com.myfirstproject.backend.search;

import java.util.List;

import com.myfirstproject.backend.embed.EmbeddingClient;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/** search R3/tasks 1.3：融合分数、文档去重、确定性排序与十条上限。 */
class SearchServiceFusionTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    @MockitoBean
    EmbeddingClient embed;

    @Autowired
    SearchService searchService;

    @BeforeEach
    void unconfiguredVector() {
        given(embed.isConfigured()).willReturn(false);
    }

    @Test
    @DisplayName("同文档多 chunk 只留最高 fused；同分取最小 chunkIndex")
    void deduplicatesDocumentsByHighestFusedChunk() {
        seedChunk("guide", "doc-high", "故 宫门票", "[0.0,1.0]", 1);
        seedChunk("guide", "doc-high", "故宫门票", "[0.0,1.0]", 1);
        seedChunk("guide", "doc-tie", "故 宫门票", "[0.0,1.0]", 1);
        seedChunk("guide", "doc-tie", "宫门票 ", "[0.0,1.0]", 1);

        List<SearchService.Candidate> documents = searchService.rankedDocuments("故宫门票");

        assertThat(documents).extracting(SearchService.Candidate::sourceId)
                .containsExactly("doc-high", "doc-tie");
        assertThat(documents.get(0).chunkIndex()).isEqualTo(1);
        assertThat(documents.get(0).fused()).isEqualTo(1.0);
        assertThat(documents.get(1).chunkIndex()).isZero();
        assertThat(documents.get(1).fused()).isCloseTo(2.0 / 3.0, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    @DisplayName("并列分数按 sourceType ASC、sourceId ASC 排定")
    void sortsTiedDocumentsBySourceKeys() {
        seedChunk("guide", "00000000-0000-0000-0000-000000000002", "故宫门票", "[0.0,1.0]", 1);
        seedChunk("card", "00000000-0000-0000-0000-000000000002", "故宫门票", "[0.0,1.0]", 1);
        seedChunk("card", "00000000-0000-0000-0000-000000000001", "故宫门票", "[0.0,1.0]", 1);

        List<SearchService.Candidate> documents = searchService.rankedDocuments("故宫门票");

        assertThat(documents).extracting(SearchService.Candidate::sourceType)
                .containsExactly("card", "card", "guide");
        assertThat(documents).extracting(SearchService.Candidate::sourceId)
                .containsExactly("00000000-0000-0000-0000-000000000001",
                        "00000000-0000-0000-0000-000000000002",
                        "00000000-0000-0000-0000-000000000002");
    }

    @Test
    @DisplayName("超过十条候选只返回确定性前十条")
    void limitsDocumentsToTen() {
        for (int i = 0; i < 12; i++) {
            seedChunk("article", String.format("article-%02d", i), "故宫门票", "[0.0,1.0]", 1);
        }

        List<SearchService.Candidate> documents = searchService.rankedDocuments("故宫门票");

        assertThat(documents).hasSize(10);
        assertThat(documents).extracting(SearchService.Candidate::sourceId)
                .containsExactly("article-00", "article-01", "article-02", "article-03",
                        "article-04", "article-05", "article-06", "article-07",
                        "article-08", "article-09");
    }

    private void seedChunk(String type, String sourceId, String text, String vector, int version) {
        Integer idx = jdbc.queryForObject("SELECT COALESCE(MAX(chunkIndex) + 1, 0) FROM doc_embeddings"
                + " WHERE sourceType = ? AND sourceId = ? AND indexVersion = ?",
                Integer.class, type, sourceId, version);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES (?, ?, ?, ?, ?, ?, ?)",
                type, sourceId, idx, text, vector, OM.readTree(vector).size(), version);
    }
}

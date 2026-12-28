package com.myfirstproject.backend.search;

import java.util.List;
import java.util.UUID;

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

/** search R2/tasks 1.2：向量腿与关键词腿在同一快照上的候选合并。 */
class SearchServiceHybridTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    @MockitoBean
    EmbeddingClient embed;

    @Autowired
    SearchService searchService;

    @BeforeEach
    void configuredStub() {
        given(embed.isConfigured()).willReturn(true);
        given(embed.embed(any())).willReturn(List.of(new float[] {1.0f, 0.0f}));
    }

    @Test
    @DisplayName("两腿合并：both/vector/keyword，低于关键词门槛的零向量候选不保留")
    void mergesVectorAndKeywordCandidates() {
        String both = doc();
        seedChunk("guide", both, "故宫门票预约", "[1.0,0.0]", 1);

        String vector = doc();
        seedChunk("guide", vector, "黄山日出观星", "[0.8,0.6]", 1);

        String keyword = doc();
        seedChunk("guide", keyword, "故宫门票", "[0.0,1.0]", 1);

        String partial = doc();
        seedChunk("guide", partial, "故宫博物院", "[0.0,1.0]", 1);

        List<SearchService.Candidate> candidates = searchService.candidates("故宫门票");

        assertThat(candidates).extracting(SearchService.Candidate::sourceId).doesNotContain(partial);
        assertThat(candidate(candidates, both).fused()).isEqualTo(1.0);
        assertThat(candidate(candidates, both).matchedBy()).isEqualTo("both");
        assertThat(candidate(candidates, vector).vectorScore())
                .isCloseTo(0.8, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(candidate(candidates, vector).matchedBy()).isEqualTo("vector");
        assertThat(candidate(candidates, keyword).keywordScore()).isEqualTo(1.0);
        assertThat(candidate(candidates, keyword).matchedBy()).isEqualTo("keyword");
    }

    @Test
    @DisplayName("向量候选最多 12 条，关键词候选最多 20 条")
    void capsEachLegBeforeFusion() {
        for (int i = 0; i < 15; i++) {
            double x = 1.0 - (i * 0.01);
            seedChunk("attraction", doc(), "VECTOR_ONLY_" + i, "[" + x + "," + Math.sqrt(1 - x * x) + "]", 1);
        }
        for (int i = 0; i < 25; i++) {
            seedChunk("card", doc(), "故宫门票", "[0.0,1.0]", 1);
        }

        assertThat(searchService.vectorCandidates("故宫门票")).hasSizeLessThanOrEqualTo(12);
        assertThat(searchService.keywordCandidates("故宫门票")).hasSize(20);
    }

    @Test
    @DisplayName("同一 chunk 两腿同时命中时只产生一个候选，并保留两腿原始分数")
    void sameChunkMergesBothLegs() {
        String id = doc();
        seedChunk("article", id, "故宫门票预约", "[1.0,0.0]", 1);

        List<SearchService.Candidate> candidates = searchService.candidates("故宫门票");

        assertThat(candidates).filteredOn(c -> id.equals(c.sourceId())).hasSize(1);
        SearchService.Candidate candidate = candidates.get(0);
        assertThat(candidate.vectorScore()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(candidate.keywordScore()).isEqualTo(1.0);
    }

    private static String doc() {
        return UUID.randomUUID().toString();
    }

    private static SearchService.Candidate candidate(List<SearchService.Candidate> candidates, String sourceId) {
        return candidates.stream().filter(c -> sourceId.equals(c.sourceId())).findFirst().orElseThrow();
    }

    /** 与 AskRagTest 播种面同口径：chunkIndex 自动递增、dimension 由 JSON 字面量实算。 */
    private void seedChunk(String type, String sourceId, String text, String vector, int version) {
        Integer idx = jdbc.queryForObject("SELECT COALESCE(MAX(chunkIndex) + 1, 0) FROM doc_embeddings"
                + " WHERE sourceType = ? AND sourceId = ? AND indexVersion = ?",
                Integer.class, type, sourceId, version);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES (?, ?, ?, ?, ?, ?, ?)",
                type, sourceId, idx, text, vector, OM.readTree(vector).size(), version);
    }
}

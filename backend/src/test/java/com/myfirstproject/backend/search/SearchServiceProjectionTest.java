package com.myfirstproject.backend.search;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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

/** search R3–R5/tasks 1.4：源表投影、七键、摘要截断、幻影剔除与零 PV/零落库。 */
class SearchServiceProjectionTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final String GUIDE_ID = "00000000-0000-0000-0000-000000000001";
    private static final String CARD_ID = "00000000-0000-0000-0000-000000000002";
    private static final String ATTRACTION_ID = "00000000-0000-0000-0000-000000000003";
    private static final String ARTICLE_ID = "00000000-0000-0000-0000-000000000004";

    @MockitoBean
    EmbeddingClient embed;

    @Autowired
    SearchService searchService;

    @BeforeEach
    void unconfiguredVector() {
        given(embed.isConfigured()).willReturn(false);
    }

    @Test
    @DisplayName("命中项投影恰七键、缺失 meta 剔除，且不写 PV 与 ai_query_log")
    void projectsOnlyExistingSourceRowsAndWritesNothing() {
        LocalDateTime now = LocalDateTime.now();
        String attractionForGuide = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Guide Title', 'guide-slug', 'CN-BJ', 'published', ?, ?)",
                attractionForGuide, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                GUIDE_ID, attractionForGuide, LocalDate.now().minusDays(1), now, now, now);
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks,"
                + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 'card-slug', 'Card Title', 'b', 'payment', '[]', ?, 'published', ?, ?, ?)",
                CARD_ID, LocalDate.now().minusDays(1), now, now, now);
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Attraction Title', 'attraction-slug', 'CN-BJ', 'published', ?, ?)",
                ATTRACTION_ID, now, now);
        String authorId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO users (id, email, passwordHash, status, createdAt, updatedAt)"
                + " VALUES (?, ?, 'x', 'active', ?, ?)",
                authorId, "search-projection-" + authorId + "@x.com", now, now);
        jdbc.update("INSERT INTO articles (id, authorId, title, content, status, createdAt, updatedAt)"
                + " VALUES (?, ?, 'Article Title', 'body', 'published', ?, ?)",
                ARTICLE_ID, authorId, now, now);

        seedChunk("guide", GUIDE_ID, "故宫门票", "[0.0,1.0]", 1);
        seedChunk("card", CARD_ID, "故宫门票", "[0.0,1.0]", 1);
        seedChunk("attraction", ATTRACTION_ID, "故宫门票", "[0.0,1.0]", 1);
        seedChunk("article", ARTICLE_ID, "故宫门票" + "字".repeat(200), "[0.0,1.0]", 1);
        seedChunk("guide", "00000000-0000-0000-0000-000000000009", "故宫门票", "[0.0,1.0]", 1);

        int pvBefore = count("SELECT COUNT(*) FROM page_view_stats");
        int logBefore = count("SELECT COUNT(*) FROM ai_query_log");

        List<Map<String, Object>> items = searchService.search("故宫门票");

        assertThat(items).hasSize(4);
        assertThat(items).allSatisfy(item -> assertThat(item.keySet()).containsExactlyInAnyOrder(
                "sourceType", "sourceId", "title", "slug", "excerpt", "score", "matchedBy"));
        assertThat(items).extracting(item -> item.get("sourceType"))
                .containsExactly("article", "attraction", "card", "guide");
        assertThat(items).filteredOn(item -> "article".equals(item.get("sourceType")))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item).containsEntry("slug", ARTICLE_ID);
                    assertThat((String) item.get("excerpt")).endsWith("…").hasSize(201);
                });
        assertThat(items).filteredOn(item -> "guide".equals(item.get("sourceType")))
                .singleElement()
                .satisfies(item -> assertThat(item).containsEntry("slug", "guide-slug"));
        assertThat(items).filteredOn(item -> "card".equals(item.get("sourceType")))
                .singleElement()
                .satisfies(item -> assertThat(item).containsEntry("slug", "card-slug"));
        assertThat(items).filteredOn(item -> "attraction".equals(item.get("sourceType")))
                .singleElement()
                .satisfies(item -> assertThat(item).containsEntry("slug", "attraction-slug"));

        assertThat(count("SELECT COUNT(*) FROM page_view_stats")).isEqualTo(pvBefore);
        assertThat(count("SELECT COUNT(*) FROM ai_query_log")).isEqualTo(logBefore);
    }

    @Test
    @DisplayName("L-6/R9 S9.1 文章转 draft 后即时不可搜，不依赖 outbox 异步删索引；公开项不受影响")
    void excludesNonPublicArticleImmediately() {
        LocalDateTime now = LocalDateTime.now();
        String authorId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO users (id, email, passwordHash, status, createdAt, updatedAt)"
                + " VALUES (?, ?, 'x', 'active', ?, ?)",
                authorId, "search-r9-" + authorId + "@x.com", now, now);
        String liveId = UUID.randomUUID().toString();
        String hiddenId = UUID.randomUUID().toString();
        for (String id : List.of(liveId, hiddenId)) {
            jdbc.update("INSERT INTO articles (id, authorId, title, content, status, createdAt, updatedAt)"
                    + " VALUES (?, ?, ?, 'body', 'published', ?, ?)",
                    id, authorId, "R9Title", now, now);
            seedChunk("article", id, "下架即时校验词", "[0.0,1.0]", 1);
        }

        assertThat(searchService.search("下架即时校验词"))
                .extracting(item -> item.get("sourceId"))
                .containsExactlyInAnyOrder(liveId, hiddenId);

        jdbc.update("UPDATE articles SET status = 'draft' WHERE id = ?", hiddenId);
        assertThat(searchService.search("下架即时校验词"))
                .extracting(item -> item.get("sourceId"))
                .containsExactly(liveId);

        jdbc.update("UPDATE articles SET status = 'draft' WHERE id = ?", liveId);
        assertThat(searchService.search("下架即时校验词")).isEmpty();
    }

    private int count(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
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

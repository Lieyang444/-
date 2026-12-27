package com.myfirstproject.backend.spotranking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** add-spot-ranking-page-and-api S10.1/S10.2：公开三榜排序、八键投影、参数校验与诚实空态。 */
class SpotRankingTest extends AbstractIntegrationTest {

    private String attraction(String slug, String status, String rating, String coverUrl) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, nameZh, slug, cityCode, coverUrl, rating, status,"
                        + " createdAt, updatedAt) VALUES (?, ?, ?, ?, 'CN-BJ', ?, ?, ?, ?, ?)",
                id, slug, "景点-" + slug, slug, coverUrl, rating, status, now, now);
        return id;
    }

    private void pv(String attractionId, int daysAgo, int pv) {
        LocalDate utcToday = jdbc.queryForObject("SELECT UTC_DATE()", LocalDate.class);
        jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv)"
                        + " VALUES ('attraction', ?, ?, ?)",
                attractionId, utcToday.minusDays(daysAgo).toString(), pv);
    }

    private String user(String email) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO users (id, email, passwordHash, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                id, email, "$argon2id$x$y$stub", now, now);
        return id;
    }

    @Test
    void heatRankingUsesSevenDayPvAndExposesExactEightKeys() throws Exception {
        String low = attraction("heat-low", "published", "4.5", "https://cdn.test/low.jpg");
        String top = attraction("heat-top", "published", "4.1", "https://cdn.test/top.jpg");
        String draft = attraction("heat-draft", "draft", "4.9", "https://cdn.test/draft.jpg");
        pv(low, 0, 5);
        pv(top, 6, 3);
        pv(top, 1, 9); // 合计 12，近 7 天窗口
        pv(low, 30, 999); // 窗口外，不计入
        pv(draft, 0, 500); // 非 published 不进榜

        Resp res = send("GET", "/api/spots/ranking?type=heat&top=10");
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        assertThat(json(res.body()).path("type").asText()).isEqualTo("heat");
        assertThat(json(res.body()).path("top").asInt()).isEqualTo(10);
        var items = json(res.body()).path("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("rank").asInt()).isEqualTo(1);
        assertThat(items.get(0).path("slug").asText()).isEqualTo("heat-top");
        assertThat(items.get(0).path("metricType").asText()).isEqualTo("views7d");
        assertThat(items.get(0).path("metricValue").asInt()).isEqualTo(12);
        assertThat(items.get(0).path("coverUrl").asText()).isEqualTo("https://cdn.test/top.jpg");
        assertThat(items.get(0).path("nameZh").asText()).isEqualTo("景点-heat-top");
        assertThat(items.get(1).path("slug").asText()).isEqualTo("heat-low");
        assertThat(items.get(1).path("metricValue").asInt()).isEqualTo(5);
        items.forEach(item -> assertThat(item.properties())
                .extracting(java.util.Map.Entry::getKey)
                .containsExactlyInAnyOrder("rank", "slug", "nameEn", "nameZh", "cityCode", "coverUrl",
                        "metricType", "metricValue"));
    }

    @Test
    void ratingRankingUsesRealColumnAndSkipsNullAndUnpublished() throws Exception {
        attraction("rating-mid", "published", "4.5", null);
        attraction("rating-best", "published", "4.9", "https://cdn.test/best.jpg");
        attraction("rating-null", "published", null, null);
        attraction("rating-offline", "offline", "5.0", null);

        Resp res = send("GET", "/api/spots/ranking?type=rating&top=10");
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        var items = json(res.body()).path("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("slug").asText()).isEqualTo("rating-best");
        assertThat(items.get(0).path("metricType").asText()).isEqualTo("rating");
        assertThat(items.get(0).path("metricValue").asDouble()).isEqualTo(4.9);
        assertThat(items.get(0).path("coverUrl").asText()).isEqualTo("https://cdn.test/best.jpg");
        assertThat(items.get(1).path("slug").asText()).isEqualTo("rating-mid");
        assertThat(items.get(1).path("coverUrl").isNull()).isTrue(); // 可空封面走前端纸白占位
    }

    @Test
    void bookmarkRankingIsHonestEmptyThenAggregatesFavorites() throws Exception {
        String a = attraction("fav-a", "published", "4.3", null);
        String b = attraction("fav-b", "published", "4.4", null);
        String hidden = attraction("fav-offline", "offline", "4.8", null);

        Resp empty = send("GET", "/api/spots/ranking?type=bookmark&top=10");
        assertThat(empty.status()).as(empty.body()).isEqualTo(200);
        assertThat(json(empty.body()).path("items").isEmpty()).isTrue();

        LocalDateTime now = LocalDateTime.now();
        String u1 = user("r1@x.com"), u2 = user("r2@x.com"), u3 = user("r3@x.com");
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)", u1, b, now);
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)", u2, b, now);
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)", u3, a, now);
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)", u1, hidden, now);

        Resp filled = send("GET", "/api/spots/ranking?type=bookmark&top=10");
        assertThat(filled.status()).as(filled.body()).isEqualTo(200);
        var items = json(filled.body()).path("items");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("slug").asText()).isEqualTo("fav-b");
        assertThat(items.get(0).path("metricType").asText()).isEqualTo("favoriteCount");
        assertThat(items.get(0).path("metricValue").asInt()).isEqualTo(2);
        assertThat(items.get(1).path("slug").asText()).isEqualTo("fav-a");
        assertThat(items.get(1).path("metricValue").asInt()).isEqualTo(1);
    }

    @Test
    void topAndTypeValidationAndUnknownFieldRejected() throws Exception {
        assertThat(send("GET", "/api/spots/ranking").status()).isEqualTo(400); // type 必填
        Resp badType = send("GET", "/api/spots/ranking?type=cold");
        assertThat(badType.status()).isEqualTo(400);
        assertThat(json(badType.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(badType.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("type");

        for (String top : new String[] {"0", "21", "abc"}) {
            Resp badTop = send("GET", "/api/spots/ranking?type=heat&top=" + top);
            assertThat(badTop.status()).as(top + " " + badTop.body()).isEqualTo(400);
            assertThat(json(badTop.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(badTop.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("top");
        }
        Resp unknown = send("GET", "/api/spots/ranking?type=heat&foo=1");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(json(unknown.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("foo");

        attraction("rank-one", "published", "4.6", null);
        Resp one = send("GET", "/api/spots/ranking?type=rating&top=1");
        assertThat(one.status()).as(one.body()).isEqualTo(200);
        assertThat(json(one.body()).path("top").asInt()).isEqualTo(1);
        assertThat(json(one.body()).path("items").size()).isEqualTo(1);
    }
}

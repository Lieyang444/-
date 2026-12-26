package com.myfirstproject.backend.post;

import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * spec R7（articles 读面三计数）：S7.1 三口径、S7.2 补零不缺键、S7.3 批量=单篇、
 * S7.4 空集合不发 SQL、S7.5 写回显仍九键。
 *
 * <p>口径的钉子只有两种下法：一是把每个数与一句独立 SQL 并排断言（防"实现按另一套谓词写"），
 * 二是把列表项与详情放在一起断言（防"两份聚合各写一遍、迟早互相打脸"）。本文件两种都下，
 * 判例 {@code community/FeedAggregateTest}——差别只在它钉仓储层、这里钉 HTTP 读面，
 * 因为 articles 侧聚合的落点就是 {@code PostService} 的读方法（design D5：只读面加键）。
 */
class ArticleEngagementCountsTest extends AbstractIntegrationTest {

    private static final String COLLECTION = "/api/v1/articles";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    /** 读面十二键 = 写回显九键 + 末三键（顺序即契约，spec R7）。 */
    private static final String[] READ_KEYS = {"id", "authorId", "title", "content", "coverImage",
            "tags", "status", "createdAt", "updatedAt", "commentCount", "upCount", "favoriteCount"};

    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"cnt-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private String publish(Session s) throws Exception {
        Resp r = sendBody("POST", COLLECTION,
                "{\"title\":\"t" + (++seq) + "\",\"content\":\"c\",\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private String draft(Session s) throws Exception {
        Resp r = sendBody("POST", COLLECTION, "{\"title\":\"d" + (++seq) + "\",\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private JsonNode detail(String id) throws Exception {
        Resp r = send("GET", COLLECTION + "/" + id);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return json(r.body()).path("data");
    }

    private String comment(String articleId, String userId, String parentId, boolean deleted) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content,"
                + " createdAt, updatedAt, deletedAt) VALUES (?, ?, ?, ?, 'c', ?, ?, ?)",
                id, articleId, userId, parentId,
                Instant.now(), Instant.now(), deleted ? Instant.now() : null);
        return id;
    }

    private void vote(String articleId, String userId, String value) {
        jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt) VALUES (?, ?, ?, ?)",
                userId, articleId, value, Instant.now());
    }

    private void favorite(String articleId, String userId) {
        jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt) VALUES (?, ?, ?)",
                userId, articleId, Instant.now());
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    private long sqlCount(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    /** 独立谓词：与读面三个数并排核对，谁漂了当场见红。 */
    private void assertCountsMatchIndependentSql(String articleId, JsonNode data, long expectedComments,
            long expectedUps, long expectedFavorites) {
        assertThat(data.path("commentCount").asLong()).isEqualTo(expectedComments);
        assertThat(data.path("upCount").asLong()).isEqualTo(expectedUps);
        assertThat(data.path("favoriteCount").asLong()).isEqualTo(expectedFavorites);
        assertThat(sqlCount("SELECT COUNT(*) FROM article_comments WHERE articleId = ?"
                + " AND parentCommentId IS NULL AND deletedAt IS NULL", articleId))
                .as("commentCount 与评论表谓词同源").isEqualTo(data.path("commentCount").asLong());
        assertThat(sqlCount("SELECT COUNT(*) FROM article_votes WHERE articleId = ? AND value = 'up'",
                articleId))
                .as("upCount 与投票表谓词同源").isEqualTo(data.path("upCount").asLong());
        assertThat(sqlCount("SELECT COUNT(*) FROM article_favorites WHERE articleId = ?", articleId))
                .as("favoriteCount 与收藏表谓词同源").isEqualTo(data.path("favoriteCount").asLong());
    }

    @Test
    @DisplayName("S7.1/S7.2 详情末三键：回复与软删不计、down 不计、无参与面补零不缺键")
    void detailCarriesThreeCountsWithExactCalibers() throws Exception {
        Session owner = register();
        String busy = publish(owner);
        String quiet = publish(owner);

        String u1 = register().userId();
        String u2 = register().userId();
        // 评论：两条顶层应计入(2)；一条回复、一条软删是干扰行，S7.1 明确都排除
        comment(busy, u1, null, false);
        String secondTop = comment(busy, u2, null, false);
        comment(busy, u1, secondTop, false);
        comment(busy, u2, null, true);
        // 票：3 up + 1 down → upCount 3，且契约里根本没有 downCount 键
        vote(busy, u1, "up");
        vote(busy, u2, "up");
        vote(busy, owner.userId(), "up");
        vote(busy, register().userId(), "down");
        // 收藏：4 人
        favorite(busy, u1);
        favorite(busy, u2);
        favorite(busy, owner.userId());
        favorite(busy, register().userId());

        JsonNode data = detail(busy);
        assertThat(keys(data)).containsExactly(READ_KEYS);
        assertCountsMatchIndependentSql(busy, data, 2L, 3L, 4L);
        assertThat(data.path("downCount").isMissingNode()).as("踩数不外露").isTrue();

        JsonNode bare = detail(quiet);
        assertThat(keys(bare)).containsExactly(READ_KEYS);
        assertThat(bare.path("commentCount").isNumber()).as(bare.toString()).isTrue();
        assertThat(bare.path("commentCount").asLong()).isZero();
        assertThat(bare.path("upCount").asLong()).isZero();
        assertThat(bare.path("favoriteCount").asLong()).isZero();
    }

    @Test
    @DisplayName("S7.3 批量与单篇同源：列表项的三数与逐篇详情读到的三数两两相等")
    void listItemsCarrySameCountsAsDetail() throws Exception {
        Session owner = register();
        String heavy = publish(owner);
        String light = publish(owner);
        String none = publish(owner);
        String u1 = register().userId();
        String u2 = register().userId();

        comment(heavy, u1, null, false);
        String heavyTop = comment(heavy, u2, null, false);
        comment(heavy, u1, heavyTop, false);   // 回复：S7.1 不计，两轨都必须同样不计
        vote(heavy, u1, "up");
        favorite(heavy, u1);
        comment(light, u1, null, false);

        Resp r = send("GET", COLLECTION);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode list = json(r.body()).path("data").path("list");
        assertThat(list).hasSize(3);
        for (JsonNode item : list) {
            String id = item.path("id").asString();
            assertThat(keys(item)).as(item.toString()).containsExactly(READ_KEYS);
            JsonNode one = detail(id);
            assertThat(item.path("commentCount").asLong()).as(id + " 评论数").isEqualTo(one.path("commentCount").asLong());
            assertThat(item.path("upCount").asLong()).as(id + " .upCount").isEqualTo(one.path("upCount").asLong());
            assertThat(item.path("favoriteCount").asLong()).as(id + " 收藏数").isEqualTo(one.path("favoriteCount").asLong());
        }
        assertThat(detail(heavy).path("commentCount").asLong()).isEqualTo(2L);   // 回复不计：两条顶层
        assertThat(detail(none).path("commentCount").asLong()).isZero();
    }

    @Test
    @DisplayName("S7.4 空集合不发 SQL：一页 0 篇仍是 200 空数组，不给 MySQL 递 IN ()")
    void emptyPageNeverReachesInClause() throws Exception {
        Resp r = send("GET", COLLECTION);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(data.path("list")).isEmpty();
        assertThat(data.path("total").asLong()).isZero();

        // 越界页同理：命中 0 行也不能触发空 IN ()
        Session s = register();
        publish(s);
        Resp beyond = send("GET", COLLECTION + "?page=99");
        assertThat(beyond.status()).as(beyond.body()).isEqualTo(200);
        assertThat(json(beyond.body()).path("data").path("list")).isEmpty();
    }

    @Test
    @DisplayName("S7.5 写回显保持九键：POST/PUT 的 data 里没有计数键，随后详情能读到 5")
    void writeEchoKeepsNineKeys() throws Exception {
        Session owner = register();
        Resp created = sendBody("POST", COLLECTION, "{\"title\":\"w\",\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode echo = json(created.body()).path("data");
        assertThat(keys(echo)).containsExactly("id", "authorId", "title", "content", "coverImage",
                "tags", "status", "createdAt", "updatedAt");

        String id = echo.path("id").asString();
        for (int i = 0; i < 5; i++) {
            comment(id, owner.userId(), null, false);
        }
        Resp put = sendBody("PUT", COLLECTION + "/" + id, "{\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        assertThat(keys(json(put.body()).path("data"))).containsExactly("id", "authorId", "title",
                "content", "coverImage", "tags", "status", "createdAt", "updatedAt");

        assertThat(detail(id).path("commentCount").asLong()).isEqualTo(5L);
    }

    @Test
    @DisplayName("S7 防探测：加了计数键后，draft 详情与未知 id 仍字节同形")
    void draftAndUnknownRemainIndistinguishable() throws Exception {
        Session owner = register();
        String hidden = draft(owner);
        comment(hidden, owner.userId(), null, false);
        vote(hidden, owner.userId(), "up");
        favorite(hidden, owner.userId());

        Resp ghostly = send("GET", COLLECTION + "/" + hidden);
        Resp ghost = send("GET", COLLECTION + "/" + UUID.randomUUID());
        assertThat(ghostly.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(ghostly.body()).as("计数键不得成为 draft 的侧漏面").isEqualTo(ghost.body());
        assertThat(send("GET", COLLECTION).body()).doesNotContain(hidden);
    }
}

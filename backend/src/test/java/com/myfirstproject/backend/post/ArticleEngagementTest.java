package com.myfirstproject.backend.post;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * spec R5/R6（文章投票、收藏与我的状态）：形状逐条照搬 community 判例，新意只有"文章"这一处。
 * 一条主线：<b>"一人一票 / 一人一收藏"的事实源是复合主键 (userId, articleId) 本身</b>，
 * 不是"先查后写"——改票是同一行的 value 覆盖，重复收藏长不出第二行。
 * 与 posts 侧的唯一语义差异是门：{@code ARTICLE_NOT_FOUND}（draft-aware），不是 {@code POST_NOT_FOUND}。
 */
class ArticleEngagementTest extends AbstractIntegrationTest {

    private static final String ARTICLES = "/api/v1/articles";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ae-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private String publish(Session s) throws Exception {
        Resp r = sendBody("POST", ARTICLES,
                "{\"title\":\"a" + (++seq) + "\",\"content\":\"c\",\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private String draft(Session s) throws Exception {
        Resp r = sendBody("POST", ARTICLES, "{\"title\":\"d" + (++seq) + "\",\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private static List<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    private static String fieldErrors(String body) {
        return json(body).path("fieldErrors").toString();
    }

    private String voteUrl(String articleId) {
        return ARTICLES + "/" + articleId + "/vote";
    }

    private String favUrl(String articleId) {
        return ARTICLES + "/" + articleId + "/favorite";
    }

    private String engUrl(String articleId) {
        return ARTICLES + "/" + articleId + "/engagement";
    }

    private Resp vote(Session s, String articleId, String body) throws Exception {
        return sendBody("PUT", voteUrl(articleId), body, AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp fav(Session s, String articleId) throws Exception {
        return send("POST", favUrl(articleId), AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp engagement(Session s, String articleId) throws Exception {
        return send("GET", engUrl(articleId), AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private long count(String table, String articleId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE articleId = ?",
                Long.class, articleId);
    }

    private long countDetailField(String articleId, String field) throws Exception {
        Resp r = send("GET", ARTICLES + "/" + articleId);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return json(r.body()).path("data").path(field).asLong();
    }

    // ---------------- R5 投票 ----------------

    @Test
    @DisplayName("S5.1/S5.2 首次点赞 200 {value:up}、改点踩仍是同一行且 value 被覆盖")
    void upVoteThenSwitchStaysOneRow() throws Exception {
        Session s = register();
        String articleId = publish(s);

        Resp first = vote(s, articleId, "{\"value\":\"up\"}");
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        JsonNode body = json(first.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(keys(body.path("data"))).containsExactly("value");
        assertThat(body.path("data").path("value").asString()).isEqualTo("up");
        assertThat(count("article_votes", articleId)).isEqualTo(1);
        assertThat(countDetailField(articleId, "upCount")).as("计数由明细聚合（R7）").isEqualTo(1);

        String createdAt = jdbc.queryForObject(
                "SELECT createdAt FROM article_votes WHERE articleId = ?", String.class, articleId);

        Resp down = vote(s, articleId, "{\"value\":\"down\"}");
        assertThat(down.status()).as(down.body()).isEqualTo(200);
        assertThat(json(down.body()).path("data").path("value").asString()).isEqualTo("down");
        assertThat(count("article_votes", articleId)).as("改票不是插新行").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM article_votes WHERE articleId = ?",
                String.class, articleId)).isEqualTo("down");
        assertThat(jdbc.queryForObject("SELECT createdAt FROM article_votes WHERE articleId = ?",
                String.class, articleId)).as("createdAt 语义是首次投票时间，改票不刷新").isEqualTo(createdAt);
        assertThat(countDetailField(articleId, "upCount")).as("down 不入 upCount").isZero();

        // 一人一票按 (用户,文章) 各自成立：换人不互相覆盖
        Session other = register();
        assertThat(vote(other, articleId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        assertThat(count("article_votes", articleId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_votes WHERE articleId = ?"
                + " AND value = 'up'", Integer.class, articleId)).isEqualTo(1);
    }

    @Test
    @DisplayName("S5.3 撤回幂等：投过删一次 204、再删仍 204；从没投过删也 204")
    void withdrawIsIdempotent() throws Exception {
        Session s = register();
        String articleId = publish(s);
        assertThat(vote(s, articleId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        String auth = "Bearer " + s.accessToken();

        Resp first = send("DELETE", voteUrl(articleId), AUTHORIZATION, auth);
        assertThat(first.status()).as(first.body()).isEqualTo(204);
        assertThat(first.body()).isEmpty();
        assertThat(count("article_votes", articleId)).isZero();

        Resp second = send("DELETE", voteUrl(articleId), AUTHORIZATION, auth);
        assertThat(second.status()).as("不因'本来没有票'而报错").isEqualTo(204);

        String elsewhere = publish(s);
        assertThat(send("DELETE", voteUrl(elsewhere), AUTHORIZATION, auth).status()).isEqualTo(204);
        assertThat(count("article_votes", elsewhere)).isZero();
    }

    @Test
    @DisplayName("S5.4 取值与凭据：value 缺失/非法/非串 → 400 field=value；白名单外、坏 JSON、无 Bearer")
    void validatesValueAndCredentials() throws Exception {
        Session s = register();
        String articleId = publish(s);

        for (String bad : new String[] {"{}", "{\"value\":\"maybe\"}", "{\"value\":1}", "{\"value\":null}"}) {
            Resp r = vote(s, articleId, bad);
            assertThat(r.status()).as(bad + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(fieldErrors(r.body())).contains("value");
        }
        Resp upper = vote(s, articleId, "{\"value\":\"UP\"}");
        assertThat(upper.status()).as("大小写不符也不做归一").isEqualTo(400);
        assertThat(json(upper.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(count("article_votes", articleId)).isZero();

        Resp unknown = vote(s, articleId, "{\"value\":\"up\",\"userId\":\"injected\"}");
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        Resp malformed = vote(s, articleId, "{");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
        Resp notObject = vote(s, articleId, "\"up\"");
        assertThat(notObject.status()).isEqualTo(400);
        assertThat(json(notObject.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        Resp anonPut = sendBody("PUT", voteUrl(articleId), "{\"value\":\"up\"}");
        assertThat(anonPut.status()).as(anonPut.body()).isEqualTo(401);
        assertThat(json(anonPut.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        assertThat(send("DELETE", voteUrl(articleId)).status()).isEqualTo(401);
        assertThat(count("article_votes", articleId)).isZero();
    }

    // ---------------- R6 收藏 ----------------

    @Test
    @DisplayName("S6.1 首次收藏 201 {alreadyFavorited:false}、重复 200 true，表内仍一行")
    void firstThenRepeatFavoriteIsIdempotent() throws Exception {
        Session s = register();
        String articleId = publish(s);

        Resp first = fav(s, articleId);
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        JsonNode body = json(first.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(keys(body.path("data"))).containsExactly("alreadyFavorited");
        assertThat(body.path("data").path("alreadyFavorited").asBoolean()).isFalse();

        Resp again = fav(s, articleId);
        assertThat(again.status()).as("EXISTS 预读裁决，不用 affected rows").isEqualTo(200);
        assertThat(keys(json(again.body()).path("data"))).containsExactly("alreadyFavorited");
        assertThat(json(again.body()).path("data").path("alreadyFavorited").asBoolean()).isTrue();
        assertThat(count("article_favorites", articleId)).as("重复收藏不是第二行").isEqualTo(1);
        assertThat(countDetailField(articleId, "favoriteCount")).isEqualTo(1);

        // 别人收藏同一篇也不长第二行、不改动我的行
        Session other = register();
        assertThat(fav(other, articleId).status()).isEqualTo(201);
        assertThat(count("article_favorites", articleId)).isEqualTo(2);
        assertThat(countDetailField(articleId, "favoriteCount")).isEqualTo(2);
    }

    @Test
    @DisplayName("S6.2 取消收藏幂等：删一次 204、再删仍 204，且 favoriteCount 随之回落")
    void unfavoriteIsIdempotent() throws Exception {
        Session s = register();
        String articleId = publish(s);
        assertThat(fav(s, articleId).status()).isEqualTo(201);
        String auth = "Bearer " + s.accessToken();

        Resp first = send("DELETE", favUrl(articleId), AUTHORIZATION, auth);
        assertThat(first.status()).as(first.body()).isEqualTo(204);
        assertThat(first.body()).isEmpty();
        assertThat(count("article_favorites", articleId)).isZero();
        assertThat(countDetailField(articleId, "favoriteCount")).isZero();

        assertThat(send("DELETE", favUrl(articleId), AUTHORIZATION, auth).status()).isEqualTo(204);
        String elsewhere = publish(s);
        assertThat(send("DELETE", favUrl(elsewhere), AUTHORIZATION, auth).status()).isEqualTo(204);
        assertThat(count("article_favorites", elsewhere)).isZero();
    }

    @Test
    @DisplayName("S6.3 我的状态只反映自己：恰两键，未参与为 null/false，改票与撤收藏实时反映")
    void engagementReflectsOnlyMyOwnState() throws Exception {
        Session me = register();
        Session other = register();
        String articleId = publish(other);

        JsonNode initial = json(engagement(me, articleId).body());
        assertThat(keys(initial)).containsExactly("code", "message", "data");
        assertThat(keys(initial.path("data"))).containsExactly("myVote", "favorited");
        assertThat(initial.path("data").path("myVote").isNull()).as(engagement(me, articleId).body()).isTrue();
        assertThat(initial.path("data").path("favorited").asBoolean()).isFalse();

        // 别人的参与不串到我这里（但计入公开计数）
        assertThat(vote(other, articleId, "{\"value\":\"down\"}").status()).isEqualTo(200);
        assertThat(fav(other, articleId).status()).isEqualTo(201);
        JsonNode stillMine = json(engagement(me, articleId).body()).path("data");
        assertThat(stillMine.path("myVote").isNull()).isTrue();
        assertThat(stillMine.path("favorited").asBoolean()).isFalse();
        assertThat(countDetailField(articleId, "favoriteCount")).isEqualTo(1);

        assertThat(vote(me, articleId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        assertThat(fav(me, articleId).status()).isEqualTo(201);
        JsonNode both = json(engagement(me, articleId).body()).path("data");
        assertThat(both.path("myVote").asString()).isEqualTo("up");
        assertThat(both.path("favorited").asBoolean()).isTrue();

        assertThat(vote(me, articleId, "{\"value\":\"down\"}").status()).isEqualTo(200);
        assertThat(send("DELETE", favUrl(articleId), AUTHORIZATION, "Bearer " + me.accessToken()).status())
                .isEqualTo(204);
        JsonNode switched = json(engagement(me, articleId).body()).path("data");
        assertThat(switched.path("myVote").asString()).isEqualTo("down");
        assertThat(switched.path("favorited").asBoolean()).isFalse();

        assertThat(send("DELETE", voteUrl(articleId), AUTHORIZATION, "Bearer " + me.accessToken()).status())
                .isEqualTo(204);
        assertThat(json(engagement(me, articleId).body()).path("data").path("myVote").isNull()).isTrue();
    }

    @Test
    @DisplayName("S6.4 engagement 需凭据：游客 401 AUTH_REQUIRED（该端点不属公开读）")
    void engagementRequiresBearer() throws Exception {
        Session s = register();
        String articleId = publish(s);

        Resp anon = send("GET", engUrl(articleId));
        assertThat(anon.status()).as(anon.body()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        assertThat(send("POST", favUrl(articleId)).status()).isEqualTo(401);
        assertThat(json(send("POST", favUrl(articleId)).body()).path("code").asString())
                .isEqualTo("AUTH_REQUIRED");
        assertThat(send("DELETE", favUrl(articleId)).status()).isEqualTo(401);
    }

    // ---------------- 门与幂等兜底 ----------------

    @Test
    @DisplayName("S5.4/S6.5 三面门先于一切：draft/未知/非法形状三态字节同形，且绝不借 posts 的码")
    void articleGatePrecedesAllThreeFaces() throws Exception {
        Session s = register();
        String hidden = draft(s);

        Resp onDraft = vote(s, hidden, "{\"value\":\"up\"}");
        Resp ghost = vote(s, UUID.randomUUID().toString(), "{\"value\":\"up\"}");
        Resp junk = vote(s, "not-a-uuid", "{\"value\":\"up\"}");
        assertThat(onDraft.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(junk.status()).isEqualTo(404);
        assertThat(json(onDraft.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
        assertThat(onDraft.body()).as("三态必须字节一致").isEqualTo(ghost.body());
        assertThat(onDraft.body()).isEqualTo(junk.body());
        assertThat(onDraft.body() + ghost.body() + junk.body())
                .as("posts 侧的码不得出现在 articles 参与面上").doesNotContain("POST_NOT_FOUND");

        // 门先于校验：draft 上的坏体也必须是 404，否则 draft 存在性会从 400 里漏出来
        assertThat(vote(s, hidden, "{}").status()).as("门先于 body 校验").isEqualTo(404);

        String auth = "Bearer " + s.accessToken();
        Resp voteDelete = send("DELETE", voteUrl(hidden), AUTHORIZATION, auth);
        Resp favPost = fav(s, hidden);
        Resp favDelete = send("DELETE", favUrl(hidden), AUTHORIZATION, auth);
        Resp engagementGet = engagement(s, hidden);
        Resp detail = send("GET", ARTICLES + "/" + hidden);
        for (Resp r : new Resp[] {voteDelete, favPost, favDelete, engagementGet}) {
            assertThat(r.status()).as(r.body()).isEqualTo(404);
            assertThat(r.body()).as("与公开详情 404 字节同形").isEqualTo(ghost.body());
        }
        assertThat(detail.body()).isEqualTo(ghost.body());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_votes", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_favorites", Integer.class)).isZero();
    }

    @Test
    @DisplayName("重复提交由复合 PK 兜住：同一 PUT/POST 连发两次，两表各仍一行")
    void repeatedSubmitCannotGrowSecondRow() throws Exception {
        Session s = register();
        String articleId = publish(s);

        assertThat(vote(s, articleId, "{\"value\":\"up\"}").status()).isEqualTo(200);
        assertThat(fav(s, articleId).status()).isEqualTo(201);
        String firstVoteAt = jdbc.queryForObject(
                "SELECT createdAt FROM article_votes WHERE articleId = ?", String.class, articleId);
        String firstFavAt = jdbc.queryForObject(
                "SELECT createdAt FROM article_favorites WHERE articleId = ?", String.class, articleId);
        for (int i = 0; i < 2; i++) {
            assertThat(vote(s, articleId, "{\"value\":\"up\"}").status()).isEqualTo(200);
            assertThat(fav(s, articleId).status()).as("重复收藏是 200 不是 201").isEqualTo(200);
        }
        assertThat(count("article_votes", articleId)).as("复合 PK 是幂等的事实源").isEqualTo(1);
        assertThat(count("article_favorites", articleId)).isEqualTo(1);
        // 两表都只有 createdAt 一列（V20），幂等重放既不能插第二行也不能把它刷成"刚刚参与"
        assertThat(jdbc.queryForObject("SELECT createdAt FROM article_votes WHERE articleId = ?",
                String.class, articleId)).isEqualTo(firstVoteAt);
        assertThat(jdbc.queryForObject("SELECT createdAt FROM article_favorites WHERE articleId = ?",
                String.class, articleId)).isEqualTo(firstFavAt);
        // 匿名侧同样被拒：门与凭据都在，幂等性不是"游客也能写"
        assertThat(sendBody("PUT", voteUrl(articleId), "{\"value\":\"up\"}").status()).isEqualTo(401);
    }
}

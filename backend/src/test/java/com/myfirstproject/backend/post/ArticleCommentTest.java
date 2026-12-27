package com.myfirstproject.backend.post;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * spec R2/R3/R4（文章评论面）：发布与回复、两轨匿名分页、软删。形状逐条照搬已归档的
 * community 判例（{@code community/CommentService}），新意只有"文章"这一处；两处刻意不同：
 * 列名是 {@code content}（不是 posts 侧的 {@code bodyMd}），门是 draft-aware 的
 * {@code ARTICLE_NOT_FOUND}（不是 {@code POST_NOT_FOUND}）。
 */
class ArticleCommentTest extends AbstractIntegrationTest {

    private static final String ARTICLES = "/api/v1/articles";
    private static final String COMMENTS = "/api/v1/article-comments";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private static final String[] COMMENT_KEYS = {"id", "articleId", "parentCommentId", "content",
            "authorId", "createdAt", "updatedAt"};

    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ac-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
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

    private String commentUrl(String articleId) {
        return ARTICLES + "/" + articleId + "/comments";
    }

    /** 造数直插：读面与软删用例要先有一批带指定时刻/软删位的行，走 HTTP 造不出来。 */
    private String row(String articleId, String userId, String parentId, String content, LocalDateTime at,
            boolean deleted) {
        String id = UUID.randomUUID().toString();
        Timestamp ts = Timestamp.valueOf(at);
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content,"
                + " createdAt, updatedAt, deletedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, articleId, userId, parentId, content, ts, ts,
                deleted ? Timestamp.valueOf(at.plusHours(1)) : null);
        return id;
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    private static String fieldErrors(String body) {
        return json(body).path("fieldErrors").toString();
    }

    // ---------------- R2 写面 ----------------

    @Test
    @DisplayName("S2.1/S2.2 顶层评论与回复：201 且投影恰七键，articleId 由路径裁定")
    void topLevelCommentAndReplyReturnSevenKeyProjection() throws Exception {
        Session owner = register();
        Session reader = register();
        String articleId = publish(owner);

        Resp top = sendBody("POST", commentUrl(articleId), "{\"content\":\"这段路线实测过。\"}",
                AUTHORIZATION, "Bearer " + reader.accessToken());
        assertThat(top.status()).as(top.body()).isEqualTo(201);
        JsonNode topData = json(top.body()).path("data");
        assertThat(keys(topData)).containsExactly(COMMENT_KEYS);
        assertThat(topData.path("articleId").asString()).isEqualTo(articleId);
        assertThat(topData.path("authorId").asString()).isEqualTo(reader.userId());
        assertThat(topData.path("parentCommentId").isNull()).as(top.body()).isTrue();
        assertThat(topData.path("createdAt").asString())
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        assertThat(top.body()).doesNotContain("email");   // 作者身份只出 authorId（D5）
        String topId = topData.path("id").asString();

        Resp reply = sendBody("POST", commentUrl(articleId),
                "{\"content\":\"亲测有效\",\"parentCommentId\":\"" + topId + "\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        assertThat(json(reply.body()).path("data").path("parentCommentId").asString()).isEqualTo(topId);
        assertThat(jdbc.queryForObject(
                "SELECT parentCommentId FROM article_comments WHERE id = ?", String.class,
                json(reply.body()).path("data").path("id").asString())).isEqualTo(topId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_comments WHERE id = ?"
                + " AND verified = 0", Integer.class, topId))
                .as("审核位本期无写入方，恒 0（用等值计数钉，避免 tinyint(1) 直读成 Boolean）").isEqualTo(1);
    }

    @Test
    @DisplayName("S2.4/S2.6 写面契约：坏 content、白名单外字段、坏 JSON、无凭据各有其码")
    void writeRejectsBadBodiesAndRequiresJwt() throws Exception {
        Session s = register();
        String articleId = publish(s);
        String auth = "Bearer " + s.accessToken();

        Resp missing = sendBody("POST", commentUrl(articleId), "{}", AUTHORIZATION, auth);
        assertThat(missing.status()).as(missing.body()).isEqualTo(400);
        assertThat(json(missing.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldErrors(missing.body())).contains("content");

        assertThat(sendBody("POST", commentUrl(articleId), "{\"content\":\"   \"}", AUTHORIZATION, auth)
                .status()).isEqualTo(400);
        assertThat(sendBody("POST", commentUrl(articleId), "{\"content\":123}", AUTHORIZATION, auth)
                .status()).isEqualTo(400);
        assertThat(sendBody("POST", commentUrl(articleId), "{\"content\":\"" + "字".repeat(2001) + "\"}",
                AUTHORIZATION, auth).status()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_comments WHERE articleId = ?",
                Integer.class, articleId)).isZero();   // 五种非法都不入库

        Resp unknown = sendBody("POST", commentUrl(articleId),
                "{\"content\":\"ok\",\"authorId\":\"injected\"}", AUTHORIZATION, auth);
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        Resp malformed = sendBody("POST", commentUrl(articleId), "{", AUTHORIZATION, auth);
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        Resp anon = sendBody("POST", commentUrl(articleId), "{\"content\":\"x\"}");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }

    @Test
    @DisplayName("S2.5 文章门先于一切：draft / 未知 id / 非法形状三态字节同形，且绝不借 posts 的码")
    void articleGatePrecedesEverything() throws Exception {
        Session s = register();
        String hidden = draft(s);

        Resp d = sendBody("POST", commentUrl(hidden), "{\"content\":\"x\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        Resp ghost = sendBody("POST", commentUrl(UUID.randomUUID().toString()), "{\"content\":\"x\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        Resp junk = sendBody("POST", commentUrl("not-a-uuid"), "{\"content\":\"x\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());

        assertThat(d.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(junk.status()).isEqualTo(404);
        assertThat(json(d.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
        assertThat(d.body()).as("三态必须字节一致").isEqualTo(ghost.body());
        assertThat(d.body()).isEqualTo(junk.body());
        assertThat(d.body() + ghost.body() + junk.body())
                .as("posts 侧的码不得出现在 articles 读面上").doesNotContain("POST_NOT_FOUND");
        // content 非法也不能盖过门：门先于校验，否则 draft 存在性会从 400 里漏出来
        Resp badBodyOnDraft = sendBody("POST", commentUrl(hidden), "{}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(badBodyOnDraft.status()).as(badBodyOnDraft.body()).isEqualTo(404);
    }

    @Test
    @DisplayName("S2.3 回复目标三种非法都是字段级 400：不用 404 说出\"它存在但不属于本文\"")
    void illegalReplyTargetIsFieldLevelBadRequest() throws Exception {
        Session author = register();
        Session other = register();
        String articleId = publish(author);
        String elsewhere = publish(other);
        String foreign = row(elsewhere, other.userId(), null, "别篇文章的评论", LocalDateTime.now(), false);
        String softDeleted = row(articleId, author.userId(), null, "已软删", LocalDateTime.now(), true);
        String auth = "Bearer " + author.accessToken();

        for (String bad : new String[] {UUID.randomUUID().toString(), softDeleted, foreign}) {
            Resp r = sendBody("POST", commentUrl(articleId),
                    "{\"content\":\"回复\",\"parentCommentId\":\"" + bad + "\"}", AUTHORIZATION, auth);
            assertThat(r.status()).as(bad + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(fieldErrors(r.body())).contains("parentCommentId");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_comments WHERE articleId = ?",
                Integer.class, articleId)).isEqualTo(1);   // 只有那条软删的父体，三条非法回复都没入库
    }

    // ---------------- R3 读面 ----------------

    @Test
    @DisplayName("S3.1/S3.3/S3.5 顶层列表：匿名 200、容器四键项七键、ASC 稳定、回复与软删不入")
    void topLevelListIsAnonAndExcludesRepliesAndSoftDeleted() throws Exception {
        Session owner = register();
        String articleId = publish(owner);
        LocalDateTime t0 = LocalDateTime.of(2026, 3, 1, 8, 0);
        String first = row(articleId, owner.userId(), null, "第一", t0, false);
        row(articleId, owner.userId(), null, "已删", t0.plusMinutes(1), true);
        row(articleId, owner.userId(), first, "回复不入顶层", t0.plusMinutes(2), false);
        row(articleId, owner.userId(), null, "第二", t0.plusMinutes(3), false);

        Resp r = send("GET", commentUrl(articleId));   // 匿名：无 Authorization、无 x-bff-client
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        JsonNode data = body.path("data");
        assertThat(keys(data)).containsExactly("list", "total", "page", "size");
        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("page").asInt()).isEqualTo(1);
        assertThat(data.path("size").asInt()).isEqualTo(20);
        assertThat(data.path("list")).hasSize(2);
        assertThat(data.path("list").get(0).path("content").asString()).isEqualTo("第一");
        assertThat(data.path("list").get(1).path("content").asString()).isEqualTo("第二");
        assertThat(keys(data.path("list").get(0))).containsExactly(COMMENT_KEYS);
        assertThat(data.toString()).doesNotContain("已删").doesNotContain("回复不入顶层");
    }

    @Test
    @DisplayName("S3.5 分页参数走 common/Paging：越界页空数组、size 超 50 钳制、非法值 400 带参数名")
    void listPagingDefaultsClampsAndRejectsJunk() throws Exception {
        Session owner = register();
        String articleId = publish(owner);
        LocalDateTime t0 = LocalDateTime.of(2026, 4, 1, 9, 0);
        for (int i = 0; i < 3; i++) {
            row(articleId, owner.userId(), null, "c" + i, t0.plusMinutes(i), false);
        }

        Resp second = send("GET", commentUrl(articleId) + "?page=2&size=2");
        assertThat(second.status()).as(second.body()).isEqualTo(200);
        JsonNode data = json(second.body()).path("data");
        assertThat(data.path("total").asLong()).isEqualTo(3);
        assertThat(data.path("list")).hasSize(1);
        assertThat(data.path("page").asInt()).isEqualTo(2);

        Resp clamped = send("GET", commentUrl(articleId) + "?size=999");
        assertThat(json(clamped.body()).path("data").path("size").asInt()).isEqualTo(50);

        Resp junkPage = send("GET", commentUrl(articleId) + "?page=abc");
        assertThat(junkPage.status()).as(junkPage.body()).isEqualTo(400);
        assertThat(json(junkPage.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldErrors(junkPage.body())).contains("page");

        Resp zeroSize = send("GET", commentUrl(articleId) + "?size=0");
        assertThat(zeroSize.status()).isEqualTo(400);
        assertThat(fieldErrors(zeroSize.body())).contains("size");

        // 门也在读面上：draft 文章的评论列表与未知 id 同形 404
        Resp draftList = send("GET", commentUrl(draft(owner)));
        Resp ghostList = send("GET", commentUrl(UUID.randomUUID().toString()));
        assertThat(draftList.status()).isEqualTo(404);
        assertThat(draftList.body()).isEqualTo(ghostList.body());
        assertThat(json(draftList.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
    }

    @Test
    @DisplayName("S3.4 父体软删不销毁回复：回复面仍 200 读出全部未删回复")
    void repliesStayReadableWhenParentSoftDeleted() throws Exception {
        Session owner = register();
        String articleId = publish(owner);
        LocalDateTime t0 = LocalDateTime.of(2026, 5, 1, 10, 0);
        String parent = row(articleId, owner.userId(), null, "父体", t0, true);   // 父体已软删
        row(articleId, owner.userId(), parent, "回复一", t0.plusMinutes(1), false);
        row(articleId, owner.userId(), parent, "回复二", t0.plusMinutes(2), false);
        row(articleId, owner.userId(), parent, "回复也删了", t0.plusMinutes(3), true);

        Resp r = send("GET", COMMENTS + "/" + parent + "/replies");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(keys(data)).containsExactly("list", "total", "page", "size");
        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("list")).hasSize(2);
        assertThat(keys(data.path("list").get(0))).containsExactly(COMMENT_KEYS);
        assertThat(data.path("list").get(0).path("content").asString()).isEqualTo("回复一");
        assertThat(data.path("list").get(1).path("content").asString()).isEqualTo("回复二");
    }

    @Test
    @DisplayName("S3.4 回复面父评论不存在/非法形状 → 404 COMMENT_NOT_FOUND（与软删同码同形）")
    void repliesRejectMissingParent() throws Exception {
        Resp ghost = send("GET", COMMENTS + "/" + UUID.randomUUID() + "/replies");
        Resp malformed = send("GET", COMMENTS + "/not-a-uuid/replies");
        assertThat(ghost.status()).as(ghost.body()).isEqualTo(404);
        assertThat(malformed.status()).as(malformed.body()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("COMMENT_NOT_FOUND");
        assertThat(malformed.body()).isEqualTo(ghost.body());
    }

    // ---------------- R4 软删 ----------------

    @Test
    @DisplayName("S4.1 作者软删：204 空体、行仍在且 deletedAt 非空、读面与计数同时消失")
    void authorSoftDeleteKeepsRowAndHidesItFromReads() throws Exception {
        Session owner = register();
        String articleId = publish(owner);
        Resp created = sendBody("POST", commentUrl(articleId), "{\"content\":\"要删的\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created.body()).path("data").path("id").asString();
        assertThat(send("GET", ARTICLES + "/" + articleId).status()).isEqualTo(200);
        assertThat(json(send("GET", ARTICLES + "/" + articleId).body()).path("data")
                .path("commentCount").asLong()).isEqualTo(1);

        Resp del = send("DELETE", COMMENTS + "/" + id, AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(del.status()).as(del.body()).isEqualTo(204);
        assertThat(del.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_comments WHERE id = ?",
                Integer.class, id)).as("软删不是物理删").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT deletedAt FROM article_comments WHERE id = ?",
                Timestamp.class, id)).isNotNull();
        assertThat(json(send("GET", ARTICLES + "/" + articleId).body()).path("data")
                .path("commentCount").asLong()).isZero();
        assertThat(json(send("GET", commentUrl(articleId)).body()).path("data").path("list")).isEmpty();
    }

    @Test
    @DisplayName("S4.2/S4.3 非作者 403 且不改 deletedAt；不存在/非法形状/已软删三态字节同形")
    void deleteGuardsOwnershipAndThreeMissingStatesAreIdentical() throws Exception {
        Session author = register();
        Session stranger = register();
        String articleId = publish(author);
        Resp created = sendBody("POST", commentUrl(articleId), "{\"content\":\"作者的话\"}",
                AUTHORIZATION, "Bearer " + author.accessToken());
        String id = json(created.body()).path("data").path("id").asString();

        Resp denied = send("DELETE", COMMENTS + "/" + id, AUTHORIZATION, "Bearer " + stranger.accessToken());
        assertThat(denied.status()).as(denied.body()).isEqualTo(403);
        assertThat(json(denied.body()).path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT deletedAt FROM article_comments WHERE id = ?",
                Timestamp.class, id)).isNull();

        assertThat(send("DELETE", COMMENTS + "/" + id, AUTHORIZATION, "Bearer " + author.accessToken())
                .status()).isEqualTo(204);   // 现在它处于"已软删"态

        Resp again = send("DELETE", COMMENTS + "/" + id, AUTHORIZATION, "Bearer " + author.accessToken());
        Resp ghost = send("DELETE", COMMENTS + "/" + UUID.randomUUID(), AUTHORIZATION,
                "Bearer " + author.accessToken());
        Resp junk = send("DELETE", COMMENTS + "/not-a-uuid", AUTHORIZATION, "Bearer " + author.accessToken());
        assertThat(again.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(junk.status()).isEqualTo(404);
        assertThat(json(again.body()).path("code").asString()).isEqualTo("COMMENT_NOT_FOUND");
        assertThat(again.body()).as("重复删不报 410/500，也不说出它曾存在").isEqualTo(ghost.body());
        assertThat(again.body()).isEqualTo(junk.body());

        Resp anon = send("DELETE", COMMENTS + "/" + id);
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

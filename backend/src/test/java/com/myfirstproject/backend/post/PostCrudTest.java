package com.myfirstproject.backend.post;

import java.util.ArrayList;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * spec 后端 CRUD（articles 模块）：R1 实体字段与默认态、R2 DTO 分离（响应只出
 * {code,message,data} 封套，键集恰好）、R3 读公开 / 写需 JWT（Bearer 提取沿用 JwtAuthFilter）。
 * 表/路由用 articles 而非 posts：V5 的 posts 表与 GET /api/v1/posts/{id} 已被 home 社区帖占用，
 * 且其 status ENUM('open','resolved','offline') 与 draft|published 语义不可调和。
 */
class PostCrudTest extends AbstractIntegrationTest {

    private static final String COLLECTION = "/api/v1/articles";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private record Session(String userId, String accessToken) {}

    private Session register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    /** 创建默认态（不给 status → draft，公开读不可见）。 */
    private String createDraft(Session s, String title) throws Exception {
        Resp r = sendBody("POST", COLLECTION,
                "{\"title\":\"" + title + "\",\"content\":\"body of " + title + "\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private String publish(Session s, String title) throws Exception {
        Resp r = sendBody("POST", COLLECTION,
                "{\"title\":\"" + title + "\",\"content\":\"body\",\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    @Test
    @DisplayName("R3 匿名 GET 列表：仅 published 可见，封套 {code,message,data}，分页 {list,total,page,size}")
    void anonymousListShowsOnlyPublished() throws Exception {
        Session s = register("crud-list@x.com");
        String pubId = publish(s, "visible");
        String draftId = createDraft(s, "hidden-draft");

        Resp r = send("GET", COLLECTION);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        JsonNode data = body.path("data");
        assertThat(keys(data)).containsExactly("list", "total", "page", "size");
        assertThat(data.path("page").asInt()).isEqualTo(1);
        assertThat(data.path("size").asInt()).isEqualTo(20);
        assertThat(data.path("total").asLong()).isEqualTo(1);
        assertThat(data.path("list").get(0).path("id").asString()).isEqualTo(pubId);
        assertThat(data.path("list").get(0).toString()).doesNotContain(draftId);
    }

    @Test
    @DisplayName("R2 匿名 GET 详情：published 出读面十二键恰好，tags JSON 往返，时间 ISO8601 毫秒 UTC")
    void anonymousDetailReturnsPublishedPost() throws Exception {
        Session s = register("crud-detail@x.com");
        Resp created = sendBody("POST", COLLECTION,
                "{\"title\":\"Detail\",\"content\":\"# md **正文**\",\"coverImage\":\"https://cdn/x.png\",\"tags\":[\"travel\",\"food\"],\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created.body()).path("data").path("id").asString();

        Resp r = send("GET", COLLECTION + "/" + id);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(keys(data)).containsExactly("id", "authorId", "title", "content", "coverImage",
                "tags", "status", "createdAt", "updatedAt", "commentCount", "upCount", "favoriteCount");
        assertThat(data.path("id").asString()).isEqualTo(id);
        assertThat(data.path("authorId").asString()).isEqualTo(s.userId());
        assertThat(data.path("content").asString()).isEqualTo("# md **正文**");
        assertThat(data.path("coverImage").asString()).isEqualTo("https://cdn/x.png");
        assertThat(data.path("tags").isArray()).isTrue();
        assertThat(data.path("tags").get(0).asString()).isEqualTo("travel");
        assertThat(data.path("tags").get(1).asString()).isEqualTo("food");
        assertThat(data.path("status").asString()).isEqualTo("published");
        assertThat(data.path("createdAt").asString())
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
    }

    @Test
    @DisplayName("S 防探测：draft 详情与不存在 id 响应字节同形（404 ARTICLE_NOT_FOUND）")
    void draftAndUnknownIdAreIndistinguishable() throws Exception {
        Session s = register("crud-404@x.com");
        String draftId = createDraft(s, "draft");

        Resp draft = send("GET", COLLECTION + "/" + draftId);
        Resp ghost = send("GET", COLLECTION + "/" + UUID.randomUUID());
        assertThat(draft.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(json(draft.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
        assertThat(draft.body()).isEqualTo(ghost.body()); // 同码同文案，探测面归零
    }

    @Test
    @DisplayName("R3 写操作需 JWT：匿名与坏 token 的 POST/PUT/DELETE 一律 401 AUTH_REQUIRED")
    void writesRequireJwt() throws Exception {
        Resp post = sendBody("POST", COLLECTION, "{\"title\":\"t\",\"content\":\"c\"}");
        assertThat(post.status()).isEqualTo(401);
        assertThat(json(post.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");

        Resp put = sendBody("PUT", COLLECTION + "/" + UUID.randomUUID(), "{\"title\":\"t\",\"content\":\"c\"}");
        assertThat(put.status()).isEqualTo(401);

        Resp del = send("DELETE", COLLECTION + "/" + UUID.randomUUID());
        assertThat(del.status()).isEqualTo(401);
        assertThat(json(del.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");

        // 坏 token 视同匿名（JwtAuthFilter 语义）→ 同一入口点封套，不透露"token 坏了"
        Resp garbage = sendBody("POST", COLLECTION, "{\"title\":\"t\",\"content\":\"c\"}",
                AUTHORIZATION, "Bearer not.a.jwt");
        assertThat(garbage.status()).isEqualTo(401);
        assertThat(json(garbage.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }

    @Test
    @DisplayName("R1 创建：默认 draft、authorId=JWT sub、公开读不可见、data 键集恰好")
    void createDefaultsToDraftAndBindsAuthor() throws Exception {
        Session s = register("crud-create@x.com");
        Resp r = sendBody("POST", COLLECTION, "{\"title\":\"First\",\"content\":\"hello md\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        JsonNode data = body.path("data");
        assertThat(data.path("status").asString()).isEqualTo("draft");
        assertThat(data.path("authorId").asString()).isEqualTo(s.userId());
        assertThat(data.path("id").asString()).matches("[0-9a-f-]{36}");

        String id = data.path("id").asString();
        assertThat(send("GET", COLLECTION + "/" + id).status()).isEqualTo(404); // draft 不公开
        assertThat(jdbc.queryForObject("SELECT authorId FROM articles WHERE id = ?", String.class, id))
                .isEqualTo(s.userId());
    }

    @Test
    @DisplayName("R2 入口契约：缺字段 VALIDATION_FAILED+fieldErrors、越权字段 UNKNOWN_FIELD、坏 JSON MALFORMED_REQUEST")
    void createRejectsBadBodies() throws Exception {
        Session s = register("crud-bad@x.com");
        String auth = "Bearer " + s.accessToken();

        Resp missing = sendBody("POST", COLLECTION, "{\"title\":\"   \"}", AUTHORIZATION, auth);
        assertThat(missing.status()).as(missing.body()).isEqualTo(400);
        JsonNode m = json(missing.body());
        assertThat(m.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(m.path("fieldErrors").get(0).path("field").asString()).isEqualTo("title");

        Resp unknown = sendBody("POST", COLLECTION,
                "{\"title\":\"t\",\"content\":\"c\",\"authorId\":\"injected\"}", AUTHORIZATION, auth);
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        Resp malformed = sendBody("POST", COLLECTION, "{", AUTHORIZATION, auth);
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        Resp badStatus = sendBody("POST", COLLECTION,
                "{\"title\":\"t\",\"content\":\"c\",\"status\":\"archived\"}", AUTHORIZATION, auth);
        assertThat(badStatus.status()).as(badStatus.body()).isEqualTo(400);
        assertThat(json(badStatus.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        Resp badTags = sendBody("POST", COLLECTION,
                "{\"title\":\"t\",\"content\":\"c\",\"tags\":[1,2]}", AUTHORIZATION, auth);
        assertThat(badTags.status()).as(badTags.body()).isEqualTo(400);
        assertThat(json(badTags.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        Resp longTitle = sendBody("POST", COLLECTION,
                "{\"title\":\"" + "t".repeat(201) + "\",\"content\":\"c\"}", AUTHORIZATION, auth);
        assertThat(longTitle.status()).as(longTitle.body()).isEqualTo(400);
    }

    @Test
    @DisplayName("R3 更新：owner PUT 部分字段并迁 published 即刻公开；空对象 400；更新不存在 404")
    void ownerUpdatesAndPublishes() throws Exception {
        Session owner = register("crud-owner@x.com");
        String id = createDraft(owner, "old title");

        Resp empty = sendBody("PUT", COLLECTION + "/" + id, "{}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(empty.status()).as(empty.body()).isEqualTo(400);
        assertThat(json(empty.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        Resp put = sendBody("PUT", COLLECTION + "/" + id, "{\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        assertThat(json(put.body()).path("data").path("status").asString()).isEqualTo("published");

        Resp detail = send("GET", COLLECTION + "/" + id);
        assertThat(detail.status()).isEqualTo(200); // 发布后公开读可见
        assertThat(json(detail.body()).path("data").path("title").asString()).isEqualTo("old title");

        Resp ghost = sendBody("PUT", COLLECTION + "/" + UUID.randomUUID(), "{\"title\":\"t\"}",
                AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("ARTICLE_NOT_FOUND");
    }

    @Test
    @DisplayName("R3 归属门：非 owner PUT/DELETE 一律 403 FORBIDDEN；owner DELETE 204 后详情 404")
    void nonOwnerCannotModifyAndOwnerCanDelete() throws Exception {
        Session owner = register("crud-del-owner@x.com");
        Session stranger = register("crud-del-other@x.com");
        String id = createDraft(owner, "keep");

        Resp put = sendBody("PUT", COLLECTION + "/" + id, "{\"title\":\"hijack\"}",
                AUTHORIZATION, "Bearer " + stranger.accessToken());
        assertThat(put.status()).as(put.body()).isEqualTo(403);
        assertThat(json(put.body()).path("code").asString()).isEqualTo("FORBIDDEN");

        Resp del = send("DELETE", COLLECTION + "/" + id, AUTHORIZATION, "Bearer " + stranger.accessToken());
        assertThat(del.status()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM articles WHERE id = ?", Integer.class, id))
                .isEqualTo(1);

        Resp ok = send("DELETE", COLLECTION + "/" + id, AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(ok.status()).isEqualTo(204);
        assertThat(ok.body()).isEmpty();
        assertThat(send("GET", COLLECTION + "/" + id).status()).isEqualTo(404);
    }

    @Test
    @DisplayName("S1.7 删除连带清理：owner DELETE 有明细的文章 → 204 且四表明细归零")
    void deletingArticleClearsItsEngagementRows() throws Exception {
        Session owner = register("crud-cascade-owner@x.com");
        Session reader = register("crud-cascade-reader@x.com");
        String id = publish(owner, "has-engagement");

        // raw jdbc 造明细：本 change 前四张表的写入方还不存在，只能直插（V20 列形见迁移注释）
        String topId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, NULL, ?, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3))",
                topId, id, reader.userId(), "顶层评论");
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3))",
                UUID.randomUUID().toString(), id, owner.userId(), topId, "回复");
        jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt) VALUES (?, ?, 'up', CURRENT_TIMESTAMP(3))",
                reader.userId(), id);
        jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt) VALUES (?, ?, CURRENT_TIMESTAMP(3))",
                reader.userId(), id);
        assertThat(count("article_comments", id)).isEqualTo(2);
        assertThat(count("article_votes", id)).isEqualTo(1);
        assertThat(count("article_favorites", id)).isEqualTo(1);

        Resp del = send("DELETE", COLLECTION + "/" + id, AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(del.status()).as(del.body()).isEqualTo(204);

        // 事实源：文章走了，明细一家不留（FK 全 RESTRICT，只能靠应用层同事务清理）
        assertThat(count("articles", id)).isZero();
        assertThat(count("article_comments", id)).isZero();
        assertThat(count("article_votes", id)).isZero();
        assertThat(count("article_favorites", id)).isZero();
        assertThat(send("GET", COLLECTION + "/" + id).status()).isEqualTo(404);
        assertThat(send("GET", COLLECTION).body()).doesNotContain(id);
    }

    private int count(String table, String articleId) {
        String col = "articles".equals(table) ? "id" : "articleId";
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + col + " = ?",
                Integer.class, articleId);
    }

    @Test
    @DisplayName("列表分页：page/size 生效、size 上限 50（钳制非报错）、非法参数 400 VALIDATION_FAILED")
    void paginationDefaultsClampsAndRejectsJunk() throws Exception {
        Session s = register("crud-page@x.com");
        for (int i = 0; i < 3; i++) {
            publish(s, "p" + i);
        }

        Resp one = send("GET", COLLECTION + "?page=2&size=2");
        assertThat(one.status()).as(one.body()).isEqualTo(200);
        JsonNode data = json(one.body()).path("data");
        assertThat(data.path("total").asLong()).isEqualTo(3);
        assertThat(data.path("list")).hasSize(1);
        assertThat(data.path("page").asInt()).isEqualTo(2);

        Resp clamped = send("GET", COLLECTION + "?size=999");
        assertThat(json(clamped.body()).path("data").path("size").asInt()).isEqualTo(50);

        Resp zero = send("GET", COLLECTION + "?size=0");
        assertThat(zero.status()).isEqualTo(400);
        assertThat(json(zero.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        Resp junk = send("GET", COLLECTION + "?page=abc");
        assertThat(junk.status()).isEqualTo(400);
        assertThat(json(junk.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("M-7 coverImage scheme 白名单：javascript:/data:/http ⇒ 400 field=coverImage；https 与缺省回归")
    void coverImageMustBeHttps() throws Exception {
        Session s = register("crud-cover@x.com");
        for (String bad : new String[]{"javascript:alert(1)", "data:image/png;base64,AAAA", "http://cdn.test/a.png"}) {
            Resp r = sendBody("POST", COLLECTION,
                    "{\"title\":\"Cover\",\"content\":\"body\",\"coverImage\":\"" + bad + "\"}",
                    AUTHORIZATION, "Bearer " + s.accessToken());
            assertThat(r.status()).as(bad + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("coverImage");
        }

        String id = createDraft(s, "CoverOK");
        Resp upd = sendBody("PUT", COLLECTION + "/" + id,
                "{\"coverImage\":\"javascript:alert(2)\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(upd.status()).as(upd.body()).isEqualTo(400);
        assertThat(json(upd.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("coverImage");

        Resp ok = sendBody("POST", COLLECTION,
                "{\"title\":\"Cover\",\"content\":\"body\",\"coverImage\":\"https://cdn.test/a.png\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(ok.status()).as(ok.body()).isEqualTo(201);
    }

    @Test
    @DisplayName("L-3 标题按码点计数（utf8mb4 VARCHAR(200)）：200 个 emoji 放行，201 个 ⇒ 400 field=title")
    void titleLengthIsCountedInCodePoints() throws Exception {
        Session s = register("crud-codepoints@x.com");

        Resp ok = sendBody("POST", COLLECTION,
                "{\"title\":\"" + "😀".repeat(200) + "\",\"content\":\"body\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(ok.status()).as(ok.body()).isEqualTo(201);

        Resp tooLong = sendBody("POST", COLLECTION,
                "{\"title\":\"" + "😀".repeat(201) + "\",\"content\":\"body\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(tooLong.status()).as(tooLong.body()).isEqualTo(400);
        assertThat(json(tooLong.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(tooLong.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("title");
    }
}

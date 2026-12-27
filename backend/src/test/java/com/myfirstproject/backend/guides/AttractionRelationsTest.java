package com.myfirstproject.backend.guides;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-attraction-relations：R10 景点↔帖子关联 admin 整组替换（S10.1–S10.5）。
 * R9 图集（AttractionImagesTest）同构：operator 门经 AdminGateInterceptor；判定顺序
 * 413→MALFORMED→UNKNOWN_FIELD→404 存在性先行→VALIDATION_FAILED 一次报全（S10.3=D2）。
 * 差异钉：复合 PK 无代理 id——连发同一 body 的响应<b>字节一致</b>（强于 R9 集合收敛，S10.2）；
 * offline 帖允许挂链（D2 裁决：写面只查存在性，可见性归读面单源谓词）。
 * 读面投影（S2.9 relatedPosts / home R5 attractions）见本类第 3 节用例（tasks 3.x 追加）。
 */
class AttractionRelationsTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rel-op-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    private Resp put(String path, String body) throws Exception {
        return sendBody("PUT", path, body, "authorization", "Bearer " + access);
    }

    private Resp get(String path) throws Exception {
        return send("GET", path, "authorization", "Bearer " + access);
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private Resp patch(String path, String body) throws Exception {
        return sendBody("PATCH", path, body, "authorization", "Bearer " + access);
    }

    /** 合法 draft 景点 → attrId（R10 写面对象：存在即可挂，S10.4 不查 status）。 */
    private String mkAttraction(String slug) throws Exception {
        Resp a = post(ADMIN + "/attractions", "{\"slug\":\"" + slug + "\",\"nameEn\":\"Rel Attr\","
                + "\"cityCode\":\"CN-BJ\"}");
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        return json(a.body()).path("id").asText();
    }

    /** SQL 直插帖（CommentRateLimitTest 同法最小列形）→ postId。 */
    private String mkPost(String title, String status) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, ?, 'b', ?, 0, ?, ?, ?)",
                id, title, status, now, now, now);
        return id;
    }

    private static String links(String... postIds) {
        List<String> rows = new ArrayList<>();
        for (String id : postIds) {
            rows.add("{\"postId\":\"" + id + "\"}");
        }
        return "{\"items\":[" + String.join(",", rows) + "]}";
    }

    private static List<String> codes(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path("code").asText()));
        return out;
    }

    private List<String> dbTuples(String attrId) {
        return jdbc.queryForList("SELECT CONCAT(attractionId,'|',postId,'|',sortOrder) t"
                + " FROM attraction_posts WHERE attractionId = ? ORDER BY sortOrder", String.class, attrId);
    }

    // ===== S10.1/S10.5 operator 门（同 R9 判例：先钉本路由确实挂闸；限流吃既有 admin 桶零新桶） =====

    @Test
    @DisplayName("S10.3 前置：posts 路由挂 operator 门——无 token 401、非 operator 403")
    void gateOnPostsRoutes() throws Exception {
        Resp noTok = send("GET", ADMIN + "/attractions/any/posts");
        assertThat(noTok.status()).isEqualTo(401);
        assertThat(json(noTok.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rel-civ-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        String civ = json(r.body()).path("accessToken").asText();
        Resp forb = sendBody("PUT", ADMIN + "/attractions/any/posts", "{\"items\":[]}",
                "authorization", "Bearer " + civ);
        assertThat(forb.status()).isEqualTo(403);
    }

    // ===== S10.1 GET 回显 =====

    @Test
    @DisplayName("S10.1 GET 回显 {postId,title,sortOrder} 升序、无挂链 []、与 PUT 响应字节同源")
    void getEcho() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("rel-echo-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/posts";

        JsonNode bare = json(get(url).body());
        assertThat(bare.path("items")).as("无挂链恒 []").isEmpty();

        String p2 = mkPost("Second link", "open");
        String p1 = mkPost("First link", "resolved");
        Resp first = put(url, links(p2, p1)); // 数组序即展示序：p2 在前
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        JsonNode items = json(first.body()).path("items");
        assertThat(items).hasSize(2);
        assertThat(new ArrayList<>(items.get(0).propertyNames()))
                .as("admin 面键恰 {postId,title,sortOrder}（S10.1）").containsExactly("postId", "title", "sortOrder");
        assertThat(items.get(0).path("postId").asText()).isEqualTo(p2);
        assertThat(items.get(0).path("title").asText()).as("title 供运营核对").isEqualTo("Second link");
        assertThat(items.get(0).path("sortOrder").asInt()).isZero();
        assertThat(items.get(1).path("postId").asText()).isEqualTo(p1);
        assertThat(items.get(1).path("sortOrder").asInt()).isEqualTo(1);

        assertThat(get(url).body()).as("GET 与 PUT 回显同一查询——字节同源").isEqualTo(first.body());
    }

    // ===== S10.2 整组替换语义 =====

    @Test
    @DisplayName("S10.2 PUT 整组替换：重排 0..n-1、替换非追加、空数组清空、连发字节一致+行级稳定")
    void replaceSemantics() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("rel-rep-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/posts";
        String a = mkPost("Alpha", "open");
        String b = mkPost("Beta", "open");
        String c = mkPost("Gamma", "resolved");

        Resp first = put(url, links(a, b));
        assertThat(json(first.body()).path("items").get(1).path("postId").asText()).isEqualTo(b);

        put(url, links(c)); // 替换非追加
        JsonNode after = json(get(url).body()).path("items");
        assertThat(after).as("旧组不在").hasSize(1);
        assertThat(after.get(0).path("postId").asText()).isEqualTo(c);
        assertThat(after.get(0).path("sortOrder").asInt()).as("服务端重排归零").isZero();

        Resp empty = put(url, "{\"items\":[]}");
        assertThat(json(empty.body()).path("items")).isEmpty();
        assertThat(dbTuples(attrId)).isEmpty();

        Resp one = put(url, links(a, b, c));
        assertThat(dbTuples(attrId)).containsExactly(attrId + "|" + a + "|0", attrId + "|" + b + "|1",
                attrId + "|" + c + "|2");
        Resp two = put(url, links(a, b, c));
        assertThat(two.body()).as("复合 PK 无代理 id：连发同一 body 响应字节一致（S10.2）")
                .isEqualTo(one.body());
        assertThat(dbTuples(attrId)).as("表内行级一致：无重复无漂移").containsExactly(
                attrId + "|" + a + "|0", attrId + "|" + b + "|1", attrId + "|" + c + "|2");
    }

    // ===== S10.3 判定顺序 =====

    @Test
    @DisplayName("S10.3 判定顺序：413→MALFORMED→UNKNOWN_FIELD→404（存在性先于业务校验）")
    void verdictOrder() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("rel-ord-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/posts";

        Resp big = put(url, "{\"items\":[{\"postId\":\"" + "a".repeat(70000) + "\"}]}");
        assertThat(big.status()).as("64KB 闸先于一切解析").isEqualTo(413);

        Resp malformed = put(url, "{oops");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");

        Resp unknown = put(url, "{\"items\":[],\"foo\":1}");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp unknownOnMissing = put(ADMIN + "/attractions/no-such-attr/posts", "{\"items\":[],\"foo\":1}");
        assertThat(unknownOnMissing.status()).as("控制器分诊（UNKNOWN_FIELD）恒先于查库").isEqualTo(400);
        assertThat(json(unknownOnMissing.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp missing = put(ADMIN + "/attractions/no-such-attr/posts", "{\"items\":[]}");
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(missing.body()).path("code").asText()).as("S5.8 统一码").isEqualTo("NOT_FOUND");

        Resp badItemsOnMissing = put(ADMIN + "/attractions/no-such-attr/posts", links("not-a-uuid"));
        assertThat(badItemsOnMissing.status()).as("存在性先于条目校验：坏 items 也 404 赢").isEqualTo(404);
    }

    // ===== S10.4 条目校验矩阵 =====

    @Test
    @DisplayName("S10.4 条目矩阵：TOO_MANY_POSTS/POST_UNKNOWN/DUPLICATE_POST_ID/非对象/未知条内键，一次报全")
    void entryValidationMatrix() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("rel-val-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/posts";
        String live = mkPost("Live post", "open");

        StringBuilder eleven = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 11; i++) {
            eleven.append(i > 0 ? "," : "").append("{\"postId\":\"").append(live).append(i).append("\"}");
        }
        eleven.append("]}");
        Resp tooMany = put(url, eleven.toString());
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(codes(json(tooMany.body()))).contains("TOO_MANY_POSTS");

        Resp ghost = put(url, links(UUID.randomUUID().toString()));
        assertThat(ghost.status()).isEqualTo(400);
        assertThat(codes(json(ghost.body()))).as("查无即未知，不新开码").contains("POST_UNKNOWN");

        Resp shape = put(url, links("not-a-uuid"));
        assertThat(shape.status()).isEqualTo(400);
        assertThat(codes(json(shape.body()))).as("非法 uuid 形状同码 POST_UNKNOWN").contains("POST_UNKNOWN");

        Resp dup = put(url, links(live, live));
        assertThat(dup.status()).isEqualTo(400);
        assertThat(codes(json(dup.body()))).contains("DUPLICATE_POST_ID");

        Resp nonObj = put(url, "{\"items\":[\"just-a-string\"]}");
        assertThat(nonObj.status()).as("元素非对象").isEqualTo(400);

        Resp itemUnknown = put(url, "{\"items\":[{\"postId\":\"" + live + "\",\"sortOrder\":5}]}");
        assertThat(itemUnknown.status()).as("条内未知键（R9 同cope：客户端不传 sortOrder）").isEqualTo(400);

        String ghostId = UUID.randomUUID().toString();
        Resp multi = put(url, "{\"items\":[{\"postId\":\"" + ghostId + "\"},\"str\","
                + "{\"postId\":\"" + live + "\"},{\"postId\":\"" + live + "\"}]}");
        assertThat(multi.status()).isEqualTo(400);
        assertThat(codes(json(multi.body()))).as("多违例一次报全").contains("POST_UNKNOWN", "DUPLICATE_POST_ID");
        assertThat(dbTuples(attrId)).as("违例零半写").isEmpty();
    }

    // ===== S10.4 offline 挂链裁决（公开面不露出归读面用例，tasks 3.x） =====

    @Test
    @DisplayName("S10.4 offline 帖允许挂链：写面只查存在性，admin 回显含之")
    void offlinePostLinkable() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("rel-off-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/posts";
        String open = mkPost("Public one", "open");
        String dark = mkPost("Offline one", "offline");

        Resp linked = put(url, links(open, dark));
        assertThat(linked.status()).as("D2：不查 status，存在即可挂").isEqualTo(200);
        JsonNode items = json(linked.body()).path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(1).path("postId").asText()).isEqualTo(dark);
        assertThat(items.get(1).path("title").asText()).isEqualTo("Offline one");

        Resp relink = put(url, links(open, dark));
        assertThat(relink.body()).as("offline 行留存不级联清链：重放仍字节一致").isEqualTo(linked.body());
    }

    // ===== 第 3 节：双向读投影（tasks 3.1/3.2） =====

    /** SQL 直插 published 景点+攻略对（GuidesQueryTest/AttractionImagesTest 同法）→ attrId。 */
    private String seedPublished(String slug) {
        String attrId = seedAttraction(slug, "Published " + slug, "published");
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, ?, ?, 'published', ?, ?, ?)",
                UUID.randomUUID().toString(), attrId, "[{\"title\":\"o\",\"url\":\"https://official.test\"}]",
                java.time.LocalDate.now(java.time.ZoneOffset.UTC), now, now, now);
        return attrId;
    }

    /** SQL 直插景点（帖侧投影只认景点 status，攻略在场与否无关）。 */
    private String seedAttraction(String slug, String nameEn, String status) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'CN-BJ', ?, ?, ?)",
                attrId, nameEn, slug, status, now, now);
        return attrId;
    }

    /** SQL 直插关联行（读面定序用例：绕开写面拿 createdAt 决胜位）。 */
    private void linkRow(String attrId, String postId, int sortOrder, LocalDateTime createdAt) {
        jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                        + " VALUES (?, ?, ?, ?)", attrId, postId, sortOrder, createdAt);
    }

    @Test
    @DisplayName("S2.9 景点详情末键 relatedPosts：恒数组、sortOrder 升序、offline 过滤、键恰 {id,title,publishedAt}、PUT 即时生效")
    void relatedPostsProjection() throws Exception {
        loginAsOperator();
        String slug = "rel-rp-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = seedPublished(slug);
        String p1 = mkPost("Alpha thread", "open");
        String p2 = mkPost("Beta thread", "resolved");
        String p3 = mkPost("Dark thread", "offline");

        JsonNode bare = json(send("GET", "/api/v1/attractions/" + slug).body());
        assertThat(bare.path("relatedPosts").isArray()).as("无挂链恒 []（S2.6 数组口径）").isTrue();
        assertThat(bare.path("relatedPosts")).isEmpty();

        put(ADMIN + "/attractions/" + attrId + "/posts", links(p1, p3, p2));
        JsonNode body = json(send("GET", "/api/v1/attractions/" + slug).body());
        assertThat(new ArrayList<>(body.propertyNames()))
                .as("聚合末键 relatedPosts（四区块不破）").containsExactly("attraction", "guide", "publishedAt", "relatedPosts");
        JsonNode rp = body.path("relatedPosts");
        assertThat(rp).as("offline 行留存但不出现（S2.9/D2）").hasSize(2);
        assertThat(new ArrayList<>(rp.get(0).propertyNames()))
                .as("键恰 {id,title,publishedAt}").containsExactly("id", "title", "publishedAt");
        assertThat(rp.get(0).path("id").asText()).isEqualTo(p1);
        assertThat(rp.get(0).path("title").asText()).isEqualTo("Alpha thread");
        assertThat(rp.get(1).path("id").asText()).isEqualTo(p2);

        put(ADMIN + "/attractions/" + attrId + "/posts", links(p2, p1));
        JsonNode rel = json(send("GET", "/api/v1/attractions/" + slug).body()).path("relatedPosts");
        assertThat(rel.get(0).path("id").asText()).as("整组替换即时生效（S2.8 同保障）").isEqualTo(p2);

        put(ADMIN + "/attractions/" + attrId + "/posts", "{\"items\":[]}");
        assertThat(json(send("GET", "/api/v1/attractions/" + slug).body()).path("relatedPosts"))
                .as("清空即时生效").isEmpty();
    }

    @Test
    @DisplayName("R6/D4 description：admin 可写可清、>300 拒、详情 nameZh 后原样可空")
    void descriptionScalar() throws Exception {
        loginAsOperator();
        String slug = "rel-desc-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = seedPublished(slug);

        JsonNode bareAttr = json(send("GET", "/api/v1/attractions/" + slug).body()).path("attraction");
        assertThat(bareAttr.has("description")).as("键恒在（S2.6 可空标量清单）").isTrue();
        assertThat(bareAttr.path("description").isNull()).as("未配置原样 null").isTrue();

        Resp tooLong = patch(ADMIN + "/attractions/" + attrId, "{\"description\":\"" + "x".repeat(301) + "\"}");
        assertThat(tooLong.status()).as("≤300 码点（R6）").isEqualTo(400);

        assertThat(patch(ADMIN + "/attractions/" + attrId,
                "{\"description\":\"Imperial garden lake halls.\"}").status()).isEqualTo(200);
        JsonNode attr = json(send("GET", "/api/v1/attractions/" + slug).body()).path("attraction");
        assertThat(attr.path("description").asText()).isEqualTo("Imperial garden lake halls.");
        assertThat(new ArrayList<>(attr.propertyNames()))
                .as("键序钉位：description 在 nameZh 之后；connect-spots-to-backend 末键追加 tags（既有十二键零位移）")
                .containsExactly(
                        "nameEn", "nameZh", "description", "cityCode", "addressEn", "lat", "lng",
                        "openHours", "transport", "ticketPriceNote", "coverUrl", "images", "tags");

        assertThat(json(get(ADMIN + "/attractions/" + attrId).body()).path("description").asText())
                .as("admin 视图同字段（编辑回填）").isEqualTo("Imperial garden lake halls.");

        assertThat(patch(ADMIN + "/attractions/" + attrId, "{\"description\":null}").status()).isEqualTo(200);
        assertThat(json(send("GET", "/api/v1/attractions/" + slug).body())
                .path("attraction").path("description").isNull()).as("paymentNote 同款可清空").isTrue();
    }

    @Test
    @DisplayName("S2.2 延伸：draft 景点带挂链后其 404 与不存在 slug 字节一致（关联零泄露）")
    void draftWithLinksStillProbeSafe() throws Exception {
        loginAsOperator();
        String slug = "rel-draft-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = mkAttraction(slug);
        put(ADMIN + "/attractions/" + attrId + "/posts", links(mkPost("Some thread", "open")));

        Resp draftDetail = send("GET", "/api/v1/attractions/" + slug);
        Resp noneDetail = send("GET", "/api/v1/attractions/never-existed-xyz");
        assertThat(draftDetail.status()).isEqualTo(404);
        assertThat(noneDetail.status()).isEqualTo(404);
        assertThat(draftDetail.body()).as("私有态零泄露（含挂链存在性）").isEqualTo(noneDetail.body());
    }

    @Test
    @DisplayName("home R5 末键 attractions：published-only、createdAt DESC+slug ASC、键恰 {slug,nameEn,cityCode}、无挂链 []")
    void postDetailAttractions() throws Exception {
        loginAsOperator();
        String pOpen = mkPost("Linked post", "open");
        String pQuiet = mkPost("No-link post", "open");
        String newA = seedAttraction("rel-new-" + UUID.randomUUID().toString().substring(0, 8), "Newer Attraction", "published");
        String oldA = seedAttraction("rel-old-" + UUID.randomUUID().toString().substring(0, 8), "Older Attraction", "published");
        String draftA = seedAttraction("rel-draft2-" + UUID.randomUUID().toString().substring(0, 8), "Draft Attraction", "draft");
        LocalDateTime base = LocalDateTime.now().minusHours(2);
        linkRow(oldA, pOpen, 0, base);
        linkRow(newA, pOpen, 0, base.plusHours(1));
        linkRow(draftA, pOpen, 0, base.plusHours(2)); // 最新但 draft——必须不出现

        JsonNode body = json(send("GET", "/api/v1/posts/" + pOpen).body());
        assertThat(new ArrayList<>(body.propertyNames())).as("既有键序零位移，attractions 恒末键")
                .containsExactly("id", "title", "bodyMd", "cardSlug", "publishedAt", "replyCount",
                        "authorType", "commentCount", "upCount", "downCount", "attractions");
        JsonNode attrs = body.path("attractions");
        assertThat(attrs).as("draft 景点不露出；createdAt DESC 定序").hasSize(2);
        assertThat(new ArrayList<>(attrs.get(0).propertyNames()))
                .as("键恰 {slug,nameEn,cityCode}").containsExactly("slug", "nameEn", "cityCode");
        assertThat(attrs.get(0).path("nameEn").asText()).isEqualTo("Newer Attraction");
        assertThat(attrs.get(1).path("nameEn").asText()).isEqualTo("Older Attraction");

        JsonNode quiet = json(send("GET", "/api/v1/posts/" + pQuiet).body()).path("attractions");
        assertThat(quiet.isArray()).as("无挂链恒数组").isTrue();
        assertThat(quiet).as("无挂链恒 []").isEmpty();
    }

    @Test
    @DisplayName("S5.2 三态不破：offline 帖与随机合法 uuid 的 404 字节一致（attractions 键不触 404 路径）")
    void postDetailThreeStateIntact() throws Exception {
        String dark = mkPost("Offline post", "offline");
        Resp offline = send("GET", "/api/v1/posts/" + dark);
        Resp ghost = send("GET", "/api/v1/posts/" + UUID.randomUUID());
        assertThat(offline.status()).isEqualTo(404);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(offline.body()).as("POST_NOT_FOUND 封套字节一致").isEqualTo(ghost.body());
    }
}

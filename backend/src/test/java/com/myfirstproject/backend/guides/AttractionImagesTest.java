package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-attraction-images：R9 图集 admin 整组替换（S9.1–S9.5）+ R2 S2.8 公开读投影。
 * operator 白名单经基座 setAdminUserIds 注入；判定顺序取 admin 面全局判例
 * "存在性先于业务校验"（design D3）；读面 seeded 走 SQL 直插 published 对（GuidesQueryTest 同法）。
 */
class AttractionImagesTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String PUB = "/api/v1/attractions";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"img-op-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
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

    /** 合法 draft 景点 → attrId（图集写面对象）。 */
    private String mkAttraction(String slug) throws Exception {
        Resp a = post(ADMIN + "/attractions", "{\"slug\":\"" + slug + "\",\"nameEn\":\"Img Attr\","
                + "\"cityCode\":\"CN-BJ\"}");
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        return json(a.body()).path("id").asText();
    }

    /** SQL 直插 published 景点+攻略对（公开详情 JOIN 双 published 可见）→ attrId。 */
    private String seedPublished(String slug) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'CN-BJ', 'published', ?, ?)",
                attrId, "Published " + slug, slug, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, ?, ?, 'published', ?, ?, ?)",
                UUID.randomUUID().toString(), attrId, "[{\"title\":\"o\",\"url\":\"https://official.test\"}]",
                TODAY, now, now, now);
        return attrId;
    }

    private static String items(String... urls) {
        List<String> rows = new ArrayList<>();
        for (String u : urls) {
            rows.add("{\"url\":\"" + u + "\"}");
        }
        return "{\"items\":[" + String.join(",", rows) + "]}";
    }

    private static List<String> codes(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path("code").asText()));
        return out;
    }

    // ===== S9.1 operator 门（与全站 admin 面同闸，先钉本路由确实挂闸） =====

    @Test
    @DisplayName("S9.1/S5.1 图集路由挂 operator 门：无 token 401、非 operator 403")
    void gateOnImagesRoutes() throws Exception {
        Resp noTok = send("GET", ADMIN + "/attractions/any/images");
        assertThat(noTok.status()).isEqualTo(401);
        assertThat(json(noTok.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"img-civ-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        String civ = json(r.body()).path("accessToken").asText();
        Resp forb = sendBody("PUT", ADMIN + "/attractions/any/images", "{\"items\":[]}",
                "authorization", "Bearer " + civ);
        assertThat(forb.status()).isEqualTo(403);
    }

    // ===== S9.2 整组替换语义 =====

    @Test
    @DisplayName("S9.2 PUT 整组替换：服务端重排 0..n-1、替换非追加、空数组清空、连发集合收敛")
    void replaceSemantics() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("img-rep-" + UUID.randomUUID().toString().substring(0, 8));

        Resp first = put(ADMIN + "/attractions/" + attrId + "/images",
                "{\"items\":[{\"url\":\"https://cdn.test/a.jpg\",\"alt\":\"Gate\"},"
                        + "{\"url\":\"https://cdn.test/b.jpg\"}]}");
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        JsonNode items = json(first.body()).path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("sortOrder").asInt()).isZero();
        assertThat(items.get(1).path("sortOrder").asInt()).isEqualTo(1);
        assertThat(items.get(0).path("id").asText()).hasSize(36);
        assertThat(items.get(0).path("alt").asText()).isEqualTo("Gate");
        assertThat(items.get(1).hasNonNull("alt")).isFalse(); // 缺省 alt=NULL=前端兜底位

        assertThat(get(ADMIN + "/attractions/" + attrId + "/images").body())
                .as("GET 回显与 PUT 响应字节一致").isEqualTo(first.body());

        put(ADMIN + "/attractions/" + attrId + "/images", items("https://cdn.test/c.jpg"));
        JsonNode after = json(get(ADMIN + "/attractions/" + attrId + "/images").body()).path("items");
        assertThat(after).as("替换语义：旧组不在").hasSize(1);
        assertThat(after.get(0).path("url").asText()).isEqualTo("https://cdn.test/c.jpg");
        assertThat(after.get(0).path("sortOrder").asInt()).isZero();

        Resp empty = put(ADMIN + "/attractions/" + attrId + "/images", "{\"items\":[]}");
        assertThat(json(empty.body()).path("items")).isEmpty();

        put(ADMIN + "/attractions/" + attrId + "/images",
                items("https://cdn.test/d.jpg", "https://cdn.test/e.jpg"));
        Resp again = put(ADMIN + "/attractions/" + attrId + "/images",
                items("https://cdn.test/d.jpg", "https://cdn.test/e.jpg"));
        List<String> sig = new ArrayList<>();
        json(again.body()).path("items").forEach(i -> sig.add(
                i.path("url").asText() + "|" + i.path("sortOrder").asInt()));
        assertThat(sig).containsExactly("https://cdn.test/d.jpg|0", "https://cdn.test/e.jpg|1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_images WHERE attractionId = ?",
                Integer.class, attrId)).isEqualTo(2); // 集合收敛（id 重生成非复用位，design D3）
    }

    // ===== S9.3 判定顺序 =====

    @Test
    @DisplayName("S9.3 判定顺序：413→MALFORMED→UNKNOWN_FIELD→404（存在性先于业务校验）")
    void verdictOrder() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("img-ord-" + UUID.randomUUID().toString().substring(0, 8));
        String imgs = "/images";

        Resp big = put(ADMIN + "/attractions/" + attrId + imgs,
                "{\"items\":[{\"url\":\"https://cdn.test/" + "a".repeat(70000) + "\"}]}");
        assertThat(big.status()).as("64KB 闸先于一切解析").isEqualTo(413);

        assertThat(put(ADMIN + "/attractions/" + attrId + imgs, "{oops").status()).isEqualTo(400);
        assertThat(json(put(ADMIN + "/attractions/" + attrId + imgs, "{oops").body())
                .path("code").asText()).isEqualTo("MALFORMED_REQUEST");

        Resp unknown = put(ADMIN + "/attractions/" + attrId + imgs, "{\"items\":[],\"foo\":1}");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp unknownOnMissing = put(ADMIN + "/attractions/no-such-attr/images", "{\"items\":[],\"foo\":1}");
        assertThat(unknownOnMissing.status()).as("控制器分诊（UNKNOWN_FIELD）恒先于查库")
                .isEqualTo(400);
        assertThat(json(unknownOnMissing.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp missing = put(ADMIN + "/attractions/no-such-attr/images", "{\"items\":[]}");
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("NOT_FOUND");

        Resp badItemsOnMissing = put(ADMIN + "/attractions/no-such-attr/images", items("http://plain"));
        assertThat(badItemsOnMissing.status()).as("存在性先于条目校验：坏 items 也 404 赢").isEqualTo(404);
    }

    // ===== S9.4 条目校验矩阵 =====

    @Test
    @DisplayName("S9.4 条目校验：TOO_MANY/INVALID_IMAGE_URL/DUPLICATE/越限/非对象，多违例一次报全")
    void entryValidationMatrix() throws Exception {
        loginAsOperator();
        String attrId = mkAttraction("img-val-" + UUID.randomUUID().toString().substring(0, 8));
        String url = ADMIN + "/attractions/" + attrId + "/images";

        StringBuilder eleven = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 11; i++) {
            eleven.append(i > 0 ? "," : "").append("{\"url\":\"https://cdn.test/").append(i).append(".jpg\"}");
        }
        eleven.append("]}");
        Resp tooMany = put(url, eleven.toString());
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(codes(json(tooMany.body()))).contains("TOO_MANY_IMAGES");

        Resp plain = put(url, items("http://not-https.test/a.jpg"));
        assertThat(plain.status()).isEqualTo(400);
        assertThat(codes(json(plain.body()))).contains("INVALID_IMAGE_URL");

        Resp longAlt = put(url, "{\"items\":[{\"url\":\"https://cdn.test/a.jpg\",\"alt\":\""
                + "x".repeat(201) + "\"}]}");
        assertThat(longAlt.status()).as("alt >200 码点").isEqualTo(400);

        Resp dup = put(url, items("https://cdn.test/same.jpg", "https://cdn.test/same.jpg"));
        assertThat(dup.status()).isEqualTo(400);
        assertThat(codes(json(dup.body()))).contains("DUPLICATE_IMAGE_URL");

        Resp nonObj = put(url, "{\"items\":[\"just-a-string\"]}");
        assertThat(nonObj.status()).as("元素非对象").isEqualTo(400);

        Resp multi = put(url, "{\"items\":[{\"url\":\"http://bad\"},\"str\","
                + "{\"url\":\"https://cdn.test/s.jpg\"},{\"url\":\"https://cdn.test/s.jpg\"}]}");
        assertThat(multi.status()).isEqualTo(400);
        assertThat(codes(json(multi.body()))).as("一次报全").contains(
                "INVALID_IMAGE_URL", "DUPLICATE_IMAGE_URL");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_images WHERE attractionId = ?",
                Integer.class, attrId)).as("违例零半写").isZero();
    }

    // ===== S2.8 公开读投影 + S2.2 防探测不破 =====

    @Test
    @DisplayName("S2.8 详情 images：恒数组、sortOrder 升序、键恰 {url,alt}、PUT 后即时生效")
    void publicDetailProjection() throws Exception {
        loginAsOperator();
        String slug = "img-read-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = seedPublished(slug);

        JsonNode bare = json(send("GET", PUB + "/" + slug).body()).path("attraction");
        assertThat(bare.path("images").isArray()).as("无图恒 []（S2.6 数组口径）").isTrue();
        assertThat(bare.path("images")).isEmpty();

        put(ADMIN + "/attractions/" + attrId + "/images",
                "{\"items\":[{\"url\":\"https://cdn.test/1.jpg\",\"alt\":\"One\"},"
                        + "{\"url\":\"https://cdn.test/2.jpg\"}]}");
        JsonNode attr = json(send("GET", PUB + "/" + slug).body()).path("attraction");
        JsonNode imgs = attr.path("images");
        assertThat(imgs).hasSize(2);
        assertThat(new ArrayList<>(imgs.get(0).propertyNames()))
                .as("公开面键恰 {url,alt}：不回显 id/sortOrder（design D4）").containsExactly("url", "alt");
        assertThat(imgs.get(0).path("url").asText()).isEqualTo("https://cdn.test/1.jpg");
        assertThat(imgs.get(0).path("alt").asText()).isEqualTo("One");
        assertThat(imgs.get(1).hasNonNull("alt")).isFalse();

        put(ADMIN + "/attractions/" + attrId + "/images", items("https://cdn.test/2.jpg"));
        assertThat(json(send("GET", PUB + "/" + slug).body()).path("attraction").path("images")).hasSize(1);
    }

    @Test
    @DisplayName("S2.2 破防不破：draft 景点带图集后，其 404 与不存在 slug 字节一致")
    void draftWithImagesStillProbeSafe() throws Exception {
        loginAsOperator();
        String slug = "img-draft-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = mkAttraction(slug);
        put(ADMIN + "/attractions/" + attrId + "/images", items("https://cdn.test/private.jpg"));

        Resp draftDetail = send("GET", PUB + "/" + slug); // 该 slug 的景点是 draft
        Resp noneDetail = send("GET", PUB + "/never-existed-xyz");
        assertThat(draftDetail.status()).isEqualTo(404);
        assertThat(noneDetail.status()).isEqualTo(404);
        assertThat(draftDetail.body()).as("私有态零泄露（含图集存在性）").isEqualTo(noneDetail.body());
    }
}

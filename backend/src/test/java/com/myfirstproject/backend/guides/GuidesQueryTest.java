package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** guides spec R1 列表（S1.1–S1.6）/ R2 详情（S2.1–S2.5）/ R3 场景卡（S3.1）。种子走 SQL 直插，读侧零鉴权。 */
class GuidesQueryTest extends AbstractIntegrationTest {

    private static final String LIST = "/api/v1/attractions";
    private static final String CARDS = "/api/v1/scene-cards";

    /** 直插景点+攻略；status 控制公开可见性，publishedAt 控制排序。 */
    private String[] seedGuide(String slug, String city, String title, String status,
                               LocalDateTime publishedAt, LocalDate verifiedAt) {
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, nameZh, slug, cityCode, ticketPriceNote, coverUrl, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                attrId, title, title + "中文", slug, city, "¥60", "https://cdn.test/" + slug + ".jpg", status, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, passportChannelNote,"
                        + " docsRequired, paymentNote, checklist, sourceLinks, lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                guideId, attrId, "# " + title + "\n\nContent body.", "专用通道说明",
                "[\"passport\"]", "支付宝可用", "[\"带证件\"]",
                "[{\"title\":\"官网\",\"url\":\"https://official.test\"}]",
                verifiedAt, status, status.equals("published") ? publishedAt : null, now, now);
        return new String[]{attrId, guideId};
    }

    private String seedTag(String slug) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, ?, ?)", id, slug, slug);
        return id;
    }

    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneOffset.UTC);

    @Test
    @DisplayName("S1.1 城市+标签筛选：字段齐、≤20/页、仅 published、publishedAt DESC 稳定排序 + 游标翻页")
    void s1_1_cityTagFilterPaging() throws Exception {
        String tagId = seedTag("history");
        for (int i = 1; i <= 23; i++) {
            String[] ids = seedGuide("bj-site-" + i, "CN-BJ", "Site " + i, "published",
                    LocalDateTime.now().minusMinutes(23 - i), TODAY);
            jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", ids[0], tagId);
        }
        seedGuide("sh-site-x", "CN-SH", "Shanghai only", "published", LocalDateTime.now(), TODAY);

        Resp r = send("GET", LIST + "?city=CN-BJ&tag=history");
        assertThat(r.status()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(body.path("items")).hasSize(20); // 页大小 20
        JsonNode first = body.path("items").get(0);
        assertThat(first.has("slug") && first.has("nameEn") && first.has("cityCode") && first.has("coverUrl")
                && first.has("ticketPriceNote") && first.has("publishedAt") && first.has("stale")).isTrue();
        assertThat(first.path("slug").asText()).isEqualTo("bj-site-23"); // 最新在前
        assertThat(first.path("cityCode").asText()).isEqualTo("CN-BJ");
        assertThat(first.path("publishedAt").asText()).endsWith("Z");
        String cursor = body.path("nextCursor").asText();
        assertThat(cursor).isNotBlank();

        Resp r2 = send("GET", LIST + "?city=CN-BJ&tag=history&cursor=" + cursor);
        assertThat(r2.status()).isEqualTo(200);
        JsonNode b2 = json(r2.body());
        assertThat(b2.path("items")).hasSize(3); // 剩余 23-20
        assertThat(b2.path("items").get(0).path("slug").asText()).isEqualTo("bj-site-3");
        assertThat(b2.path("nextCursor").isNull() || b2.path("nextCursor").asText().isEmpty()).isTrue();
    }

    @Test
    @DisplayName("S1.2 无筛选=全站 published 最新（首页「更多攻略」）")
    void s1_2_noFilterGlobalLatest() throws Exception {
        seedGuide("a1", "CN-BJ", "A1", "published", LocalDateTime.now().minusDays(2), TODAY);
        seedGuide("a2", "CN-CD", "A2", "published", LocalDateTime.now().minusDays(1), TODAY);
        Resp r = send("GET", LIST);
        assertThat(r.status()).isEqualTo(200);
        JsonNode items = json(r.body()).path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("slug").asText()).isEqualTo("a2");
    }

    @Test
    @DisplayName("S1.3 合法 city 无匹配 → 200 空数组（不报 404，前端渲染空态）")
    void s1_3_emptyResultIs200() throws Exception {
        Resp r = send("GET", LIST + "?city=CN-HZ");
        assertThat(r.status()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(body.path("items")).isEmpty();
        assertThat(body.path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("S1.4 未知筛选值 → 400 + fieldErrors.code ∈ {CITY_UNKNOWN, TAG_UNKNOWN}（与空结果分流）")
    void s1_4_unknownFilterValues() throws Exception {
        Resp badCity = send("GET", LIST + "?city=XX-YY");
        assertThat(badCity.status()).isEqualTo(400);
        JsonNode n1 = json(badCity.body());
        assertThat(n1.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(n1.path("fieldErrors").get(0).path("code").asText()).isEqualTo("CITY_UNKNOWN");

        Resp badTag = send("GET", LIST + "?tag=no-such-tag");
        assertThat(badTag.status()).isEqualTo(400);
        assertThat(json(badTag.body()).path("fieldErrors").get(0).path("code").asText()).isEqualTo("TAG_UNKNOWN");
    }

    @Test
    @DisplayName("S1.5 游标篡改/跨筛选复用 → 400 INVALID_CURSOR（过期分支在 GuideCursorTest 单测覆盖）")
    void s1_5_cursorTamperAndCrossFilterReuse() throws Exception {
        seedGuide("c1", "CN-BJ", "C1", "published", LocalDateTime.now().minusDays(1), TODAY);
        seedGuide("c2", "CN-BJ", "C2", "published", LocalDateTime.now().minusDays(2), TODAY);
        Resp page = send("GET", LIST + "?city=CN-BJ&pageHint=1"); // 多余参数忽略（非 body 白名单域）
        assertThat(page.status()).isEqualTo(200);

        String cursor = json(send("GET", LIST + "?city=CN-BJ").body()).path("nextCursor").asText(null);
        // 造翻页：21 条拿真游标
        for (int i = 0; i < 21; i++) {
            seedGuide("d" + i, "CN-BJ", "D" + i, "published", LocalDateTime.now().minusMinutes(30 - i), TODAY);
        }
        String realCursor = json(send("GET", LIST + "?city=CN-BJ").body()).path("nextCursor").asText();
        assertThat(realCursor).isNotBlank();

        String tampered = realCursor.substring(0, realCursor.length() - 2)
                + (realCursor.endsWith("AA") ? "BB" : "AA");
        Resp t = send("GET", LIST + "?city=CN-BJ&cursor=" + tampered);
        assertThat(t.status()).isEqualTo(400);
        assertThat(json(t.body()).path("code").asText()).isEqualTo("INVALID_CURSOR");

        Resp cross = send("GET", LIST + "?city=CN-SH&cursor=" + realCursor); // 条件绑定：跨 city 复用
        assertThat(cross.status()).isEqualTo(400);
        assertThat(json(cross.body()).path("code").asText()).isEqualTo("INVALID_CURSOR");
        assertThat(cursor).isNull(); // 单页响应的 nextCursor 为 null，不参与本例
    }

    @Test
    @DisplayName("S1.6 draft/offline 任何筛选不返回")
    void s1_6_nonPublishedInvisible() throws Exception {
        seedGuide("p1", "CN-BJ", "P1", "published", LocalDateTime.now(), TODAY);
        seedGuide("dr1", "CN-BJ", "DR1", "draft", LocalDateTime.now(), TODAY);
        seedGuide("of1", "CN-BJ", "OF1", "offline", LocalDateTime.now(), TODAY);
        Resp all = send("GET", LIST);
        assertThat(json(all.body()).path("items")).hasSize(1);
        Resp byCity = send("GET", LIST + "?city=CN-BJ");
        assertThat(json(byCity.body()).path("items")).hasSize(1);
    }

    @Test
    @DisplayName("S2.1 详情四区块聚合 + S2.4 stale 服务端判定（>90 天，90 整不算）")
    void s2_1_detailBlocksAndStale() throws Exception {
        seedGuide("fresh", "CN-BJ", "Fresh", "published", LocalDateTime.now(), TODAY.minusDays(90));
        seedGuide("stale-one", "CN-BJ", "Stale", "published", LocalDateTime.now(), TODAY.minusDays(91));

        Resp r = send("GET", LIST + "/fresh");
        assertThat(r.status()).isEqualTo(200);
        JsonNode b = json(r.body());
        JsonNode attr = b.path("attraction");
        assertThat(attr.path("nameEn").asText()).isEqualTo("Fresh");
        assertThat(attr.path("nameZh").asText()).isEqualTo("Fresh中文");
        assertThat(attr.has("cityCode") && attr.has("addressEn") && attr.has("lat") && attr.has("lng")
                && attr.has("openHours") && attr.has("transport") && attr.has("ticketPriceNote")
                && attr.has("coverUrl")).isTrue();
        JsonNode guide = b.path("guide");
        assertThat(guide.path("bodyMd").asText()).startsWith("# Fresh");
        assertThat(guide.path("requiresBooking").asBoolean()).isTrue();
        assertThat(guide.path("passportChannelNote").asText()).isEqualTo("专用通道说明");
        assertThat(guide.path("docsRequired").isArray()).isTrue();
        assertThat(guide.path("paymentNote").asText()).isEqualTo("支付宝可用");
        assertThat(guide.path("checklist").isArray()).isTrue();
        assertThat(guide.path("sourceLinks").get(0).path("url").asText()).isEqualTo("https://official.test");
        assertThat(guide.path("lastVerifiedAt").asText()).isEqualTo(TODAY.minusDays(90).toString());
        assertThat(guide.path("stale").asBoolean()).isFalse(); // 恰 90 天不算 stale
        assertThat(b.path("publishedAt").asText()).endsWith("Z");

        JsonNode stale = json(send("GET", LIST + "/stale-one").body());
        assertThat(stale.path("guide").path("stale").asBoolean()).isTrue();
    }

    /** improve-guide-practical-info tasks 1.2：S2.7 交通结构化列进详情 DTO，NULL 归一为 []。 */
    @Test
    @DisplayName("S2.7 交通结构化：未配置归一 []、有值原样出块（不由正文派生）")
    void s2_7_transportNormalizedToDto() throws Exception {
        String[] ids = seedGuide("transport-one", "CN-BJ", "Transport", "published", LocalDateTime.now(), TODAY);
        JsonNode bare = json(send("GET", LIST + "/transport-one").body()).path("attraction");
        assertThat(bare.path("transport").isArray()).isTrue(); // 前端 .length 直读，永不 null
        assertThat(bare.path("transport")).hasSize(0);

        jdbc.update("UPDATE attractions SET transport = ? WHERE id = ?",
                "[{\"mode\":\"metro\",\"line\":\"Line 1\",\"station\":\"Tiananmen West\"},"
                        + "{\"mode\":\"bus\",\"line\":\"82\",\"station\":\"Qianmen\"}]", ids[0]);
        JsonNode t = json(send("GET", LIST + "/transport-one").body()).path("attraction").path("transport");
        assertThat(t).hasSize(2);
        assertThat(t.get(0).path("mode").asText()).isEqualTo("metro");
        assertThat(t.get(0).path("line").asText()).isEqualTo("Line 1");
        assertThat(t.get(0).path("station").asText()).isEqualTo("Tiananmen West");
        assertThat(t.get(1).path("mode").asText()).isEqualTo("bus");
        assertThat(t.get(1).has("note")).isFalse(); // 可缺省字段不补空串
        assertThat(json(send("GET", LIST + "/transport-one").body()).path("guide").path("bodyMd").asText())
                .doesNotContain("metro"); // 列是真相源：正文无交通也照常出块
    }

    @Test
    @DisplayName("S2.2 防探测：slug 不存在 与 draft/offline 的 404 响应体字节一致；S2.5 非法 slug 同形状")
    void s2_2_probeProtectionByteIdentical() throws Exception {
        seedGuide("hidden-draft", "CN-BJ", "Hidden", "draft", LocalDateTime.now(), TODAY);
        seedGuide("hidden-offline", "CN-BJ", "Hidden", "offline", LocalDateTime.now(), TODAY);
        String absent = send("GET", LIST + "/absent-slug").body();
        String draft = send("GET", LIST + "/hidden-draft").body();
        String offline = send("GET", LIST + "/hidden-offline").body();
        String malformed = send("GET", LIST + "/Bad_Slug!!").body();
        assertThat(json(absent).path("code").asText()).isEqualTo("ATTRACTION_NOT_FOUND");
        assertThat(draft).isEqualTo(absent);   // 字节一致（运营私有态零泄露）
        assertThat(offline).isEqualTo(absent);
        assertThat(malformed).isEqualTo(absent); // 非法 slug 不报 400、不泄露规则
    }

    @Test
    @DisplayName("S2.1 推导（4.2 三方对照发现）：docsRequired/checklist 未配置（DB NULL）→ 公开详情归一空数组")
    void s2_1_derived_nullJsonArraysNormalizeToEmpty() throws Exception {
        // spec §2 把两字段声明为字符串数组（R6 校验表），前端详情直接 .length 解引用；
        // 写侧 strArrayJson 对缺省字段落 NULL——公开读不归一即 null 出参打穿契约。
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, 'published', ?, ?)",
                attrId, "Sparse", "sparse-guide", "CN-BJ", now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking,"
                        + " sourceLinks, lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# Sparse', 0, ?, ?, 'published', ?, ?, ?)",
                guideId, attrId, "[{\"title\":\"src\",\"url\":\"https://s.test\"}]", TODAY, now, now, now);

        Resp r = send("GET", LIST + "/sparse-guide");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode guide = json(r.body()).path("guide");
        assertThat(guide.path("docsRequired").isArray()).as(guide.toString()).isTrue();
        assertThat(guide.path("docsRequired")).isEmpty();
        assertThat(guide.path("checklist").isArray()).as(guide.toString()).isTrue();
        assertThat(guide.path("checklist")).isEmpty();
        // VARCHAR 可空标量（passport/payment/addressEn 等）null→null 维持原样，不在此归一范围
        assertThat(guide.path("passportChannelNote").isNull()).isTrue();
    }

    @Test
    @DisplayName("S3.1 场景卡 200 全字段；未发布/不存在 404 CARD_NOT_FOUND 字节一致")
    void s3_1_cardReadAndProbeProtection() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks, lastVerifiedAt,"
                        + " status, publishedAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), "pay-with-alipay", "Alipay Guide", "Body text.", "payment",
                "[{\"title\":\"src\",\"url\":\"https://s.test\"}]", TODAY.minusDays(200), "published", now, now, now);
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks, lastVerifiedAt,"
                        + " status, publishedAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), "draft-card", "Draft", "Body.", "transit",
                "[]", TODAY, "draft", null, now, now);

        Resp ok = send("GET", CARDS + "/pay-with-alipay");
        assertThat(ok.status()).isEqualTo(200);
        JsonNode b = json(ok.body());
        assertThat(b.path("slug").asText()).isEqualTo("pay-with-alipay");
        assertThat(b.path("title").asText()).isEqualTo("Alipay Guide");
        assertThat(b.path("scenarioTag").asText()).isEqualTo("payment");
        assertThat(b.path("bodyMd").asText()).isEqualTo("Body text.");
        assertThat(b.path("sourceLinks").get(0).path("url").asText()).isEqualTo("https://s.test");
        assertThat(b.path("lastVerifiedAt").asText()).isEqualTo(TODAY.minusDays(200).toString());
        assertThat(b.path("stale").asBoolean()).isTrue();

        String absent = send("GET", CARDS + "/absent-card").body();
        String draft = send("GET", CARDS + "/draft-card").body();
        assertThat(json(absent).path("code").asText()).isEqualTo("CARD_NOT_FOUND");
        assertThat(draft).isEqualTo(absent);
    }

    @Test
    @DisplayName("公开标签字典（3.2 筛选条结构推导，登记于 tasks 2.2 增补同款）：GET /api/v1/tags 匿名 200 items[{id,name,slug}]")
    void publicTagsForFilterChips() throws Exception {
        String id = seedTag("temples");
        Resp r = send("GET", "/api/v1/tags");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode items = json(r.body()).path("items");
        assertThat(items.toString()).contains("\"slug\":\"temples\"");
        boolean found = false;
        for (JsonNode n : items) {
            if ("temples".equals(n.path("slug").asText())) {
                found = true;
                assertThat(n.path("id").asText()).isEqualTo(id);
                assertThat(n.path("name").asText()).isEqualTo("temples");
            }
        }
        assertThat(found).isTrue();
    }

    @Test
    @DisplayName("connect-spots-to-backend S1.2：列表卡片与详情 attraction 均投影真实 tags（按 slug 升序、恒数组、零 N+1）")
    void listAndDetailProjectRealTags() throws Exception {
        String[] ids = seedGuide("tagged-spot", "CN-BJ", "Tagged Spot", "published",
                LocalDateTime.now(), TODAY);
        String palaces = seedTag("palaces");
        String art = seedTag("art");
        jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", ids[0], palaces);
        jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", ids[0], art);
        seedGuide("untagged-spot", "CN-SH", "Untagged Spot", "published",
                LocalDateTime.now().minusMinutes(1), TODAY);

        Resp list = send("GET", LIST);
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode items = json(list.body()).path("items");
        JsonNode tagged = items.get(0);
        assertThat(tagged.path("slug").asText()).isEqualTo("tagged-spot");
        assertThat(tagged.path("tags").isArray()).isTrue();
        assertThat(tagged.path("tags").toString()).isEqualTo("[\"art\",\"palaces\"]");
        assertThat(items.get(1).path("tags").isArray()).isTrue();
        assertThat(items.get(1).path("tags")).isEmpty();

        Resp detail = send("GET", LIST + "/tagged-spot");
        assertThat(detail.status()).as(detail.body()).isEqualTo(200);
        assertThat(json(detail.body()).path("attraction").path("tags").toString())
                .isEqualTo("[\"art\",\"palaces\"]");
    }
}

package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * guides R5 admin CRUD（S5.1–S5.8）+ R6 字段校验矩阵 + R8 载荷上限。
 * operator 白名单经基座 setAdminUserIds 注入（每用例默认空表=人人 403）。
 */
class AdminGuidesTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;
    private String sub;

    /** 仅注册（拿 access/sub），不动白名单——S5.1 用它演示 403。 */
    private void loginAs(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        sub = json(r.body()).path("user").path("id").asText();
    }

    private void loginAsOperator() throws Exception {
        loginAs("op-" + UUID.randomUUID() + "@x.com");
        setAdminUserIds(sub);
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", ADMIN + path, body, "authorization", "Bearer " + access);
    }

    private Resp patch(String path, String body) throws Exception {
        return sendBody("PATCH", ADMIN + path, body, "authorization", "Bearer " + access);
    }

    private Resp get(String path) throws Exception {
        return send("GET", ADMIN + path, "authorization", "Bearer " + access);
    }

    private Integer count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String guideStatus(String id) {
        return jdbc.queryForObject("SELECT status FROM attraction_guides WHERE id = ?", String.class, id);
    }

    /** 合法景点体（除 slug 外字段全给），R6 变体基于它做局部篡改。 */
    private static String attrBody(String slug) {
        return "{\"slug\":\"" + slug + "\",\"nameEn\":\"Temple of Heaven\",\"nameZh\":\"天坛\","
                + "\"cityCode\":\"CN-BJ\",\"lat\":39.882,\"lng\":116.406,\"addressEn\":\"1 An St\","
                + "\"ticketPriceNote\":\"60 CNY\",\"coverUrl\":\"https://cdn.test/a.jpg\","
                + "\"openHours\":[{\"day\":\"Mon\",\"open\":\"08:30\",\"close\":\"17:00\"}]}";
    }

    /** 合法攻略体（draft 可发布的最小集）。 */
    private static String guideBody(String attrId) {
        return "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\\nBring docs.\","
                + "\"requiresBooking\":true,\"docsRequired\":[\"passport\"],\"checklist\":[\"water\"],"
                + "\"sourceLinks\":[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                + "\"lastVerifiedAt\":\"" + TODAY + "\"}";
    }

    /** 合法场景卡体。 */
    private static String cardBody(String slug) {
        return "{\"slug\":\"" + slug + "\",\"title\":\"Paying in China\",\"bodyMd\":\"Cash still works.\","
                + "\"scenarioTag\":\"payment\",\"sourceLinks\":[{\"title\":\"bank\",\"url\":\"https://bank.test\"}],"
                + "\"lastVerifiedAt\":\"" + TODAY + "\"}";
    }

    /** 景点+攻略（均 draft）造好；返回 [attrId, guideId]。 */
    private String[] mkDraftGuide() throws Exception {
        Resp a = post("/attractions", attrBody("attr-" + UUID.randomUUID().toString().substring(0, 8)));
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        String attrId = json(a.body()).path("id").asText();
        Resp g = post("/guides", guideBody(attrId));
        assertThat(g.status()).as(g.body()).isEqualTo(201);
        return new String[]{attrId, json(g.body()).path("id").asText()};
    }

    /** fieldErrors[].field / .code 抽取（Jackson 3 无 findValuesAsText，自写遍历）。 */
    private static List<String> fieldErr(JsonNode body, String key) {
        List<String> out = new java.util.ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path(key).asText()));
        return out;
    }

    private static void assertFieldError(Resp r, String field) {
        assertFieldError(r, field, null);
    }

    private static void assertFieldError(Resp r, String field, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldErr(n, "field")).contains(field);
        if (code != null) {
            assertThat(fieldErr(n, "code")).contains(code);
        }
    }

    @Test
    @DisplayName("S5.1 无 token 全 admin 路径 401 AUTH_REQUIRED；sub∉白名单 403 FORBIDDEN；注入后 200（CSV 多人）")
    void s5_1_operatorGate() throws Exception {
        String[][] paths = {
                {"POST", "/attractions"}, {"POST", "/guides"}, {"POST", "/scene-cards"},
                {"POST", "/tags"}, {"PATCH", "/guides/nope"}, {"POST", "/guides/nope/publish"},
                {"POST", "/attractions/nope/offline"},
        };
        for (String[] p : paths) { // 连 Bearer 都不带 → 入口点统一 401
            Resp r = sendBody(p[0], ADMIN + p[1], "{}");
            assertThat(r.status()).as(p[1]).isEqualTo(401);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");
        }
        Resp noTokGet = send("GET", ADMIN + "/cities");
        assertThat(noTokGet.status()).isEqualTo(401);

        loginAs("s51@x.com"); // JWT 有效，但基座已把白名单清空 → 人人 403
        for (String[] p : paths) {
            Resp r = sendBody(p[0], ADMIN + p[1], "{}", "authorization", "Bearer " + access);
            assertThat(r.status()).as(p[1]).isEqualTo(403);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("FORBIDDEN");
        }
        Resp g403 = send("GET", ADMIN + "/cities", "authorization", "Bearer " + access);
        assertThat(g403.status()).isEqualTo(403);

        setAdminUserIds("someone-else," + sub); // CSV 多 operator
        Resp ok = send("GET", ADMIN + "/cities", "authorization", "Bearer " + access);
        assertThat(ok.status()).isEqualTo(200);
        assertThat(json(ok.body()).path("items")).hasSize(8); // 八城种子对 admin 可见
    }

    @Test
    @DisplayName("S5.2 创建景点 201{id,slug,status=draft}；slug 重复 409 SLUG_TAKEN（表内唯一：卡同名合法）")
    void s5_2_createAttractionAndSlugTaken() throws Exception {
        loginAsOperator();
        Resp r = post("/attractions", attrBody("mutong-lu"));
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        assertThat(n.path("id").asText()).isNotBlank();
        assertThat(n.path("slug").asText()).isEqualTo("mutong-lu");
        assertThat(n.path("status").asText()).isEqualTo("draft");

        Resp dup = post("/attractions", attrBody("mutong-lu"));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(json(dup.body()).path("code").asText()).isEqualTo("SLUG_TAKEN");

        Resp card = post("/scene-cards", cardBody("mutong-lu")); // 各自表内 UNIQUE
        assertThat(card.status()).as(card.body()).isEqualTo(201);
    }

    @Test
    @DisplayName("S5.3 攻略 1:1：对已有 guide 的景点再创建 409 GUIDE_STATE_CONFLICT；编辑走 PATCH 200")
    void s5_3_guideOnePerAttraction() throws Exception {
        loginAsOperator();
        String[] ids = mkDraftGuide();
        Resp again = post("/guides", guideBody(ids[0]));
        assertThat(again.status()).isEqualTo(409);
        assertThat(json(again.body()).path("code").asText()).isEqualTo("GUIDE_STATE_CONFLICT");

        Resp p = patch("/guides/" + ids[1], "{\"bodyMd\":\"# v2\"}");
        assertThat(p.status()).as(p.body()).isEqualTo(200);
        assertThat(json(p.body()).path("bodyMd").asText()).isEqualTo("# v2");
    }

    @Test
    @DisplayName("S5.4/A3 状态机 9 组合：3 合法（d→p、p→o、o→p）+ 6 拒绝（p→p、d→o、o→o、→draft×3），非法零写入")
    void s5_4_stateMachineNineCombos() throws Exception {
        loginAsOperator();
        String[] g = mkDraftGuide();
        String id = g[1];

        assertThat(post("/guides/" + id + "/publish", "{}").status()).isEqualTo(200);   // 1 draft→published
        Resp p2p = post("/guides/" + id + "/publish", "{}");                             // 4 published→published
        assertThat(p2p.status()).isEqualTo(409);
        assertThat(json(p2p.body()).path("code").asText()).isEqualTo("GUIDE_STATE_CONFLICT");
        assertThat(guideStatus(id)).isEqualTo("published");                              // 非法迁移零写入
        assertThat(post("/guides/" + id + "/offline", "{}").status()).isEqualTo(200);    // 2 published→offline
        assertThat(post("/guides/" + id + "/offline", "{}").status()).isEqualTo(409);    // 6 offline→offline
        assertThat(guideStatus(id)).isEqualTo("offline");
        assertThat(post("/guides/" + id + "/publish", "{}").status()).isEqualTo(200);    // 3 offline→published 重过闸门

        String[] g2 = mkDraftGuide();
        assertThat(post("/guides/" + g2[1] + "/offline", "{}").status()).isEqualTo(409); // 5 draft→offline
        assertThat(guideStatus(g2[1])).isEqualTo("draft");
        String[] g3 = mkDraftGuide();                                                     // 第三态样本：offline
        post("/guides/" + g3[1] + "/publish", "{}");
        post("/guides/" + g3[1] + "/offline", "{}");

        for (String[] pair : List.of(new String[]{id, "published"}, new String[]{g2[1], "draft"},
                new String[]{g3[1], "offline"})) {                                        // 7-9 任意→draft：不可达
            Resp r = patch("/guides/" + pair[0], "{\"status\":\"draft\"}");              // status 非 PATCH 字段
            assertThat(r.status()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
            assertThat(guideStatus(pair[0])).isEqualTo(pair[1]);
        }

        // 两次上架各留一份快照（S5.6 细验内容）；索引同事务：UPSERT×2 + DELETE×1
        assertThat(count("SELECT COUNT(*) FROM guide_revision_log WHERE guideId = ?", id)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'guide' AND sourceId = ?"
                + " AND op = 'UPSERT'", id)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'guide' AND sourceId = ?"
                + " AND op = 'DELETE'", id)).isEqualTo(1);
    }

    @Test
    @DisplayName("S7.1 expand-rag 2.4：景点本体三处入队（publish / 已 published 的 PATCH / offline），draft 态零入队")
    void s7_1_attractionOwnOutboxEnqueuePoints() throws Exception {
        loginAsOperator();
        String attrId = json(post("/attractions", attrBody("ob-" + UUID.randomUUID().toString().substring(0, 8)))
                .body()).path("id").asText();
        String own = "SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'attraction' AND sourceId = ?";

        assertThat(count(own, attrId)).as("create 落 draft ⇒ 零 outbox 行（S7.1 零泄漏）").isZero();
        assertThat(patch("/attractions/" + attrId, "{\"nameEn\":\"Renamed in draft\"}").status()).isEqualTo(200);
        assertThat(count(own, attrId)).as("draft 态 PATCH 仍零行").isZero();

        assertThat(post("/attractions/" + attrId + "/publish", "{}").status()).isEqualTo(200);
        assertThat(outboxVersions("attraction", attrId)).containsExactly(1);
        assertThat(patch("/attractions/" + attrId, "{\"ticketPriceNote\":\"30 CNY\"}").status()).isEqualTo(200);
        assertThat(outboxVersions("attraction", attrId)).containsExactly(1, 2);  // 已 published ⇒ 热修 version++

        String gid = json(post("/guides", guideBody(attrId)).body()).path("id").asText();
        assertThat(post("/guides/" + gid + "/publish", "{}").status()).as("guide publish").isEqualTo(200);
        assertThat(post("/attractions/" + attrId + "/offline", "{}").status()).isEqualTo(200);
        assertThat(count(own + " AND op = 'DELETE'", attrId))
                .as("景点事实卡自己下架（此前只有攻略下架）").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'guide' AND sourceId = ?"
                + " AND op = 'DELETE'", gid)).as("其 published 攻略联动下架").isEqualTo(1);
    }

    private List<Integer> outboxVersions(String sourceType, String sourceId) {
        return jdbc.queryForList("SELECT version FROM index_outbox WHERE sourceType = ? AND sourceId = ?"
                + " ORDER BY id", Integer.class, sourceType, sourceId);
    }

    @Test
    @DisplayName("S5.5/A4 发布闸门：空 bodyMd / 空 sourceLinks / 未来 lastVerifiedAt 均 400 PUBLISH_GATE_FAILED+fieldErrors 定位；缺省自动置今天")
    void s5_5_publishGate() throws Exception {
        loginAsOperator();

        // 空 bodyMd：允许存草稿，publish 拒且零写入
        String attrA = json(post("/attractions", attrBody("gate-a")).body()).path("id").asText();
        Resp gA = post("/guides", "{\"attractionId\":\"" + attrA + "\",\"bodyMd\":\"\","
                + "\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}");
        assertThat(gA.status()).as(gA.body()).isEqualTo(201); // 空体可入库（闸门在 publish 处）
        String gidA = json(gA.body()).path("id").asText();
        Resp badA = post("/guides/" + gidA + "/publish", "{}");
        assertThat(badA.status()).isEqualTo(400);
        assertThat(json(badA.body()).path("code").asText()).isEqualTo("PUBLISH_GATE_FAILED");
        assertThat(fieldErr(json(badA.body()), "field")).contains("bodyMd");
        assertThat(guideStatus(gidA)).isEqualTo("draft");

        // 空 sourceLinks
        String attrB = json(post("/attractions", attrBody("gate-b")).body()).path("id").asText();
        String gidB = json(post("/guides", "{\"attractionId\":\"" + attrB + "\",\"bodyMd\":\"# ok\","
                + "\"sourceLinks\":[]}").body()).path("id").asText();
        Resp badB = post("/guides/" + gidB + "/publish", "{}");
        assertThat(badB.status()).isEqualTo(400);
        assertThat(fieldErr(json(badB.body()), "field")).contains("sourceLinks");

        // 未来核验日：API 写侧已按 R6 拦下；越权改库后 publish 闸门再兜底一层
        String attrC = json(post("/attractions", attrBody("gate-c")).body()).path("id").asText();
        Resp future = post("/guides", "{\"attractionId\":\"" + attrC + "\",\"bodyMd\":\"# ok\","
                + "\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}],\"lastVerifiedAt\":\"2999-01-01\"}");
        assertFieldError(future, "lastVerifiedAt");
        String gidC = json(post("/guides", guideBody(attrC)).body()).path("id").asText();
        jdbc.update("UPDATE attraction_guides SET lastVerifiedAt = '2999-01-01' WHERE id = ?", gidC);
        Resp badC = post("/guides/" + gidC + "/publish", "{}");
        assertThat(badC.status()).isEqualTo(400);
        assertThat(json(badC.body()).path("code").asText()).isEqualTo("PUBLISH_GATE_FAILED");
        assertThat(fieldErr(json(badC.body()), "field")).contains("lastVerifiedAt");

        // 缺省 lastVerifiedAt → 自动置当天（MVP F5），publish 直接可过
        String attrD = json(post("/attractions", attrBody("gate-d")).body()).path("id").asText();
        Resp gD = post("/guides", "{\"attractionId\":\"" + attrD + "\",\"bodyMd\":\"# ok\","
                + "\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}");
        assertThat(gD.status()).as(gD.body()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT lastVerifiedAt FROM attraction_guides WHERE id = ?",
                java.sql.Date.class, json(gD.body()).path("id").asText()).toLocalDate()).isEqualTo(TODAY);
        assertThat(post("/guides/" + json(gD.body()).path("id").asText() + "/publish", "{}").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S5.6 发布快照 append-only：转 published 各追加一行、publishedBy=operator sub、快照键固定、旧行不随后续编辑变化")
    void s5_6_revisionLogAppendOnly() throws Exception {
        loginAsOperator();
        String[] g = mkDraftGuide();
        String id = g[1];
        assertThat(post("/guides/" + id + "/publish", "{}").status()).isEqualTo(200);

        Resp hot = patch("/guides/" + id, "{\"bodyMd\":\"# v2 hotfix\"}");
        assertThat(hot.status()).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM guide_revision_log WHERE guideId = ?", id))
                .isEqualTo(1); // 热修不追加快照——只在转 published 时记

        post("/guides/" + id + "/offline", "{}");
        assertThat(post("/guides/" + id + "/publish", "{}").status()).isEqualTo(200);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT snapshotJson, publishedBy FROM guide_revision_log WHERE guideId = ? ORDER BY id", id);
        assertThat(rows).hasSize(2);
        JsonNode s1 = json(String.valueOf(rows.get(0).get("snapshotJson")));
        JsonNode s2 = json(String.valueOf(rows.get(1).get("snapshotJson")));
        assertThat(s1.path("bodyMd").asText()).isEqualTo("# Visit\n\nBring docs."); // append-only：旧快照原样
        assertThat(s2.path("bodyMd").asText()).isEqualTo("# v2 hotfix");
        assertThat(s1.has("sourceLinks") && s1.has("lastVerifiedAt") && s1.has("publishedAt")).isTrue();
        assertThat(s2.has("sourceLinks") && s2.has("lastVerifiedAt") && s2.has("publishedAt")).isTrue();
        assertThat(String.valueOf(rows.get(0).get("publishedBy"))).isEqualTo(sub);
        assertThat(String.valueOf(rows.get(1).get("publishedBy"))).isEqualTo(sub);
        assertThat(s2.path("publishedAt").asText()).isNotEqualTo(s1.path("publishedAt").asText());
    }

    @Test
    @DisplayName("S5.7 已发布内容热修：PATCH 允许、状态保持 published、同事务触发重索引（outbox UPSERT version 1→2）")
    void s5_7_hotPatchPublishedTriggersReindex() throws Exception {
        loginAsOperator();
        String[] g = mkDraftGuide();
        String id = g[1];
        assertThat(post("/guides/" + id + "/publish", "{}").status()).isEqualTo(200);

        Resp p = patch("/guides/" + id, "{\"paymentNote\":\"Alipay ok\"}");
        assertThat(p.status()).as(p.body()).isEqualTo(200);
        assertThat(guideStatus(id)).isEqualTo("published");
        assertThat(json(p.body()).path("paymentNote").asText()).isEqualTo("Alipay ok");

        List<Integer> versions = jdbc.queryForList(
                "SELECT version FROM index_outbox WHERE sourceType = 'guide' AND sourceId = ? ORDER BY id",
                Integer.class, id);
        assertThat(versions).containsExactly(1, 2); // 上架 v1、热修 v2（S7.1 版本单调 +1）
    }

    @Test
    @DisplayName("S5.8 admin GET/PATCH 未知 id → 404 统一 NOT_FOUND 封套（各路径响应体字节一致）；admin GET 可见 draft 全量")
    void s5_8_adminUnknownIdUnified404() throws Exception {
        loginAsOperator();
        // 真路由在场（draft 对 admin 可见，含 guide 子对象——admin 编辑面最小集）
        String[] ids = mkDraftGuide();
        Resp known = get("/attractions/" + ids[0]);
        assertThat(known.status()).as(known.body()).isEqualTo(200);
        JsonNode v = json(known.body());
        assertThat(v.path("status").asText()).isEqualTo("draft");
        assertThat(v.path("guide").path("id").asText()).isEqualTo(ids[1]);

        Resp a = get("/attractions/" + UUID.randomUUID());
        Resp g = patch("/guides/" + UUID.randomUUID(), "{\"bodyMd\":\"x\"}");
        Resp c = get("/scene-cards/" + UUID.randomUUID());
        assertThat(a.status()).isEqualTo(404);
        assertThat(g.status()).isEqualTo(404);
        assertThat(c.status()).isEqualTo(404);
        assertThat(json(a.body()).path("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(g.body()).isEqualTo(a.body());
        assertThat(c.body()).isEqualTo(a.body());
    }

    @Test
    @DisplayName("admin 列表（3.3 控制台结构推导，登记于 tasks 2.x）：GET /admin/attractions 与 /admin/scene-cards 单页 ≤50 倒序，draft/published/offline 全状态可见，最小字段无正文")
    void adminListShowsAllStatuses() throws Exception {
        loginAsOperator();
        // A1：建+发布攻略再下架 → offline；A2：纯 draft
        String[] g = mkDraftGuide();
        assertThat(post("/attractions/" + g[0] + "/publish", "{}").status()).isEqualTo(200);
        assertThat(post("/guides/" + g[1] + "/publish", "{}").status()).isEqualTo(200);
        assertThat(post("/attractions/" + g[0] + "/offline", "{}").status()).isEqualTo(200);
        Resp a2 = post("/attractions", attrBody("attr-" + UUID.randomUUID().toString().substring(0, 8)));
        assertThat(a2.status()).as(a2.body()).isEqualTo(201);
        String a2Id = json(a2.body()).path("id").asText();

        Resp l = get("/attractions");
        assertThat(l.status()).as(l.body()).isEqualTo(200);
        JsonNode items = json(l.body()).path("items");
        java.util.Map<String, String> byId = new java.util.HashMap<>();
        items.forEach(n -> byId.put(n.path("id").asText(), n.path("status").asText()));
        assertThat(byId).containsEntry(g[0], "offline").containsEntry(a2Id, "draft");
        JsonNode row = items.get(0);
        assertThat(row.has("nameEn")).isTrue();
        assertThat(row.has("cityCode")).isTrue();
        assertThat(row.has("updatedAt")).isTrue();
        assertThat(row.has("bodyMd")).isFalse(); // 列表不携正文

        // 场景卡：draft + published 并存可见
        String slugC = "card-" + UUID.randomUUID().toString().substring(0, 8);
        Resp c1 = post("/scene-cards", cardBody(slugC));
        assertThat(c1.status()).as(c1.body()).isEqualTo(201);
        String c1Id = json(c1.body()).path("id").asText();
        assertThat(post("/scene-cards/" + c1Id + "/publish", "{}").status()).isEqualTo(200);
        String c2Id = json(post("/scene-cards", cardBody(slugC + "-b")).body()).path("id").asText();

        Resp lc = get("/scene-cards");
        assertThat(lc.status()).as(lc.body()).isEqualTo(200);
        java.util.Map<String, String> cards = new java.util.HashMap<>();
        json(lc.body()).path("items").forEach(n -> cards.put(n.path("id").asText(), n.path("status").asText()));
        assertThat(cards).containsEntry(c1Id, "published").containsEntry(c2Id, "draft");
    }

    /** 景点体逐槽位拼装（null=键缺席，便于测"缺省允许"）。 */
    private static String attrJson(String slug, String nameEn, String nameZh, String city,
                                   String lat, String lng, String openHours, String price) {
        StringBuilder sb = new StringBuilder("{");
        if (slug != null) sb.append("\"slug\":\"").append(slug).append("\",");
        if (nameEn != null) sb.append("\"nameEn\":\"").append(nameEn).append("\",");
        if (nameZh != null) sb.append("\"nameZh\":\"").append(nameZh).append("\",");
        if (city != null) sb.append("\"cityCode\":\"").append(city).append("\",");
        if (lat != null) sb.append("\"lat\":").append(lat).append(",");
        if (lng != null) sb.append("\"lng\":").append(lng).append(",");
        if (openHours != null) sb.append("\"openHours\":").append(openHours).append(",");
        if (price != null) sb.append("\"ticketPriceNote\":\"").append(price).append("\",");
        sb.append("\"addressEn\":\"x\"}");
        return sb.toString();
    }

    private static final String OPEN_ONE = "{\"day\":\"Mon\",\"open\":\"09:00\",\"close\":\"17:00\"}";

    @Test
    @DisplayName("R6 景点矩阵：slug 形态/长度、nameEn/Zh 码点、cityCode、lat/lng 越界 INVALID_GEO、openHours 条数与 HH:mm、价格长度")
    void r6_attractionFieldMatrix() throws Exception {
        loginAsOperator();
        assertFieldError(post("/attractions", attrJson("Bad_Slug", "E", "Z", "CN-BJ", null, null, null, null)), "slug");
        assertFieldError(post("/attractions", attrJson("no-end-dash-", "E", "Z", "CN-BJ", null, null, null, null)), "slug");
        assertFieldError(post("/attractions", attrJson("a".repeat(97), "E", "Z", "CN-BJ", null, null, null, null)), "slug");
        assertFieldError(post("/attractions", attrJson("ok-x", "", "Z", "CN-BJ", null, null, null, null)), "nameEn");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "字".repeat(121), "CN-BJ", null, null, null, null)), "nameZh");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-ZZ", null, null, null, null)), "cityCode", "CITY_UNKNOWN");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "cn-bj", null, null, null, null)), "cityCode", "CITY_UNKNOWN");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", "91", "116.4", null, null)), "lat", "INVALID_GEO");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", "-90.5", "116.4", null, null)), "lat", "INVALID_GEO");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", "39.9", "-181", null, null)), "lng", "INVALID_GEO");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", "39.9", null, null, null)), "lng"); // 经纬成对
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", null, null,
                "[" + OPEN_ONE + "," + OPEN_ONE + "," + OPEN_ONE + "," + OPEN_ONE + ","
                        + OPEN_ONE + "," + OPEN_ONE + "," + OPEN_ONE + "," + OPEN_ONE + "]", null)), "openHours");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", null, null,
                "[{\"day\":\"Funday\",\"open\":\"09:00\",\"close\":\"17:00\"}]", null)), "openHours");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", null, null,
                "[{\"day\":\"Mon\",\"open\":\"25:61\",\"close\":\"17:00\"}]", null)), "openHours");
        assertFieldError(post("/attractions", attrJson("ok-x", "E", "Z", "CN-BJ", null, null, null, "p".repeat(201))), "ticketPriceNote");

        // 边界合法：lat/lng 双双缺省 + 恰好 90/180
        Resp ok = post("/attractions", attrJson("edge-ok", "E", "Z", "CN-BJ", "90", "-180", "[" + OPEN_ONE + "]", null));
        assertThat(ok.status()).as(ok.body()).isEqualTo(201);
        Resp okNull = post("/attractions", attrJson("edge-null", "E", null, "CN-BJ", null, null, null, null));
        assertThat(okNull.status()).as(okNull.body()).isEqualTo(201); // nameZh 可空（NULL 列）
    }

    /** improve-guide-practical-info tasks 1.2/2.3：R6 transport 行 + admin 读写往返（S2.7）。 */
    private static final String TR_METRO = "{\"mode\":\"metro\",\"line\":\"Line 1\",\"station\":\"Wangfujing\"}";

    @Test
    @DisplayName("R6 transport：mode 枚举/元素形态/条数/项长；创建带值、PATCH 覆盖、null 清空落 NULL")
    void r6_transportFieldAndRoundTrip() throws Exception {
        loginAsOperator();
        String base = attrJson("t-x", "E", "Z", "CN-BJ", null, null, null, null);
        assertFieldError(post("/attractions", withTags(base, "\"transport\":[{\"mode\":\"helicopter\"}]")), "transport");
        assertFieldError(post("/attractions", withTags(base, "\"transport\":[\"metro\"]")), "transport"); // 元素非对象
        assertFieldError(post("/attractions", withTags(base, "\"transport\":["
                + String.join(",", java.util.Collections.nCopies(7, TR_METRO)) + "]")), "transport"); // ≤6 项
        assertFieldError(post("/attractions", withTags(base,
                "\"transport\":[{\"mode\":\"metro\",\"line\":\"" + "L".repeat(81) + "\"}]")), "transport");
        assertFieldError(post("/attractions", withTags(base,
                "\"transport\":[{\"mode\":\"metro\",\"note\":\"" + "n".repeat(201) + "\"}]")), "transport");

        Resp created = post("/attractions", withTags(base, "\"transport\":[" + TR_METRO + "]"));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created.body()).path("id").asText();
        assertThat(json(get("/attractions/" + id).body()).path("transport").get(0).path("station").asText())
                .isEqualTo("Wangfujing");

        Resp patched = patch("/attractions/" + id, "{\"transport\":[{\"mode\":\"ferry\",\"line\":\"Night ferry\"}]}");
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        assertThat(json(patched.body()).path("transport").get(0).path("mode").asText()).isEqualTo("ferry");

        Resp cleared = patch("/attractions/" + id, "{\"transport\":null}");
        assertThat(cleared.status()).as(cleared.body()).isEqualTo(200);
        assertThat(json(cleared.body()).path("transport").isNull()).isTrue(); // admin 视图 null=未配置，不归一
        assertThat(jdbc.queryForObject("SELECT transport FROM attractions WHERE id = ?", String.class, id)).isNull();
        // 只传 transport 不得连带改写其它列（PATCH 局部性）
        assertThat(json(cleared.body()).path("nameEn").asText()).isEqualTo("E");

        Resp minimal = post("/attractions", withTags(attrJson("t-min", "E", "Z", "CN-BJ", null, null, null, null),
                "\"transport\":[{\"mode\":\"walk\"}]")); // line/station/note 全缺省合法
        assertThat(minimal.status()).as(minimal.body()).isEqualTo(201);
    }

    /** 攻略体：单字段篡改模板（sourceLinks 恒给合法值，该字段自身违规走 guideSrc）。 */
    private static String guideJson(String attrId, String field, String value) {
        return "{\"attractionId\":\"" + attrId + "\",\"" + field + "\":" + value
                + ",\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}";
    }

    private static String guideSrc(String attrId, String sourceLinksJson) {
        return "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# ok\",\"sourceLinks\":" + sourceLinksJson + "}";
    }

    /** 在合法 JSON 对象体尾部追加字段。 */
    private static String withTags(String body, String tailFieldJson) {
        return body.substring(0, body.length() - 1) + "," + tailFieldJson + "}";
    }

    @Test
    @DisplayName("R6 攻略矩阵：bodyMd 码点、docsRequired/checklist 条数与项长、sourceLinks 条数/https/题长、notes 长度、未知键、存在性先行 404")
    void r6_guideFieldMatrix() throws Exception {
        loginAsOperator();
        String attr = json(post("/attractions", attrBody("r6-g-attr")).body()).path("id").asText();

        assertFieldError(post("/guides", guideJson(attr, "bodyMd", "\"" + "x".repeat(20001) + "\"")), "bodyMd");
        assertFieldError(post("/guides", guideJson(attr, "requiresBooking", "\"yes\"")), "requiresBooking");
        assertFieldError(post("/guides", guideJson(attr, "docsRequired",
                "[\"" + "d\",\"".repeat(10) + "d\"]")), "docsRequired");
        assertFieldError(post("/guides", guideJson(attr, "checklist",
                "[\"" + "字".repeat(201) + "\"]")), "checklist");
        assertFieldError(post("/guides", guideJson(attr, "passportChannelNote", "\"" + "p".repeat(501) + "\"")), "passportChannelNote");
        assertFieldError(post("/guides", guideJson(attr, "paymentNote", "\"" + "p".repeat(501) + "\"")), "paymentNote");
        assertFieldError(post("/guides", guideJson(attr, "lastVerifiedAt", "\"not-a-date\"")), "lastVerifiedAt");

        String link = "{\"title\":\"t\",\"url\":\"https://t.test\"}";
        assertFieldError(post("/guides", guideSrc(attr, "[" + link + "," + link + "," + link + ","
                + link + "," + link + "," + link + "]")), "sourceLinks"); // 6 条 > 5
        assertFieldError(post("/guides", guideSrc(attr,
                "[{\"title\":\"t\",\"url\":\"http://insecure.test\"}]")), "sourceLinks"); // 非 https
        assertFieldError(post("/guides", guideSrc(attr,
                "[{\"title\":\"" + "t".repeat(81) + "\",\"url\":\"https://t.test\"}]")), "sourceLinks"); // title > 80
        assertFieldError(post("/guides", guideSrc(attr, "\"just-a-string\"")), "sourceLinks"); // 类型错

        // 未知键 → UNKNOWN_FIELD（全局判定顺序：先于业务校验）
        Resp unk = post("/guides", "{\"attractionId\":\"" + attr + "\",\"zzz\":1}");
        assertThat(unk.status()).isEqualTo(400);
        assertThat(json(unk.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        // 存在性先行：attractionId 不存在 → 404 NOT_FOUND（不是业务 400）
        Resp ghost = post("/guides", guideBody(UUID.randomUUID().toString()));
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asText()).isEqualTo("NOT_FOUND");

        // 边界合法：20000 码点 bodyMd、10 docs、15 checklist、5 links、500/500/notes 等长
        Resp ok = post("/guides", "{\"attractionId\":\"" + attr + "\",\"bodyMd\":\"" + "x".repeat(20000) + "\","
                + "\"docsRequired\":[\"" + "d\",\"".repeat(9) + "d\"],"
                + "\"checklist\":[\"" + "c\",\"".repeat(14) + "c\"],"
                + "\"passportChannelNote\":\"" + "p".repeat(500) + "\",\"paymentNote\":\"" + "p".repeat(500) + "\","
                + "\"sourceLinks\":[" + link + "," + link + "," + link + "," + link + "," + link + "]}");
        assertThat(ok.status()).as(ok.body()).isEqualTo(201);
    }

    @Test
    @DisplayName("R6 卡矩阵+生命周期：scenarioTag 枚举、title 码点、发布闸门复用、发布后公开读即刻可见、状态机复用（p→p 409）")
    void r6_cardMatrixAndLifecycle() throws Exception {
        loginAsOperator();
        assertFieldError(post("/scene-cards", "{\"slug\":\"c1\",\"title\":\"T\",\"bodyMd\":\"b\","
                + "\"scenarioTag\":\"sleeping\",\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}"), "scenarioTag");
        assertFieldError(post("/scene-cards", "{\"slug\":\"c1\",\"title\":\"" + "字".repeat(121) + "\","
                + "\"bodyMd\":\"b\",\"scenarioTag\":\"other\","
                + "\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}"), "title");

        // 闸门复用：空 bodyMd 不可发布
        String emptyCard = json(post("/scene-cards", "{\"slug\":\"c-empty\",\"title\":\"T\",\"bodyMd\":\"\","
                + "\"scenarioTag\":\"other\",\"sourceLinks\":[{\"title\":\"t\",\"url\":\"https://t.test\"}]}")
                .body()).path("id").asText();
        Resp gate = post("/scene-cards/" + emptyCard + "/publish", "{}");
        assertThat(gate.status()).isEqualTo(400);
        assertThat(json(gate.body()).path("code").asText()).isEqualTo("PUBLISH_GATE_FAILED");

        // 正卡：上架 → 公开读 200 + 卡侧 outbox UPSERT v1 → 重复 publish 409（状态机复用 GUIDE_STATE_CONFLICT 码）
        Resp created = post("/scene-cards", cardBody("paying-in-china"));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String cardId = json(created.body()).path("id").asText();
        Resp pub = post("/scene-cards/" + cardId + "/publish", "{}");
        assertThat(pub.status()).as(pub.body()).isEqualTo(200);
        assertThat(json(pub.body()).path("status").asText()).isEqualTo("published");
        Resp open = send("GET", "/api/v1/scene-cards/paying-in-china");
        assertThat(open.status()).isEqualTo(200);
        assertThat(json(open.body()).path("scenarioTag").asText()).isEqualTo("payment");
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'card' AND sourceId = ?"
                + " AND op = 'UPSERT' AND version = 1", cardId)).isEqualTo(1);
        assertThat(post("/scene-cards/" + cardId + "/publish", "{}").status()).isEqualTo(409);

        // 下架 → 公开读回到 404 字节一致 + outbox DELETE（S7.2 卡侧）
        assertThat(post("/scene-cards/" + cardId + "/offline", "{}").status()).isEqualTo(200);
        Resp gone = send("GET", "/api/v1/scene-cards/paying-in-china");
        assertThat(gone.status()).isEqualTo(404);
        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'card' AND sourceId = ?"
                + " AND op = 'DELETE'", cardId)).isEqualTo(1);
    }

    @Test
    @DisplayName("R6 分类学与载荷防线：tag name≤40/slug 形态/表内唯一 409；admin 体 >64KB → 413 PAYLOAD_TOO_LARGE")
    void r6_taxonomyAndPayloadCap() throws Exception {
        loginAsOperator();
        Resp t = post("/tags", "{\"name\":\"History\",\"slug\":\"history\"}");
        assertThat(t.status()).as(t.body()).isEqualTo(201);
        assertThat(json(t.body()).path("slug").asText()).isEqualTo("history");
        Resp dup = post("/tags", "{\"name\":\"Other\",\"slug\":\"history\"}");
        assertThat(dup.status()).isEqualTo(409);
        assertThat(json(dup.body()).path("code").asText()).isEqualTo("SLUG_TAKEN");
        assertFieldError(post("/tags", "{\"name\":\"" + "n".repeat(41) + "\",\"slug\":\"x1\"}"), "name");
        assertFieldError(post("/tags", "{\"name\":\"N\",\"slug\":\"Bad_Slug\"}"), "slug");

        // 景点挂标签（tags 传 slug 数组）；未知 tag → TAG_UNKNOWN
        assertFieldError(post("/attractions", withTags(attrBody("tagged-a"), "\"tags\":[\"ghost\"]")), "tags", "TAG_UNKNOWN");
        Resp tagged = post("/attractions", withTags(attrBody("tagged-b"), "\"tags\":[\"history\"]"));
        assertThat(tagged.status()).as(tagged.body()).isEqualTo(201);

        // >64KB → 413（先于 JSON 解析/UNKNOWN_FIELD，全局契约）
        String fat = "{\"name\":\"N\",\"slug\":\"fat\",\"junk\":\"" + "y".repeat(70 * 1024) + "\"}";
        Resp big = post("/tags", fat);
        assertThat(big.status()).isEqualTo(413);
        assertThat(json(big.body()).path("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    @DisplayName("M-7 R6 coverUrl scheme 白名单：javascript:/data: ⇒ 400 field=coverUrl（创建与 PATCH 同口径），https 回归")
    void coverUrlMustBeHttps() throws Exception {
        loginAsOperator();
        String slug = "attr-" + UUID.randomUUID().toString().substring(0, 8);
        for (String bad : new String[]{"javascript:alert(1)", "data:image/png;base64,AAAA"}) {
            assertFieldError(post("/attractions", attrBody(slug).replace("https://cdn.test/a.jpg", bad)), "coverUrl");
        }
        Resp created = post("/attractions", attrBody(slug));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created.body()).path("id").asText();
        assertFieldError(patch("/attractions/" + id, "{\"coverUrl\":\"data:text/html,x\"}"), "coverUrl");
        assertThat(patch("/attractions/" + id, "{\"coverUrl\":\"https://cdn.test/b.jpg\"}").status()).isEqualTo(200);
    }
}

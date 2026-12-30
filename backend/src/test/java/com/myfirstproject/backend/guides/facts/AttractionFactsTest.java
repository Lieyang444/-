package com.myfirstproject.backend.guides.facts;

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
 * R13/R14 三端点契约（S13.1–S13.7、S14.1–S14.8）。值形状矩阵在 {@link ImportValidatorTest}（纯函数轨），
 * 本类只管 HTTP 面：判定序、整批零写入、幂等、终态、零自动发布、零外泄。
 *
 * <p>快照用仓库 fixture（与生产作业同一目录约定），故"证据子串门"在这条轨上是真的读盘。
 */
class AttractionFactsTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String OTA_SHELL = "fixture/ota__you.ctrip.com__sight__beijing1__1.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots")
            .read(OFFICIAL).orElseThrow().sha256();
    private static final String SHA_OTA = new SnapshotStore("docs/collect/snapshots")
            .read(OTA_SHELL).orElseThrow().sha256();

    private String access;
    private String sub;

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
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private Integer count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private static List<String> fieldErr(JsonNode body, String key) {
        List<String> out = new java.util.ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path(key).asText()));
        return out;
    }

    private static void assertFieldErr(Resp r, String field) {
        assertFieldErr(r, field, null);
    }

    private static void assertFieldErr(Resp r, String field, String code) {
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldErr(n, "field")).contains(field);
        if (code != null) {
            assertThat(fieldErr(n, "code")).contains(code);
        }
    }

    /** 景点＋攻略（draft）——采纳面必须有 guide 行，故造候选一律成对造。 */
    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "fact-" + UUID.randomUUID().toString().substring(0, 8);
        Resp a = sendBody("POST", ADMIN + "/attractions",
                "{\"slug\":\"" + slug + "\",\"nameEn\":\"Old Palace\",\"cityCode\":\"CN-BJ\"}",
                "authorization", "Bearer " + access);
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        String attrId = json(a.body()).path("id").asText();
        Resp g = sendBody("POST", ADMIN + "/guides",
                "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\\nBring docs.\","
                        + "\"sourceLinks\":[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                        + "\"lastVerifiedAt\":\"" + TODAY + "\"}",
                "authorization", "Bearer " + access);
        assertThat(g.status()).as(g.body()).isEqualTo(201);
        return new String[]{attrId, json(g.body()).path("id").asText()};
    }

    /** 一条通过全部闸门的候选（默认对齐到 attrId；{@code fields} 由调用方给 JSON 片段）。 */
    private static String candidate(String attractionId, String fields) {
        return "{\"attractionId\":\"" + attractionId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/visit/hours.html\","
                + "\"sourceTitle\":\"参观服务_故宫博物院\",\"capturedAt\":\"2026-01-05T01:02:03.456Z\","
                + "\"snapshotPath\":\"" + OFFICIAL + "\",\"snapshotSha\":\"" + SHA + "\","
                + "\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    private static String importBody(String... facts) {
        return "{\"facts\":[" + String.join(",", facts) + "]}";
    }

    private static final String HOURS_FIELDS = "{\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}}";

    /** 送一条（已拼好的）候选入库并返回其 id。幂等判据是快照，故同 JVM 内两条候选须用不同快照。 */
    private String importFact(String factJson) throws Exception {
        Resp r = post(FACTS + "/import", importBody(factJson));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("inserted").asInt()).as(r.body()).isEqualTo(1);
        return jdbc.queryForObject(
                "SELECT id FROM attraction_facts ORDER BY createdAt DESC, id DESC LIMIT 1", String.class);
    }

    private String importOne(String attrId, String fields) throws Exception {
        return importFact(candidate(attrId, fields));
    }

    /** 第二来源（OTA 壳页）的候选：证据只取壳页确有的一句话，用于在同用例里并存两条快照。 */
    private static String otaFact(String fields) {
        return "{\"sourceKind\":\"ota\","
                + "\"sourceUrl\":\"https://you.ctrip.com/sight/beijing1/1.html\","
                + "\"capturedAt\":\"2026-01-05T01:02:03.456Z\",\"snapshotPath\":\"" + OTA_SHELL + "\","
                + "\"snapshotSha\":\"" + SHA_OTA + "\",\"extractor\":\"run.mjs@test\","
                + "\"fields\":" + fields + "}";
    }

    /**
     * 业务面指纹：采纳/驳回前后比对这一个串，"零写入"才是逐字节的断言，而不是数行数蒙。
     * 含 updatedAt——任何偷偷的写都会留下时间戳；含 status/publishedAt——S14.2 的零自动发布靠它。
     */
    private String bizSnapshot(String attrId, String guideId) {
        return jdbc.queryForMap("SELECT nameEn, nameZh, description, ticketPriceNote, addressEn, openHours,"
                        + " lat, lng, status, createdAt, updatedAt FROM attractions WHERE id = ?", attrId)
                + "|" + jdbc.queryForMap("SELECT bodyMd, sourceLinks, lastVerifiedAt, status, publishedAt,"
                        + " updatedAt FROM attraction_guides WHERE id = ?", guideId);
    }

    // ===== S13.6 判定序与门 =====

    @Test
    @DisplayName("S13.6 无 token 401、非 operator 403、限流排在体解析之前（429 先于 MALFORMED）")
    void gateAndVerdictOrder() throws Exception {
        for (String p : new String[]{"/import", "/nope/accept", "/nope/reject"}) {
            Resp r = sendBody("POST", FACTS + p, "{}");
            assertThat(r.status()).as(p).isEqualTo(401);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");
        }
        loginAs("plain-" + UUID.randomUUID() + "@x.com"); // 已登录但不在 operator 白名单
        for (String p : new String[]{"/import", "/nope/accept", "/nope/reject"}) {
            Resp r = post(FACTS + p, "{}");
            assertThat(r.status()).as(p).isEqualTo(403);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("FORBIDDEN");
        }
        loginAsOperator();
        // admin 写桶（30/min）跑穿：坏 JSON 也要先撞 429，证明"门在解析之前"这条序没漂
        Resp last = null;
        for (int i = 0; i < 31; i++) {
            last = post(FACTS + "/import", "{not json");
        }
        assertThat(last.status()).as(last.body()).isEqualTo(429);
        assertThat(json(last.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
    }

    @Test
    @DisplayName("S13.1 顶层分诊：坏 JSON / 顶层多余键 / facts 空 / 超 50 条")
    void topLevelTriage() throws Exception {
        loginAsOperator();
        Resp malformed = post(FACTS + "/import", "{\"facts\":[");
        assertThat(malformed.status()).as(malformed.body()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");

        Resp unknown = post(FACTS + "/import", "{\"facts\":[],\"dryRun\":true}");
        assertThat(unknown.status()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp empty = post(FACTS + "/import", "{\"facts\":[]}");
        assertThat(empty.status()).as(empty.body()).isEqualTo(400);
        assertFieldErr(empty, "facts");

        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 51; i++) {
            many.append(i > 0 ? ",{}" : "{}");
        }
        Resp tooMany = post(FACTS + "/import", "{\"facts\":[" + many + "]}");
        assertThat(tooMany.status()).as(tooMany.body()).isEqualTo(400);
        assertFieldErr(tooMany, "facts", "TOO_MANY_FACTS");
        assertThat(count("SELECT COUNT(*) FROM attraction_facts")).isZero();
    }

    // ===== S13.2/S13.4 导入语义 =====

    @Test
    @DisplayName("S13.2/S13.7 导入只写候选表：业务列与攻略行逐字节不动，payloadJson 存 {value,evidence}")
    void importTouchesOnlyCandidates() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        Integer attrCountBefore = count("SELECT COUNT(*) FROM attractions");
        String updatedAtBefore = jdbc.queryForObject(
                "SELECT DATE_FORMAT(updatedAt, '%Y-%m-%d %H:%i:%s.%f') FROM attractions WHERE id = ?",
                String.class, pair[0]);

        String id = importOne(pair[0], HOURS_FIELDS);

        assertThat(json(post(FACTS + "/import", importBody(candidate(pair[0], HOURS_FIELDS))).body())
                .path("inserted").asInt()).as("重跑同快照：inserted 必为 0").isZero();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM attraction_facts WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("pending");
        assertThat(row.get("attractionId")).isEqualTo(pair[0]);
        assertThat(row.get("sourceKind")).isEqualTo("official");
        assertThat(row.get("extractor")).isEqualTo("run.mjs@test");
        JsonNode payload = json(String.valueOf(row.get("payloadJson")));
        assertThat(payload.path("openHours").path("evidence").asText()).isEqualTo("08:30 开馆");
        assertThat(payload.path("openHours").path("value").get(0).path("open").asText()).isEqualTo("08:30");

        assertThat(count("SELECT COUNT(*) FROM attractions")).isEqualTo(attrCountBefore);
        assertThat(jdbc.queryForObject(
                "SELECT DATE_FORMAT(updatedAt, '%Y-%m-%d %H:%i:%s.%f') FROM attractions WHERE id = ?",
                String.class, pair[0])).as("导入不得碰景点").isEqualTo(updatedAtBefore);
        assertThat(count("SELECT COUNT(*) FROM attraction_facts")).isEqualTo(1);
    }

    @Test
    @DisplayName("S13.4 重复导入＝200 且 inserted:0（不是 409），行数不变")
    void reimportIsIdempotentNotConflict() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        importOne(pair[0], HOURS_FIELDS);
        Resp again = post(FACTS + "/import", importBody(candidate(pair[0], HOURS_FIELDS)));
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(json(again.body())).isEqualTo(json("{\"inserted\":0,\"skipped\":1}"));
        assertThat(count("SELECT COUNT(*) FROM attraction_facts")).isEqualTo(1);
    }

    @Test
    @DisplayName("S13.2 任一条证据核验失败 → 整批 400 且零写入，违例一次报全")
    void oneBadFactRollsBackWholeBatch() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        String shaOta = new SnapshotStore("docs/collect/snapshots")
                .read(OTA_SHELL).orElseThrow().sha256();
        String hallucinated = "{\"sourceKind\":\"ota\","
                + "\"sourceUrl\":\"https://you.ctrip.com/sight/beijing1/1.html\","
                + "\"capturedAt\":\"2026-01-05T01:02:03.456Z\",\"snapshotPath\":\"" + OTA_SHELL + "\","
                + "\"snapshotSha\":\"" + shaOta + "\",\"extractor\":\"run.mjs@test\","
                + "\"fields\":{\"ticketPriceNote\":{\"value\":\"400 元\",\"evidence\":\"400 元\"}}}";
        Resp r = post(FACTS + "/import", importBody(candidate(pair[0], HOURS_FIELDS), hallucinated));
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(fieldErr(json(r.body()), "field"))
                .containsExactly("facts[1].fields.ticketPriceNote.evidence");
        assertThat(count("SELECT COUNT(*) FROM attraction_facts"))
                .as("第一条明明是好的也不许偷偷入库").isZero();
    }

    // ===== S14 采纳面 =====

    /** 四字段的富候选（每条 evidence 都是 fixture 里的原话，value 是提炼/译文——这正是设计意图）。 */
    private static final String RICH_FIELDS = """
            {"nameEn":{"value":"Palace Museum","evidence":"故宫博物院 · 参观服务"},
             "ticketPriceNote":{"value":"大门票 旺季 60 元 / 淡季 40 元","evidence":"大门票 旺季 60 元"},
             "addressEn":{"value":"No. 4 Jingshan Front St","evidence":"北京市东城区景山前街 4 号"},
             "openHours":{"value":[{"day":"Tue","open":"08:30","close":"17:00"}],"evidence":"08:30 开馆"}}""";

    /**
     * 带 {@code sourceLinks} 的候选。S14.4 落进 guide 的出处形是固定的
     * {@code {title: sourceTitle|host, url: sourceUrl}}——即"这条采集本身的出处"，
     * 故 apply 点名 sourceLinks 时读的是候选行的 sourceTitle/sourceUrl，而非候选值里的链接数组；
     * 但 S14.1「apply 内含候选里不存在的字段 → 400」仍要求候选真的声明过这个字段。
     */
    private static final String LINKS_FIELDS = """
            {"sourceLinks":{"value":[{"title":"故宫博物院 参观服务",\
            "url":"https://www.dpm.org.cn/visit/hours.html"}],\
            "evidence":"北京市东城区景山前街 4 号"},
             "ticketPriceNote":{"value":"大门票 旺季 60 元 / 淡季 40 元","evidence":"大门票 旺季 60 元"}}""";

    /** 未对齐候选（不给 attractionId）：实体对齐是人工动作，导入面允许、采纳面必拒（S14.3）。 */
    private static String unaligned(String fields) {
        return "{\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/visit/hours.html\","
                + "\"sourceTitle\":\"参观服务_故宫博物院\",\"capturedAt\":\"2026-01-05T01:02:03.456Z\","
                + "\"snapshotPath\":\"" + OFFICIAL + "\",\"snapshotSha\":\"" + SHA + "\","
                + "\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    private String col(String sql, Object... args) {
        String v = jdbc.queryForObject(sql, String.class, args);
        return v == null ? "~null~" : v;
    }

    @Test
    @DisplayName("S14.1/S14.2 采纳只写点名的列，status 与 publishedAt 逐字节不动")
    void acceptWritesOnlyNamedColumnsAndNeverPublishes() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        String id = importOne(pair[0], RICH_FIELDS);
        String attrStatus = col("SELECT status FROM attractions WHERE id = ?", pair[0]);
        String guideStatus = col("SELECT status FROM attraction_guides WHERE id = ?", pair[1]);
        String publishedAt = col(
                "SELECT IFNULL(DATE_FORMAT(publishedAt,'%Y-%m-%d %H:%i:%s.%f'),'~') FROM attraction_guides"
                        + " WHERE id = ?", pair[1]);

        Resp r = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()))
                .isEqualTo(json("{\"id\":\"" + id + "\",\"status\":\"accepted\",\"applied\":[\"openHours\"]}"));

        assertThat(json(col("SELECT openHours FROM attractions WHERE id = ?", pair[0])))
                .isEqualTo(json("[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}]"));
        assertThat(col("SELECT nameEn FROM attractions WHERE id = ?", pair[0])).as("没点名的列不碰")
                .isEqualTo("Old Palace");
        assertThat(col("SELECT ticketPriceNote FROM attractions WHERE id = ?", pair[0])).isEqualTo("~null~");
        assertThat(col("SELECT status FROM attractions WHERE id = ?", pair[0])).isEqualTo(attrStatus);
        assertThat(col("SELECT status FROM attraction_guides WHERE id = ?", pair[1])).isEqualTo(guideStatus);
        assertThat(col("SELECT IFNULL(DATE_FORMAT(publishedAt,'%Y-%m-%d %H:%i:%s.%f'),'~')"
                + " FROM attraction_guides WHERE id = ?", pair[1])).isEqualTo(publishedAt);
        assertThat(col("SELECT status FROM attraction_facts WHERE id = ?", id)).isEqualTo("accepted");
        assertThat(col("SELECT decidedBy FROM attraction_facts WHERE id = ?", id)).isEqualTo(sub);
        assertThat(col("SELECT appliedFields FROM attraction_facts WHERE id = ?", id))
                .isEqualTo("[\"openHours\"]");
    }

    @Test
    @DisplayName("S14.1/S14.8 采纳白名单：空数组、未准用名(rating)、候选缺值、复核日期缺失或在未来 → 400 零写入")
    void applyWhitelistGates() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        String id = importOne(pair[0], RICH_FIELDS);
        String before = bizSnapshot(pair[0], pair[1]);
        int outbox = count("SELECT COUNT(*) FROM index_outbox");

        Resp empty = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(empty.status()).as(empty.body()).isEqualTo(400);
        assertFieldErr(empty, "apply");

        // S14.8：rating 进得了候选（S13.3 允许），进不了采纳面；且 UNKNOWN_FIELD 排在字段校验之前
        Resp rating = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"rating\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(rating.status()).as(rating.body()).isEqualTo(400);
        assertThat(json(rating.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(json(rating.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("apply");

        Resp mixed = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"openHours\",\"lat\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(mixed.status()).as(mixed.body()).isEqualTo(400);
        assertThat(json(mixed.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");

        Resp absent = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"nameZh\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertFieldErr(absent, "nameZh");

        Resp future = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"" + TODAY.plusDays(1) + "\"}");
        assertFieldErr(future, "lastVerifiedAt");

        Resp noDate = post(FACTS + "/" + id + "/accept", "{\"apply\":[\"openHours\"]}");
        assertFieldErr(noDate, "lastVerifiedAt");

        assertThat(bizSnapshot(pair[0], pair[1])).as("五次误用一次都没落地").isEqualTo(before);
        assertThat(col("SELECT status FROM attraction_facts WHERE id = ?", id)).isEqualTo("pending");
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).as("被拒的采纳不许留索引残迹").isEqualTo(outbox);
    }

    @Test
    @DisplayName("S14.3 未对齐候选（attractionId 为 NULL）→ 400 FACT_NOT_MATCHED，绝不凭空落值")
    void unalignedCandidateCannotBeAccepted() throws Exception {
        loginAsOperator();
        String id = importFact(unaligned(HOURS_FIELDS));
        assertThat(col("SELECT IFNULL(attractionId,'~null~') FROM attraction_facts WHERE id = ?", id))
                .as("导入面允许悬着：实体对齐是人工的活").isEqualTo("~null~");

        Resp r = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertFieldErr(r, "attractionId", "FACT_NOT_MATCHED");

        assertThat(col("SELECT status FROM attraction_facts WHERE id = ?", id)).isEqualTo("pending");
        assertThat(count("SELECT COUNT(*) FROM attractions")).as("不得为落值而造景点").isZero();
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).as("没落值也不许入队").isZero();
    }

    @Test
    @DisplayName("S14.6 终态不可复决（accepted 与 rejected 双向 409 FACT_STATE_CONFLICT）、未知 id 404")
    void terminalStatesAreFinal() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        String accepted = importOne(pair[0], HOURS_FIELDS);
        assertThat(post(FACTS + "/" + accepted + "/accept",
                "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"" + TODAY + "\"}").status()).isEqualTo(200);

        String reAccept = "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"" + TODAY + "\"}";
        Resp a = post(FACTS + "/" + accepted + "/accept", reAccept);
        Resp b = post(FACTS + "/" + accepted + "/reject", "{\"reason\":\"改主意了\"}");
        for (Resp r : new Resp[] {a, b}) {
            assertThat(r.status()).as(r.body()).isEqualTo(409);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("FACT_STATE_CONFLICT");
        }

        String rejected = importFact(otaFact(
                "{\"description\":{\"value\":\"页面为无字段壳页\",\"evidence\":\"下载 App\"}}"));
        assertThat(post(FACTS + "/" + rejected + "/reject", "{\"reason\":\"来源无字段\"}").status())
                .isEqualTo(200);
        Resp c = post(FACTS + "/" + rejected + "/accept", reAccept);
        assertThat(c.status()).as(c.body()).as("驳回同样是终态").isEqualTo(409);
        assertThat(json(c.body()).path("code").asText()).isEqualTo("FACT_STATE_CONFLICT");

        String unknown = java.util.UUID.randomUUID().toString();
        Resp d = post(FACTS + "/" + unknown + "/accept", reAccept);
        Resp e = post(FACTS + "/" + unknown + "/reject", "{\"reason\":\"x\"}");
        for (Resp r : new Resp[] {d, e}) {
            assertThat(r.status()).as(r.body()).isEqualTo(404);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("NOT_FOUND");
        }
        assertThat(col("SELECT status FROM attraction_facts WHERE id = ?", rejected))
                .as("409/404 都不得改状态").isEqualTo("rejected");
    }

    @Test
    @DisplayName("S14.4/S14.5 采纳的副作用面：出处追加＋复核章＋outbox 恰一次；零 PV、零 ai_query_log")
    void acceptSideEffectsAreExactlyTheContractedOnes() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        // 先发布：S7.1 末句 draft 态零入队（§3.5 把这条判据补进采纳面），本例要测的是"入队恰好一次"
        assertThat(post(ADMIN + "/attractions/" + pair[0] + "/publish", "{}").status()).isEqualTo(200);
        String id = importOne(pair[0], LINKS_FIELDS);
        int queued = count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'attraction'"
                + " AND sourceId = ? AND op = 'UPSERT'", pair[0]);
        int pv = count("SELECT COUNT(*) FROM page_view_stats");
        int log = count("SELECT COUNT(*) FROM ai_query_log");

        Resp r = post(FACTS + "/" + id + "/accept",
                "{\"apply\":[\"ticketPriceNote\",\"sourceLinks\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);

        assertThat(jdbc.queryForObject("SELECT lastVerifiedAt FROM attraction_guides WHERE id = ?",
                java.sql.Date.class, pair[1])).as("S14.4 复核章落在 guide 行").isEqualTo(java.sql.Date.valueOf(TODAY));
        JsonNode links = json(col("SELECT sourceLinks FROM attraction_guides WHERE id = ?", pair[1]));
        assertThat(links).as("原有 1 条 + 本次出处 1 条，仍受同一条 0–5 闸").hasSize(2);
        assertThat(links.get(1).path("title").asText()).isEqualTo("参观服务_故宫博物院");
        assertThat(links.get(1).path("url").asText()).isEqualTo("https://www.dpm.org.cn/visit/hours.html");
        assertThat(col("SELECT bodyMd FROM attraction_guides WHERE id = ?", pair[1]))
                .as("采纳不改正文").isEqualTo("# Visit\n\nBring docs.");

        assertThat(count("SELECT COUNT(*) FROM index_outbox WHERE sourceType = 'attraction'"
                + " AND sourceId = ? AND op = 'UPSERT'", pair[0])).as("S14.5 入队恰好一次")
                .isEqualTo(queued + 1);
        assertThat(count("SELECT COUNT(*) FROM page_view_stats")).as("采纳不是浏览，零 PV").isEqualTo(pv);
        assertThat(count("SELECT COUNT(*) FROM ai_query_log")).as("采纳不是问答").isEqualTo(log);
    }

    @Test
    @DisplayName("S14.6/S13.7 reject 只写候选自己；候选内容在任何读面上零外泄")
    void rejectIsZeroEffectAndCandidatesNeverLeak() throws Exception {
        loginAsOperator();
        String[] pair = mkAttractionWithGuide();
        String id = importOne(pair[0], RICH_FIELDS);
        String before = bizSnapshot(pair[0], pair[1]);
        int outbox = count("SELECT COUNT(*) FROM index_outbox");

        assertFieldErr(post(FACTS + "/" + id + "/reject", "{}"), "reason");
        assertFieldErr(post(FACTS + "/" + id + "/reject", "{\"reason\":\"" + "长".repeat(201) + "\"}"), "reason");

        Resp ok = post(FACTS + "/" + id + "/reject", "{\"reason\":\"来源已改版，值存疑\"}");
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        assertThat(json(ok.body())).isEqualTo(json("{\"id\":\"" + id
                + "\",\"status\":\"rejected\",\"reason\":\"来源已改版，值存疑\"}"));
        assertThat(col("SELECT rejectReason FROM attraction_facts WHERE id = ?", id))
                .isEqualTo("来源已改版，值存疑");
        assertThat(col("SELECT decidedBy FROM attraction_facts WHERE id = ?", id)).isEqualTo(sub);

        assertThat(bizSnapshot(pair[0], pair[1])).as("驳回面只动候选自己").isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).isEqualTo(outbox);

        // S13.7：候选只进后台。三条读面（公开列表/公开详情/后台详情）里连 sha、证据、快照路径的一个字都没有
        Resp list = send("GET", "/api/v1/attractions");
        Resp detail = send("GET", "/api/v1/admin/attractions/" + pair[0], "authorization", "Bearer " + access);
        Resp noQueue = send("GET", FACTS, "authorization", "Bearer " + access);
        assertThat(list.status()).isEqualTo(200);
        assertThat(detail.status()).isEqualTo(200);
        for (Resp r : new Resp[] {list, detail, noQueue}) {
            assertThat(r.body()).as("r=" + r.status() + " " + r.body())
                    .doesNotContain(SHA, "payloadJson", "snapshotSha", "evidence", "run.mjs@test",
                            "08:30 开馆");
        }
        assertThat(noQueue.status()).as("没有候选列表端点可拉").isNotEqualTo(200);
    }

}

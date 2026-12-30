package com.myfirstproject.backend.guides.facts;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.1/§3.2：{@code POST …/facts/auto-accept} 的白名单门与值级 diff。
 *
 * <p>两条断言各自钉住一处会死人的地方：
 * <ol>
 *   <li><b>§3.1 白名单门（D2）</b>：自动面白名单只有 {@code openHours / ticketPriceNote / addressEn /
 *       sourceLinks}。候选里出现 {@code description} 就整请求 400 {@code UNKNOWN_FIELD}、
 *       {@code fieldErrors[0].field} 直接点名那个字段——自由文本未经 A4 审核就进公开站是 Critical，
 *       "自动"不是它的例外通道。且必须逐列零写入。</li>
 *   <li><b>§3.2 值级 diff（D7 + D10）</b>：第二轮用<b>同一页面、字段值一字未动、{@code snapshotSha} 不同</b>
 *       的快照（{@code fixture/official__www.dpm.org.cn__visit-shajitter.txt} 只多一行天气小组件——
 *       这是 {@code docs/collect/runs/20261229T131042Z.md} §跨天对照里实测到的真实抖动）。
 *       用同 sha 测不到这个坑：实测 {@code sha} 逐日必变，若幂等只看 sha，每周都会白刷一遍重嵌成本。</li>
 * </ol>
 */
class AutoAcceptTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    /** 同一页、只多一行天气 ⇒ sha 变、事实一字未变（D10 的实测根因形状）。 */
    private static final String JITTER = "fixture/official__www.dpm.org.cn__visit-shajitter.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL).orElseThrow().sha256();
    private static final String SHA_JITTER = new SnapshotStore("docs/collect/snapshots").read(JITTER)
            .orElseThrow().sha256();
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"auto-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** 景点＋攻略成对造（S14：复核章只能落在 guide 行上）。 */
    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "auto-" + UUID.randomUUID().toString().substring(0, 8);
        Resp a = sendBody("POST", ADMIN + "/attractions",
                "{\"slug\":\"" + slug + "\",\"nameEn\":\"Old Palace\",\"cityCode\":\"CN-BJ\"}",
                "authorization", "Bearer " + access);
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        String attrId = json(a.body()).path("id").asText();
        Resp g = sendBody("POST", ADMIN + "/guides",
                "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\\nBring docs.\","
                        + "\"sourceLinks\":[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                        + "\"lastVerifiedAt\":\"2026-01-01\"}",
                "authorization", "Bearer " + access);
        assertThat(g.status()).as(g.body()).isEqualTo(201);
        return new String[] {attrId, json(g.body()).path("id").asText()};
    }

    /** 业务面逐列指纹：含 updatedAt/status/publishedAt ⇒ "零写入"与"零自动发布"都是逐字节断言。 */
    private String bizSnapshot(String attrId, String guideId) {
        return jdbc.queryForMap("SELECT nameEn, nameZh, description, ticketPriceNote, addressEn, openHours,"
                        + " lat, lng, status, createdAt, updatedAt FROM attractions WHERE id = ?", attrId)
                + "|" + jdbc.queryForMap("SELECT bodyMd, sourceLinks, lastVerifiedAt, status, publishedAt,"
                        + " updatedAt FROM attraction_guides WHERE id = ?", guideId);
    }

    private static String facts(String... items) {
        return "{\"facts\":[" + String.join(",", items) + "]}";
    }

    private static String candidate(String attractionId, String snapshotPath, String sha, String fields) {
        return "{\"attractionId\":\"" + attractionId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/Visit.html\",\"sourceTitle\":\"参观服务_故宫博物院\","
                + "\"capturedAt\":\"2026-12-29T13:10:42.000Z\",\"snapshotPath\":\"" + snapshotPath + "\","
                + "\"snapshotSha\":\"" + sha + "\",\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    /** 自动面白名单（D2）内的两条结构化事实。 */
    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"大门票 旺季 60 元\"}";
    private static final String STRUCTURED = "{" + OPEN + "," + PRICE + "}";
    /** 导入面收（S13.3 {@code FIELD_WHITELIST} 含 description），采纳/自动面不收（D2 / A4）。 */
    private static final String WITH_FREE_TEXT = "{" + OPEN + "," + PRICE
            + ",\"description\":{\"value\":\"未经审核的第三方散文\",\"evidence\":\"中国综合性博物馆\"}}";

    private String importFact(String factJson) throws Exception {
        Resp r = post(FACTS + "/import", facts(factJson));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("inserted").asInt()).as(r.body()).isEqualTo(1);
        return jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC, id DESC LIMIT 1",
                String.class);
    }

    private static String autoBody(String runId, String... ids) {
        List<String> quoted = new ArrayList<>();
        for (String id : ids) {
            quoted.add("\"" + id + "\"");
        }
        return "{\"ids\":[" + String.join(",", quoted) + "],\"runId\":\"" + runId + "\"}";
    }

    @Test
    void candidateCarryingFreeTextFieldIsRefusedWholeRequestWithZeroWrites() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String factId = importFact(candidate(ag[0], OFFICIAL, SHA, WITH_FREE_TEXT));

        String before = bizSnapshot(ag[0], ag[1]);
        int outboxBefore = count("SELECT COUNT(*) FROM index_outbox");

        Resp r = post(FACTS + "/auto-accept", autoBody("20261229T131042Z", factId));

        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(n.path("fieldErrors").get(0).path("field").asText())
                .as("点名到越界字段本身，不是笼统的 ids/apply").isEqualTo("description");
        assertThat(bizSnapshot(ag[0], ag[1])).as("A4 不被自动面旁路 ⇒ 逐列零写入").isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).isEqualTo(outboxBefore);
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).isZero();
        assertThat(json(r.body()).path("fieldErrors").get(0).path("message").asText()).contains("description");
    }

    @Test
    void unchangedValuesOnANewShaWriteNothingAndEnqueueNothing() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        // 发布后才谈得上入队（S7.1 末句 draft 态零入队，§3.5 把这条判据补进采纳面）。
        // publish 自己会入一行，所以基线按景点取，不写死全局数字。
        assertThat(post(ADMIN + "/attractions/" + ag[0] + "/publish", "{}").status()).isEqualTo(200);
        int queued = count("SELECT COUNT(*) FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ?", ag[0]);
        String first = importFact(candidate(ag[0], OFFICIAL, SHA, STRUCTURED));

        Resp run1 = post(FACTS + "/auto-accept", autoBody("run-1", first));
        assertThat(run1.status()).as(run1.body()).isEqualTo(200);
        assertThat(json(run1.body()).path("applied").asInt()).as(run1.body()).isEqualTo(2);
        assertThat(json(run1.body()).path("attractions").asInt()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).as("两条真写入 ⇒ 两行历史")
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ?", ag[0]))
                .as("同轮两条字段只入队一次（按景点）").isEqualTo(queued + 1);
        assertThat(jdbc.queryForObject("SELECT ticketPriceNote FROM attractions WHERE id = ?", String.class, ag[0]))
                .as("第一轮确实改写").isEqualTo("大门票 旺季 60 元，淡季 40 元");
        String afterFirst = bizSnapshot(ag[0], ag[1]);

        // 第二轮：同一页面、值一字未动、sha 因天气小组件而变——D10 实测的真实抖动形状
        String second = importFact(candidate(ag[0], JITTER, SHA_JITTER, STRUCTURED));
        Resp run2 = post(FACTS + "/auto-accept", autoBody("run-2", second));

        assertThat(run2.status()).as(run2.body()).isEqualTo(200);
        assertThat(json(run2.body()).path("applied").asInt()).as("值全同 ⇒ 零写入").isZero();
        assertThat(json(run2.body()).path("skipped").asInt()).as(run2.body()).isEqualTo(2);
        assertThat(bizSnapshot(ag[0], ag[1])).as("含 guide.lastVerifiedAt/updatedAt 在内逐列不动").isEqualTo(afterFirst);
        assertThat(count("SELECT COUNT(*) FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ?", ag[0]))
                .as("不入队 ⇒ 不白付重嵌成本").isEqualTo(queued + 1);
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).as("历史不被刷成噪声").isEqualTo(2);
    }
}

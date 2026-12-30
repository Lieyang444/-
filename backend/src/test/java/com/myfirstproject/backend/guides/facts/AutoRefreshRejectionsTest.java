package com.myfirstproject.backend.guides.facts;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.4：自动面的三条拒绝分支（与 R14 同口径）＋候选终态（design D10 ④）。
 *
 * <p>拒绝分支为什么要"照抄"人工面的判罚形状，而不是自创一套：作业侧同一批候选会先跑自动面、
 * 剩下没采纳的再进人工队列。两条通路对同一个输入给出不同的码，运营就得记两套规则，
 * 而误判的代价是"以为没人管"。故：
 * <ol>
 *   <li>候选不存在 → 404 {@code NOT_FOUND}，与 R14 S14.6（未知 {@code {id}}）同形；</li>
 *   <li>{@code attractionId} 为 {@code NULL}（新景点候选）→ 400 {@code VALIDATION_FAILED} +
 *       {@code fieldErrors.code=FACT_NOT_MATCHED}，与 S14.3 同形——<b>实体对齐是人工动作</b>，
 *       自动面既不按名称模糊匹配，也不许把它判成终态后悄悄丢掉（它必须留在 {@code pending} 等人）；</li>
 *   <li>{@code ids:[]} → 400 {@code VALIDATION_FAILED}，与 S14.1"空数组必为误用"同形，
 *       绝不能读成"这轮什么都不做，成功"。</li>
 * </ol>
 *
 * <p>终态那条是本项的真新行为：7 天节奏下 {@code snapshotSha} 逐周必变 ⇒ 每周新增 ~19 行候选。
 * "值未变所以什么都没写"的候选若留在 {@code pending}，人工队列按 ~19 行/周累积（一年 ~250 行噪声），
 * D10 ④ 直接落空。用户已裁（2026-12-29）扩展 {@code status} ENUM 增
 * {@code auto_applied}/{@code auto_skipped}——所以这里同时断言<b>人工通路那三个既有状态语义零改动</b>
 * （operator 采纳的仍然是 {@code accepted}），以及自动终态不许伪造人的签名痕迹
 * （{@code auto_skipped} 的 {@code decidedBy} 必须是 {@code NULL}）。
 */
class AutoRefreshRejectionsTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    /** 同一页、只多一行天气 ⇒ sha 变、事实一字未变（§3.2 用它测 D7 的值级 diff）。 */
    private static final String JITTER = "fixture/official__www.dpm.org.cn__visit-shajitter.txt";
    /** 第二条快照：壳页夹具，用来在同用例里并存"人工通路裁过的那一条"。 */
    private static final String OTA_SHELL = "fixture/ota__you.ctrip.com__sight__beijing1__1.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL).orElseThrow().sha256();
    private static final String SHA_JITTER = new SnapshotStore("docs/collect/snapshots").read(JITTER)
            .orElseThrow().sha256();
    private static final String SHA_OTA = new SnapshotStore("docs/collect/snapshots").read(OTA_SHELL)
            .orElseThrow().sha256();
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rej-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private String status(String factId) {
        return jdbc.queryForObject("SELECT status FROM attraction_facts WHERE id = ?", String.class, factId);
    }

    /** 景点＋攻略成对造（S14：复核章只能落在 guide 行上）。 */
    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "rej-" + UUID.randomUUID().toString().substring(0, 8);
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

    /** 业务面逐列指纹（含 updatedAt/status/publishedAt）⇒ "拒绝时零写入"是逐字节断言。 */
    private String bizSnapshot(String attrId, String guideId) {
        return jdbc.queryForMap("SELECT nameEn, nameZh, description, ticketPriceNote, addressEn, openHours,"
                        + " lat, lng, status, createdAt, updatedAt FROM attractions WHERE id = ?", attrId)
                + "|" + jdbc.queryForMap("SELECT bodyMd, sourceLinks, lastVerifiedAt, status, publishedAt,"
                        + " updatedAt FROM attraction_guides WHERE id = ?", guideId);
    }

    private static String facts(String... items) {
        return "{\"facts\":[" + String.join(",", items) + "]}";
    }

    private static String candidate(String attractionId, String sourceKind, String sourceUrl, String snapshotPath,
            String sha, String fields) {
        return "{" + (attractionId == null ? "" : "\"attractionId\":\"" + attractionId + "\",")
                + "\"sourceKind\":\"" + sourceKind + "\","
                + "\"sourceUrl\":\"" + sourceUrl + "\",\"sourceTitle\":\"参观服务_故宫博物院\","
                + "\"capturedAt\":\"2026-12-29T13:10:42.000Z\",\"snapshotPath\":\"" + snapshotPath + "\","
                + "\"snapshotSha\":\"" + sha + "\",\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    private static final String DPM_URL = "https://www.dpm.org.cn/Visit.html";
    private static final String OTA_URL = "https://you.ctrip.com/sight/beijing1/1.html";

    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"大门票 旺季 60 元\"}";
    private static final String STRUCTURED = "{" + OPEN + "," + PRICE + "}";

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

    /** 轮次表也必须是空的：拒写轮如果不留 refused 账还好说，但"什么都没发生"的轮次被记成 applied 就是假账。 */
    private void assertNothingHappened(String before, String[] ag) {
        assertThat(bizSnapshot(ag[0], ag[1])).as("业务面逐列零写入").isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).as("零入队 ⇒ 零重嵌").isZero();
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).as("历史零行").isZero();
        assertThat(count("SELECT COUNT(*) FROM attraction_refresh_run")).as("轮次表也不许记成功轮").isZero();
    }

    @Test
    void unknownCandidateIdIsRefusedWithTheR14ShapeAndZeroWrites() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String real = importFact(candidate(ag[0], "official", DPM_URL, OFFICIAL, SHA, STRUCTURED));
        String before = bizSnapshot(ag[0], ag[1]);

        // 混合轮：真候选在前、不存在的 id 在后 ⇒ 404 必须发生在计划阶段，真候选一个字都不能被写
        Resp r = post(FACTS + "/auto-accept",
                autoBody("20261229T131042Z", real, UUID.randomUUID().toString()));

        assertThat(r.status()).as(r.body()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asText()).as("与 R14 S14.6 未知 {id} 同形").isEqualTo("NOT_FOUND");
        assertNothingHappened(before, ag);
        assertThat(status(real)).as("同轮那条真候选仍待裁——不因为同伴 404 就被顺手改掉")
                .isEqualTo("pending");
    }

    @Test
    void unalignedCandidateIsRefusedLikeS14AndStaysInTheManualQueue() throws Exception {
        loginAsOperator();
        // 新景点候选：导入面允许 attractionId 缺席（S14.3 的输入态），自动面必须把它退回人工
        String unaligned = importFact(candidate(null, "official", DPM_URL, OFFICIAL, SHA, STRUCTURED));
        String[] ag = mkAttractionWithGuide();
        String before = bizSnapshot(ag[0], ag[1]);

        Resp r = post(FACTS + "/auto-accept", autoBody("run-1", unaligned));

        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(n.path("fieldErrors").get(0).path("field").asText()).isEqualTo("attractionId");
        assertThat(n.path("fieldErrors").get(0).path("code").asText())
                .as("与 S14.3 同形：不自创 auto 专用码，复用既有的 FACT_NOT_MATCHED")
                .isEqualTo("FACT_NOT_MATCHED");
        assertThat(count("SELECT COUNT(*) FROM attractions")).as("绝不按名称模糊匹配、也不凭标题建景点").isOne();
        assertNothingHappened(before, ag);
        assertThat(status(unaligned)).as("未对齐候选留在 pending——它是等人的活，不是自动面的产出")
                .isEqualTo("pending");
    }

    @Test
    void emptyIdArrayIsARefusalNotAnEmptySuccessfulRound() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String before = bizSnapshot(ag[0], ag[1]);

        Resp r = post(FACTS + "/auto-accept", "{\"ids\":[],\"runId\":\"run-1\"}");

        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("ids");
        assertNothingHappened(before, ag);
    }

    @Test
    void autoAppliedAndAutoSkippedCandidatesLeaveTheManualQueue() throws Exception {
        loginAsOperator();
        String[] a = mkAttractionWithGuide();
        String[] b = mkAttractionWithGuide();
        // 两条都发布：S7.1 末句 draft 态零入队（§3.5 补的判据），不发布就把"入队一次"的断言测成了空断言
        assertThat(post(ADMIN + "/attractions/" + a[0] + "/publish", "{}").status()).isEqualTo(200);
        assertThat(post(ADMIN + "/attractions/" + b[0] + "/publish", "{}").status()).isEqualTo(200);

        String applied = importFact(candidate(a[0], "official", DPM_URL, OFFICIAL, SHA, STRUCTURED));
        String manual = importFact(candidate(b[0], "ota", OTA_URL, OTA_SHELL, SHA_OTA,
                "{\"description\":{\"value\":\"页面为无字段壳页\",\"evidence\":\"下载 App\"}}"));

        Resp m = post(FACTS + "/" + manual + "/accept",
                "{\"apply\":[\"description\"],\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(m.status()).as(m.body()).isEqualTo(200);
        assertThat(status(manual)).as("D10 ① 收窄后的承诺：人工通路那三个状态的语义一字未动")
                .isEqualTo("accepted");
        int outboxAfterManual = count("SELECT COUNT(*) FROM index_outbox");   // 人工采纳 b 自己入的队，别记到自动面头上

        Resp run1 = post(FACTS + "/auto-accept", autoBody("run-1", applied));
        assertThat(run1.status()).as(run1.body()).isEqualTo(200);
        assertThat(json(run1.body()).path("applied").asInt()).as(run1.body()).isEqualTo(2);
        assertThat(status(applied)).as("自动采纳落 auto_applied，不借用 accepted（否则自动量混进人工统计）")
                .isEqualTo("auto_applied");
        assertThat(jdbc.queryForObject("SELECT appliedFields FROM attraction_facts WHERE id = ?",
                String.class, applied))
                .as("应用了哪些字段沿用人工面那一份记法，审计口径不变").contains("openHours").contains("ticketPriceNote");
        assertThat(count("SELECT COUNT(*) FROM index_outbox"))
                .as("自动采纳照样入队一次（D3 复用同一条实现，不另开路径）").isEqualTo(outboxAfterManual + 1);

        String skipped = importFact(candidate(a[0], "official", DPM_URL, JITTER, SHA_JITTER, STRUCTURED));
        Resp run2 = post(FACTS + "/auto-accept", autoBody("run-2", skipped));
        assertThat(run2.status()).as(run2.body()).isEqualTo(200);
        assertThat(json(run2.body()).path("applied").asInt()).isZero();
        assertThat(json(run2.body()).path("skipped").asInt()).isEqualTo(2);
        assertThat(status(skipped)).as("值未变的候选也落终态：否则它以 ~19 行/周常驻人工队列").isEqualTo("auto_skipped");

        Map<String, Object> trail = jdbc.queryForMap("SELECT appliedFields, appliedAt, decidedBy"
                + " FROM attraction_facts WHERE id = ?", skipped);
        assertThat(trail.get("appliedFields")).as("什么都没应用 ⇒ appliedFields 不许被凭空填上").isNull();
        assertThat(trail.get("decidedBy")).as("没有任何人裁过它 ⇒ 不许冒充 operator 签名").isNull();

        assertThat(count("SELECT COUNT(*) FROM attraction_facts WHERE status = 'pending'"))
                .as("人工待审队列行数零增长（D10 ④ 的全部目的）").isZero();
        assertThat(count("SELECT COUNT(*) FROM attraction_facts")).as("候选行都还在，只是不再待审").isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM index_outbox"))
                .as("run-2 零入队 ⇒ 不白付重嵌成本").isEqualTo(outboxAfterManual + 1);
    }
}

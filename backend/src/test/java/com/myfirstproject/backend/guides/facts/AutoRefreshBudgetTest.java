package com.myfirstproject.backend.guides.facts;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.3（design D4）：预算门在**服务端**判，超限整轮零写入。
 *
 * <p>这条门的全部价值都在"整轮"两个字里。备选方案（预算只在作业侧算、后端逐条写）死于同一个理由：
 * 20 次请求写到第 15 次才发现超预算，中间 14 次已经污染线上。所以本类三条断言全都同时问两句
 * ——「这一轮被拒了吗」和「**没被点到的那个景点**也被写了吗」。后者才是 D4 选 ③ 的唯一理由，
 * 漏了它，逐条实现的代码同样能过前一条断言。
 *
 * <p>预算数值本身（U2）要 §6.2 实测后才定，本类不测终值、只测门的形状：数值经 Environment
 * 每请求现读（判例 {@code app.admin.user-ids}／{@code setAdminUserIds}），故用例可自行置顶覆盖，
 * 不必为每种预算各起一个 Spring 上下文。
 */
class AutoRefreshBudgetTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String JITTER = "fixture/official__www.dpm.org.cn__visit-shajitter.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL).orElseThrow().sha256();
    private static final String SHA_JITTER = new SnapshotStore("docs/collect/snapshots").read(JITTER)
            .orElseThrow().sha256();

    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"大门票 旺季 60 元\"}";
    private static final String TWO_FIELDS = "{" + OPEN + "," + PRICE + "}";
    private static final String ONE_FIELD = "{" + PRICE + "}";

    private String access;

    /**
     * 属性源挂进的是<b>共享 Spring 上下文</b>的 {@code Environment}，不是本用例的私有状态：
     * 上下文按配置缓存、跨测试类复用，留着它下一个碰 auto-accept 的类就会拿到 {@code per-attraction=1}
     * 这种专为反例设的值，莫名其妙 409（§3.4 实跑到：{@code AutoRefreshRejectionsTest} 正常轮被顶成
     * {@code AUTO_REFRESH_BUDGET_EXCEEDED}）。红不红取决于类执行顺序，那就是隐藏 flake。
     */
    @AfterEach
    void removeBudgetOverrides() {
        var sources = environment.getPropertySources();
        if (sources.contains("autoRefreshBudget")) {
            sources.remove("autoRefreshBudget");
        }
    }

    /** 每请求现读 ⇒ 覆盖即生效，不需要 @SpringBootTest(properties) 各起一个上下文。 */
    private void budget(int perAttraction, int global) {
        var sources = environment.getPropertySources();
        if (sources.contains("autoRefreshBudget")) {
            sources.remove("autoRefreshBudget");
        }
        sources.addFirst(new MapPropertySource("autoRefreshBudget", Map.of(
                "app.auto-refresh.budget.per-attraction-fields", perAttraction,
                "app.auto-refresh.budget.global-fields", global)));
    }

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"budget-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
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

    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "budget-" + UUID.randomUUID().toString().substring(0, 8);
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

    /** 业务面逐列指纹：同 AutoAcceptTest，"零写入"必须是逐字节断言而不是数行数。 */
    private String bizSnapshot(String attrId, String guideId) {
        return jdbc.queryForMap("SELECT nameEn, nameZh, description, ticketPriceNote, addressEn, openHours,"
                        + " lat, lng, status, createdAt, updatedAt FROM attractions WHERE id = ?", attrId)
                + "|" + jdbc.queryForMap("SELECT bodyMd, sourceLinks, lastVerifiedAt, status, publishedAt,"
                        + " updatedAt FROM attraction_guides WHERE id = ?", guideId);
    }

    private static String candidate(String attractionId, String snapshotPath, String sha, String fields) {
        return "{\"attractionId\":\"" + attractionId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/Visit.html\",\"sourceTitle\":\"参观服务_故宫博物院\","
                + "\"capturedAt\":\"2026-12-29T13:10:42.000Z\",\"snapshotPath\":\"" + snapshotPath + "\","
                + "\"snapshotSha\":\"" + sha + "\",\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    /**
     * 一个证据页只能有一条候选（R13 S13.4 {@code UNIQUE(snapshotSha)} 幂等），所以"一轮两个景点"
     * 必须真的有两份证据。这里用同一页面的两份实测抖动文件（OFFICIAL 与 JITTER：后者只多一行
     * 天气小组件），事实文本一致、sha 不同——这同时也是 §1.2 实测到的真实形状。
     */
    private String importFact(String attractionId, String snapshotPath, String sha, String fields) throws Exception {
        Resp r = post(FACTS + "/import", "{\"facts\":[" + candidate(attractionId, snapshotPath, sha, fields) + "]}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("inserted").asInt()).as(r.body()).isEqualTo(1);
        return jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC, id DESC LIMIT 1",
                String.class);
    }

    private static String autoBody(String runId, List<String> ids) {
        List<String> quoted = new ArrayList<>();
        ids.forEach(id -> quoted.add("\"" + id + "\""));
        return "{\"ids\":[" + String.join(",", quoted) + "],\"runId\":\"" + runId + "\"}";
    }

    @Test
    void oneAttractionOverThePerAttractionBudgetRefusesEveryAttractionInTheRound() throws Exception {
        loginAsOperator();
        budget(1, 80);   // 单景点每轮最多 1 个字段
        String[] a = mkAttractionWithGuide();
        String[] b = mkAttractionWithGuide();
        String factA = importFact(a[0], OFFICIAL, SHA, TWO_FIELDS);   // 2 个字段 ⇒ 越界
        String factB = importFact(b[0], JITTER, SHA_JITTER, ONE_FIELD);   // 1 个字段 ⇒ 单看它该放行

        String beforeA = bizSnapshot(a[0], a[1]);
        String beforeB = bizSnapshot(b[0], b[1]);
        int outboxBefore = count("SELECT COUNT(*) FROM index_outbox");

        Resp r = post(FACTS + "/auto-accept", autoBody("20261229T131042Z", List.of(factA, factB)));

        assertThat(r.status()).as(r.body()).isEqualTo(409);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("AUTO_REFRESH_BUDGET_EXCEEDED");
        assertThat(n.path("data").path("budget").asInt()).as("拒的是哪道预算，要给数值").isEqualTo(1);
        assertThat(n.path("data").path("attempted").asInt()).as("想改多少，也给数值").isEqualTo(2);
        assertThat(n.path("data").path("scope").asText()).isEqualTo("perAttraction");

        assertThat(bizSnapshot(a[0], a[1])).as("越界的那个景点零写入").isEqualTo(beforeA);
        assertThat(bizSnapshot(b[0], b[1])).as("D4 的全部理由：没越界的景点也一个字节不写").isEqualTo(beforeB);
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).as("零写入 ⇒ 零入队，不白付重嵌成本")
                .isEqualTo(outboxBefore);
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).isZero();
        assertThat(count("SELECT COUNT(*) FROM attraction_facts WHERE status = 'pending'"))
                .as("整轮拒写不许把候选顺手改掉状态").isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT outcome FROM attraction_refresh_run ORDER BY attractionId", String.class))
                .as("拒写本身要留账（D8 的连续拒写次数靠它）").containsExactly("refused", "refused");
    }

    @Test
    void globalBudgetOverrunRefusesEvenTheCandidatesThatFitOnTheirOwn() throws Exception {
        loginAsOperator();
        budget(4, 2);    // 单景点够宽，全局只给 2 个字段
        String[] a = mkAttractionWithGuide();
        String[] b = mkAttractionWithGuide();
        String factA = importFact(a[0], OFFICIAL, SHA, TWO_FIELDS);
        String factB = importFact(b[0], JITTER, SHA_JITTER, TWO_FIELDS);

        String beforeA = bizSnapshot(a[0], a[1]);
        String beforeB = bizSnapshot(b[0], b[1]);

        Resp r = post(FACTS + "/auto-accept", autoBody("20261229T131043Z", List.of(factA, factB)));

        assertThat(r.status()).as(r.body()).isEqualTo(409);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("AUTO_REFRESH_BUDGET_EXCEEDED");
        assertThat(n.path("data").path("scope").asText()).isEqualTo("global");
        assertThat(n.path("data").path("budget").asInt()).isEqualTo(2);
        assertThat(n.path("data").path("attempted").asInt()).as("本轮合计 4 个字段").isEqualTo(4);
        assertThat(bizSnapshot(a[0], a[1])).isEqualTo(beforeA);
        assertThat(bizSnapshot(b[0], b[1])).as("逐条实现必在这里露馅").isEqualTo(beforeB);
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).isZero();
    }

    @Test
    void aRoundWithinBudgetRecordsOneRunRowPerAttractionAndKeepsTheStreakHonest() throws Exception {
        loginAsOperator();
        budget(4, 80);
        String[] a = mkAttractionWithGuide();
        String first = importFact(a[0], OFFICIAL, SHA, TWO_FIELDS);

        Resp run1 = post(FACTS + "/auto-accept", autoBody("run-1", List.of(first)));
        assertThat(run1.status()).as(run1.body()).isEqualTo(200);
        assertThat(json(run1.body()).path("applied").asInt()).isEqualTo(2);

        assertThat(jdbc.queryForMap("SELECT outcome, appliedFields, zeroRunStreak FROM attraction_refresh_run"
                        + " WHERE runId = 'run-1'"))
                .as("真写入 ⇒ applied，改了几个字段要能被复算").containsEntry("outcome", "applied")
                .containsEntry("appliedFields", 2).containsEntry("zeroRunStreak", 0);

        // 第二轮：同一页面、值一字未动（D10 的实测抖动形状）。本轮零产出，但**确实采到了**。
        String second = importFact(a[0], JITTER, SHA_JITTER, TWO_FIELDS);
        Resp run2 = post(FACTS + "/auto-accept", autoBody("run-2", List.of(second)));
        assertThat(run2.status()).as(run2.body()).isEqualTo(200);
        assertThat(json(run2.body()).path("applied").asInt()).isZero();

        assertThat(jdbc.queryForMap("SELECT outcome, zeroRunStreak FROM attraction_refresh_run WHERE runId = 'run-2'"))
                .as("D9 的 streak 数的是「连续几轮没采到」，不是「连续几轮没写」——采到而值未变 SHALL NOT 累加，"
                        + "否则一个常年不变的官方源会把好景点判成 stale")
                .containsEntry("outcome", "unchanged").containsEntry("zeroRunStreak", 0);
        assertThat(count("SELECT COUNT(*) FROM attraction_refresh_run")).as("每轮 × 每景点一行").isEqualTo(2);
    }
}

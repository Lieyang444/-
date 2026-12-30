package com.myfirstproject.backend.guides.facts;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.7：只读端点 {@code GET …/facts/refresh-status}（design D8）
 * 与 U4 的 {@code roster}（design U4 方案①）——二者是同一份轮次状态（{@code attraction_refresh_run}）
 * 的两侧：roster 是写入侧（把"本轮全名单里空手的席位"落成 {@code skipped} 行、累加 streak），
 * refresh-status 是聚合读侧（"上一次成功是什么时候"这几个数）。
 *
 * <p>各自钉住一处会静默坏掉的地方：
 * <ol>
 *   <li><b>D8 的键集是死的</b>（{@code lastSuccessRunAt / daysSinceSuccess / lastBudget /
 *       lastApplied / consecutiveRefusals}，零增删）。无人值守 7 天节奏下，"上一次成功"没人问就得自己冒出来；
 *       但做成 diff 审阅 UI 就把自动面反噬成人工面。空态必须可判定，不能 500。</li>
 *   <li><b>U4 的核心不是"写 skipped 行"，是"没传 roster"与"传了但席位空手"必须分岔</b>。
 *       把缺字段读成全席空手＝凭空给每个没上报的席位累加 streak，几轮后满屏假 {@code stale}；
 *       反过来漏传又静默不累加，D9 的判据失去原料。两种错都不可见，所以各测一条。</li>
 * </ol>
 */
class AutoRefreshStatusTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String STATUS = FACTS + "/refresh-status";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL).orElseThrow().sha256();

    /** 自动面白名单（D2）内两条结构化事实：新建景点这两列都是 NULL ⇒ 两条都会 applied。 */
    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"大门票 旺季 60 元\"}";
    private static final String TWO_FIELDS = "{" + OPEN + "," + PRICE + "}";

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"status-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private Resp getStatus() throws Exception {
        return send("GET", STATUS, "authorization", "Bearer " + access);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "st-" + UUID.randomUUID().toString().substring(0, 8);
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

    private String importFact(String attractionId, String fields) throws Exception {
        String fact = "{\"attractionId\":\"" + attractionId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/Visit.html\",\"sourceTitle\":\"参观服务_故宫博物院\","
                + "\"capturedAt\":\"2026-12-29T13:10:42.000Z\",\"snapshotPath\":\"" + OFFICIAL + "\","
                + "\"snapshotSha\":\"" + SHA + "\",\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
        Resp r = post(FACTS + "/import", "{\"facts\":[" + fact + "]}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC, id DESC LIMIT 1",
                String.class);
    }

    private static String autoBody(String runId, List<String> ids, List<String> roster) {
        List<String> quoted = new ArrayList<>();
        for (String id : ids) {
            quoted.add("\"" + id + "\"");
        }
        StringBuilder sb = new StringBuilder("{\"ids\":[" + String.join(",", quoted) + "],\"runId\":\"" + runId + "\"");
        if (roster != null) {
            List<String> rq = new ArrayList<>();
            for (String id : roster) {
                rq.add("\"" + id + "\"");
            }
            sb.append(",\"roster\":[").append(String.join(",", rq)).append("]");
        }
        return sb.append("}").toString();
    }

    /** 某轮某景点的轮次行拼成 {@code outcome|zeroRunStreak|appliedFields}；行不存在返回 {@code null}。 */
    private String roundRow(String runId, String attractionId) {
        List<String> rows = jdbc.queryForList("SELECT CONCAT(outcome,'|',zeroRunStreak,'|',appliedFields)"
                        + " FROM attraction_refresh_run WHERE runId = ? AND attractionId = ?",
                String.class, runId, attractionId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 例 1（D8 空态）：一张轮次表都没有时，端点必须 200、键集恰好 5 个、空态可判定而非 500。 */
    @Test
    void emptyStateIsTwoHundredWithExactlyFiveKeysNotFiveHundred() throws Exception {
        loginAsOperator();

        Resp r = getStatus();

        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode n = json(r.body());
        List<String> keys = new ArrayList<>();
        n.propertyNames().forEach(keys::add);
        assertThat(keys).as("D8 键集钉死，零增删").containsExactlyInAnyOrder(
                "lastSuccessRunAt", "daysSinceSuccess", "lastBudget", "lastApplied", "consecutiveRefusals");
        assertThat(n.path("lastSuccessRunAt").isNull()).as("从未成功 ⇒ null，不是伪值").isTrue();
        assertThat(n.path("daysSinceSuccess").isNull()).isTrue();
        assertThat(n.path("lastApplied").asInt()).isZero();
        assertThat(n.path("consecutiveRefusals").asInt()).isZero();
        int expectedBudget = environment.getProperty("app.auto-refresh.budget.global-fields", Integer.class, 80);
        assertThat(n.path("lastBudget").asInt()).as("上轮预算＝当前生效的全局预算（无逐轮快照，见 tasks §3.7 登记）")
                .isEqualTo(expectedBudget);
    }

    /** 例 2（D8 有成功轮）：一轮成功后报出最近成功时刻、距今天数、实际改动字段数。 */
    @Test
    void afterASuccessfulRoundReportsLastAppliedAndDaysSinceSuccess() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String factId = importFact(ag[0], TWO_FIELDS);

        Resp ok = post(FACTS + "/auto-accept", autoBody("20261229T131042Z", List.of(factId), null));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);

        Resp r = getStatus();
        assertThat(r.status()).isEqualTo(200);
        JsonNode n = json(r.body());
        assertThat(n.path("lastSuccessRunAt").isNull()).isFalse();
        assertThat(n.path("daysSinceSuccess").asInt()).as("同一天 ⇒ 0").isZero();
        assertThat(n.path("lastApplied").asInt()).as("两列都从 NULL 变出值 ⇒ 2").isEqualTo(2);
        assertThat(n.path("consecutiveRefusals").asInt()).isZero();
    }

    /**
     * 例 3（U4 分岔）：传了 roster、某席位本轮无候选 ⇒ 该席位落一行 {@code skipped}、streak=1、且**零字段写入**；
     * 而**没传 roster** 的调用绝不给任何席位凭空补 {@code skipped}（不得把缺字段读成全席空手）。
     */
    @Test
    void rosterWritesSkippedRowForEmptySeatButAbsentRosterWritesNone() throws Exception {
        loginAsOperator();
        String[] withFact = mkAttractionWithGuide();
        String[] emptySeat = mkAttractionWithGuide();
        String factId = importFact(withFact[0], TWO_FIELDS);

        // (a) 传 roster：空手席位落 skipped 行。
        Resp a = post(FACTS + "/auto-accept",
                autoBody("run-with-roster", List.of(factId), List.of(withFact[0], emptySeat[0])));
        assertThat(a.status()).as(a.body()).isEqualTo(200);
        assertThat(roundRow("run-with-roster", emptySeat[0]))
                .as("roster 里的空手席位 ⇒ skipped|streak=1|0 字段").isEqualTo("skipped|1|0");
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history WHERE attractionId = ?", emptySeat[0]))
                .as("skipped 席位零字段历史").isZero();

        // (b) 不传 roster：新造的空手席位，服务端不得凭空补 skipped。
        String[] ghostSeat = mkAttractionWithGuide();
        String factId2 = importFact(withFact[0], TWO_FIELDS);
        Resp b = post(FACTS + "/auto-accept", autoBody("run-without-roster", List.of(factId2), null));
        assertThat(b.status()).as(b.body()).isEqualTo(200);
        assertThat(roundRow("run-without-roster", emptySeat[0]))
                .as("没传 roster ⇒ 上一轮的空手席位本轮也不补行").isNull();
        assertThat(count("SELECT COUNT(*) FROM attraction_refresh_run WHERE attractionId = ?", ghostSeat[0]))
                .as("没传 roster ⇒ 绝不把缺字段读成全席空手").isZero();
    }

    /**
     * 例 4（U4 streak 语义）：连续两轮同一席位空手 ⇒ streak 1→2；同轮里"采到了但值一字未变"的席位
     * 记 {@code unchanged}（不是 skipped），D9 明令它 SHALL NOT 累加 streak、且把 streak 归零。
     */
    @Test
    void consecutiveEmptySeatsAccumulateStreakWhileUnchangedDoesNotCount() throws Exception {
        loginAsOperator();
        String[] withFact = mkAttractionWithGuide();
        String[] emptySeat = mkAttractionWithGuide();
        String factId = importFact(withFact[0], TWO_FIELDS);

        // 第 1 轮：withFact applied、emptySeat 空手 streak=1。
        Resp r1 = post(FACTS + "/auto-accept",
                autoBody("streak-r1", List.of(factId), List.of(withFact[0], emptySeat[0])));
        assertThat(r1.status()).as(r1.body()).isEqualTo(200);
        assertThat(roundRow("streak-r1", emptySeat[0]).split("\\|")[1]).isEqualTo("1");

        // 第 2 轮：同一候选值已应用 ⇒ withFact 变 unchanged（不累加、归零）；emptySeat 仍空手 ⇒ streak=2。
        Resp r2 = post(FACTS + "/auto-accept",
                autoBody("streak-r2", List.of(factId), List.of(withFact[0], emptySeat[0])));
        assertThat(r2.status()).as(r2.body()).isEqualTo(200);
        assertThat(roundRow("streak-r2", emptySeat[0]))
                .as("连续两轮空手 ⇒ streak 累到 2（跨 runId 结转）").isEqualTo("skipped|2|0");
        assertThat(roundRow("streak-r2", withFact[0]))
                .as("采到了只是值没变 ⇒ unchanged 且 streak 归零").isEqualTo("unchanged|0|0");
    }

    /**
     * 例 5（D8 consecutiveRefusals）：预算顶到整轮 409 时留 {@code refused} 行（REQUIRES_NEW 越过回滚），
     * consecutiveRefusals 数"从最近一轮往回数连续几轮被拒"；同 runId 放宽预算重跑成功后该行被 upsert 翻正，
     * 计数随即归零——证明计的是"最近是否一直在被拒"，不是"历史上拒过几次"。
     */
    @Test
    void consecutiveRefusalsCountsRefusedRoundsAndFlipsOnSuccessfulRetry() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String factId = importFact(ag[0], TWO_FIELDS);

        budget(1, 100); // 单景点预算压到 1，而本轮要改 2 个字段 ⇒ 整轮拒
        Resp refused = post(FACTS + "/auto-accept", autoBody("refuse-run", List.of(factId), null));
        assertThat(refused.status()).as(refused.body()).isEqualTo(409);

        JsonNode afterRefusal = json(getStatus().body());
        assertThat(afterRefusal.path("consecutiveRefusals").asInt()).as("一轮被拒 ⇒ 连续拒写 1").isEqualTo(1);
        assertThat(afterRefusal.path("lastSuccessRunAt").isNull())
                .as("refused 轮不算成功轮 ⇒ 没有成功历史就是 null").isTrue();

        budget(3, 100); // 放宽后同 runId 重跑 ⇒ 成功，PK 把 refused 行翻成 applied
        Resp ok = post(FACTS + "/auto-accept", autoBody("refuse-run", List.of(factId), null));
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);

        JsonNode afterRetry = json(getStatus().body());
        assertThat(afterRetry.path("consecutiveRefusals").asInt())
                .as("最近一轮已翻正 ⇒ 连续计数归零，不是累计拒写次数").isZero();
        assertThat(afterRetry.path("lastSuccessRunAt").isNull()).isFalse();
    }

    private void budget(int perAttraction, int global) {
        var sources = environment.getPropertySources();
        if (sources.contains(SRC)) {
            sources.remove(SRC);
        }
        sources.addFirst(new MapPropertySource(SRC, java.util.Map.of(
                "app.auto-refresh.budget.per-attraction-fields", perAttraction,
                "app.auto-refresh.budget.global-fields", global)));
    }

    private static final String SRC = "autoRefreshStatusBudget";

    @AfterEach
    void cleanupBudget() {
        var sources = environment.getPropertySources();
        if (sources.contains(SRC)) {
            sources.remove(SRC);
        }
    }
}

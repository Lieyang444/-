package com.myfirstproject.backend.guides.facts;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.6（design D5）：按 {@code runId} 整轮回滚。
 *
 * <p>回滚是 proposal 风险表第 1、2 行（源页改版污染多个公开景点 / LLM 提错票价）唯一的缓解措施。
 * 一条"退回去"的通路若本身不可信，前面所有门都是纸面承诺，故本类钉的判据都很硬：
 * <ol>
 *   <li><b>逐列与改前逐字节相同</b>（不是"值等价"）：快照取库里裸文本比裸文本。文本列自不必说；
 *       {@code openHours} 与 {@code guide.sourceLinks} 是 JSON 列，比的是<b>同库渲染两次</b>的裸文本
 *       （MySQL 的 JSON→文本渲染对同一个值确定 ⇒ 相等即真相等）。只有"我算出的 canonical 串 vs 列值"
 *       那种跨侧比较才只能比解析后同形（§3.5 的教训），这里不是那种比较。</li>
 *   <li><b>还原后仍按 §3.5 那条唯一实现入队</b>：向量库若不同步回旧值，"改了但检索里还是错的"
 *       是比错值更难的事故。draft 景点回滚 ⇒ 业务列回去、索引零入队（S7.1 末句在回滚侧同样成立）。</li>
 *   <li><b>倒序还原用的是物理写入序，不是 id 字典序</b>（{@link #restoreFollowsPhysicalWriteOrderNotIdLexicographicOrder}）：
 *       {@code Uuid7} 同毫秒内 {@code rand_a} 随机 ⇒ {@code ORDER BY ... id DESC} 在同一毫秒里是抛硬币，
 *       抛错就落在中间值上，且一声不响。这条测试造的就是"同毫秒 + id 序与写入序相反"这个每两周必撞一次的形状。</li>
 * </ol>
 *
 * <p>两条<b>刻意不做</b>的事也各有一条断言，防止后来者"顺手补上"：还原不写轮次表（写了就把 D9 的
 * {@code zeroRunStreak} 算歪）、不回退 {@code lastVerifiedAt}（复核章是"某时刻确实看过"的账，
 * 回滚不该让那次动作没发生）。
 */
class AutoRefreshRollbackTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL)
            .orElseThrow().sha256();
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"08:30 开馆\"}";
    private static final String LINK = "\"sourceLinks\":{\"value\":"
            + "[{\"title\":\"参观服务_故宫博物院\",\"url\":\"https://www.dpm.org.cn/Visit.html\"}],"
            + "\"evidence\":\"08:30 开馆\"}";
    /** 三个字段一起改：文本列、JSON 列、以及<b>长在 guide 行上</b>的 sourceLinks——三条还原通路各覆盖一次。 */
    private static final String ROUND = "{" + OPEN + "," + PRICE + "," + LINK + "}";

    /** 回滚<b>不该</b>碰的列（updatedAt 相反，刻意要盖）：快照里没有它们，比对才不会被误判成"没还原"。 */
    private static final String RESTORED_ATTRACTION_COLUMNS =
            "nameEn, nameZh, description, ticketPriceNote, addressEn, openHours, lat, lng, status";

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rb-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());
    }

    private Resp post(String path, String body) throws Exception {
        return sendBody("POST", path, body, "authorization", "Bearer " + access);
    }

    private Resp patch(String path, String body) throws Exception {
        return sendBody("PATCH", path, body, "authorization", "Bearer " + access);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** 景点＋攻略成对造（采纳面必须有 guide 行才能盖复核章）；建出来是 draft，publish 由调用方决定。 */
    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "rb-" + UUID.randomUUID().toString().substring(0, 8);
        Resp a = post(ADMIN + "/attractions",
                "{\"slug\":\"" + slug + "\",\"nameEn\":\"Old Palace\",\"cityCode\":\"CN-BJ\"}");
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        String attrId = json(a.body()).path("id").asText();
        Resp g = post(ADMIN + "/guides",
                "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\\nBring docs.\","
                        + "\"sourceLinks\":[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                        + "\"lastVerifiedAt\":\"" + TODAY + "\"}");
        assertThat(g.status()).as(g.body()).isEqualTo(201);
        return new String[] {attrId, json(g.body()).path("id").asText()};
    }

    private void publish(String attrId) throws Exception {
        assertThat(post(ADMIN + "/attractions/" + attrId + "/publish", "{}").status()).as("publish 结果").isEqualTo(200);
    }

    /** 只含"回滚应当还原"的列；updatedAt 刻意不进（它本来就该被还原动作盖掉）。 */
    private String restoredSnapshot(String attrId, String guideId) {
        return jdbc.queryForMap("SELECT " + RESTORED_ATTRACTION_COLUMNS + " FROM attractions WHERE id = ?", attrId)
                + "|" + jdbc.queryForMap("SELECT bodyMd, sourceLinks FROM attraction_guides WHERE id = ?", guideId);
    }

    private LocalDate verifiedAt(String guideId) {
        return jdbc.queryForObject("SELECT lastVerifiedAt FROM attraction_guides WHERE id = ?",
                java.sql.Date.class, guideId).toLocalDate();
    }

    private List<Integer> versions(String attrId) {
        return jdbc.queryForList("SELECT version FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ? ORDER BY version", Integer.class, attrId);
    }

    private int lastVersion(String attrId) {
        List<Integer> vs = versions(attrId);
        return vs.isEmpty() ? 0 : vs.get(vs.size() - 1);
    }

    private static List<Integer> seq(int n) {
        return java.util.stream.IntStream.rangeClosed(1, n).boxed().toList();
    }

    private static String candidate(String attractionId, String fields) {
        return "{\"attractionId\":\"" + attractionId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/Visit.html\",\"sourceTitle\":\"参观服务_故宫博物院\","
                + "\"capturedAt\":\"2026-12-29T13:10:42.000Z\",\"snapshotPath\":\"" + OFFICIAL + "\","
                + "\"snapshotSha\":\"" + SHA + "\",\"extractor\":\"run.mjs@test\",\"fields\":" + fields + "}";
    }

    private String importFact(String attractionId, String fields) throws Exception {
        Resp r = post(FACTS + "/import", "{\"facts\":[" + candidate(attractionId, fields) + "]}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("inserted").asInt()).as(r.body()).isEqualTo(1);
        return jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC, id DESC LIMIT 1",
                String.class);
    }

    private Resp autoAccept(String runId, String... ids) throws Exception {
        List<String> quoted = new java.util.ArrayList<>();
        for (String id : ids) {
            quoted.add("\"" + id + "\"");
        }
        return post(FACTS + "/auto-accept", "{\"ids\":[" + String.join(",", quoted) + "],\"runId\":\"" + runId + "\"}");
    }

    private Resp rollback(String body) throws Exception {
        return post(FACTS + "/rollback", body);
    }

    /**
     * 直接写两行历史：<b>这不是绕过"唯一写入口"，而是在造一个只有存储层才存在的形状</b>——
     * {@code Uuid7} 在同一毫秒内给的 id 字典序与写入先后无关（{@code rand_a} 12 bit 随机），
     * 走服务层的两次 HTTP 调用必然跨毫秒，永远造不出这个形状。写序＝插入序（第一条先写），
     * 但故意让<b>后写的那条 id 字典序更小</b>，正是同一毫秒里一半概率会出现的状态。
     */
    private void seedHistory(String attrId, String runId, String id, String prevJson, LocalDateTime at) {
        jdbc.update("INSERT INTO attraction_field_history (id, attractionId, field, prevValue, valueHash,"
                        + " factId, runId, actor, appliedAt) VALUES (?, ?, 'ticketPriceNote', ?, ?, NULL, ?, ?, ?)",
                id, attrId, prevJson, AttractionFieldHistory.valueHash(prevJson), runId, "auto:refresh",
                Timestamp.valueOf(at));
    }

    private static String jsonText(String s) {
        return "\"" + s + "\"";   // 与 AttractionFieldHistory 存的 prevValue 同形：canonical JSON 的字符串节点
    }

    @Test
    @DisplayName("§3.6 自动改 → 回滚：逐列逐字节回到改前，且按同一条入队实现再入一次队")
    void autoApplyThenRollbackRestoresEveryColumnByteForByteAndEnqueuesAgain() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        publish(ag[0]);
        // 先让人工写一遍旧值：NULL→值 的还原测不出"逐字节"，人写过的票价回到人手写的那份才算回滚成立
        assertThat(patch(ADMIN + "/attractions/" + ag[0],
                "{\"ticketPriceNote\":\"旺季 60 元（含钟表馆，周一闭馆）\",\"addressEn\":\"Jingshan Front St\","
                        + "\"openHours\":[{\"day\":\"Mon\",\"open\":\"09:00\",\"close\":\"16:30\"}]}").status())
                .isEqualTo(200);
        assertThat(patch(ADMIN + "/guides/" + ag[1],
                "{\"lastVerifiedAt\":\"" + TODAY.minusDays(30) + "\"}").status()).isEqualTo(200);

        int base = lastVersion(ag[0]);
        String before = restoredSnapshot(ag[0], ag[1]);
        String fact = importFact(ag[0], ROUND);

        Resp round = autoAccept("run-1", fact);
        assertThat(round.status()).as(round.body()).isEqualTo(200);
        assertThat(json(round.body()).path("applied").asInt()).as(round.body()).isEqualTo(3);
        assertThat(restoredSnapshot(ag[0], ag[1])).as("本轮确实改动了，否则下面的相等断言是空的").isNotEqualTo(before);

        Resp rb = rollback("{\"runId\":\"run-1\"}");
        assertThat(rb.status()).as(rb.body()).isEqualTo(200);
        assertThat(json(rb.body()).path("reverted").asInt()).as(rb.body()).isEqualTo(3);

        assertThat(restoredSnapshot(ag[0], ag[1])).as("逐字节回到改前（文本列 + JSON 列 + guide 上的 sourceLinks）")
                .isEqualTo(before);
        assertThat(verifiedAt(ag[1])).as("复核章刻意不回退：那次人工复核发生过就是发生过").isEqualTo(TODAY);
        assertThat(versions(ag[0])).as("本轮 +1、回滚再 +1，仍连号 ⇒ 回滚走的就是 §3.5 那条入队实现")
                .containsExactlyElementsOf(seq(base + 2));
        Map<String, Object> queued = jdbc.queryForMap("SELECT op, status, attempts FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ? ORDER BY version DESC LIMIT 1", ag[0]);
        assertThat(queued.get("op")).as("回滚入的队与自动/人工同形状：消费者不用为回滚加分支").isEqualTo("UPSERT");
        assertThat(queued.get("status")).isEqualTo("PENDING");

        assertThat(count("SELECT COUNT(*) FROM attraction_field_history WHERE runId = 'rollback:run-1'"))
                .as("还原自己记历史：被覆盖掉的人工值先落进 prevValue，没有任何一次改动不可恢复").isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT actor FROM attraction_field_history"
                        + " WHERE runId = 'rollback:run-1' LIMIT 1", String.class))
                .as("回滚是人按的钮，账上就得写成 operator（与 auto:refresh 一眼可分，D5）")
                .startsWith("operator:");
        assertThat(count("SELECT COUNT(*) FROM attraction_refresh_run"))
                .as("回滚不写轮次表：它既不是『采到了』也不是『没采到』，写进去就把 D9 的 streak 算歪").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM attraction_facts WHERE id = ?", String.class, fact))
                .as("回滚不重开候选——否则上一轮的值会自己溜回人工待审队列").isEqualTo("auto_applied");
    }

    @Test
    @DisplayName("§3.6 倒序＝物理写入序：同毫秒内 id 字典序是抛硬币，抛错就落在中间值")
    void restoreFollowsPhysicalWriteOrderNotIdLexicographicOrder() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        String original = "轮前：每天 08:30 起";
        String intermediate = "本轮第一条改成的中间值";
        String latest = "本轮最后写入的值";
        jdbc.update("UPDATE attractions SET ticketPriceNote = ? WHERE id = ?", latest, ag[0]);

        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);   // 同一个时刻：毫秒精度以下无从分辨
        // 先写的那条 id 字典序更大 ⇒ 若按 `appliedAt DESC, id DESC` 排序，它会被当成"最新"，倒序就反了
        seedHistory(ag[0], "run-x", "f" + UUID.randomUUID().toString().substring(1), jsonText(original), at);
        seedHistory(ag[0], "run-x", "0" + UUID.randomUUID().toString().substring(1), jsonText(intermediate), at);

        Resp rb = rollback("{\"runId\":\"run-x\"}");
        assertThat(rb.status()).as(rb.body()).isEqualTo(200);
        assertThat(json(rb.body()).path("reverted").asInt()).as(rb.body()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT ticketPriceNote FROM attractions WHERE id = ?", String.class, ag[0]))
                .as("倒序还原的最后一步必须落在**最早那条**的 prev，即轮前原值；落在中间值就是静默错值")
                .isEqualTo(original);
    }

    @Test
    @DisplayName("§3.6 二次回滚 reverted:0、零入队、零历史（D7 同律：值已等于 prev 就不写）")
    void secondRollbackWritesNothingAndEnqueuesNothing() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        publish(ag[0]);
        String fact = importFact(ag[0], ROUND);
        assertThat(autoAccept("run-2", fact).status()).isEqualTo(200);
        assertThat(rollback("{\"runId\":\"run-2\"}").status()).isEqualTo(200);

        int afterFirst = lastVersion(ag[0]);
        int historyRows = count("SELECT COUNT(*) FROM attraction_field_history");
        String snapshot = restoredSnapshot(ag[0], ag[1]);

        Resp again = rollback("{\"runId\":\"run-2\"}");

        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(json(again.body()).path("reverted").asInt())
                .as("%s ⇒ 还原历史里被写了两次的字段（＝每次都判成『值变了』的那个，通常是 canonical 化没对齐）：%s",
                        again.body(), jdbc.queryForList(
                                "SELECT CONCAT(field, '=', COUNT(*)) FROM attraction_field_history"
                                        + " WHERE runId = 'rollback:run-2' GROUP BY field", String.class))
                .isZero();
        assertThat(restoredSnapshot(ag[0], ag[1])).isEqualTo(snapshot);
        assertThat(versions(ag[0])).as("零还原 ⇒ 零入队：否则每次多点一遍钮就白付一遍重嵌").containsExactlyElementsOf(
                seq(afterFirst));
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history")).as("没写就不该记账").isEqualTo(historyRows);
    }

    @Test
    @DisplayName("§3.6 未知 runId → 404；缺 runId / 长到放不下 rollback: 前缀 → 400")
    void unknownRunIdIsNotFoundAndOversizedRunIdIsValidationError() throws Exception {
        loginAsOperator();

        Resp unknown = rollback("{\"runId\":\"no-such-run\"}");
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(404);
        assertThat(json(unknown.body()).path("code").asText())
                .as("与 S14.6 未知 id 同形：回滚不是『没找到可还原的就静默成功』").isEqualTo("NOT_FOUND");
        assertThat(count("SELECT COUNT(*) FROM index_outbox")).isZero();

        Resp missing = rollback("{}");
        assertThat(missing.status()).as(missing.body()).isEqualTo(400);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");

        // runId VARCHAR(40)，还原要写 "rollback:<runId>" ⇒ 前缀吃掉 9 字符。超了就是 MySQL 截断/报错（500）
        String oversized = "r".repeat(32);
        Resp rb = rollback("{\"runId\":\"" + oversized + "\"}");
        assertThat(rb.status()).as(rb.body()).isEqualTo(400);
        assertThat(json(rb.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("runId");
        Resp auto = autoAccept(oversized, "00000000-0000-7000-8000-000000000000");
        assertThat(auto.status()).as("同一条判据，人工/自动两侧共用").isEqualTo(400);
    }

    @Test
    @DisplayName("§3.6 draft 景点：值回得去、索引零入队（S7.1 末句在回滚侧同样成立）")
    void rollbackOnADraftAttractionRestoresColumnsButEnqueuesNothing() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();   // 刻意不 publish
        assertThat(patch(ADMIN + "/attractions/" + ag[0],
                "{\"ticketPriceNote\":\"旺季 60 元（草稿态人工写的）\"}").status()).isEqualTo(200);
        String before = restoredSnapshot(ag[0], ag[1]);

        String fact = importFact(ag[0], ROUND);
        assertThat(autoAccept("run-3", fact).status()).isEqualTo(200);
        assertThat(restoredSnapshot(ag[0], ag[1])).isNotEqualTo(before);

        Resp rb = rollback("{\"runId\":\"run-3\"}");

        assertThat(rb.status()).as(rb.body()).isEqualTo(200);
        assertThat(json(rb.body()).path("reverted").asInt()).as(rb.body()).isEqualTo(3);
        assertThat(restoredSnapshot(ag[0], ag[1])).as("回滚的本职是还原值，与发没发布无关").isEqualTo(before);
        assertThat(count("SELECT COUNT(*) FROM index_outbox"))
                .as("S7.1 末句：draft 态内容零 outbox 行，回滚不得成为旁路").isZero();
        assertThat(count("SELECT COUNT(*) FROM doc_embeddings WHERE sourceId = ?", ag[0])).isZero();
    }
}

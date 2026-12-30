package com.myfirstproject.backend.guides.facts;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh §3.5（design D3）：自动采纳面对索引入队口径的<b>复用</b>。
 *
 * <p>D3 的全部理由一句话：自动面若自己拼 {@code version++}，"向量库实时更新"根本不发生——
 * {@code COALESCE(MAX(version),0)+1} 是消费者"按文档原子换版"（R7 S7.1）的唯一判据，两套 SQL
 * 里任何一套写成全局 MAX 或漏掉 +1，新旧两版正文就会同时在 {@code doc_embeddings} 里可检索，
 * 且一声不响。故本类钉三件事：
 * <ol>
 *   <li><b>published 景点每轮整轮只入一次队、版本在既有序列上 +1</b>（按景点入队，不是按字段——
 *       一轮改 2 个字段若入 2 次队，就是白付两遍重嵌成本）。</li>
 *   <li><b>draft 景点零入队</b>（S7.1 末句：draft 态内容 SHALL NOT 产生任何 outbox 行；
 *       {@code specs/articles} 的 draft 零泄漏口径不许被索引旁路）。这是本类那条"它误写了"的测试：
 *       业务列照写、索引一行不产——所以它不能用"零写入"来代替断言。</li>
 *   <li><b>与 admin PATCH 共用同一条 version 序列与同一份 SQL</b>：交替写出来的版本号是同一个
 *       1,2,3… 序列（各写一套时两边都从 1 开始，看起来全绿、实际换版失效）；全仓 {@code main} 里
 *       {@code INSERT INTO index_outbox} 只许出现在 {@link IndexOutbox} 一处。</li>
 * </ol>
 *
 * <p>"缺 {@code AI_EMBED_*} 时只入队"按 S7.4 断言到 {@code doc_embeddings} 零行为止，
 * <b>不声称</b>向量已更新——测试环境本就没配那对变量，越界声称等于把"积压"写成"成功"。
 */
class AutoRefreshOutboxTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";
    private static final String FACTS = ADMIN + "/attractions/facts";
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    /** 同一页只多一行天气小组件 ⇒ sha 变、正文里的地址那行一字未动（§3.2 已实测的真实抖动形状）。 */
    private static final String JITTER = "fixture/official__www.dpm.org.cn__visit-shajitter.txt";
    private static final String SHA = new SnapshotStore("docs/collect/snapshots").read(OFFICIAL)
            .orElseThrow().sha256();
    private static final String SHA_JITTER = new SnapshotStore("docs/collect/snapshots").read(JITTER)
            .orElseThrow().sha256();
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private static final String OPEN = "\"openHours\":{\"value\":"
            + "[{\"day\":\"Tue\",\"open\":\"08:30\",\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"}";
    private static final String PRICE = "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元，淡季 40 元\","
            + "\"evidence\":\"大门票 旺季 60 元\"}";
    /** 第二轮只改这一个字段：整轮入队数按景点算，字段数多寡不该改变入队次数。 */
    private static final String ADDRESS_ONLY = "{\"addressEn\":{\"value\":"
            + "\"Jingshan Front St 4, Dongcheng, Beijing\",\"evidence\":\"景山前街 4 号\"}}";
    private static final String STRUCTURED = "{" + OPEN + "," + PRICE + "}";

    private String access;

    private void loginAsOperator() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"outbox-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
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

    /** 景点＋攻略成对造（采纳面必须有 guide 行才能盖复核章）；建出来是 draft，publish 由调用方决定。 */
    private String[] mkAttractionWithGuide() throws Exception {
        String slug = "obx-" + UUID.randomUUID().toString().substring(0, 8);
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
        return new String[] {attrId, json(g.body()).path("id").asText()};
    }

    private void publish(String attrId) throws Exception {
        Resp r = post(ADMIN + "/attractions/" + attrId + "/publish", "{}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
    }

    /** 该景点在 index_outbox 上的版本序列——"单调 +1"与"两套 SQL 各自从 1 起"只有看这个序列才分得出。 */
    private List<Integer> versions(String attrId) {
        return jdbc.queryForList("SELECT version FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ? ORDER BY version", Integer.class, attrId);
    }

    private int lastVersion(String attrId) {
        List<Integer> vs = versions(attrId);
        return vs.isEmpty() ? 0 : vs.get(vs.size() - 1);
    }

    /** 版本号应当是<b>连号</b> 1..n：漏 +1 会跳号，另起一套 SQL 会从 1 重来，两种都在这条断言下现形。 */
    private static List<Integer> seq(int n) {
        return java.util.stream.IntStream.rangeClosed(1, n).boxed().toList();
    }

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

    private String importFact(String factJson) throws Exception {
        Resp r = post(FACTS + "/import", "{\"facts\":[" + factJson + "]}");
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

    /** {@code src/main/java} 根：mvn 从 backend/ 跑，从仓库根跑时退一级（判例同 ResponseShapeWhitelistTest）。 */
    private static Path mainSources() {
        Path p = Path.of("src/main/java");
        if (!Files.isDirectory(p)) {
            p = Path.of("..").resolve(p);
        }
        assertThat(Files.isDirectory(p)).as(p.toString()).isTrue();
        return p;
    }

    @Test
    @DisplayName("§3.5 published 景点：整轮只入队一次，版本在既有序列上单调 +1")
    void eachSuccessfulRoundEnqueuesOncePerAttractionOnTheSameVersionSequence() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        publish(ag[0]);
        int base = lastVersion(ag[0]);   // publish 自己入的队（S7.1 三处触发面之一），别记到自动面头上

        String round1 = importFact(candidate(ag[0], OFFICIAL, SHA, STRUCTURED));
        Resp r1 = post(FACTS + "/auto-accept", autoBody("run-1", round1));
        assertThat(r1.status()).as(r1.body()).isEqualTo(200);
        assertThat(json(r1.body()).path("applied").asInt()).as(r1.body()).isEqualTo(2);

        assertThat(versions(ag[0])).as("publish 那一行（v" + base + "）＋本轮一行 ⇒ 整轮只入 1 次队（按景点，不按字段）")
                .containsExactlyElementsOf(seq(base + 1));
        Map<String, Object> queued = jdbc.queryForMap("SELECT op, status, attempts FROM index_outbox"
                + " WHERE sourceType = 'attraction' AND sourceId = ? ORDER BY version DESC LIMIT 1", ag[0]);
        assertThat(queued.get("op")).as("与 admin PATCH 写出的行同形状：消费者无须为自动面加分支").isEqualTo("UPSERT");
        assertThat(queued.get("status")).isEqualTo("PENDING");
        assertThat(queued.get("attempts")).as("入队不是自增计数，attempts 归消费者写").isEqualTo(0);

        String round2 = importFact(candidate(ag[0], JITTER, SHA_JITTER, ADDRESS_ONLY));
        Resp r2 = post(FACTS + "/auto-accept", autoBody("run-2", round2));
        assertThat(r2.status()).as(r2.body()).isEqualTo(200);

        assertThat(versions(ag[0])).as("第二轮在同一个序列上 +1，不重置、不跳到全局 MAX")
                .containsExactlyElementsOf(seq(base + 2));
        assertThat(count("SELECT COUNT(*) FROM doc_embeddings WHERE sourceType = 'attraction' AND sourceId = ?",
                ag[0])).as("本环境未配 AI_EMBED_* ⇒ 只入队；不声称 doc_embeddings 变了什么（S7.4）").isZero();
    }

    @Test
    @DisplayName("§3.5 draft 景点：业务列照写、索引零入队（这条就是 D3 说的『误写』）")
    void autoWriteOnADraftAttractionTakesTheColumnsButProducesNoIndexRow() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();   // 刻意不 publish：admin 建出来就是 draft
        String fact = importFact(candidate(ag[0], OFFICIAL, SHA, STRUCTURED));
        String before = bizSnapshot(ag[0], ag[1]);

        Resp r = post(FACTS + "/auto-accept", autoBody("run-1", fact));

        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("applied").asInt()).as(r.body()).isEqualTo(2);
        assertThat(bizSnapshot(ag[0], ag[1])).as("零入队不等于零写入——值确实落了，只是不进索引")
                .isNotEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT ticketPriceNote FROM attractions WHERE id = ?", String.class, ag[0]))
                .isEqualTo("大门票 旺季 60 元，淡季 40 元");
        assertThat(count("SELECT COUNT(*) FROM index_outbox"))
                .as("S7.1 末句：draft 态内容零 outbox 行（索引不得成为 draft 零泄漏口径的旁路）").isZero();
        assertThat(count("SELECT COUNT(*) FROM doc_embeddings WHERE sourceId = ?", ag[0])).isZero();
        assertThat(count("SELECT COUNT(*) FROM attraction_field_history WHERE attractionId = ?", ag[0]))
                .as("历史与审计照记——它是『谁改的』的唯一凭据（D5），与入队与否无关").isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM attraction_refresh_run WHERE attractionId = ? AND outcome = 'applied'",
                ag[0])).as("这轮是成功的 applied，不是被拒写（D9 的 streak 才不会被算歪）").isEqualTo(1);
    }

    @Test
    @DisplayName("§3.5 同一条入队实现：自动面与 admin PATCH 共用一个版本序列，全仓只有一份 INSERT INTO index_outbox")
    void autoAcceptAndAdminPatchShareOneVersionSequenceAndOneSql() throws Exception {
        loginAsOperator();
        String[] ag = mkAttractionWithGuide();
        publish(ag[0]);
        int base = lastVersion(ag[0]);

        String fact = importFact(candidate(ag[0], OFFICIAL, SHA, STRUCTURED));
        assertThat(post(FACTS + "/auto-accept", autoBody("run-1", fact)).status()).isEqualTo(200);
        int afterAuto = lastVersion(ag[0]);
        assertThat(afterAuto).as("自动面确实入过队").isEqualTo(base + 1);

        Resp patch = sendBody("PATCH", ADMIN + "/attractions/" + ag[0],
                "{\"ticketPriceNote\":\"淡季 30 元\"}", "authorization", "Bearer " + access);
        assertThat(patch.status()).as(patch.body()).isEqualTo(200);

        assertThat(versions(ag[0])).as("交替写也接得上同一个连号序列：各写一套 SQL 时两边都从 1 开始，两边各自全绿、换版失效")
                .containsExactlyElementsOf(seq(base + 2));

        List<String> writers;
        try (Stream<Path> files = Files.walk(mainSources())) {
            writers = files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            return Files.readString(p).contains("INSERT INTO index_outbox");
                        } catch (java.io.IOException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(p -> mainSources().relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        assertThat(writers).as("S7.1：入队口径两处同源，不得复制第二套 version++ SQL").containsExactly(
                "com/myfirstproject/backend/common/IndexOutbox.java");
    }
}

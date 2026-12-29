package com.myfirstproject.backend.guides.facts;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.assertj.core.groups.Tuple;

import com.myfirstproject.backend.support.AbstractIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-weekly-fact-auto-refresh tasks 2.2：{@code attraction_field_history} 的写入口径。
 *
 * <p>两张新表里只有这一张能回答"这个字段上周被谁改成了什么"，所以它必须先于任何端点存在，
 * 且口径要在这里钉死三件事：
 * ① {@code actor} 原样入库——自动面写 {@code auto:refresh}、人工面写 {@code operator:<sub>}，
 *    出问题时账本要能一眼分辨是谁干的（D5）；
 * ② {@code valueHash} 只由**新值的 canonical JSON** 决定，与景点/轮次/快照无关
 *    （D10：判"值相同"的输入，不是幂等键，故表上无唯一约束，见 V28 头部 ②）；
 * ③ {@code byRun} 按 {@code appliedAt DESC} 返回——rollback {runId} 按它倒序还原（D5 / §3.6）。
 */
class AttractionFieldHistoryTest extends AbstractIntegrationTest {

    @Test
    void recordsActorFactPointerAndValueHashForAutoPath() {
        AttractionFieldHistory store = new AttractionFieldHistory(jdbc);
        String attrId = newAttraction("dpm");
        String factId = newFact(attrId, "a".repeat(64));
        LocalDateTime at = LocalDateTime.parse("2026-12-29T13:10:42.123");

        store.record(attrId, "openHours", null, "\"08:30–17:00\"", factId, "20261229T131042Z", "auto:refresh", at);

        assertThat(jdbc.queryForList("SELECT attractionId, field, prevValue, valueHash, factId, runId, actor,"
                        + " appliedAt FROM attraction_field_history"))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.get("attractionId")).isEqualTo(attrId);
                    assertThat(r.get("field")).isEqualTo("openHours");
                    assertThat(r.get("prevValue")).as("该字段此前未填 ⇒ prevValue 为 NULL").isNull();
                    assertThat(r.get("factId")).as("D5：写入必须可追到那条候选").isEqualTo(factId);
                    assertThat(r.get("runId")).isEqualTo("20261229T131042Z");
                    assertThat(r.get("actor")).isEqualTo("auto:refresh");
                    assertThat(r.get("appliedAt")).as("DATETIME(3) 非空即入账").isNotNull();
                });
        // 时刻的可判定口径走生产读路径（byRun）：写 Timestamp.valueOf、读 getTimestamp，两端同一条
        // connectionTimeZone=UTC 通道 ⇒ 能原样回来。裸 queryForList 拿到的是会话时区的裸值，
        // 拿它断言"等于写入瞬间"是把驱动的时区换算当成业务口径，JVM 换时区就假红。
        assertThat(store.byRun("20261229T131042Z").get(0).appliedAt()).isEqualTo(at);
    }

    @Test
    void valueHashIsContentAddressedNotRowAddressed() {
        AttractionFieldHistory store = new AttractionFieldHistory(jdbc);
        String a = newAttraction("a");
        String b = newAttraction("b");
        LocalDateTime at = LocalDateTime.parse("2026-12-29T13:10:42.000");

        store.record(a, "openHours", null, "\"08:30–17:00\"", null, "run-1", "auto:refresh", at);
        store.record(b, "openHours", null, "\"08:30–17:00\"", null, "run-1", "operator:sub-b", at);
        store.record(b, "ticketPriceNote", null, "\"60\"", null, "run-1", "operator:sub-b", at);

        assertThat(jdbc.queryForList("SELECT DISTINCT valueHash FROM attraction_field_history"
                        + " WHERE field = 'openHours'"))
                .as("同一份 canonical JSON 无论哪个景点、哪个 actor，hash 必须相同 ⇒ D7 才能靠它判\"值没变\"")
                .hasSize(1);
        assertThat(hashOf("openHours"))
                .isEqualTo(SnapshotStore.sha256("\"08:30–17:00\"".getBytes(StandardCharsets.UTF_8)));
        assertThat(hashOf("ticketPriceNote")).hasSize(64).isNotEqualTo(hashOf("openHours"));
    }

    @Test
    void byRunReturnsThatRunOnlyNewestFirst() {
        AttractionFieldHistory store = new AttractionFieldHistory(jdbc);
        String attrId = newAttraction("summerpalace");
        String factId = newFact(attrId, "b".repeat(64));

        store.record(attrId, "openHours", null, "\"08:00–17:00\"", factId, "run-1", "auto:refresh",
                LocalDateTime.parse("2026-12-29T13:10:42.000"));
        store.record(attrId, "ticketPriceNote", "\"60\"", "\"30\"", factId, "run-1", "auto:refresh",
                LocalDateTime.parse("2026-12-29T13:10:43.000"));
        store.record(attrId, "openHours", "\"08:00–17:00\"", "\"09:00–16:30\"", factId, "run-2", "auto:refresh",
                LocalDateTime.parse("2027-01-05T04:00:00.000"));

        assertThat(store.byRun("run-1"))
                .as("rollback 靠它整轮还原 ⇒ 只回本轮，且最新的排最前（倒序还原）")
                .extracting(AttractionFieldHistory.Entry::field, AttractionFieldHistory.Entry::prevValue,
                        AttractionFieldHistory.Entry::actor)
                .containsExactly(Tuple.tuple("ticketPriceNote", "\"60\"", "auto:refresh"),
                        Tuple.tuple("openHours", null, "auto:refresh"));
        assertThat(store.byRun("no-such-run")).isEmpty();
    }

    private String hashOf(String field) {
        return (String) jdbc.queryForList("SELECT valueHash FROM attraction_field_history WHERE field = ?"
                + " ORDER BY appliedAt DESC LIMIT 1", field).get(0).get("valueHash");
    }

    private String newAttraction(String slug) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'CN-BJ', 'published', ?, ?)", id, slug, slug, now, now);
        return id;
    }

    private String newFact(String attractionId, String sha) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attraction_facts (id, attractionId, sourceKind, sourceUrl, capturedAt,"
                        + " snapshotPath, snapshotSha, extractor, payloadJson, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'official', 'https://official.test/x', ?, 'docs/collect/snapshots/x.txt',"
                        + " ?, 'manual-1', '{}', ?, ?)", id, attractionId, now, sha, now, now);
        return id;
    }
}

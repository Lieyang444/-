package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R2/S2.3 PV 异步写 + R4 PV 统计（S4.1 日去重 / S4.2 匿名不落原始 IP）。 */
class GuidesPvTest extends AbstractIntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneOffset.UTC);

    private String seedPublishedCard(String slug) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks, lastVerifiedAt,"
                        + " status, publishedAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, 'published', ?, ?, ?)",
                slugToId(slug), slug, "T", "B", "other", "[]", TODAY, now, now, now);
        return slug;
    }

    /** 简化：卡片 id 用 slug 占位补零到 36 位（仅测试内自洽）。 */
    private String slugToId(String slug) {
        return UUID.nameUUIDFromBytes(slug.getBytes()).toString();
    }

    /** 异步写：轮询最多 3s。 */
    private int awaitStatsCount(String targetId) throws InterruptedException {
        for (int i = 0; i < 60; i++) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM page_view_stats WHERE targetId = ?",
                    Integer.class, targetId);
            if (n != null && n > 0) return n;
            Thread.sleep(50);
        }
        return 0;
    }

    private Integer pv(String targetId) {
        return jdbc.queryForObject("SELECT pv FROM page_view_stats WHERE targetId = ? AND date = ?",
                Integer.class, targetId, TODAY.toString());
    }

    @Test
    @DisplayName("S2.3/S4.1 匿名浏览：200 后异步落 pv；同 visitor 同日刷 10 次 pv 仍 =1；响应体无 pv 字段")
    void s4_1_anonymousDailyDedup() throws Exception {
        seedPublishedCard("pv-card-1");
        Resp r = send("GET", "/api/v1/scene-cards/pv-card-1");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body()).doesNotContain("\"pv\""); // 防刷榜窥探
        assertThat(awaitStatsCount(slugToId("pv-card-1"))).isEqualTo(1);

        for (int i = 0; i < 9; i++) {
            assertThat(send("GET", "/api/v1/scene-cards/pv-card-1").status()).isEqualTo(200);
        }
        Thread.sleep(300); // 等异步尾巴全部落地
        assertThat(pv(slugToId("pv-card-1"))).isEqualTo(1); // 只 +1 一次
    }

    @Test
    @DisplayName("S4.1 登录 visitor 与匿名是不同 visitor；跨 UTC 日另起一行（+1 而非累加旧行）")
    void s4_1_loginVisitorDistinctAndCrossDay() throws Exception {
        seedPublishedCard("pv-card-2");
        String id = slugToId("pv-card-2");
        Resp reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"pv-user@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(reg.status()).isEqualTo(201);
        String at = json(reg.body()).path("accessToken").asText();

        send("GET", "/api/v1/scene-cards/pv-card-2");                        // 匿名 1
        send("GET", "/api/v1/scene-cards/pv-card-2", "Authorization", "Bearer " + at); // 登录 1
        assertThat(awaitStatsCount(id)).isGreaterThanOrEqualTo(1);
        for (int i = 0; i < 40; i++) { // 等两个 visitor 全部落定
            if (pv(id) != null && pv(id) >= 2) break;
            Thread.sleep(50);
        }
        assertThat(pv(id)).isEqualTo(2); // 两个不同 visitor 各计 1

        // 跨日：昨日已有一行，今日访问新增独立行而非累加
        jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv) VALUES ('card', ?, ?, 7)",
                id, TODAY.minusDays(1).toString());
        send("GET", "/api/v1/scene-cards/pv-card-2", "Authorization", "Bearer " + at); // 登录同日重复 → 今日行不加
        Thread.sleep(200);
        assertThat(pv(id)).isEqualTo(2);
        Integer yesterday = jdbc.queryForObject("SELECT pv FROM page_view_stats WHERE targetId = ? AND date = ?",
                Integer.class, id, TODAY.minusDays(1).toString());
        assertThat(yesterday).isEqualTo(7); // 旧日行不动
    }

    @Test
    @DisplayName("S4.2 匿名只存 hash：visitorHash 64 位 hex，全表无原始 IP 形态")
    void s4_2_onlyHashStored() throws Exception {
        seedPublishedCard("pv-card-3");
        send("GET", "/api/v1/scene-cards/pv-card-3");
        assertThat(awaitStatsCount(slugToId("pv-card-3"))).isEqualTo(1);
        String hash = jdbc.queryForObject("SELECT visitorHash FROM page_view_visitors WHERE targetId = ?",
                String.class, slugToId("pv-card-3"));
        assertThat(hash).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(hash).isNotIn("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    }
}

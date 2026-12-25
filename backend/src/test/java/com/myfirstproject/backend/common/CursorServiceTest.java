package com.myfirstproject.backend.common;

import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 游标机制单测（add-post-list-stats-pagination D3.1：原 `guides/GuideCursorTest` 四条原样搬位）。
 * S1.5 过期/篡改/条件绑定的不可达分支——集成层等不了 15min。
 *
 * <p>两条黄金串由**收敛前的旧实现**（`guides/GuideCursorService`）实跑打印取得：
 * 逐字节相等即证明"提到 common/ 后同绑定签出的游标不变、在途游标不会因部署作废"。
 */
class CursorServiceTest {

    private final CursorService cursors = new CursorService("test-secret");
    private final LocalDateTime point = LocalDateTime.now().minusMinutes(1);

    /** 2026-12-20T10:11:12.345 → 1797761472345；exp 1893456000000 = 2030-01-01T00:00:00Z。 */
    private static final LocalDateTime GOLDEN_POINT =
            LocalDateTime.of(2026, 12, 20, 10, 11, 12, 345_000_000);
    private static final long GOLDEN_EXP = 1_893_456_000_000L;
    private static final String GOLDEN_BOUND =
            "Q04tQkoBaGlzdG9yeQExNzk3NzYxNDcyMzQ1AWd1aWRlLTEBMTg5MzQ1NjAwMDAwMA"
                    + ".UcbTUyp79RjTkJTAoBL4s6c4jJ1d9OmEhYCaidwJsKA";
    private static final String GOLDEN_EMPTY_BINDS =
            "AQExNzk3NzYxNDcyMzQ1AXBvc3QtMQExODkzNDU2MDAwMDAw"
                    + ".mglJE5uB4vuGkA4cPWbDVFMAwU-hXazcweIqEuziJTY";

    @Test
    @DisplayName("往返一致：排序键与 id 原样取回")
    void roundTrip() {
        String c = cursors.create("CN-BJ", "history", point, "guide-1");
        CursorService.CursorPoint p = cursors.parse("CN-BJ", "history", c);
        assertThat(p.id()).isEqualTo("guide-1");
        assertThat(p.sortKey()).isEqualTo(point.withNano(point.getNano() / 1_000_000 * 1_000_000)); // DATETIME(3) 毫秒口径
    }

    @Test
    @DisplayName("过期（15min TTL 过后）→ INVALID_CURSOR")
    void expired() {
        String c = cursors.create("CN-BJ", null, point, "g", Instant.now().minusSeconds(1).toEpochMilli());
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, c))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INVALID_CURSOR"));
    }

    @Test
    @DisplayName("绑定槽：换 city/tag 用同一游标 → INVALID_CURSOR")
    void conditionBound() {
        String c = cursors.create("CN-BJ", "history", point, "g");
        assertThatThrownBy(() -> cursors.parse("CN-SH", "history", c)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", "nature", c)).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("面绑定：别的面签出的游标打过来 → INVALID_CURSOR（帖子列表 R12 S12.6）")
    void scopeBound() {
        String guidesCursor = cursors.create("CN-BJ", "history", point, "g");
        assertThatThrownBy(() -> cursors.parse("posts", "", guidesCursor))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INVALID_CURSOR"));
        String postsCursor = cursors.create("posts", "", point, "p-1");
        assertThatThrownBy(() -> cursors.parse("CN-BJ", "history", postsCursor)).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("签名不符/形状非法一律 INVALID_CURSOR（不给探测面）")
    void tampered() {
        String c = cursors.create("CN-BJ", null, point, "g");
        // 末字符取值只有 16 种（规范编码低 2 位恒 0），固定换 "Q" 有 1/16 概率原字符就是 Q → 空篡改 flake。
        // 换必然不同的字符：非 Q→Q 改动有效位（HMAC 不符）；Q→R 同解码字节但过不了规范编码校验。
        char last = c.charAt(c.length() - 1);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, c.substring(0, c.length() - 1) + (last == 'Q' ? "R" : "Q")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, "nodothere"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("黄金串：与旧实现逐字节相同，且旧串在新代码可解析（部署不作废在途游标）")
    void byteCompatibleWithOldImplementation() {
        assertThat(cursors.create("CN-BJ", "history", GOLDEN_POINT, "guide-1", GOLDEN_EXP))
                .isEqualTo(GOLDEN_BOUND);
        CursorService.CursorPoint fromOld = cursors.parse("CN-BJ", "history", GOLDEN_BOUND);
        assertThat(fromOld.sortKey()).isEqualTo(GOLDEN_POINT);
        assertThat(fromOld.id()).isEqualTo("guide-1");
        // 空绑定槽（guides 无筛选时的旧形态）同样逐字节不变
        assertThat(cursors.create(null, null, GOLDEN_POINT, "post-1", GOLDEN_EXP))
                .isEqualTo(GOLDEN_EMPTY_BINDS);
    }
}

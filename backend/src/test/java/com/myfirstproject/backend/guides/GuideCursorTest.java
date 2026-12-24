package com.myfirstproject.backend.guides;

import java.time.Instant;
import java.time.LocalDateTime;

import com.myfirstproject.backend.common.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 游标机制单测（S1.5 过期/篡改/条件绑定的不可达分支——集成层等不了 15min）。 */
class GuideCursorTest {

    private final GuideCursorService cursors = new GuideCursorService("test-secret");
    private final LocalDateTime point = LocalDateTime.now().minusMinutes(1);

    @Test
    @DisplayName("往返一致：排序键与 id 原样取回")
    void roundTrip() {
        String c = cursors.create("CN-BJ", "history", point, "guide-1");
        GuideCursorService.CursorPoint p = cursors.parse("CN-BJ", "history", c);
        assertThat(p.id()).isEqualTo("guide-1");
        assertThat(p.publishedAt()).isEqualTo(point.withNano(point.getNano() / 1_000_000 * 1_000_000)); // DATETIME(3) 毫秒口径
    }

    @Test
    @DisplayName("过期（15min TTL 过后）→ INVALID_CURSOR")
    void expired() {
        String c = cursors.create("CN-BJ", null, point, "g", Instant.now().minusSeconds(1).toEpochMilli());
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, c))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("INVALID_CURSOR"));
    }

    @Test
    @DisplayName("条件绑定：换 city/tag 用同一游标 → INVALID_CURSOR")
    void conditionBound() {
        String c = cursors.create("CN-BJ", "history", point, "g");
        assertThatThrownBy(() -> cursors.parse("CN-SH", "history", c)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", "nature", c)).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("签名不符/形状非法一律 INVALID_CURSOR（不给探测面）")
    void tampered() {
        String c = cursors.create("CN-BJ", null, point, "g");
        // 末字符取值只有 16 种（规范编码低 2 位恒 0），固定换 "Q" 有 1/16 概率原字符就是 Q → 空篡改 flake。
        // 换必然不同的字符：非 Q→Q 改动有效位（HMAC 不符）；Q→R 同解码字节但过不了规范编码校验（L72）。
        char last = c.charAt(c.length() - 1);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, c.substring(0, c.length() - 1) + (last == 'Q' ? "R" : "Q")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> cursors.parse("CN-BJ", null, "nodothere"))
                .isInstanceOf(ApiException.class);
    }
}

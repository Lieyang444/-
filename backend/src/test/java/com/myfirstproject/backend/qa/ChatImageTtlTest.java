package com.myfirstproject.backend.qa;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.TimeZone;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 图片 TTL UTC 口径（harden-backend-for-public-launch L-2 / 体检 M-8 邻项）。
 * 库与会话时区钉 UTC（DATETIME(3) 存 UTC，见 application.yml 连接参数），
 * 过期时刻若走 JVM 默认时区，跨时区部署会让同一行 TTL 偏移整小时。
 */
class ChatImageTtlTest {

    @Test
    @DisplayName("L-2 固定时钟：expiresAt 恒为 UTC +30 天，与 JVM 默认时区无关")
    void expiresAtIsUtcIndependentOfJvmDefaultZone() {
        Instant fixed = Instant.parse("2026-12-30T23:30:00Z");
        LocalDateTime expected = LocalDateTime.parse("2027-01-29T23:30:00");
        TimeZone original = TimeZone.getDefault();
        try {
            for (String zone : new String[]{"America/Los_Angeles", "Asia/Tokyo", "UTC"}) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                assertThat(ChatImageService.expiresAt(fixed))
                        .as("JVM 默认时区=" + zone + " 时不得偏移").isEqualTo(expected);
            }
        } finally {
            TimeZone.setDefault(original);
        }
    }
}

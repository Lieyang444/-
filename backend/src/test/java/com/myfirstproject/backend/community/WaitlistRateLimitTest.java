package com.myfirstproject.backend.community;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 公开写面的成本护栏：桶键=IP（匿名侧唯一可用键，与 R12 verify 同判例）。
 * 独立类 + 属性覆盖小阈值，不污染默认阈值（R7AuthRateLimitTest 同法）。
 */
@TestPropertySource(properties = "app.rate-limit.waitlist-per-min=2")
class WaitlistRateLimitTest extends AbstractIntegrationTest {

    private Resp join(String email) throws Exception {
        return sendBody("POST", "/api/v1/community/waitlist", "{\"email\":\"" + email + "\"}");
    }

    @Test
    @DisplayName("每 IP 2 次/分（覆盖值）→ 第 3 次 429 + Retry-After，且超限请求不落库")
    void ipBucketGuardsPublicWrite() throws Exception {
        assertThat(join("rl1@x.com").status()).isEqualTo(201);
        assertThat(join("rl2@x.com").status()).isEqualTo(201);
        Resp blocked = join("rl3@x.com");
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM community_waitlist", Integer.class))
                .as("限流在解析与入库之前发生：被拒的请求不留痕").isEqualTo(2);
    }
}

package com.myfirstproject.backend.guides;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * guides R8 全局限流（tasks 2.4）：小阈值覆盖 + 独立上下文（R7AuthRateLimitTest 同判例）。
 * admin 桶覆盖为 2（auth-write 保持默认 30）→ 第 3 次 admin 写即 429，**证明拦自 admin 桶
 * 而非 JwtAuthFilter 的 auth-write 桶**（生产同为 30 时信封相同、不可分辨的灰带在此排除）。
 * 413 载荷上限已由 AdminGuidesTest.r6_taxonomyAndPayloadCap 断言，不重复。
 */
@TestPropertySource(properties = {
        "app.rate-limit.admin-write-per-min=2",
        "app.rate-limit.public-read-per-min=3"
})
class R8ContentRateLimitTest extends AbstractIntegrationTest {

    @Test
    @DisplayName("R8 admin 写：每 operator 覆盖值 2 次/分 → 第 3 次 429+Retry-After；桶只管 /admin/**")
    void r8_adminWriteBucket() throws Exception {
        Resp reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"r8-op@x.com\",\"password\":\"correct-horse-9\"}");
        String at = json(reg.body()).path("accessToken").asText();
        setAdminUserIds(json(reg.body()).path("user").path("id").asText());

        for (int i = 1; i <= 2; i++) {
            Resp ok = sendBody("POST", "/api/v1/admin/tags",
                    "{\"name\":\"T" + i + "\",\"slug\":\"r8-t" + i + "\"}", "authorization", "Bearer " + at);
            assertThat(ok.status()).as(ok.body()).isEqualTo(201);
        }
        Resp blocked = sendBody("POST", "/api/v1/admin/tags",
                "{\"name\":\"T3\",\"slug\":\"r8-t3\"}", "authorization", "Bearer " + at);
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);

        // 同用户非 admin 写不受 admin 桶影响（拦截器仅挂 /api/v1/admin/**）
        assertThat(send("POST", "/api/v1/auth/logout", "authorization", "Bearer " + at).status()).isEqualTo(204);
    }

    @Test
    @DisplayName("R8 公开读：匿名每 IP 覆盖值 3 次/分 → 第 4 次 429+Retry-After")
    void r8_publicReadBucket() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(send("GET", "/api/v1/attractions").status()).isEqualTo(200);
        }
        Resp blocked = send("GET", "/api/v1/attractions");
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
    }
}

package com.myfirstproject.backend.auth;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R7 已认证限流（spec §2 全局防线）：小阈值属性覆盖（application.yml 注释登记的正经用法）。
 * 独立类=独立上下文，覆盖值不污染其它用例的默认阈值。
 */
@TestPropertySource(properties = {
        "app.rate-limit.read-per-min=3",
        "app.rate-limit.auth-write-per-min=2"
})
class R7AuthRateLimitTest extends AbstractIntegrationTest {

    private String registerAndGetAccess(String email) throws Exception {
        Resp reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"correct-horse-9\"}");
        assertThat(reg.status()).isEqualTo(201);
        return json(reg.body()).path("accessToken").asText();
    }

    @Test
    @DisplayName("R7 读：me 每用户 3 次/分（覆盖值）→ 第 4 次 429+Retry-After")
    void r7_readLimit() throws Exception {
        String at = registerAndGetAccess("r7-read@x.com");
        for (int i = 0; i < 3; i++) {
            assertThat(send("GET", "/api/v1/auth/me", "authorization", "Bearer " + at).status()).isEqualTo(200);
        }
        Resp blocked = send("GET", "/api/v1/auth/me", "authorization", "Bearer " + at);
        assertThat(blocked.status()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
    }

    @Test
    @DisplayName("R7 写：登出（非安全方法）每用户 2 次/分（覆盖值）→ 第 3 次 429；匿名端点不吃已认证桶")
    void r7_writeLimit() throws Exception {
        String at = registerAndGetAccess("r7-write@x.com");
        assertThat(send("POST", "/api/v1/auth/logout", "authorization", "Bearer " + at).status()).isEqualTo(204);
        assertThat(send("POST", "/api/v1/auth/logout", "authorization", "Bearer " + at).status()).isEqualTo(204);
        Resp blocked = send("POST", "/api/v1/auth/logout", "authorization", "Bearer " + at);
        assertThat(blocked.status()).isEqualTo(429);
        // register 是匿名端点：读写桶都不参与（IP 桶独立、10/h 未触及）
        Resp anon = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"r7-anon@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(anon.status()).isEqualTo(201);
    }
}

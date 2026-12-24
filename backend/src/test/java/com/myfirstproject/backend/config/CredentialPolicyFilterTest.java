package com.myfirstproject.backend.config;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * revise-stack-nextjs tasks 3.6 验证（写门开关默认关）：
 * 凭据策略走真实 HTTP（RANDOM_PORT 完整 servlet 链，含 FilterRegistrationBean 注册顺序）。
 */
class CredentialPolicyFilterTest extends AbstractIntegrationTest {

    @Test
    void s6_1_healthWithoutCookieIs200() throws Exception {
        assertThat(send("GET", "/api/v1/health").status()).isEqualTo(200);
    }

    @Test
    void s6_2_healthWithCookieIs401EvenOnPermitAllEndpoint() throws Exception {
        // tasks 3.6 主验证：带 Cookie 无 Header 请求 401（连 permitAll 端点也拒——过滤器先于安全链）
        Resp r = send("GET", "/api/v1/health", "Cookie", "at=fake; junk=1");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    void s6_3_bearerOnlyGoesThroughAuthPipeline() throws Exception {
        Resp r = send("GET", "/api/v1/profiles/me", "Authorization", "Bearer garbage");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    void s6_4_cookieWithBearerStillRejectedByCookieRule() throws Exception {
        Resp r = send("GET", "/api/v1/profiles/me", "Cookie", "at=fake", "Authorization", "Bearer anything");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    void s6_5_writeGateOffAllowsPostWithoutBffHeader() throws Exception {
        Resp r = send("POST", "/api/v1/whatever");
        assertThat(r.status()).isEqualTo(401); // 到认证管线被判未认证，而非写门 403
        assertThat(r.body()).doesNotContain("BFF_CLIENT_REQUIRED");
    }
}

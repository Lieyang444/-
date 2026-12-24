package com.myfirstproject.backend.config;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** 写门开关开启（REQUIRE_BFF_CLIENT=true，生产口径）：非安全方法必须带 x-bff-client: 1。 */
@TestPropertySource(properties = "app.require-bff-client=true")
class CredentialPolicyWriteGateTest extends AbstractIntegrationTest {

    @Test
    void s6_6_writeWithoutBffClientHeaderIs403() throws Exception {
        Resp r = send("POST", "/api/v1/whatever");
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.body()).contains("\"code\":\"BFF_CLIENT_REQUIRED\"");
    }

    @Test
    void s6_7_writeWithBffClientHeaderPassesGateIntoAuthPipeline() throws Exception {
        // BFF 转发时恒带此头 → 开关开启后 BFF 流量不受影响，这里验"过门后"落到认证判定
        Resp r = send("POST", "/api/v1/whatever", "x-bff-client", "1");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    void s6_8_safeMethodsUnaffectedByWriteGate() throws Exception {
        assertThat(send("GET", "/api/v1/health").status()).isEqualTo(200);
    }

    @Test
    void s6_9_cookieRuleTakesPrecedenceOverWriteGate() throws Exception {
        Resp r = send("POST", "/api/v1/whatever", "Cookie", "at=fake", "x-bff-client", "1");
        assertThat(r.status()).isEqualTo(401); // Cookie 拒收优先于 403 写门
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }
}

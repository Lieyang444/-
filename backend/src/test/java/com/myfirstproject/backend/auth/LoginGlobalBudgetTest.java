package com.myfirstproject.backend.auth;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 登录全局尝试顶（harden-backend-for-public-launch R5 S5.3，体检 H-4）。
 *
 * <p>单独上下文以属性覆盖把全局阈值压到 2：要验的是"第 3 次根本没进 Argon2"，
 * 用 {@code @SpyBean} 对 PasswordHasher 做零交互断言——不靠耗时或日志猜。
 */
@TestPropertySource(properties = {
        "app.rate-limit.login-attempts-per-min=2",
        "app.rate-limit.login-ip-fail-per-15min=100"
})
class LoginGlobalBudgetTest extends AbstractIntegrationTest {

    @MockitoSpyBean
    private PasswordHasher hasher;

    @Test
    @DisplayName("S5.3 全局桶覆盖=2 ⇒ 第 3 次尝试 429 RATE_LIMITED(+Retry-After) 且未进 Argon2")
    void globalBucketPrecedesArgon2() throws Exception {
        String body = "{\"email\":\"global-budget@x.com\",\"password\":\"wrong-pass-9\"}";
        assertThat(sendBody("POST", "/api/v1/auth/login", body).status()).isEqualTo(401);
        assertThat(sendBody("POST", "/api/v1/auth/login", body).status()).isEqualTo(401);

        clearInvocations(hasher);

        Resp blocked = sendBody("POST", "/api/v1/auth/login", body);
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);
        verifyNoInteractions(hasher);
    }
}

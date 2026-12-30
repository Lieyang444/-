package com.myfirstproject.backend.auth;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录 IP 失败预算（harden-backend-for-public-launch R5 S5.1/S5.2，体检 H-4）。
 *
 * <p>既有 email 桶（5/15min）只能挡"集中打一个账号"，挡不住"同一出口对 12 个不同邮箱各错一次"的
 * 喷洒。本类钉住新增的 {@code ip:} 失败桶：只计失败、按连接地址分桶、不改 email 桶语义。
 * 匿名连接源借 {@code x-forwarded-for} 从回环经容器 valve 采信（真实拓扑同机 BFF 亦如此）；
 * 业务层不解析该头。
 */
class LoginBudgetTest extends AbstractIntegrationTest {

    private static final String WRONG = "wrong-pass-9";

    @Test
    @DisplayName("S5.1 同一连接地址对 12 个不同 email 各错一次 ⇒ 前 10 次 401，第 11/12 次 429 RATE_LIMITED")
    void ipBucketStopsSprayAcrossDistinctEmails() throws Exception {
        String ip = "203.0.113.44";
        for (int i = 1; i <= 10; i++) {
            Resp ok = attempt("spray-" + i + "@x.com", ip);
            assertThat(ok.status()).as("第 " + i + " 次 " + ok.body()).isEqualTo(401);
            assertThat(json(ok.body()).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
        }
        for (int i = 11; i <= 12; i++) {
            Resp blocked = attempt("spray-" + i + "@x.com", ip);
            assertThat(blocked.status()).as("第 " + i + " 次 " + blocked.body()).isEqualTo(429);
            assertThat(json(blocked.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
            assertThat(Integer.parseInt(blocked.header("Retry-After"))).as("429 必带 Retry-After")
                    .isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    @DisplayName("S5.2 地址维度预算独立：旧地址打满后，换地址对同批 email 仍有完整预算")
    void budgetIsIndependentPerAddress() throws Exception {
        String exhausted = "203.0.113.50";
        for (int i = 1; i <= 10; i++) {
            assertThat(attempt("neighbor-" + i + "@x.com", exhausted).status()).isEqualTo(401);
        }
        assertThat(attempt("neighbor-11@x.com", exhausted).status()).isEqualTo(429);

        Resp fresh = attempt("neighbor-11@x.com", "203.0.113.51");
        assertThat(fresh.status()).as(fresh.body()).isEqualTo(401);
        assertThat(json(fresh.body()).path("code").asString()).isEqualTo("INVALID_CREDENTIALS");
    }

    private Resp attempt(String email, String ip) throws Exception {
        return sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + WRONG + "\"}",
                "x-forwarded-for", ip);
    }
}

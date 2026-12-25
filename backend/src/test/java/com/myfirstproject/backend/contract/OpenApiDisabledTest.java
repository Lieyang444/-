package com.myfirstproject.backend.contract;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * api-contract R4（S4.1/S4.2）：{@code SPRINGDOC_ENABLED=false} 时文档面消失，且业务语义一动不动。
 *
 * 两个点各自都会被写错：
 * <ul>
 * <li>关掉后必须是 <b>404</b>，不是 401/403。放行清单还在（{@code SecurityConfig.PERMIT_ALL} 里的
 *     三条文档路径），但 springdoc 的 handler 没了 → 落到 404。若这里变成 401，等于对外确认
 *     "这儿有个文档端点，只是要登录"——生产不需要这句话。</li>
 * <li>文档开关与写门互不相干。所以本类同时打开 {@code app.require-bff-client}（生产口径），
 *     确认关文档没有把写门一起带走，也没有让凭据端点变得更好走。</li>
 * </ul>
 */
@TestPropertySource(properties = {"SPRINGDOC_ENABLED=false", "app.require-bff-client=true"})
class OpenApiDisabledTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";

    @Test
    @DisplayName("S4.1 三条文档路径 404（不是 401/403），health 200、受保护端点仍 401")
    void s4_1_docsDisappearAs404WithoutTouchingBusinessEndpoints() throws Exception {
        for (String path : new String[]{"/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui.html"}) {
            Resp r = send("GET", path);
            assertThat(r.status()).as(path + " 应 404（不透露存在），实际 body=" + r.body()).isEqualTo(404);
        }
        assertThat(send("GET", "/api/v1/health").status()).isEqualTo(200);

        Resp protectedCall = send("GET", "/api/v1/auth/me");
        assertThat(protectedCall.status()).isEqualTo(401);
        assertThat(protectedCall.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    @DisplayName("S4.2 关文档后写门照旧：缺 x-bff-client 403，带头正常进业务")
    void s4_2_writeGateIsIndependentOfTheDocsSwitch() throws Exception {
        String body = "{\"email\":\"off-02@x.com\",\"password\":\"" + PASSWORD + "\"}";

        Resp noHeader = sendBody("POST", "/api/v1/auth/register", body);
        assertThat(noHeader.status()).as(noHeader.body()).isEqualTo(403);
        assertThat(noHeader.body()).contains("\"code\":\"BFF_CLIENT_REQUIRED\"");

        Resp withHeader = sendBody("POST", "/api/v1/auth/register", body, "x-bff-client", "1");
        assertThat(withHeader.status()).as(withHeader.body()).isEqualTo(201);
    }
}

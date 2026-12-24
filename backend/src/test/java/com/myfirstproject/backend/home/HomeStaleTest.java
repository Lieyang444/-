package com.myfirstproject.backend.home;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * home S3.2 serve-stale：TTL 缩到 1s 验证"到期先供旧值、异步刷新失败保留旧值 + 冷却"。
 */
@TestPropertySource(properties = {
        "app.home.rank-ttl-seconds=1",
        "app.rate-limit.home-read-per-min=1000"
})
class HomeStaleTest extends AbstractIntegrationTest {

    @MockitoBean
    HotAttractionsRepository hotAttractionsRepository;

    private long rankInvocations() {
        return Mockito.mockingDetails(hotAttractionsRepository).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("rank"))
                .count();
    }

    @Test
    void a_stale_servesOldValueWhileAsyncRefreshFailsThenCooldown() throws Exception {
        given(hotAttractionsRepository.rank())
                .willReturn(List.of(Map.of("attractionId", "01930000-0000-7000-8000-000000000001",
                        "slug", "warm-entry", "nameEn", "Warm", "cityCode", "CN-BJ")))
                .willThrow(new RuntimeException("refresh down"));

        JsonNode first = json(send("GET", "/api/v1/home/sections").body());
        assertThat(first.path("hotAttractions").path("items").get(0).path("slug").asString())
                .isEqualTo("warm-entry");
        assertThat(rankInvocations()).isEqualTo(1);

        Thread.sleep(1_300); // TTL(1s) 过期

        Resp staleResp = send("GET", "/api/v1/home/sections"); // 到期请求：同步供 stale，200 不 500
        assertThat(staleResp.status()).isEqualTo(200);
        assertThat(json(staleResp.body()).path("hotAttractions").path("items").get(0).path("slug").asString())
                .isEqualTo("warm-entry");

        long deadline = System.currentTimeMillis() + 3_000; // 异步刷新触发（失败→保留旧值+告警）
        while (rankInvocations() < 2 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertThat(rankInvocations()).isEqualTo(2);

        Resp again = send("GET", "/api/v1/home/sections"); // 刷新失败冷却窗内不再打库
        assertThat(again.status()).isEqualTo(200);
        assertThat(json(again.body()).path("hotAttractions").path("items").get(0).path("slug").asString())
                .isEqualTo("warm-entry");
        assertThat(rankInvocations()).isEqualTo(2);
    }
}

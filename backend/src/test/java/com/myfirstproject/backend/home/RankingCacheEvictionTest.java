package com.myfirstproject.backend.home;

import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** refine-ranking-cache-ttl-and-eviction 1.2：景点数据变更时主动删 Redis 排行榜缓存。 */
class RankingCacheEvictionTest extends AbstractIntegrationTest {

    @MockitoSpyBean
    RankingCacheService rankingCache;

    @Test
    void attractionMutationsEvictHeatRankingCache() throws Exception {
        Resp reg = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"evict-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(reg.status()).isEqualTo(201);
        String access = json(reg.body()).path("accessToken").asText();
        setAdminUserIds(json(reg.body()).path("user").path("id").asText());
        String auth = "Bearer " + access;

        String body = "{\"slug\":\"evict-spot-" + UUID.randomUUID() + "\",\"nameEn\":\"Evict Spot\","
                + "\"cityCode\":\"CN-BJ\"}";
        Resp created = sendBody("POST", "/api/v1/admin/attractions", body, "authorization", auth);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = json(created.body()).path("id").asText();

        Resp patched = sendBody("PATCH", "/api/v1/admin/attractions/" + id,
                "{\"nameEn\":\"Evict Spot Renamed\"}", "authorization", auth);
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        Resp published = sendBody("POST", "/api/v1/admin/attractions/" + id + "/publish", "", "authorization", auth);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        Resp offlined = sendBody("POST", "/api/v1/admin/attractions/" + id + "/offline", "", "authorization", auth);
        assertThat(offlined.status()).as(offlined.body()).isEqualTo(200);

        verify(rankingCache, times(4)).evict("heat");
    }
}

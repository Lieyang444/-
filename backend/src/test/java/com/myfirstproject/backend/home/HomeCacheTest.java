package com.myfirstproject.backend.home;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

/**
 * home A-缓存 / A-故障隔离：mock 榜单仓储（查询计数器=Mokito 调用数），
 * 限流桶放大到 1000/min 以免并发用例先撞 S1.4。
 */
@TestPropertySource(properties = "app.rate-limit.home-read-per-min=1000")
class HomeCacheTest extends AbstractIntegrationTest {

    @MockitoBean
    HotAttractionsRepository hotAttractionsRepository;

    private long rankInvocations() {
        return Mockito.mockingDetails(hotAttractionsRepository).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("rank"))
                .count();
    }

    @Test
    void a_cache_100ConcurrentRequestsTriggerSingleRankQuery() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return send("GET", "/api/v1/home/sections").status();
            }));
        }
        start.countDown();
        for (Future<Integer> f : futures) {
            assertThat(f.get()).isEqualTo(200);
        }
        pool.shutdown();
        assertThat(rankInvocations()).isEqualTo(1); // A-缓存：窗口内聚合 SQL ≤1 次/实例
    }

    @Test
    void a_fault_blockFailureNullsOnlyThatBlock() throws Exception {
        willThrow(new RuntimeException("injected rank failure"))
                .given(hotAttractionsRepository).rank();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, 'Survivor', 'b', 'open', 1, ?, ?, ?)",
                UUID.randomUUID().toString(), now, now, now);

        Resp r = send("GET", "/api/v1/home/sections");
        assertThat(r.status()).as(r.body()).isEqualTo(200); // S1.2：故障区块不拖垮整页
        JsonNode b = json(r.body());
        assertThat(b.path("hotAttractions").isNull()).as(b.path("hotAttractions").toString()).isTrue();
        assertThat(b.path("hotPosts").path("items")).hasSize(1);
        assertThat(b.path("editorPicks").path("items").isArray()).isTrue();
        assertThat(b.path("sceneEntries").path("items").isArray()).isTrue();
    }
}

package com.myfirstproject.backend.guides.index;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.sun.net.httpserver.HttpServer;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * S7.5 一致性验收口径（本地口径）：真实 @Scheduled 链路驱动（覆盖 test profile 的停摆参数），
 * 发布 → doc_embeddings 可检索。本地轮询 50ms 实测秒级，验收口径 ≤60s（默认 5s 轮询亦有 12× 裕量）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.index.poll-ms=50", "app.index.initial-delay-ms=50"})
class IndexPipelineRealtimeTest extends AbstractIntegrationTest {

    private static HttpServer stub;

    @BeforeAll
    static void startStub() throws Exception {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/embeddings", ex -> {
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int inputs = json(req).path("input").size();
            StringBuilder sb = new StringBuilder("{\"data\":[");
            for (int i = 0; i < inputs; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append("{\"index\":").append(i).append(",\"embedding\":[0.5,0.5]}");
            }
            byte[] out = (sb + "]}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        stub.start();
    }

    @AfterAll
    static void stopStub() {
        stub.stop(0);
    }

    @AfterEach
    void clear() {
        environment.getPropertySources().remove("embedTestProps");
    }

    @Test
    void s7_5_publishBecomesSearchableWithinSixtySeconds() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"rt-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        String access = json(r.body()).path("accessToken").asText();
        setAdminUserIds(json(r.body()).path("user").path("id").asText());

        Resp a = sendBody("POST", "/api/v1/admin/attractions", "{\"slug\":\"rt-"
                + UUID.randomUUID().toString().substring(0, 8) + "\",\"nameEn\":\"RT\",\"cityCode\":\"CN-SH\"}",
                "authorization", "Bearer " + access);
        String attrId = json(a.body()).path("id").asText();
        Resp g = sendBody("POST", "/api/v1/admin/guides", "{\"attractionId\":\"" + attrId
                + "\",\"bodyMd\":\"# Realtime\\n\\nindex me.\",\"sourceLinks\":[{\"title\":\"o\","
                + "\"url\":\"https://o.test\"}],\"lastVerifiedAt\":\"2026-12-24\"}",
                "authorization", "Bearer " + access);
        String guideId = json(g.body()).path("id").asText();

        environment.getPropertySources().addFirst(new MapPropertySource("embedTestProps", Map.of(
                "app.embed.model", "stub-embed",
                "app.embed.base-url", "http://127.0.0.1:" + stub.getAddress().getPort())));

        long t0 = System.currentTimeMillis();
        send("POST", "/api/v1/admin/guides/" + guideId + "/publish", "authorization", "Bearer " + access);
        Integer ready = 0;
        while (System.currentTimeMillis() - t0 < 20_000) {
            ready = jdbc.queryForObject("SELECT COUNT(*) FROM doc_embeddings WHERE sourceId = ?",
                    Integer.class, guideId);
            if (ready > 0) {
                break;
            }
            Thread.sleep(50);
        }
        long elapsedMs = System.currentTimeMillis() - t0;
        assertThat(ready).as("发布后 %.1fs 内应可检索（口径 60s）", elapsedMs / 1000.0).isPositive();
        assertThat(elapsedMs).isLessThan(60_000);
    }
}

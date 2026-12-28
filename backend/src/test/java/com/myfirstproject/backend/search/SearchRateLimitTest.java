package com.myfirstproject.backend.search;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.embed.EmbeddingClient;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * search R6（tasks 2.1/2.3）：专属桶 {@code searchLimiter} 存在且阈值可配（此处覆盖为 2/min，
 * 独立类独立上下文，不污染默认 10——WaitlistRateLimitTest / TodoGuardTest 同法）；
 * 键 {@code u:<sub>} 与 {@code ip:<clientIp>} 互不串用。
 */
@TestPropertySource(properties = "app.rate-limit.search-per-min=2")
class SearchRateLimitTest extends AbstractIntegrationTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    @MockitoBean
    EmbeddingClient embed;

    /** 桶存在性本身就是 2.1 的断言：Bean 没定义则上下文起不来（NoSuchBeanDefinition）。 */
    @Autowired
    @Qualifier("searchLimiter")
    private SlidingWindowRateLimiter searchLimiter;

    @BeforeEach
    void unconfiguredVector() {
        given(embed.isConfigured()).willReturn(false);
        seedChunk();
    }

    @Test
    @DisplayName("S6.2：同 IP 第 3 次 429 RATE_LIMITED + Retry-After，额度归还即恢复")
    void ipBucketRejectsThirdHit() throws Exception {
        assertThat(search("203.0.113.11", null).status()).isEqualTo(200);
        assertThat(search("203.0.113.11", null).status()).isEqualTo(200);

        var blocked = search("203.0.113.11", null);
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);

        searchLimiter.clear();   // 模拟窗口滑过
        assertThat(search("203.0.113.11", null).status()).as("额度归还应恢复").isEqualTo(200);
    }

    @Test
    @DisplayName("S6.3：匿名键是 ip——换 IP 换得到额度，同 IP 才互相挤占")
    void anonymousKeyIsClientIp() throws Exception {
        assertThat(search("203.0.113.21", null).status()).isEqualTo(200);
        assertThat(search("203.0.113.21", null).status()).isEqualTo(200);
        assertThat(search("203.0.113.21", null).status()).isEqualTo(429);
        assertThat(search("203.0.113.22", null).status())
                .as("另一个 IP 有自己的预算，不该被邻居的流量打死").isEqualTo(200);
    }

    @Test
    @DisplayName("S6.3：已认证键是 u:sub——同 IP 的匿名流量与登录用户互不串用")
    void authenticatedKeyDoesNotCollideWithIp() throws Exception {
        String token = register("search-rl-user@x.com");

        assertThat(search("203.0.113.31", null).status()).isEqualTo(200);
        assertThat(search("203.0.113.31", null).status()).isEqualTo(200);
        assertThat(search("203.0.113.31", null).status()).isEqualTo(429);   // ip 桶已耗
        assertThat(search("203.0.113.31", token).status())
                .as("同一出口 IP 的登录用户走 u:<sub>，不受 ip 桶影响").isEqualTo(200);
        assertThat(search("203.0.113.99", token).status()).isEqualTo(200);
        assertThat(search("203.0.113.99", token).status())
                .as("换 IP 也换不出登录用户的额度").isEqualTo(429);
    }

    private Resp search(String ip, String bearerToken) throws Exception {
        String q = java.net.URLEncoder.encode("故宫门票", StandardCharsets.UTF_8);
        return bearerToken == null
                ? send("GET", "/api/v1/search?q=" + q, "x-forwarded-for", ip)
                : send("GET", "/api/v1/search?q=" + q, "x-forwarded-for", ip,
                        AUTHORIZATION, "Bearer " + bearerToken);
    }

    private String register(String email) throws Exception {
        var res = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(res.status()).as(res.body()).isEqualTo(201);
        return json(res.body()).path("accessToken").asString();
    }

    private void seedChunk() {
        LocalDateTime now = LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Rate Limit Attraction', ?, 'CN-BJ', 'published', ?, ?)",
                id, "rl-" + id, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('attraction', ?, 0, '故宫门票', '[0.0,1.0]', 2, 1)", id);
    }
}

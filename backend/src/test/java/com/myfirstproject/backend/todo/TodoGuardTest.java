package com.myfirstproject.backend.todo;

import java.util.UUID;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.7：全局防线（todo spec B8 + 全局鉴权约定）。
 *
 * <p>小阈值覆盖（{@code 2/3}）走独立类独立上下文（WaitlistRateLimitTest 同法），
 * 不污染默认 30/120。桶键是 {@code u:userId} 不是 IP——换 IP 换不出额度。
 *
 * <p>"窗口滑过恢复"这里以 {@code clear()} 令牌归还演示性钉端点侧行为：滑窗的出窗语义
 * 由 {@code SlidingWindowRateLimiter} 自身单测钉死，本用例只证<b>端点每次现读同一把桶</b>
 * （额度恢复即放行、非启动期快照）。真拔时钟要为测试开 Clock 注入口，代价大于收益。
 */
@TestPropertySource(properties = {
        "app.rate-limit.todo-write-per-min=2",
        "app.rate-limit.todo-read-per-min=3"})
class TodoGuardTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    /** 归还令牌 = 模拟窗口滑过（每用例基座本就会 clear 全部桶，这里只是用例内主动归还）。 */
    @Autowired
    @Qualifier("todoWriteLimiter")
    private SlidingWindowRateLimiter writeLimiter;

    private String token;

    private void login(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        token = json(r.body()).path("accessToken").asString();
    }

    private Resp create() throws Exception {
        return sendBody("POST", TODOS, "{\"title\":\"t\"}", AUTHORIZATION, "Bearer " + token);
    }

    @Test
    @DisplayName("B8 写限流（覆盖值 2/min）：第 3 发 429+Retry-After、被拒不落库、额度归还即恢复")
    void writeBucketGuardsAndRecovers() throws Exception {
        login("t-guard-w@x.com");

        assertThat(create().status()).isEqualTo(201);
        assertThat(create().status()).isEqualTo(201);

        Resp blocked = create();
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        JsonNode body = json(blocked.body());
        assertThat(body.path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);

        // 限流在解析与入库之前：被拒的那发零落点
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM todo", Integer.class)).isEqualTo(2);

        // 换 IP 换不出额度（键是 u:userId 不是 ip）
        Resp spoofed = sendBody("POST", TODOS, "{\"title\":\"t\"}", AUTHORIZATION, "Bearer " + token,
                "x-forwarded-for", "203.0.113.9");
        assertThat(spoofed.status()).as(spoofed.body()).isEqualTo(429);

        writeLimiter.clear();   // 模拟窗口滑过
        assertThat(create().status()).as("端点每请求现读同一把桶：额度回来了就放行").isEqualTo(201);
    }

    @Test
    @DisplayName("B8 读限流（覆盖值 3/min）：第 4 发列表 429，写侧不受读桶牵连")
    void readBucketOnlyGuardsReads() throws Exception {
        login("t-guard-r@x.com");

        for (int i = 1; i <= 3; i++) {
            assertThat(send("GET", TODOS, AUTHORIZATION, "Bearer " + token).status()).isEqualTo(200);
        }
        Resp blocked = send("GET", TODOS, AUTHORIZATION, "Bearer " + token);
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(blocked.header("Retry-After")).isNotNull();

        // 读桶打满不伤写桶（两把桶各算各的，D6）
        assertThat(create().status()).isEqualTo(201);
    }

    @Test
    @DisplayName("B8 请求体 64KB 闸：64KB+1 → 413 PAYLOAD_TOO_LARGE，坏 JSON 也不例外（未进解析）")
    void bodySizeGate() throws Exception {
        login("t-guard-413@x.com");

        Resp over = sendBody("POST", TODOS, "{\"notes\":\"" + "x".repeat(70000) + "\"}",
                AUTHORIZATION, "Bearer " + token);
        assertThat(over.status()).as(over.body()).isEqualTo(413);
        assertThat(json(over.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");

        Resp brokenHuge = sendBody("POST", TODOS, "{\"notes\":\"" + "x".repeat(70000) + " 坏了",
                AUTHORIZATION, "Bearer " + token);
        assertThat(brokenHuge.status()).as(brokenHuge.body())
                .as("超限 + 坏 JSON：413 赢——413 根本不看内容").isEqualTo(413);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM todo", Integer.class)).isZero();
    }

    @Test
    @DisplayName("游客 × 五端点：无令牌一律 401 AUTH_REQUIRED（Todo 无一公开）")
    void guestRejectedOnAllFiveEndpoints() throws Exception {
        String id = UUID.randomUUID().toString();

        Resp[] guests = {
                sendBody("POST", TODOS, "{\"title\":\"t\"}"),
                send("GET", TODOS),
                send("GET", TODOS + "/" + id),
                sendBody("PATCH", TODOS + "/" + id, "{\"done\":true,\"version\":0}"),
                send("DELETE", TODOS + "/" + id)};
        for (Resp r : guests) {
            assertThat(r.status()).as(r.body()).isEqualTo(401);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        }
    }
}

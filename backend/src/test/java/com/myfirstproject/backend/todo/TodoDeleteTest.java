package com.myfirstproject.backend.todo;

import java.time.LocalDateTime;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.6：{@code DELETE /api/v1/todos/{id}}（todo spec B4）。
 *
 * <p>硬删除要"物理删可证"（行真的不在了，不是软删位）；重复删/删他人与不存在三者
 * 共用同一条 404（前端契约：DELETE 的 404 视同已删、静默处理——后端不许给出
 * "已删除"之类的差异化信息，否则静默契约就被迫长出分支）。
 */
class TodoDeleteTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private String token;
    private String tokenB;
    private String userIdB;

    private void login() throws Exception {
        token = register("t-del-a@x.com")[0];
        String[] b = register("t-del-b@x.com");
        tokenB = b[0];
        userIdB = b[1];
    }

    private String[] register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return new String[]{json(r.body()).path("accessToken").asString(),
                json(r.body()).path("user").path("id").asString()};
    }

    private String create(String bearer, String title) throws Exception {
        Resp r = sendBody("POST", TODOS, "{\"title\":\"" + title + "\"}", AUTHORIZATION, "Bearer " + bearer);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    @Test
    @DisplayName("S4.1 正常删除：204 空体 + 行物理消失 + 随后 GET 404")
    void deleteIsHardAndSilent() throws Exception {
        login();
        String id = create(token, "删我");

        Resp r = send("DELETE", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(204);
        assertThat(r.body()).as("204 无响应体").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM todo WHERE id = ?", Integer.class, id))
                .as("物理删除：行不是打了标记，是不在了").isZero();

        Resp after = send("GET", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token);
        assertThat(after.status()).as(after.body()).isEqualTo(404);
        assertThat(json(after.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");
    }

    @Test
    @DisplayName("S4.2 重复删除：第二刀 404，与'不存在'的 404 逐字节同构（双击删除的静默路径）")
    void secondDeleteIsPlainly404() throws Exception {
        login();
        String id = create(token, "删两次");
        assertThat(send("DELETE", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token).status()).isEqualTo(204);

        Resp second = send("DELETE", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token);
        assertThat(second.status()).as(second.body()).isEqualTo(404);
        assertThat(json(second.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");

        Resp ghost = send("DELETE", TODOS + "/" + UUID.randomUUID(), AUTHORIZATION, "Bearer " + token);
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(ghost.body()).isEqualTo(second.body());
    }

    @Test
    @DisplayName("S4.3 删他人：404 且他人数据毫发无损（他人自己再 GET 仍 200）")
    void deletingOthersIs404AndHarmless() throws Exception {
        login();
        String bId = create(tokenB, "B 的条目");

        Resp r = send("DELETE", TODOS + "/" + bId, AUTHORIZATION, "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");
        assertThat(send("GET", TODOS + "/" + bId, AUTHORIZATION, "Bearer " + tokenB).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S4.4 形状先于查库：非法 id → 400 INVALID_TODO_ID（与 GET/PATCH 同规则）")
    void malformedIdRejected() throws Exception {
        login();
        for (String bad : new String[]{"123", "%3Cscript%3E"}) {
            Resp r = send("DELETE", TODOS + "/" + bad, AUTHORIZATION, "Bearer " + token);
            assertThat(r.status()).as(bad + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).as(bad).isEqualTo("INVALID_TODO_ID");
        }
    }

    @Test
    @DisplayName("游客 DELETE → 401 AUTH_REQUIRED")
    void guestIsRejected() throws Exception {
        Resp r = send("DELETE", TODOS + "/" + UUID.randomUUID());
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

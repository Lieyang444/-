package com.myfirstproject.backend.todo;

import java.time.LocalDateTime;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.4：{@code GET /api/v1/todos/{id}}（todo spec B7）。
 *
 * <p>本文件的<b>主案</b>是"逐字节同构"：不存在、他人条目在 GET/PATCH/DELETE 三面上的 404
 * 必须连字节都一样——探测面为零的前提不是"都返回 404"，而是"404 之间也不可区分"。
 * 形状校验先于查库（连一次 SELECT 都不配，PostAccessGate 同款立场）。
 */
class TodoSingleTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private String token;
    private String userId;
    private String tokenB;
    private String userIdB;

    private void login(String aEmail, String bEmail) throws Exception {
        String[] a = register(aEmail);
        token = a[0];
        userId = a[1];
        String[] b = register(bEmail);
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

    /** 经 API 创建（顺带钉 GET 读到的就是 POST 吐出的那枚实体）。 */
    private String createAs(String bearer, String title) throws Exception {
        Resp r = sendBody("POST", TODOS, "{\"title\":\"" + title + "\"}", AUTHORIZATION, "Bearer " + bearer);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new java.util.ArrayList<>(node.propertyNames()).iterator();
    }

    private String insertTodoFor(String uid, String title) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO todo (id, userId, title, notes, done, version, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, '备注', 0, 0, ?, ?)", id, uid, title, now, now);
        return id;
    }

    @Test
    @DisplayName("S7.1 单查本人条目：200 = 恰七键 Todo，与创建返回同值")
    void getOwnTodo() throws Exception {
        login("t-single-a@x.com", "t-single-b@x.com");
        String id = createAs(token, "单查我");

        Resp r = send("GET", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(keys(data))
                .containsExactly("id", "title", "notes", "done", "version", "createdAt", "updatedAt");
        assertThat(data.path("id").asString()).isEqualTo(id);
        assertThat(data.path("title").asString()).isEqualTo("单查我");
    }

    @Test
    @DisplayName("S7.2 逐字节同构：他人条目 vs 不存在 id 的 GET/PATCH/DELETE 404 响应体一字不差，且不回显 id")
    void notFoundIsByteIdenticalAcrossEndpoints() throws Exception {
        login("t-single-404-a@x.com", "t-single-404-b@x.com");
        String bTodo = insertTodoFor(userIdB, "B 的私密条目");
        String ghost = UUID.randomUUID().toString();

        Resp get = send("GET", TODOS + "/" + bTodo, AUTHORIZATION, "Bearer " + token);
        Resp patch = sendBody("PATCH", TODOS + "/" + bTodo, "{\"title\":\"劫\",\"version\":0}",
                AUTHORIZATION, "Bearer " + token);
        Resp delete = send("DELETE", TODOS + "/" + bTodo, AUTHORIZATION, "Bearer " + token);

        for (Resp r : new Resp[]{get, patch, delete}) {
            assertThat(r.status()).as(r.body()).isEqualTo(404);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");
            assertThat(r.body()).as("404 不回显 id——响应体里不许出现被探测的 id").doesNotContain(bTodo);
        }
        assertThat(patch.body()).isEqualTo(get.body());
        assertThat(delete.body()).isEqualTo(get.body());

        // 不存在 id 的 404 也与之同构（B 的数据未受任何影响）
        Resp ghostGet = send("GET", TODOS + "/" + ghost, AUTHORIZATION, "Bearer " + token);
        assertThat(ghostGet.status()).isEqualTo(404);
        assertThat(ghostGet.body()).isEqualTo(get.body());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM todo WHERE id = ?", Integer.class, bTodo)).isEqualTo(1);
    }

    @Test
    @DisplayName("S7.3 形状先于查库：123/<script>/大写混排/乱串 → 400 INVALID_TODO_ID（spec id 恒小写，大写即形状不符）")
    void malformedIdsRejected() throws Exception {
        login("t-single-shape@x.com", "t-single-shape-b@x.com");

        for (String bad : new String[]{"123", "%3Cscript%3E", "not-a-uuid-at-all",
                "0A9FA6C1-1B2C-3D4E-5F60-718293A4B5C6"}) {
            Resp r = send("GET", TODOS + "/" + bad, AUTHORIZATION, "Bearer " + token);
            assertThat(r.status()).as(bad + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).as(bad).isEqualTo("INVALID_TODO_ID");
        }
    }

    @Test
    @DisplayName("游客单查 → 401 AUTH_REQUIRED")
    void guestIsRejected() throws Exception {
        Resp r = send("GET", TODOS + "/" + UUID.randomUUID());
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

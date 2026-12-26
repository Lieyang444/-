package com.myfirstproject.backend.todo;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.1：{@code POST /api/v1/todos}（todo spec B1/B8）。
 *
 * <p>断言重心是三件"迟早会漂"的事：201 的 data <b>恰七键</b>（多一个是泄漏面）、
 * 归属只从 JWT 来（body 里任何 userId 借道先被 UNKNOWN_FIELD 打死）、
 * 长度口径是<b>码点</b>而不是 UTF-16 长度（emoji 用例专钉）。
 *
 * <p>真 HTTP（RANDOM_PORT 链）而非 MockMvc：写门/认证/封套都在链上，Mock 不得。
 */
class TodoCreateTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private String token;
    private String userId;

    private void loginAs(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        token = json(r.body()).path("accessToken").asString();
        userId = json(r.body()).path("user").path("id").asString();
    }

    private Resp post(String body) throws Exception {
        return sendBody("POST", TODOS, body, AUTHORIZATION, "Bearer " + token);
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    private static List<String> fields(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path("field").asString()));
        return out;
    }

    private int todoCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM todo", Integer.class);
    }

    /** 配额造数走 DB（HTTP 灌 5000 条会先撞写限流 30/min，那是另一条契约）。 */
    private void seedTodos(String uid, int n) {
        List<Object[]> rows = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < n; i++) {
            rows.add(new Object[]{UUID.randomUUID().toString(), uid, "seed-" + i, false, 0, now, now});
        }
        jdbc.batchUpdate("INSERT INTO todo (id, userId, title, done, version, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)", rows);
    }

    @Test
    @DisplayName("S1.1 正常创建：201 封套 + data 恰七键 + done=false version=0 createdAt==updatedAt + userId 取自令牌")
    void createReturnsFullTodo() throws Exception {
        loginAs("t-create@x.com");

        Resp r = post("{\"title\":\"买牛奶\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(body.path("code").asString()).isEqualTo("OK");

        JsonNode data = body.path("data");
        assertThat(keys(data)).containsExactly("id", "title", "notes", "done", "version", "createdAt", "updatedAt");
        assertThat(data.path("title").asString()).isEqualTo("买牛奶");
        assertThat(data.path("notes").isNull()).as("notes 缺省即 null（\"无备注\"位）").isTrue();
        assertThat(data.path("done").asBoolean()).isFalse();
        assertThat(data.path("version").asInt()).isZero();
        assertThat(data.path("createdAt").asString()).isEqualTo(data.path("updatedAt").asString());
        assertThat(data.path("createdAt").asString())
                .as("ISO 8601 UTC 恒含毫秒（D11：不用 Instant.toString，它会甩掉 .000Z）")
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        assertThat(data.path("id").asString()).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

        assertThat(jdbc.queryForMap("SELECT userId FROM todo WHERE id = ?", data.path("id").asString()))
                .as("归属列 == 令牌 sub，不是请求里的任何字段（S1.1 AND）")
                .containsEntry("userId", userId);
    }

    @Test
    @DisplayName("S1.2 首尾空白 trim：存储与返回都是 trim 后值；内部换行/制表原样保留，不 HTML 转义")
    void trimsAndStoresVerbatim() throws Exception {
        loginAs("t-trim@x.com");

        Resp r = post("{\"title\":\"  \\n买牛奶 \\t \"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        assertThat(json(r.body()).path("data").path("title").asString()).isEqualTo("买牛奶");
        assertThat(jdbc.queryForObject("SELECT title FROM todo WHERE id = ?", String.class,
                json(r.body()).path("data").path("id").asString())).isEqualTo("买牛奶");

        Resp inner = post("{\"title\":\"a\\nb\\tc\",\"notes\":\"<b>x</b>\"}");
        assertThat(inner.status()).as(inner.body()).isEqualTo(201);
        assertThat(json(inner.body()).path("data").path("title").asString())
                .as("内部换行/制表是保留项（全局约定：仅剥其余控制字符）").isEqualTo("a\nb\tc");
        assertThat(json(inner.body()).path("data").path("notes").asString())
                .as("服务端不做 HTML 转义——转义是渲染侧职责（全局约定）").isEqualTo("<b>x</b>");
    }

    @Test
    @DisplayName("S1.3 标题三态各钉：缺失/空串/纯空白 → VALIDATION_FAILED field=title 且零写入")
    void titleThreeStatesRejected() throws Exception {
        loginAs("t-title3@x.com");

        for (String body : new String[]{"{}", "{\"title\":\"\"}", "{\"title\":\"   \\t \"}"}) {
            Resp r = post(body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            JsonNode node = json(r.body());
            assertThat(node.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(fields(node)).as("fieldErrors 点名 title").contains("title");
        }
        assertThat(todoCount()).isZero();
    }

    @Test
    @DisplayName("S1.3b 标题长度边界按码点：200 过、201 拒；emoji（UTF-16 双倍长）200 码点必须过")
    void titleLengthIsCodePoints() throws Exception {
        loginAs("t-len@x.com");

        assertThat(post("{\"title\":\"" + "a".repeat(200) + "\"}").status()).isEqualTo(201);
        Resp over = post("{\"title\":\"" + "a".repeat(201) + "\"}");
        assertThat(over.status()).as(over.body()).isEqualTo(400);
        assertThat(json(over.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");

        // "🙂" 每枚 2 个 UTF-16 单位：201 枚 = 402 个 char 但只有 201 个码点；若实现按 UTF-16 计，200 枚那发就会先红
        assertThat(post("{\"title\":\"" + "🙂".repeat(200) + "\"}").status())
                .as("200 码点合法，哪怕 UTF-16 长度 400").isEqualTo(201);
        Resp emojiOver = post("{\"title\":\"" + "🙂".repeat(201) + "\"}");
        assertThat(emojiOver.status()).as("201 码点必须拒").isEqualTo(400);
    }

    @Test
    @DisplayName("S1.4 类型错配：null/数字/数组逐个拒且一次列全 fieldErrors，零写入")
    void typeMismatchesListedTogether() throws Exception {
        loginAs("t-type@x.com");

        for (String body : new String[]{"{\"title\":null}", "{\"title\":123}",
                "{\"title\":\"ok\",\"notes\":123}", "{\"title\":\"ok\",\"notes\":[\"a\"]}",
                "{\"title\":true,\"notes\":{}}"}) {
            Resp r = post(body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            JsonNode node = json(r.body());
            assertThat(node.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(node.path("fieldErrors").size()).as(body).isGreaterThanOrEqualTo(1);
        }

        Resp both = post("{\"title\":123,\"notes\":456}");
        assertThat(both.status()).as(both.body()).isEqualTo(400);
        assertThat(fields(json(both.body()))).as("两字段都错就一次列全，不挤牙膏").containsExactly("title", "notes");
        assertThat(todoCount()).isZero();
    }

    @Test
    @DisplayName("S1.5 备注超长：2000 过、2001 拒 field=notes")
    void notesLengthBoundary() throws Exception {
        loginAs("t-notes@x.com");

        assertThat(post("{\"title\":\"t\",\"notes\":\"" + "x".repeat(2000) + "\"}").status()).isEqualTo(201);
        Resp over = post("{\"title\":\"t\",\"notes\":\"" + "x".repeat(2001) + "\"}");
        assertThat(over.status()).as(over.body()).isEqualTo(400);
        assertThat(json(over.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(fields(json(over.body()))).contains("notes");
    }

    @Test
    @DisplayName("S1.6 未知字段拒收：userId/done/status 借道一律 UNKNOWN_FIELD，严禁借创建指定归属或初始状态")
    void unknownFieldsRejectedWithoutWrite() throws Exception {
        loginAs("t-unknown@x.com");

        for (String body : new String[]{"{\"title\":\"t\",\"userId\":\"" + UUID.randomUUID() + "\"}",
                "{\"title\":\"t\",\"done\":true}", "{\"title\":\"t\",\"status\":\"all\"}",
                "{\"title\":\"t\",\"version\":0}"}) {
            Resp r = post(body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).as(body).isEqualTo("UNKNOWN_FIELD");
        }
        assertThat(todoCount()).isZero();
    }

    @Test
    @DisplayName("S1.7 坏 JSON 与非对象体都归 MALFORMED_REQUEST（与 UNKNOWN_FIELD 分家）")
    void malformedBody() throws Exception {
        loginAs("t-malformed@x.com");

        for (String body : new String[]{"not json{{{", "[]", "\"just a string\"", ""}) {
            Resp r = post(body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).as(body).isEqualTo("MALFORMED_REQUEST");
        }
        assertThat(todoCount()).isZero();
    }

    @Test
    @DisplayName("S1.8 配额防线：第 5001 条 409 QUOTA_EXCEEDED 且零写入（D5：count-then-insert）")
    void quotaRejectsThe5001st() throws Exception {
        loginAs("t-quota@x.com");
        seedTodos(userId, 5000);
        assertThat(todoCount()).isEqualTo(5000);

        Resp r = post("{\"title\":\"第5001条\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(409);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("QUOTA_EXCEEDED");
        assertThat(todoCount()).as("被拒不落库").isEqualTo(5000);
    }

    @Test
    @DisplayName("S1.9 控制字符剥除：\\u0000–\\u001F 除 \\n/\\t 外剔除，其余原样（全局约定）")
    void controlCharsStripped() throws Exception {
        loginAs("t-ctrl@x.com");

        // JSON 里必须走反斜杠-u 转义——裸控制字符连合法 JSON 都不是
        Resp r = post("{\"title\":\"a\\u0001b\\u0007c\\u001Fd\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        assertThat(json(r.body()).path("data").path("title").asString()).isEqualTo("abcd");

        Resp kept = post("{\"title\":\"x\\ty\\nz\"}");
        assertThat(kept.status()).as(kept.body()).isEqualTo(201);
        assertThat(json(kept.body()).path("data").path("title").asString()).isEqualTo("x\ty\nz");
    }

    @Test
    @DisplayName("游客 POST → 401 AUTH_REQUIRED（全局约定：Todo 全私有，链上真 HTTP）")
    void guestIsRejected() throws Exception {
        Resp r = sendBody("POST", TODOS, "{\"title\":\"t\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

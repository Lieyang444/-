package com.myfirstproject.backend.todo;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.2–2.3：{@code GET /api/v1/todos}（todo spec B2 + D2/D13）。
 *
 * <p>钉三件契约核心：容器<b>恰两键</b> {@code {items,nextCursor}}（没有 total——keyset 不承诺
 * 计数，给了就有人依赖它做页数推算）、全序 {@code createdAt DESC, id DESC}（DATETIME(3) 撞值
 * 时破平只能靠 id）、游标四成因同一 {@code INVALID_CURSOR} 同一判词且<b>绝不回退第一页</b>。
 *
 * <p>造数直接走 JDBC 显式时间戳——顺序断言不能建立在使用例间毫秒级 now() 的相对大小上。
 */
class TodoListTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    /** 撞值钉子：多行 DATETIME(3) 逐毫秒相同，破平必须走 id DESC。 */
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 1, 12, 0, 0, 0);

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

    /** 显式时间戳造数：顺序/撞值场景的确定性来自这里，不来自 now()。 */
    private String insertTodo(String uid, String title, boolean done, LocalDateTime createdAt) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO todo (id, userId, title, notes, done, version, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, NULL, ?, 0, ?, ?)", id, uid, title, done, createdAt, createdAt);
        return id;
    }

    private Resp list(String query, String bearer) throws Exception {
        return send("GET", TODOS + (query.isEmpty() ? "" : "?" + query), AUTHORIZATION, "Bearer " + bearer);
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    private JsonNode data200(String query, String bearer) throws Exception {
        Resp r = list(query, bearer);
        assertThat(r.status()).as(query + " → " + r.body()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        JsonNode data = body.path("data");
        assertThat(keys(data))
                .as("容器恰两键，无 total（D13：给了就有人算页数）").containsExactly("items", "nextCursor");
        return data;
    }

    private static List<String> idsOf(JsonNode data) {
        List<String> out = new ArrayList<>();
        data.path("items").forEach(i -> out.add(i.path("id").asString()));
        return out;
    }

    /** 与 PostsFeedTest 同判例：exp 注入口是包内的，宁可测试里反射，也不把它开成 public。 */
    private CursorService signer() {
        return new CursorService(environment.getProperty("app.cursor-secret"));
    }

    private String expiredCursor(String bindA) throws Exception {
        Method create = CursorService.class.getDeclaredMethod("create",
                String.class, String.class, LocalDateTime.class, String.class, long.class);
        create.setAccessible(true);
        return (String) create.invoke(signer(), bindA, "todo", LocalDateTime.now(),
                UUID.randomUUID().toString(), Instant.now().toEpochMilli() - 1_000);
    }

    // ===== 2.2 基础形状与过滤 =====

    @Test
    @DisplayName("S2.1 空库：200 items=[] nextCursor=null（不是缺键也不是空串）")
    void emptyList() throws Exception {
        login("t-list-empty-a@x.com", "t-list-empty-b@x.com");

        JsonNode data = data200("", token);
        assertThat(data.path("items")).isEmpty();
        assertThat(data.path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("S2.1b 默认倒序 + 缺省 limit 20 + 项恰七键 + 他人数据不可见")
    void defaultOrderAndIsolation() throws Exception {
        login("t-list-order-a@x.com", "t-list-order-b@x.com");
        for (int i = 0; i < 25; i++) {
            insertTodo(userId, "a-" + i, false, T0.plusMinutes(i));
        }
        String bId = insertTodo(userIdB, "b-secret", false, T0.plusMinutes(99));

        JsonNode data = data200("", token);
        assertThat(data.path("items")).hasSize(20);
        List<String> ids = idsOf(data);
        assertThat(ids).as("B 的行一个字节都不出现").doesNotContain(bId);
        for (int i = 1; i < ids.size(); i++) {
            String prevCreatedAt = data.path("items").get(i - 1).path("createdAt").asString();
            String curCreatedAt = data.path("items").get(i).path("createdAt").asString();
            assertThat(prevCreatedAt).isGreaterThanOrEqualTo(curCreatedAt);
        }
        assertThat(data.path("items").get(0).path("createdAt").asString())
                .isEqualTo(T0.plusMinutes(24).format(java.time.format.DateTimeFormatter
                        .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")));
        for (JsonNode item : data.path("items")) {
            assertThat(keys(item))
                    .containsExactly("id", "title", "notes", "done", "version", "createdAt", "updatedAt");
        }
        assertThat(data.path("nextCursor").isNull()).isFalse();
    }

    @Test
    @DisplayName("S2.1c 同刻撞值钉：createdAt 逐毫秒相同 → 破平恒 id DESC")
    void tieBreakIsIdDesc() throws Exception {
        login("t-list-tie@x.com", "t-list-tie-b@x.com");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ids.add(insertTodo(userId, "tie-" + i, false, T0));
        }
        List<String> expected = new ArrayList<>(ids);
        expected.sort(java.util.Comparator.reverseOrder());

        JsonNode data = data200("", token);
        assertThat(idsOf(data)).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("S2.2 三过滤：active 全 false、done 全 true、all 混装")
    void statusFilters() throws Exception {
        login("t-list-filter@x.com", "t-list-filter-b@x.com");
        insertTodo(userId, "u1", false, T0.plusMinutes(1));
        insertTodo(userId, "u2", false, T0.plusMinutes(2));
        insertTodo(userId, "d1", true, T0.plusMinutes(3));

        for (JsonNode item : data200("status=active", token).path("items")) {
            assertThat(item.path("done").asBoolean()).isFalse();
        }
        JsonNode donePage = data200("status=done", token);
        assertThat(donePage.path("items")).hasSize(1);
        assertThat(donePage.path("items").get(0).path("done").asBoolean()).isTrue();
        assertThat(data200("status=all", token).path("items")).hasSize(3);
    }

    @Test
    @DisplayName("S2.2b status 枚举外值 → VALIDATION_FAILED field=status")
    void badStatus() throws Exception {
        login("t-list-status@x.com", "t-list-status-b@x.com");

        Resp r = list("status=ARCHIVED", token);
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode body = json(r.body());
        assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.path("fieldErrors").get(0).path("field").asString()).isEqualTo("status");
    }

    @Test
    @DisplayName("S2.2c limit 约束 1–100：0/101/abc 各拒且 field=limit；100 过")
    void limitBounds() throws Exception {
        login("t-list-limit@x.com", "t-list-limit-b@x.com");

        for (String q : new String[]{"limit=0", "limit=101", "limit=abc", "limit=-1"}) {
            Resp r = list(q, token);
            assertThat(r.status()).as(q + " → " + r.body()).isEqualTo(400);
            JsonNode body = json(r.body());
            assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(body.path("fieldErrors").get(0).path("field").asString()).isEqualTo("limit");
        }
        insertTodo(userId, "x", false, T0);
        assertThat(list("limit=100", token).status()).isEqualTo(200);
        assertThat(list("limit=1", token).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S2.3 静态集翻页：limit=10 三页 10/10/5，无重无漏，到底 nextCursor=null")
    void paginationNoDupNoGap() throws Exception {
        login("t-list-page@x.com", "t-list-page-b@x.com");
        Set<String> all = new HashSet<>();
        for (int i = 0; i < 25; i++) {
            all.add(insertTodo(userId, "p-" + i, false, T0.plusMinutes(i)));
        }

        Set<String> seen = new LinkedHashSet<>();
        String cursor = null;
        int pages = 0;
        int[] sizes = new int[3];
        while (true) {
            String q = "limit=10" + (cursor == null ? "" : "&cursor=" + urlEncode(cursor));
            JsonNode data = data200(q, token);
            List<String> page = idsOf(data);
            sizes[pages] = page.size();
            pages++;
            for (String id : page) {
                assertThat(seen.add(id)).as("第 " + pages + " 页出现重复条目 " + id).isTrue();
            }
            JsonNode next = data.path("nextCursor");
            if (next.isNull()) {
                break;
            }
            cursor = next.asString();
            assertThat(pages).as("游标不收敛——死循环").isLessThan(5);
        }
        assertThat(pages).isEqualTo(3);
        assertThat(sizes).containsExactly(10, 10, 5);
        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    @DisplayName("S2.4 跨用户复用游标不可见：B 用 A 签的游标 → INVALID_CURSOR（绑定即拒）")
    void cursorIsUserBound() throws Exception {
        login("t-list-bind-a@x.com", "t-list-bind-b@x.com");
        for (int i = 0; i < 3; i++) {
            insertTodo(userId, "a-" + i, false, T0.plusMinutes(i));
        }
        String aCursor = data200("limit=2", token).path("nextCursor").asString();

        Resp r = list("limit=2&cursor=" + urlEncode(aCursor), tokenB);
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("INVALID_CURSOR");
    }

    // ===== 2.3 游标四成因同一判词 =====

    @Test
    @DisplayName("tasks 2.3 四成因（不可解码/篡改/跨用户/过期）→ 同一 400 INVALID_CURSOR 同一判词，不回退第一页")
    void invalidCursorFourCausesSameVerdict() throws Exception {
        login("t-list-cursor@x.com", "t-list-cursor-b@x.com");
        for (int i = 0; i < 3; i++) {
            insertTodo(userId, "c-" + i, false, T0.plusMinutes(i));
        }
        String legit = data200("limit=2", token).path("nextCursor").asString();

        List<String> bodies = new ArrayList<>();

        // 成因①不可解码：连 base64 都不是
        Resp undecodable = list("cursor=" + urlEncode("n0t-b4s64!!cur$or"), token);
        bodies.add(sameVerdict(undecodable));

        // 成因②篡改：载荷换字节、签名原样带（验签必炸）
        int dot = legit.lastIndexOf('.');
        String payload = new String(Base64.getUrlDecoder().decode(legit.substring(0, dot)), StandardCharsets.UTF_8);
        String tampered = Base64.getUrlEncoder().withoutPadding()
                .encodeToString((payload + "X").getBytes(StandardCharsets.UTF_8)) + "." + legit.substring(dot + 1);
        bodies.add(sameVerdict(list("cursor=" + urlEncode(tampered), token)));

        // 成因③跨用户重放：给 B 的 userId 合法签一枚，A 拿来用（载荷明文不可信，签名才是裁决）
        String crossUser = signer().create(userIdB, "todo", T0, UUID.randomUUID().toString());
        bodies.add(sameVerdict(list("cursor=" + urlEncode(crossUser), token)));

        // 成因④过期：签名完好但 exp 已过（15min 窗口）
        bodies.add(sameVerdict(list("cursor=" + urlEncode(expiredCursor(userId)), token)));

        assertThat(bodies).as("四成因响应逐字节一致——不给任何探测面").hasSize(4);
        assertThat(new HashSet<>(bodies)).as(bodies.toString()).hasSize(1);
    }

    private String sameVerdict(Resp r) {
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        JsonNode body = json(r.body());
        assertThat(body.path("code").asString()).isEqualTo("INVALID_CURSOR");
        assertThat(body.path("message").asString()).isNotEmpty();
        return r.body();
    }

    private static String urlEncode(String v) {
        return java.net.URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("游客 GET 列表 → 401 AUTH_REQUIRED")
    void guestIsRejected() throws Exception {
        Resp r = send("GET", TODOS);
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

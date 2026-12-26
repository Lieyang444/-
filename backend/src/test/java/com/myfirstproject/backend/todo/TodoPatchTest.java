package com.myfirstproject.backend.todo;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-todo-list tasks 2.5：{@code PATCH /api/v1/todos/{id}}（todo spec B3 + design D10/D12）。
 *
 * <p>本文件的两根主梁：
 * ① <b>判定顺序链</b>（429→413→MALFORMED→INVALID_ID→404→IMMUTABLE/UNKNOWN→VALIDATION→409→NO_UPDATES）
 * 每一环取一对"两个坏条件同时在场，只有先行的那个说话"的钉；
 * ② <b>乐观锁</b>：version 不论大小只要不等即 409（超前也拒——客户端时钟不会永远落后），
 * 409 的 {@code data.current} 带服务端现值，同版本并发成功数恒 ==1。
 *
 * <p>NO_UPDATES 在 409 之后（D10 明文）：{@code {"version":坏值}} 这种"空更新+坏版本"
 * 归 409 不归 400——测试按 spec 顺序钉，不给实现留自由发挥的缝。
 */
class TodoPatchTest extends AbstractIntegrationTest {

    private static final String TODOS = "/api/v1/todos";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private String token;
    private String userId;

    private void login() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"t-patch-" + UUID.randomUUID().toString().substring(0, 8)
                        + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        token = json(r.body()).path("accessToken").asString();
        userId = json(r.body()).path("user").path("id").asString();
    }

    private JsonNode create(String title, String notesJson) throws Exception {
        String body = notesJson == null ? "{\"title\":\"" + title + "\"}"
                : "{\"title\":\"" + title + "\",\"notes\":" + notesJson + "}";
        Resp r = sendBody("POST", TODOS, body, AUTHORIZATION, "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data");
    }

    private Resp patch(String id, String body) throws Exception {
        return sendBody("PATCH", TODOS + "/" + id, body, AUTHORIZATION, "Bearer " + token);
    }

    private JsonNode get(String id) throws Exception {
        Resp r = send("GET", TODOS + "/" + id, AUTHORIZATION, "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return json(r.body()).path("data");
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    private static List<String> fields(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path("field").asString()));
        return out;
    }

    // ===== 语义主路径 =====

    @Test
    @DisplayName("S3.1 部分更新不串字段：只交 done → title/notes 原值不动，version+1、updatedAt 变新")
    void partialUpdateTouchesOnlySubmittedFields() throws Exception {
        login();
        JsonNode todo = create("原始标题", "\"原备注\"");
        String id = todo.path("id").asString();
        String createdAt = todo.path("createdAt").asString();
        TimeUnit.MILLISECONDS.sleep(5);   // DATETIME(3) 粒度下的"变新"要跨毫秒才可断

        Resp r = patch(id, "{\"done\":true,\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode data = json(r.body()).path("data");
        assertThat(data.path("done").asBoolean()).isTrue();
        assertThat(data.path("version").asInt()).as("仅成功变更 +1").isEqualTo(1);
        assertThat(data.path("title").asString()).isEqualTo("原始标题");
        assertThat(data.path("notes").asString()).isEqualTo("原备注");
        assertThat(data.path("createdAt").asString()).isEqualTo(createdAt);
        assertThat(data.path("updatedAt").asString()).isGreaterThan(createdAt);
    }

    @Test
    @DisplayName("S3.2 幂等无操作：值全同 → 200 现值且 version/updatedAt 纹丝不动（双击完成走此路）")
    void idempotentNoOpIs200() throws Exception {
        login();
        JsonNode todo = create("同一个", null);
        String id = todo.path("id").asString();
        String updatedAt = todo.path("updatedAt").asString();

        Resp doneNoOp = patch(id, "{\"done\":false,\"version\":0}");
        assertThat(doneNoOp.status()).as(doneNoOp.body()).isEqualTo(200);
        assertThat(json(doneNoOp.body()).path("data").path("version").asInt()).isZero();
        assertThat(json(doneNoOp.body()).path("data").path("updatedAt").asString()).isEqualTo(updatedAt);

        Resp titleNoOp = patch(id, "{\"title\":\"同一个\",\"version\":0}");
        assertThat(titleNoOp.status()).as(titleNoOp.body()).isEqualTo(200);
        assertThat(json(titleNoOp.body()).path("data").path("version").asInt()).isZero();

        Resp notesNullOnNull = patch(id, "{\"notes\":null,\"version\":0}");
        assertThat(notesNullOnNull.status()).as(notesNullOnNull.body())
                .as("null 对 null 也是幂等（null=无备注，与'清掉什么'无关）").isEqualTo(200);
        assertThat(json(notesNullOnNull.body()).path("data").path("version").asInt()).isZero();
        assertThat(jdbc.queryForObject("SELECT version FROM todo WHERE id = ?", Long.class, id)).isZero();
    }

    @Test
    @DisplayName("S3.3 notes:null 是显式清除；缺省 notes 键才是不修改")
    void explicitNullClearsNotes() throws Exception {
        login();
        JsonNode todo = create("带备注", "\"待清除\"");
        String id = todo.path("id").asString();

        Resp r = patch(id, "{\"notes\":null,\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(json(r.body()).path("data").path("notes").isNull()).isTrue();
        assertThat(json(r.body()).path("data").path("version").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT notes FROM todo WHERE id = ?", String.class, id)).isNull();
    }

    @Test
    @DisplayName("S3.4 版本落后也 409：body.data.current 带服务端快照，原数据不被覆盖")
    void staleVersionRejectedWithCurrentSnapshot() throws Exception {
        login();
        JsonNode todo = create("权威值", null);
        String id = todo.path("id").asString();
        assertThat(patch(id, "{\"done\":true,\"version\":0}").status()).isEqualTo(200);   // → version 1

        Resp r = patch(id, "{\"title\":\"迟到的写\",\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(409);
        JsonNode body = json(r.body());
        assertThat(body.path("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(keys(body.path("data"))).containsExactly("current");
        JsonNode current = body.path("data").path("current");
        assertThat(keys(current))
                .containsExactly("id", "title", "notes", "done", "version", "createdAt", "updatedAt");
        assertThat(current.path("version").asInt()).isEqualTo(1);
        assertThat(current.path("title").asString()).isEqualTo("权威值");

        JsonNode after = get(id);
        assertThat(after.path("title").asString()).as("被拒的写零落点").isEqualTo("权威值");
        assertThat(after.path("version").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("S3.4b 版本超前同样 409（spec 明文'不论大小'——客户端时钟不会永远落后）")
    void futureVersionAlsoRejected() throws Exception {
        login();
        JsonNode todo = create("t", null);

        Resp r = patch(todo.path("id").asString(), "{\"title\":\"t2\",\"version\":999}");
        assertThat(r.status()).as(r.body()).isEqualTo(409);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("VERSION_CONFLICT");
        assertThat(json(r.body()).path("data").path("current").path("version").asInt()).isZero();
    }

    @Test
    @DisplayName("S3.5 同版本并发：恰好一个 200、一个 409，终态 version==1（乐观锁单写者）")
    void sameVersionConcurrencyHasExactlyOneWinner() throws Exception {
        login();
        JsonNode todo = create("t", null);
        String id = todo.path("id").asString();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        Callable<Resp> taskA = () -> { gate.await(); return patch(id, "{\"title\":\"赢家的写\",\"version\":0}"); };
        Callable<Resp> taskB = () -> { gate.await(); return patch(id, "{\"title\":\"输家的写\",\"version\":0}"); };
        Future<Resp> fa = pool.submit(taskA);
        Future<Resp> fb = pool.submit(taskB);
        gate.countDown();
        List<Integer> statuses = new ArrayList<>();
        statuses.add(fa.get(10, TimeUnit.SECONDS).status());
        statuses.add(fb.get(10, TimeUnit.SECONDS).status());
        pool.shutdown();

        assertThat(statuses).as("成功数恒 ==1").containsExactlyInAnyOrder(200, 409);
        JsonNode finalTodo = get(id);
        assertThat(finalTodo.path("version").asInt()).isEqualTo(1);
        assertThat(finalTodo.path("title").asString()).isIn("赢家的写", "输家的写");
    }

    // ===== 判定顺序链（D10）：每环一对钉 =====

    @Test
    @DisplayName("顺序钉① 429 压过一切：第 31 次写 429+Retry-After，超限后连 64KB 超限体也是 429 先行")
    void rateLimitOutranksEverything() throws Exception {
        login();
        JsonNode todo = create("t", null);
        String id = todo.path("id").asString();

        // 1 次 POST + 29 次成功 PATCH = 30 枚写令牌
        for (int i = 1; i <= 29; i++) {
            Resp ok = patch(id, "{\"title\":\"t" + i + "\",\"version\":" + (i - 1) + "}");
            assertThat(ok.status()).as("PATCH#" + i + " " + ok.body()).isEqualTo(200);
        }
        Resp blocked = patch(id, "{\"title\":\"第31发\",\"version\":29}");
        assertThat(blocked.status()).as(blocked.body()).isEqualTo(429);
        assertThat(json(blocked.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(blocked.header("Retry-After"))).isBetween(1, 60);

        // 桶已空手：64KB+1 的体也轮不到 413 说话（顺序链最顶是 429）
        String filler = "x".repeat(70000);
        Resp overSized = patch(id, "{\"notes\":\"" + filler + "\",\"version\":29}");
        assertThat(overSized.status()).as(overSized.body()).isEqualTo(429);
        assertThat(jdbc.queryForObject("SELECT version FROM todo WHERE id = ?", Long.class, id)).isEqualTo(29L);
    }

    @Test
    @DisplayName("顺序钉② 413 先于解析：64KB+1 一律 413（坏 JSON 也一样）；恰好 64KB 才轮到解析报 VALIDATION")
    void payloadGateBeforeParse() throws Exception {
        login();
        String id = create("t", null).path("id").asString();

        String prefix = "{\"notes\":\"";
        String suffix = "\",\"version\":0}";
        int fillAt = 65536 - (prefix.length() + suffix.length());
        String atLimit = prefix + "x".repeat(fillAt) + suffix;
        String overLimit = prefix + "x".repeat(fillAt + 1) + suffix;
        assertThat(atLimit.getBytes(StandardCharsets.UTF_8)).hasSize(65536);
        assertThat(overLimit.getBytes(StandardCharsets.UTF_8)).hasSize(65537);

        Resp over = patch(id, overLimit);
        assertThat(over.status()).as("64KB+1 → 413").isEqualTo(413);
        assertThat(json(over.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");

        String brokenHuge = prefix + "x".repeat(fillAt + 1) + " 坏掉的尾部";
        Resp brokenOver = patch(id, brokenHuge);
        assertThat(brokenOver.status()).as("超限+坏 JSON：413 赢，未进解析").isEqualTo(413);
        assertThat(json(brokenOver.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");

        Resp atLimitResp = patch(id, atLimit);
        assertThat(atLimitResp.status()).as("恰 64KB 过闸，进解析后 notes 超长 → VALIDATION").isEqualTo(400);
        assertThat(json(atLimitResp.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("顺序钉③ MALFORMED 先于 id 裁决：坏 id 路径 + 坏 JSON → MALFORMED_REQUEST")
    void malformedOutranksIdCheck() throws Exception {
        login();
        Resp r = patch("123", "{oops");
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    @DisplayName("顺序钉④ INVALID_TODO_ID 先于 404：坏形状 id 连'不存在'都不配说")
    void invalidIdOutranksNotFound() throws Exception {
        login();
        Resp r = patch("123", "{\"title\":\"x\",\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("INVALID_TODO_ID");
    }

    @Test
    @DisplayName("顺序钉⑤ 404 先于字段裁决：不存在 id + 一堆非法字段 → TODO_NOT_FOUND")
    void notFoundOutranksFieldChecks() throws Exception {
        login();
        Resp r = patch(UUID.randomUUID().toString(),
                "{\"userId\":\"x\",\"bogus\":1,\"title\":\"\",\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");
    }

    @Test
    @DisplayName("顺序钉⑥ IMMUTABLE 先于 UNKNOWN 先于 VALIDATION：三个坏字段同场，只有 IMMUTABLE 说话")
    void immutableThenUnknownThenValidation() throws Exception {
        login();
        String id = create("t", null).path("id").asString();

        Resp immutableWins = patch(id, "{\"userId\":\"x\",\"bogus\":1,\"title\":\"\",\"version\":0}");
        assertThat(immutableWins.status()).as(immutableWins.body()).isEqualTo(400);
        assertThat(json(immutableWins.body()).path("code").asString()).isEqualTo("IMMUTABLE_FIELD");
        assertThat(fields(json(immutableWins.body()))).contains("userId");

        for (String f : new String[]{"id", "createdAt"}) {
            Resp r = patch(id, "{\"" + f + "\":\"whatever\",\"version\":0}");
            assertThat(r.status()).as(f + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).as(f).isEqualTo("IMMUTABLE_FIELD");
        }

        Resp unknownWins = patch(id, "{\"bogus\":1,\"title\":\"\",\"version\":0}");
        assertThat(unknownWins.status()).as(unknownWins.body()).isEqualTo(400);
        assertThat(json(unknownWins.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        assertThat(get(id).path("version").asInt()).as("被拒的写零落点").isZero();
    }

    @Test
    @DisplayName("顺序钉⑦ VALIDATION 先于 409 且一次列全：坏 title + 坏 version 同报，version 错值也不许抢 409")
    void validationOutranksConflict() throws Exception {
        login();
        String id = create("t", null).path("id").asString();

        Resp bothBad = patch(id, "{\"title\":\"\",\"version\":\"abc\"}");
        assertThat(bothBad.status()).as(bothBad.body()).isEqualTo(400);
        JsonNode body = json(bothBad.body());
        assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(fields(body)).containsExactly("title", "version");

        Resp badTitleWrongVersion = patch(id, "{\"title\":\"\",\"version\":999}");
        assertThat(badTitleWrongVersion.status()).as(badTitleWrongVersion.body())
                .as("类型/长度问题没清账，轮不到 409 说话").isEqualTo(400);
        assertThat(json(badTitleWrongVersion.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    @DisplayName("顺序钉⑧ 409 先于 NO_UPDATES：只带 version 且是坏值 → VERSION_CONFLICT（D10 明钉）")
    void conflictOutranksNoUpdates() throws Exception {
        login();
        String id = create("t", null).path("id").asString();

        Resp r = patch(id, "{\"version\":999}");
        assertThat(r.status()).as(r.body()).isEqualTo(409);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("VERSION_CONFLICT");
    }

    @Test
    @DisplayName("S3.6 空更新：{} 与只带合法 version → 400 NO_UPDATES，数据与 version 不动")
    void emptyUpdateIsNoUpdates() throws Exception {
        login();
        JsonNode todo = create("t", null);
        String id = todo.path("id").asString();
        String updatedAt = todo.path("updatedAt").asString();

        Resp empty = patch(id, "{}");
        assertThat(empty.status()).as(empty.body()).isEqualTo(400);
        assertThat(json(empty.body()).path("code").asString()).isEqualTo("NO_UPDATES");

        Resp onlyVersion = patch(id, "{\"version\":0}");
        assertThat(onlyVersion.status()).as(onlyVersion.body()).isEqualTo(400);
        assertThat(json(onlyVersion.body()).path("code").asString()).isEqualTo("NO_UPDATES");

        JsonNode after = get(id);
        assertThat(after.path("version").asInt()).isZero();
        assertThat(after.path("updatedAt").asString()).isEqualTo(updatedAt);
    }

    // ===== version 校验与更新后校验 =====

    @Test
    @DisplayName("S3.7 version 缺失/字符串/小数/负数 → VALIDATION_FAILED field=version，零变更")
    void versionFieldValidation() throws Exception {
        login();
        String id = create("t", null).path("id").asString();

        for (String body : new String[]{"{\"title\":\"x\"}", "{\"title\":\"x\",\"version\":\"abc\"}",
                "{\"title\":\"x\",\"version\":1.5}", "{\"title\":\"x\",\"version\":-1}"}) {
            Resp r = patch(id, body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            JsonNode node = json(r.body());
            assertThat(node.path("code").asString()).as(body).isEqualTo("VALIDATION_FAILED");
            assertThat(fields(node)).as(body).contains("version");
        }
        assertThat(get(id).path("version").asInt()).isZero();
    }

    @Test
    @DisplayName("S3.8 更新后超长即整笔拒：version 不递增、updatedAt 不刷新")
    void overlongUpdateRejectsWholeWrite() throws Exception {
        login();
        JsonNode todo = create("t", null);
        String id = todo.path("id").asString();

        Resp r = patch(id, "{\"title\":\"" + "a".repeat(201) + "\",\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(fields(json(r.body()))).contains("title");
        assertThat(get(id).path("updatedAt").asString()).isEqualTo(todo.path("updatedAt").asString());
    }

    @Test
    @DisplayName("S3.9 目标非本人 → 404 TODO_NOT_FOUND（与不存在同构已在 TodoSingleTest 钉死）")
    void patchOthersTodoIs404() throws Exception {
        login();
        Resp other = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"t-patch-other@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(other.status()).as(other.body()).isEqualTo(201);
        String otherUserId = json(other.body()).path("user").path("id").asString();

        String otherId = UUID.randomUUID().toString();
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        jdbc.update("INSERT INTO todo (id, userId, title, done, version, createdAt, updatedAt)"
                + " VALUES (?, ?, 'x', 0, 0, ?, ?)", otherId, otherUserId, now, now);

        Resp r = patch(otherId, "{\"title\":\"越权\",\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(404);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("TODO_NOT_FOUND");
    }

    @Test
    @DisplayName("游客 PATCH → 401 AUTH_REQUIRED")
    void guestIsRejected() throws Exception {
        Resp r = sendBody("PATCH", TODOS + "/" + UUID.randomUUID(), "{\"done\":true,\"version\":0}");
        assertThat(r.status()).as(r.body()).isEqualTo(401);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

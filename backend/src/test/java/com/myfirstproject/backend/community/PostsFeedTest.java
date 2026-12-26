package com.myfirstproject.backend.community;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.home.HomeService;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-post-list-stats-pagination tasks 3.1：{@code GET /api/v1/posts}（community R12）。
 *
 * <p>用真实 HTTP（{@link AbstractIntegrationTest} 的 RANDOM_PORT 链）而不是 MockMvc：
 * 本端点有一半的风险在<b>链上</b>——{@code SecurityConfig.PERMIT_ALL_GET} 漏登记零尾段路径就是
 * 401，Mock 掉过滤器链的那套测法对此完全无感（评论/回复两处已为此留过案）。
 *
 * <p>断言的重心放在三件"迟早会漂"的事上：列表项七键的<b>精确</b>键集（多一个 replyCount 就有人
 * 拿它当评论数读）、三计数与详情同值、游标页与 offset 页逐条同序。
 */
class PostsFeedTest extends AbstractIntegrationTest {

    private static final String FEED = "/api/v1/posts";

    /** 撞值钉子用的同一时刻（DATETIME(3) 逐毫秒相同，破平只能靠 id）。 */
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 1, 12, 0, 0, 0);

    private static final String PASSWORD = "correct-horse-9";

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    /** 显式给 id 与 publishedAt：撞值场景要求两行的排序键逐毫秒相同，不能靠 now()。 */
    private String post(String title, String status, LocalDateTime publishedAt, String bodyMd) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, ?, 7, ?, ?, ?)", id, title, bodyMd, status,
                publishedAt, T0.minusDays(30), T0.minusDays(30));
        return id;
    }

    private String post(String title, LocalDateTime publishedAt) {
        return post(title, "open", publishedAt, "body of " + title);
    }

    private String post(String title, LocalDateTime publishedAt, String bodyMd) {
        return post(title, "open", publishedAt, bodyMd);
    }

    /** 按 id 排序取列表项的 postId 序列（比较两页时顺序即断言对象）。 */
    private List<String> ids(JsonNode data) {
        List<String> out = new ArrayList<>();
        data.path("list").forEach(item -> out.add(item.path("postId").asString()));
        return out;
    }

    private JsonNode page(String query) throws Exception {
        Resp r = send("GET", FEED + (query.isEmpty() ? "" : "?" + query));
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return json(r.body());
    }

    private int seq;

    private String user() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"feed-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("user").path("id").asString();
    }

    /**
     * 造一个<b>签名正确但已过期</b>的游标：{@code CursorService} 的 exp 注入口刻意留成包内
     * （业务侧永远只能拿 15min TTL），所以这里反射调它——宁可测试里多三行反射，
     * 也不为测试便利把"签一枚永不过期游标"的能力开成 public。
     *
     * <p>另注：这里<b>不注入容器里那个 bean</b> 而是 new 一份吃同一枚密钥的实例——bean 若被
     * AOP 包成代理，反射调包内方法会以"对象不是声明类的实例"红掉，与要证的事无关。
     */
    private CursorService signer() {
        return new CursorService(environment.getProperty("app.cursor-secret"));
    }

    private String expiredCursor() throws Exception {
        Method create = CursorService.class.getDeclaredMethod("create",
                String.class, String.class, LocalDateTime.class, String.class, long.class);
        create.setAccessible(true);
        return (String) create.invoke(signer(), "posts", "", LocalDateTime.now(),
                UUID.randomUUID().toString(), Instant.now().toEpochMilli() - 1_000);
    }

    @Test
    @DisplayName("S12.1 游客首屏：200 + 容器恰五键 + 项恰七键（postId 不是 id，且无 replyCount）")
    void guestFirstScreenHasExactShape() throws Exception {
        String longBody = "阿".repeat(200);
        String firstId = post("first", T0.plusHours(2));
        String longId = post("long", T0.plusHours(1), longBody);

        Resp r = send("GET", FEED);
        assertThat(r.status()).as(r.body()).isEqualTo(200);   // 漏登记 PERMIT_ALL_GET 即 401
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(body.path("code").asString()).isEqualTo("OK");

        JsonNode data = body.path("data");
        assertThat(keys(data)).containsExactly("list", "total", "page", "size", "nextCursor");
        assertThat(data.path("page").asInt()).isEqualTo(1);
        assertThat(data.path("size").asInt()).isEqualTo(20);
        assertThat(data.path("total").asLong()).isEqualTo(2);
        assertThat(data.path("list")).hasSize(2);
        // 序为 publishedAt DESC：plusHours(2) 那条在前
        assertThat(ids(data)).containsExactly(firstId, longId);

        JsonNode first = data.path("list").get(0);
        assertThat(keys(first)).containsExactly(
                "postId", "title", "excerpt", "publishedAt", "commentCount", "upCount", "favoriteCount");
        assertThat(first.path("title").asString()).isEqualTo("first");
        assertThat(first.path("publishedAt").asString()).isEqualTo(HomeService.isoMillis(T0.plusHours(2)));

        // excerpt 与热帖流 R4 同一函数同一口径（160 码点 + 省略号），不是各截一份
        JsonNode longItem = data.path("list").get(1);
        assertThat(longItem.path("excerpt").asString()).isEqualTo(HomeService.excerpt(longBody));
        assertThat(longItem.path("excerpt").asString()).hasSize(161);
        // 三计数无值即 0（不是 null、不是缺键）
        assertThat(longItem.path("commentCount").isNumber()).isTrue();
        assertThat(longItem.path("commentCount").asLong()).isZero();
        assertThat(longItem.path("upCount").asLong()).isZero();
        assertThat(longItem.path("favoriteCount").asLong()).isZero();
        // 可缓存性同详情口径（S12.10 的缓存侧）
        assertThat(r.header("cache-control")).isEqualTo("public, max-age=0, s-maxage=60");
    }

    @Test
    @DisplayName("S12.2 三计数与详情逐字段同值：顶层未删才计评论、down 不并入 up、收藏数按人")
    void countsAgreeWithDetailEndpoint() throws Exception {
        String postId = post("counted", T0.plusHours(3));
        String other = post("plain", T0.plusHours(2));
        List<String> users = List.of(user(), user(), user(), user());

        String kept = comment(postId, users.get(0));
        comment(postId, users.get(1));                       // 第二条顶层，保留
        comment(postId, users.get(2), null, true);           // 第三条顶层，软删 → 不计
        comment(postId, users.get(3), kept, false);          // 挂在保留评论下的两条回复
        comment(postId, users.get(1), kept, false);          // → 都不计顶层数
        comment(other, users.get(0));
        vote(postId, users.get(0), "up");
        vote(postId, users.get(1), "up");
        vote(postId, users.get(2), "down");
        for (String u : users) {
            favorite(postId, u);
        }

        JsonNode item = page("size=50").path("data").path("list").get(0);
        assertThat(item.path("postId").asString()).isEqualTo(postId);
        assertThat(item.path("commentCount").asLong()).as("3 顶层 − 1 软删；回复不计入").isEqualTo(2);
        assertThat(item.path("upCount").asLong()).isEqualTo(2);
        assertThat(item.path("favoriteCount").asLong()).isEqualTo(4);

        Resp detail = send("GET", FEED + "/" + postId);
        assertThat(detail.status()).as(detail.body()).isEqualTo(200);
        JsonNode d = json(detail.body());
        assertThat(d.path("commentCount").asLong()).isEqualTo(item.path("commentCount").asLong());
        assertThat(d.path("upCount").asLong()).isEqualTo(item.path("upCount").asLong());
    }

    @Test
    @DisplayName("S12.3 offline 帖既不入选也不入 total")
    void offlinePostIsAbsentFromListAndTotal() throws Exception {
        for (int i = 0; i < 4; i++) {
            post("p" + i, T0.plusHours(i));
        }
        String offline = post("gone", "offline", T0.plusHours(9), "body");

        JsonNode data = page("size=50").path("data");
        assertThat(data.path("total").asLong()).isEqualTo(4);
        assertThat(ids(data)).doesNotContain(offline);
    }

    @Test
    @DisplayName("S12.4 游标页 == page=2 页；撞值处不跳行不重行；全量翻页不重不漏")
    void cursorPagesMatchOffsetAndBreakTiesOnId() throws Exception {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            all.add(post("t" + i, T0.plusHours(20 - i)));
        }
        // 两行 publishedAt 逐毫秒相同：单列游标在这里必跳行或重行
        String tieOld = post("tie-a", T0.plusHours(5));
        String tieNew = post("tie-b", T0.plusHours(5));
        all.add(tieOld);
        all.add(tieNew);

        JsonNode first = page("size=5").path("data");
        assertThat(ids(first)).hasSize(5);
        String cursor = first.path("nextCursor").asString();
        assertThat(cursor).isNotBlank();

        JsonNode viaCursor = page("cursor=" + cursor + "&size=5");
        JsonNode viaOffset = page("page=2&size=5");
        assertThat(ids(viaCursor.path("data"))).isEqualTo(ids(viaOffset.path("data")));
        assertThat(ids(viaCursor.path("data"))).doesNotContainAnyElementsOf(ids(first));

        // 沿游标走到底：12 条不重不漏，且顺序 == offset 全量顺序（第二页就是上面那页，不重取）
        List<String> walked = new ArrayList<>(ids(first));
        walked.addAll(ids(viaCursor.path("data")));
        String next = viaCursor.path("data").path("nextCursor").asString();
        int guard = 0;
        while (next != null && !next.isEmpty() && guard++ < 10) {
            JsonNode data = page("cursor=" + next + "&size=5").path("data");
            walked.addAll(ids(data));
            next = data.path("nextCursor").isNull() ? null : data.path("nextCursor").asString();
        }
        List<String> fullOrder = ids(page("size=50").path("data"));
        assertThat(fullOrder).containsExactlyInAnyOrderElementsOf(all);   // 12 条一帖不少
        assertThat(walked).containsExactlyElementsOf(fullOrder);
        // 撞值两帖必是末两行且相邻（最旧的两条），彼此由 id DESC 定序——不是插入序、不是随机
        List<String> tail = fullOrder.subList(fullOrder.size() - 2, fullOrder.size());
        assertThat(tail).containsExactlyInAnyOrder(tieOld, tieNew);
        assertThat(tail.get(0)).isEqualTo(tieOld.compareTo(tieNew) > 0 ? tieOld : tieNew);
        // 破平确定性：再读一次全量，逐条同序（否则游标在撞值处必跳行或重行）
        assertThat(ids(page("size=50").path("data"))).isEqualTo(fullOrder);
    }

    @Test
    @DisplayName("S12.5 到底与空页：200 + list=[] + nextCursor=null（不是空串、不缺键）+ total 仍真值")
    void endOfFeedIsNullCursorNotFourOFour() throws Exception {
        for (int i = 0; i < 3; i++) {
            post("e" + i, T0.plusHours(i));
        }
        JsonNode data = page("page=2&size=10").path("data");
        assertThat(ids(data)).isEmpty();
        assertThat(data.path("nextCursor").isNull()).isTrue();
        assertThat(data.path("nextCursor").isMissingNode()).isFalse();
        assertThat(data.path("total").asLong()).isEqualTo(3);

        // 恰好一页装完：不发出游标（发出去就是一句"还有下一页"的谎言）
        JsonNode whole = page("size=10").path("data");
        assertThat(whole.path("nextCursor").isNull()).isTrue();
        assertThat(whole.path("list")).hasSize(3);
    }

    @Test
    @DisplayName("S12.6 四种坏游标成因同一 400 INVALID_CURSOR 同一文案，不回第一页")
    void everyBadCursorCauseIsTheSameFourHundred() throws Exception {
        for (int i = 0; i < 6; i++) {
            post("c" + i, T0.plusHours(i));
        }
        String good = page("size=2").path("data").path("nextCursor").asString();

        // ① 签名不符：改 payload 段中部字符（保持可解与规范，让 HMAC 而不是解码先拒）
        char mid = good.charAt(3);
        String tampered = good.substring(0, 3) + (mid == 'A' ? 'B' : 'A') + good.substring(4);
        // ② 非规范编码：签名段（HMAC 32B → 末字符只有 2 位有效）换一枚同组异字符，
        //    解码字节不变、签名照验通过，只有"规范编码校验"能拦下它
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        int dot = good.lastIndexOf('.');
        String sig = good.substring(dot + 1);
        char sigLast = sig.charAt(sig.length() - 1);
        int idx = alphabet.indexOf(sigLast);
        char alt = alphabet.charAt((idx & ~0x03) | ((idx & 0x03) == 1 ? 2 : 1));   // 同组内另一枚
        assertThat(alt).as("非规范变体必须与原字符不同").isNotEqualTo(sigLast);
        String nonCanonical = good.substring(0, dot + 1) + sig.substring(0, sig.length() - 1) + alt;
        // ③ 过期（签名有效）
        String expired = expiredCursor();
        // ④ 跨面复用：guides 的面（city/tag）签出的游标打到 posts
        String foreign = signer().create("CN-BJ", "history", LocalDateTime.now(), "guide-1");

        for (String bad : List.of(tampered, nonCanonical, expired, foreign)) {
            Resp r = send("GET", FEED + "?cursor=" + bad + "&size=2");
            assertThat(r.status()).as(bad + " -> " + r.body()).isEqualTo(400);
            JsonNode body = json(r.body());
            assertThat(body.path("code").asString()).isEqualTo("INVALID_CURSOR");
            assertThat(body.path("message").asString()).isEqualTo("Cursor is invalid or expired.");
            assertThat(body.path("data").isMissingNode()).isTrue();
        }
        // 不是 500、也没被静默降级成第一页
        assertThat(page("size=2").path("data").path("list")).hasSize(2);
    }

    @Test
    @DisplayName("S12.7 cursor 与 page 同给以 cursor 为准，page 回 null 自证模式")
    void cursorWinsAndPageReflectsMode() throws Exception {
        for (int i = 0; i < 8; i++) {
            post("w" + i, T0.plusHours(i));
        }
        String cursor = page("size=3").path("data").path("nextCursor").asString();

        JsonNode mixed = page("cursor=" + cursor + "&page=3&size=3").path("data");
        JsonNode pure = page("cursor=" + cursor + "&size=3").path("data");
        assertThat(mixed.path("page").isNull()).isTrue();
        assertThat(ids(mixed)).isEqualTo(ids(pure));
        assertThat(mixed.path("size").asInt()).isEqualTo(3);
        assertThat(mixed.path("total").asLong()).isEqualTo(8);
    }

    @Test
    @DisplayName("S12.8 size=500 钳到 100（不报错）；size=0/size=abc/page=0 各落 VALIDATION_FAILED")
    void sizeIsClampedAndInvalidParamsAreFieldErrors() throws Exception {
        post("only", T0);

        JsonNode clamped = page("size=500").path("data");
        assertThat(clamped.path("size").asInt()).isEqualTo(100);
        assertThat(clamped.path("total").asLong()).isEqualTo(1);

        for (String query : List.of("size=0", "size=abc", "page=0")) {
            Resp r = send("GET", FEED + "?" + query);
            assertThat(r.status()).as(query + " -> " + r.body()).isEqualTo(400);
            JsonNode body = json(r.body());
            assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            String field = body.path("fieldErrors").get(0).path("field").asString();
            assertThat(field).isEqualTo(query.startsWith("page") ? "page" : "size");
        }
    }

    // ===== R13 add-post-list-sorting：sort 三取值 =====

    @Test
    @DisplayName("S13.2 sort=upCount：票数降序、无票沉底、破平确定，且展示值即排序基数")
    void upCountSortOrdersByVotesWithDeterministicTieBreak() throws Exception {
        String a = post("a", T0.plusHours(1));   // 2 票 → 首位
        String b = post("b", T0.plusHours(3));   // 1 票，publishedAt 较新 → D 前
        String c = post("c", T0.plusHours(9));   // 无票但最新发布 → 按 0 沉底，不插队
        String d = post("d", T0.plusHours(2));   // 1 票，与 B 同票破平
        List<String> users = List.of(user(), user(), user());
        vote(a, users.get(0), "up");
        vote(a, users.get(1), "up");
        vote(b, users.get(0), "up");
        vote(d, users.get(2), "up");

        JsonNode data = page("sort=upCount&size=20").path("data");
        assertThat(ids(data)).containsExactly(a, b, d, c);
        // "按 2 排却显示 1" 是聚合序最丢人的错：序与展示必须出自同一份谓词
        List<Integer> shown = new ArrayList<>();
        data.path("list").forEach(item -> shown.add(item.path("upCount").asInt()));
        assertThat(shown).containsExactly(2, 1, 1, 0);
        assertThat(data.path("total").asLong()).isEqualTo(4);
        assertThat(data.path("nextCursor").isNull()).as("聚合排序不发游标").isTrue();
    }

    @Test
    @DisplayName("S13.3 sort=commentCount：顶层未删才计、回复不计——与 S12.2 同口径")
    void commentCountSortUsesTopLevelUndeletedPredicate() throws Exception {
        String busy = post("busy", T0.plusHours(1));
        String quiet = post("quiet", T0.plusHours(9));   // 最新发布但仅 1 评论 → 沉底
        List<String> users = List.of(user(), user(), user(), user(), user());
        String kept = comment(busy, users.get(0));
        comment(busy, users.get(1));                     // 第二条顶层，保留
        comment(busy, users.get(2), null, true);         // 第三条顶层，软删 → 排序也不该数它
        comment(busy, users.get(3), kept, false);        // 挂在保留评论下的两条回复
        comment(busy, users.get(4), kept, false);        // → 都不进排序基数
        comment(quiet, users.get(0));

        JsonNode data = page("sort=commentCount").path("data");
        assertThat(ids(data)).containsExactly(busy, quiet);
        assertThat(data.path("list").get(0).path("commentCount").asInt()).isEqualTo(2);
        assertThat(data.path("list").get(1).path("commentCount").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("S13.4 offline 剔除与 total 三排序同形（排序参数不是权限开关）")
    void offlineExclusionAndTotalAreIdenticalAcrossSorts() throws Exception {
        for (int i = 0; i < 4; i++) {
            post("s" + i, T0.plusHours(i));
        }
        String offline = post("gone", "offline", T0.plusHours(9), "body");

        for (String query : List.of("", "sort=publishedAt", "sort=upCount", "sort=commentCount")) {
            JsonNode data = page(query).path("data");
            assertThat(data.path("total").asLong()).as(query).isEqualTo(4);
            assertThat(ids(data)).as(query).doesNotContain(offline);
        }
    }

    @Test
    @DisplayName("S13.5 聚合排序 × 合法游标 → INVALID_CURSOR 同一文案；缺省序下同游标仍可用")
    void aggregateSortRejectsCursorWithoutDegradation() throws Exception {
        for (int i = 0; i < 6; i++) {
            post("g" + i, T0.plusHours(i));
        }
        String cursor = page("size=2").path("data").path("nextCursor").asString();
        assertThat(cursor).isNotBlank();

        for (String sort : List.of("upCount", "commentCount")) {
            Resp r = send("GET", FEED + "?sort=" + sort + "&cursor=" + cursor + "&size=2");
            assertThat(r.status()).as(sort + " -> " + r.body()).isEqualTo(400);
            JsonNode body = json(r.body());
            // 与 S12.6 四成因同一判词：用法错误不伪装成数据结束，也不静默降级成第一页
            assertThat(body.path("code").asString()).isEqualTo("INVALID_CURSOR");
            assertThat(body.path("message").asString()).isEqualTo("Cursor is invalid or expired.");
            assertThat(body.path("data").isMissingNode()).isTrue();
        }
        // 拒绝组合不许烧掉游标：缺省序下同一枚照样续页（部署不作废在途游标的另一半）
        JsonNode viaCursor = page("cursor=" + cursor + "&size=2").path("data");
        assertThat(ids(viaCursor)).hasSize(2);
        // 显式 sort=publishedAt 就是默认排序：游标位同样有效
        assertThat(ids(page("sort=publishedAt&cursor=" + cursor + "&size=2").path("data")))
                .isEqualTo(ids(viaCursor));
    }

    @Test
    @DisplayName("S13.6 聚合排序 offset 页：nextCursor 恒 null 而 total/page 是真值")
    void aggregateSortNeverEmitsCursorEvenWithMorePages() throws Exception {
        for (int i = 0; i < 7; i++) {
            post("n" + i, T0.plusHours(i));
        }
        JsonNode data = page("sort=commentCount&page=1&size=5").path("data");
        assertThat(data.path("list")).hasSize(5);
        assertThat(data.path("total").asLong()).as("库内明显不止 5 条，total 不许缩水").isEqualTo(7);
        assertThat(data.path("page").asInt()).isEqualTo(1);
        // null 在此是"本排序无游标位"，不是"到底"——但键必须在，不许缺
        assertThat(data.path("nextCursor").isNull()).isTrue();
        assertThat(data.path("nextCursor").isMissingNode()).isFalse();
    }

    @Test
    @DisplayName("S13.7 非法 sort 值 → VALIDATION_FAILED field=sort（不回落默认）；size 钳制三排序一致")
    void invalidSortIsValidationFailureNotSilentDefault() throws Exception {
        post("only", T0);

        for (String sort : List.of("views", "", "upCount%20desc")) {
            Resp r = send("GET", FEED + "?sort=" + sort);
            assertThat(r.status()).as("sort=[" + sort + "] -> " + r.body()).isEqualTo(400);
            JsonNode body = json(r.body());
            assertThat(body.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(body.path("fieldErrors").get(0).path("field").asString()).isEqualTo("sort");
        }

        // 缺省 20 / 钳 100 在聚合排序下同口径，不因新参数路径各钳一套
        assertThat(page("sort=upCount&size=500").path("data").path("size").asInt()).isEqualTo(100);
        assertThat(page("sort=commentCount").path("data").path("size").asInt()).isEqualTo(20);
    }

    // ===== 明细种子（直插，三张表的口径由 FeedAggregateTest 另钉） =====

    private String comment(String postId, String userId) {
        return comment(postId, userId, null, false);
    }

    private String comment(String postId, String userId, String parentId, boolean deleted) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO comments (id, postId, userId, parentCommentId, bodyMd, createdAt, updatedAt,"
                + " deletedAt) VALUES (?, ?, ?, ?, 'b', ?, ?, ?)",
                id, postId, userId, parentId, Instant.now(), Instant.now(), deleted ? Instant.now() : null);
        return id;
    }

    private void vote(String postId, String userId, String value) {
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, ?, ?)",
                userId, postId, value, Instant.now());
    }

    private void favorite(String postId, String userId) {
        jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt) VALUES (?, ?, ?)",
                userId, postId, Instant.now());
    }
}

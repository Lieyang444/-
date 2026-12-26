package com.myfirstproject.backend.home;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * home R1/R2/R3/R4/R5/R6/R7 接口契约（add-home-feed）。
 * 榜单缓存/并发/serve-stale 拆到 HomeCacheTest、HomeStaleTest（需 mock 仓储与调 TTL）。
 * 基座每用例清表 + clear 限流桶 + clear BlockCache，测试间无缓存串扰。
 */
class HomeFeedTest extends AbstractIntegrationTest {

    private static final String SECTIONS = "/api/v1/home/sections";
    private static final String SLOTS = "/api/v1/admin/recommend-slots";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String access;
    private String sub;

    private void loginAs(String email) throws Exception {
        var r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
        sub = json(r.body()).path("user").path("id").asText();
    }

    private void loginAsOperator() throws Exception {
        loginAs("op-" + UUID.randomUUID() + "@x.com");
        setAdminUserIds(sub);
    }

    // ---- 直 SQL 自种（test profile 无 dev 种子，S4.4） ----

    /** 景点：默认 published；返回 id。 */
    private String seedAttraction(String nameEn, String slug) {
        return seedAttraction(nameEn, slug, "published");
    }

    private String seedAttraction(String nameEn, String slug, String status) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'CN-BJ', ?, ?, ?)",
                id, nameEn, slug, status, now, now);
        return id;
    }

    /** 景点攻略：与 attraction 1:1；返回 guide id。 */
    private String seedGuide(String attractionId, String status) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, sourceLinks, lastVerifiedAt,"
                        + " status, publishedAt, createdAt, updatedAt) VALUES (?, ?, '# g', '[]', ?, ?, ?, ?, ?)",
                id, attractionId, TODAY, status, "published".equals(status) ? now : null, now, now);
        return id;
    }

    /** 场景卡：默认 published；publishedAt 可指定（同 tag 取最新）。 */
    private String seedCard(String tag, String slug, String status, LocalDateTime publishedAt) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO scene_cards (id, slug, title, bodyMd, scenarioTag, sourceLinks, lastVerifiedAt,"
                        + " status, publishedAt, createdAt, updatedAt) VALUES (?, ?, ?, 'B', ?, '[]', ?, ?, ?, ?, ?)",
                id, slug, slug, tag, TODAY, status, "published".equals(status) ? publishedAt : null, now, now);
        return id;
    }

    private void seedPv(String targetType, String targetId, LocalDate date, int pv) {
        jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv) VALUES (?, ?, ?, ?)",
                targetType, targetId, date.toString(), pv);
    }

    /** 帖子：status open/resolved/offline；返回 id。 */
    private String seedPost(String title, String bodyMd, int replyCount, String status, String cardId) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("INSERT INTO posts (id, title, bodyMd, cardId, status, replyCount, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, title, bodyMd, cardId, status, replyCount, now, now, now);
        return id;
    }

    private Resp sections() throws Exception {
        return send("GET", SECTIONS);
    }

    // ================= R1 聚合读 =================

    @Test
    void s1_1_returnsFourBlocksInFixedShape() throws Exception {
        String a = seedAttraction("Alpha", "alpha");
        seedGuide(a, "published");
        seedCard("payment", "pay-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        seedPost("Hello", "Body text.", 3, "open", null);
        seedPv("attraction", a, TODAY, 5);

        Resp r = sections();
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode b = json(r.body());
        assertThat(b.propertyNames())
                .containsExactly("editorPicks", "hotAttractions", "hotPosts", "sceneEntries");
        for (String block : new String[]{"editorPicks", "hotAttractions", "hotPosts", "sceneEntries"}) {
            assertThat(b.path(block).path("items").isArray()).as(block + ": " + b.path(block)).isTrue();
            assertThat(b.path(block).path("generatedAt").asString())
                    .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        }
        assertThat(b.path("editorPicks").path("items")).hasSize(0); // 未设推荐位 → 空数组（S2.2），非 null
        assertThat(b.path("hotAttractions").path("items")).hasSize(1);
        assertThat(b.path("hotPosts").path("items")).hasSize(1);
        assertThat(b.path("sceneEntries").path("items")).hasSize(1);
    }

    @Test
    void s1_3_rejectsAnyQueryParamWithUnknownField() throws Exception {
        Resp r = send("GET", SECTIONS + "?preview=1");
        assertThat(r.status()).isEqualTo(400);
        JsonNode b = json(r.body());
        assertThat(b.path("code").asString()).isEqualTo("UNKNOWN_FIELD");
        assertThat(b.path("fieldErrors").get(0).path("field").asString()).isEqualTo("preview");
    }

    @Test
    void s1_4_anonymousIpRateLimit60PerMinute() throws Exception {
        for (int i = 1; i <= 60; i++) {
            Resp r = sections();
            assertThat(r.status()).as("request #" + i).isEqualTo(200);
        }
        Resp limited = sections();
        assertThat(limited.status()).isEqualTo(429);
        assertThat(json(limited.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(limited.header("retry-after")).isNotNull();
    }

    // ================= R2 编辑推荐位 =================

    private Resp patchSlots(String itemsJson) throws Exception {
        return sendBody("PATCH", SLOTS, "{\"items\":" + itemsJson + "}",
                "authorization", "Bearer " + access);
    }

    @Test
    void s2_1_editorPicksAssembledBySortOrder() throws Exception {
        String a = seedAttraction("Picked", "picked-attr");
        String g = seedGuide(a, "published");
        String c = seedCard("transit", "picked-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        loginAsOperator();
        Resp patch = patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + c + "\"},"
                + "{\"targetType\":\"guide\",\"targetId\":\"" + g + "\"}]");
        assertThat(patch.status()).as(patch.body()).isEqualTo(200);

        JsonNode items = json(sections().body()).path("editorPicks").path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("targetType").asString()).isEqualTo("card");
        assertThat(items.get(0).path("cardId").asString()).isEqualTo(c);
        assertThat(items.get(0).path("slug").asString()).isEqualTo("picked-card");
        assertThat(items.get(0).path("title").isTextual()).isTrue();
        assertThat(items.get(1).path("targetType").asString()).isEqualTo("guide");
        assertThat(items.get(1).path("attractionId").asString()).isEqualTo(a);
        assertThat(items.get(1).path("slug").asString()).isEqualTo("picked-attr");
        assertThat(items.get(1).path("nameEn").asString()).isEqualTo("Picked");
        assertThat(items.get(1).path("cityCode").asString()).isEqualTo("CN-BJ");
    }

    @Test
    void s2_2_skipsTargetsNoLongerPublishedAtReadTime() throws Exception {
        String c1 = seedCard("dining", "slot-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        String a2 = seedAttraction("Drafty", "drafty-attr", "published");
        String g2 = seedGuide(a2, "draft"); // guide 非 published → 即使 attraction published 也跳过
        loginAsOperator();
        assertThat(patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + c1 + "\"},"
                + "{\"targetType\":\"guide\",\"targetId\":\"" + g2 + "\"}]").status()).isEqualTo(400);
        // 上一步：guide draft 应在 PATCH 就被拒（S2.3 非 published 400）；改卡后演示读时跳过
        assertThat(patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + c1 + "\"}]").status()).isEqualTo(200);
        assertThat(json(sections().body()).path("editorPicks").path("items")).hasSize(1);

        jdbc.update("UPDATE scene_cards SET status = 'draft' WHERE id = ?", c1); // 事后下线
        homeCaches.forEach(BlockCache::clear); // 模拟区块 TTL(300s) 到期后重读
        assertThat(json(sections().body()).path("editorPicks").path("items")).hasSize(0); // 读时跳过，不回填
    }

    @Test
    void s2_3_patchFullReplaceIsIdempotentUpsert() throws Exception {
        String g1 = seedGuide(seedAttraction("One", "slot-one"), "published");
        String c1 = seedCard("refund", "slot-refund", "published", LocalDateTime.now(ZoneOffset.UTC));
        String g2 = seedGuide(seedAttraction("Two", "slot-two"), "published");
        loginAsOperator();

        String body = "[{\"targetType\":\"guide\",\"targetId\":\"" + g1 + "\"},"
                + "{\"targetType\":\"card\",\"targetId\":\"" + c1 + "\"}]";
        Resp first = patchSlots(body);
        Resp replay = patchSlots(body);
        assertThat(first.status()).as(first.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(first.body()); // 同 body 重放字节一致

        Resp list = send("GET", SLOTS, "authorization", "Bearer " + access);
        assertThat(list.status()).isEqualTo(200);
        JsonNode items = json(list.body()).path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("targetId").asString()).isEqualTo(g1);
        assertThat(items.get(0).path("sortOrder").asInt()).isEqualTo(1);
        assertThat(items.get(0).propertyNames())
                .containsExactly("targetType", "targetId", "sortOrder");

        // 整组替换：提交集外 active 置 0；同 target 复用原行（uq_target upsert 不新增行）
        assertThat(patchSlots("[{\"targetType\":\"guide\",\"targetId\":\"" + g2 + "\"}]").status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recommend_slots", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT active FROM recommend_slots WHERE targetId = ?", Integer.class, c1)).isEqualTo(0);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM recommend_slots WHERE targetId = ?", Integer.class, g1)).isEqualTo(1);
        assertThat(json(sections().body()).path("editorPicks").path("items")).hasSize(1);
    }

    @Test
    void s2_3_rejectsOversizeAndDuplicateTargetsWithFieldOnItems() throws Exception {
        String g = seedGuide(seedAttraction("Dup", "dup-attr"), "published");
        loginAsOperator();
        Resp dup = patchSlots("[{\"targetType\":\"guide\",\"targetId\":\"" + g + "\"},"
                + "{\"targetType\":\"guide\",\"targetId\":\"" + g + "\"}]");
        assertThat(dup.status()).isEqualTo(400);
        assertThat(json(dup.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(dup.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("items");

        StringBuilder seven = new StringBuilder("[");
        for (int i = 0; i < 7; i++) {
            seven.append(i > 0 ? "," : "")
                    .append("{\"targetType\":\"guide\",\"targetId\":\"00000000-0000-0000-0000-00000000000")
                    .append(i + "\"}");
        }
        Resp over = patchSlots(seven + "]");
        assertThat(over.status()).as(over.body()).isEqualTo(400);
        assertThat(json(over.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("items");
    }

    @Test
    void s2_3_locatesMissingAndUnpublishedTargetsByIndex() throws Exception {
        String draft = seedGuide(seedAttraction("Undraft", "undraft-attr"), "draft");
        String okCard = seedCard("payment", "locate-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        loginAsOperator();
        Resp missing = patchSlots("[{\"targetType\":\"guide\",\"targetId\":\""
                + UUID.randomUUID() + "\"}]");
        assertThat(missing.status()).isEqualTo(400);
        assertThat(json(missing.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(missing.body()).path("fieldErrors").get(0).path("field").asString())
                .isEqualTo("items[0].targetId");
        assertThat(json(missing.body()).path("fieldErrors").get(0).path("code").asString())
                .isEqualTo("TARGET_NOT_FOUND");

        Resp unpublished = patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + okCard
                + "\"},{\"targetType\":\"guide\",\"targetId\":\"" + draft + "\"}]");
        assertThat(unpublished.status()).isEqualTo(400);
        assertThat(json(unpublished.body()).path("fieldErrors").get(0).path("field").asString())
                .isEqualTo("items[1].targetId");
        assertThat(json(unpublished.body()).path("fieldErrors").get(0).path("code").asString())
                .isEqualTo("TARGET_NOT_PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recommend_slots", Integer.class)).isEqualTo(0);
    }

    @Test
    void s2_4_adminEndpointsRequireOperator() throws Exception {
        Resp anon = send("GET", SLOTS);
        assertThat(anon.status()).isEqualTo(401);
        loginAs("plain-" + UUID.randomUUID() + "@x.com"); // 有效 JWT，不在白名单
        Resp forbidden = send("GET", SLOTS, "authorization", "Bearer " + access);
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(json(forbidden.body()).path("code").asString()).isEqualTo("FORBIDDEN");
        Resp patch = patchSlots("[]");
        assertThat(patch.status()).isEqualTo(403);
    }

    @Test
    void s2_5_patchEvictsCacheAndIsVisibleImmediately() throws Exception {
        Resp before = sections(); // 冷启动 + 预热 block 缓存
        assertThat(json(before.body()).path("editorPicks").path("items")).hasSize(0);
        String c = seedCard("medical", "evict-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        loginAsOperator();
        assertThat(patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + c + "\"}]").status()).isEqualTo(200);
        JsonNode items = json(sections().body()).path("editorPicks").path("items"); // ≤5min 口径：主动 evict 即时可见
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("slug").asString()).isEqualTo("evict-card");
    }

    @Test
    void s7_2_patchBodyOverEightKilobytesRejected413() throws Exception {
        loginAsOperator();
        String fat = "x".repeat(9000);
        Resp r = patchSlots("[{\"targetType\":\"card\",\"targetId\":\"" + fat + "\"}]");
        assertThat(r.status()).isEqualTo(413);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    // ================= R3 热门景点榜 =================

    @Test
    void s3_1_rankWindowIsUtcSevenClosedDaysAndAttractionOnly() throws Exception {
        String in = seedAttraction("InWindow", "in-window");
        seedPv("attraction", in, TODAY.minusDays(6), 4);
        String out = seedAttraction("OutWindow", "out-window");
        seedPv("attraction", out, TODAY.minusDays(7), 99); // 第 8 天，窗口外
        String cardPv = seedAttraction("CardType", "card-type");
        seedPv("card", cardPv, TODAY, 99);                 // 非 attraction 类型不计
        String draft = seedAttraction("DraftRank", "draft-rank", "draft");
        seedPv("attraction", draft, TODAY, 999);           // 非 published 景点 join 掉

        JsonNode items = json(sections().body()).path("hotAttractions").path("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("slug").asString()).isEqualTo("in-window");
    }

    @Test
    void s3_1_projectionFixedAndTieBreakByNameEnAsc() throws Exception {
        String beta = seedAttraction("Beta", "tie-beta");
        String alpha = seedAttraction("Alpha", "tie-alpha");
        seedPv("attraction", beta, TODAY.minusDays(2), 10);
        seedPv("attraction", beta, TODAY, 2);  // SUM=12
        seedPv("attraction", alpha, TODAY, 12); // SUM=12，平局 → nameEn ASC：Alpha 先
        JsonNode items = json(sections().body()).path("hotAttractions").path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("nameEn").asString()).isEqualTo("Alpha");
        assertThat(items.get(1).path("nameEn").asString()).isEqualTo("Beta");
        assertThat(items.get(0).propertyNames())
                .containsExactly("attractionId", "slug", "nameEn", "cityCode"); // 不含 pv 原值（S3.1）
    }

    @Test
    void s3_3_coldStartWithoutPvRowsIsEmptyNotFake() throws Exception {
        seedAttraction("NoPv", "no-pv"); // 有景点、零 PV
        JsonNode block = json(sections().body()).path("hotAttractions");
        assertThat(block.path("items")).isEmpty();
        assertThat(block.path("generatedAt").isString()).isTrue(); // 区块在、值空，非 null
    }

    // ================= R4 热帖流 =================

    @Test
    void s4_1_hotPostsOrderedExcludingOfflineAndCappedAtTen() throws Exception {
        for (int i = 1; i <= 7; i++) {
            seedPost("Post " + i, "body " + i, 100 - i, "open", null); // 99..93
        }
        seedPost("Resolved mid", "b", 92, "resolved", null); // resolved 参与排序 → 第 8 位
        String tieOld = seedPost("Tie old", "b", 90, "open", null);
        seedPost("Tie new", "b", 90, "open", null); // 同 replyCount，publishedAt 更晚 → 在前
        jdbc.update("UPDATE posts SET publishedAt = ? WHERE id = ?",
                LocalDateTime.now(ZoneOffset.UTC).minusHours(1), tieOld); // 平局键确定性拉开
        seedPost("Ghost", "b", 500, "offline", null); // 下线帖排除（若计入将居首）
        seedPost("Low", "b", 8, "open", null);        // 11 候选 → 截断在 Top10

        JsonNode items = json(sections().body()).path("hotPosts").path("items");
        assertThat(items).hasSize(10);
        assertThat(items.get(0).path("title").asString()).isEqualTo("Post 1");
        assertThat(items.get(7).path("title").asString()).isEqualTo("Resolved mid");
        assertThat(items.get(8).path("title").asString()).isEqualTo("Tie new");
        assertThat(items.get(9).path("postId").asString()).isEqualTo(tieOld);
        for (JsonNode item : items) {
            assertThat(item.propertyNames())
                    .containsExactly("postId", "title", "excerpt", "replyCount", "publishedAt");
        }
        assertThat(items).allSatisfy(i ->
                assertThat(i.path("title").asString()).isNotIn("Ghost", "Low"));
    }

    @Test
    void s4_1_excerptTruncatesAt160CodePointsWithEllipsis() throws Exception {
        String emoji = "🙂".repeat(180); // 代理对：按 char 截会切碎，按码点截须完整
        String emoId = seedPost("Emoji", emoji, 5, "open", null);
        seedPost("Short", "Short body.", 4, "open", null);
        JsonNode items = json(sections().body()).path("hotPosts").path("items");
        String emoExcerpt = null, shortExcerpt = null;
        for (JsonNode item : items) {
            if (item.path("postId").asString().equals(emoId)) {
                emoExcerpt = item.path("excerpt").asString();
            }
            if (item.path("title").asString().equals("Short")) {
                shortExcerpt = item.path("excerpt").asString();
            }
        }
        assertThat(emoExcerpt).isNotNull();
        int[] limited = emoExcerpt.codePoints().limit(160).toArray();
        String truncated = new String(limited, 0, limited.length) + "…";
        assertThat(emoExcerpt).isEqualTo(truncated);
        assertThat(emoExcerpt.codePointCount(0, emoExcerpt.length())).isEqualTo(161); // 160 码点 + …
        assertThat(shortExcerpt).isEqualTo("Short body."); // 未超限 → 原文不加省略号
    }

    // ================= R5 帖子只读详情 =================

    @Test
    void s5_1_postDetailShapeWithCardSlugAlwaysPresent() throws Exception {
        String card = seedCard("booking", "detail-card", "published", LocalDateTime.now(ZoneOffset.UTC));
        String withCard = seedPost("Has card", "# md body", 2, "open", card);
        String noCard = seedPost("No card", "plain", 0, "resolved", null);

        Resp r = send("GET", "/api/v1/posts/" + withCard);
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode b = json(r.body());
        // add-attraction-relations（home R5 S5.1 键集扩展）：末键 attractions 恒在，
        // 内容口径（published-only / 定序 / LIMIT 10）归 guides 侧 AttractionRelationsTest 钉。
        assertThat(b.propertyNames())
                .containsExactlyInAnyOrder("id", "title", "bodyMd", "cardSlug",
                        "publishedAt", "replyCount", "authorType",
                        "commentCount", "upCount", "downCount", "attractions");
        assertThat(b.path("attractions")).as("无挂链恒数组且为空").isEmpty();
        assertThat(b.path("id").asString()).isEqualTo(withCard);
        assertThat(b.path("bodyMd").asString()).isEqualTo("# md body"); // 渲染在前端，服务端原样
        assertThat(b.path("cardSlug").asString()).isEqualTo("detail-card");
        assertThat(b.path("authorType").asString()).isEqualTo("editor");
        assertThat(b.path("publishedAt").asString())
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");

        JsonNode b2 = json(send("GET", "/api/v1/posts/" + noCard).body());
        assertThat(b2.path("status").isMissingNode()).as("status 不出现在响应").isTrue();
        assertThat(b2.has("cardSlug")).as("cardSlug 键恒在").isTrue();
        assertThat(b2.path("cardSlug").isNull()).isTrue(); // 无卡 → 显式 null（A1）
    }

    @Test
    void s5_2_offlineMissingAndMalformedIdAreByteIdentical404() throws Exception {
        String offline = seedPost("Gone", "b", 1, "offline", null);
        Resp a = send("GET", "/api/v1/posts/" + offline);
        Resp b = send("GET", "/api/v1/posts/" + UUID.randomUUID());
        Resp c = send("GET", "/api/v1/posts/not-a-uuid");
        assertThat(a.status()).isEqualTo(404);
        assertThat(b.status()).isEqualTo(404);
        assertThat(c.status()).isEqualTo(404);
        assertThat(json(a.body()).path("code").asString()).isEqualTo("POST_NOT_FOUND");
        assertThat(b.body()).isEqualTo(a.body()); // 三态字节一致，不泄露"存在但下线"
        assertThat(c.body()).isEqualTo(a.body());
    }

    /**
     * add-community-engagement tasks 4.1：详情在原七键上恰增三个实时参与计数。
     * commentCount 取"顶层未软删评论"，回复与已软删都不计；up/down 取明细分组；
     * replyCount 是种子静态值（D4），故允许与 commentCount 明显不等。
     */
    @Test
    void s5_4_detailAddsThreeLiveEngagementCountsWithoutTouchingReplyCount() throws Exception {
        String[] users = new String[3];
        for (int i = 0; i < users.length; i++) {
            loginAs("home-count-" + i + "@x.com");
            users[i] = sub;
        }
        String post = seedPost("Counts", "body", 88, "open", null);
        String other = seedPost("Other", "body", 0, "open", null);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        String top = UUID.randomUUID().toString();
        String deleted = UUID.randomUUID().toString();
        String reply = UUID.randomUUID().toString();
        for (String id : new String[]{top, deleted, reply}) {
            jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, parentCommentId, createdAt, updatedAt)"
                            + " VALUES (?, ?, ?, 'c', ?, ?, ?)",
                    id, post, users[0], reply.equals(id) ? top : null, now, now);
        }
        jdbc.update("UPDATE comments SET deletedAt = ? WHERE id = ?", now, deleted);

        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'up', ?)",
                users[0], post, now);
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'up', ?)",
                users[1], post, now);
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'down', ?)",
                users[2], post, now);
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'down', ?)",
                users[0], other, now); // 别的帖的票不串进本帖

        JsonNode b = json(send("GET", "/api/v1/posts/" + post).body());
        assertThat(b.path("replyCount").asInt()).isEqualTo(88);
        assertThat(b.path("commentCount").asLong()).isEqualTo(1); // 顶层未删一条；回复+已软删不计
        assertThat(b.path("upCount").asLong()).isEqualTo(2);
        assertThat(b.path("downCount").asLong()).isEqualTo(1);

        JsonNode otherCounts = json(send("GET", "/api/v1/posts/" + other).body());
        assertThat(otherCounts.path("commentCount").asLong()).isZero();
        assertThat(otherCounts.path("upCount").asLong()).isZero();
        assertThat(otherCounts.path("downCount").asLong()).isEqualTo(1);
    }

    // ================= R6 场景卡入口 =================

    @Test
    void s6_1_sceneEntriesFixedTagOrderLatestCardNoEmptySlots() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        seedCard("payment", "pay-old", "published", now.minusDays(5));
        seedCard("payment", "pay-new", "published", now);          // 同 tag 取 publishedAt 最新
        seedCard("dining", "eat-1", "published", now);
        seedCard("refund", "refund-1", "published", now);
        seedCard("transit", "transit-draft", "draft", null);       // draft → 跳过该 tile，不占空位
        seedCard("other", "other-card", "published", now);         // other 不在固定 6 位

        JsonNode items = json(sections().body()).path("sceneEntries").path("items");
        assertThat(items).hasSize(3); // 固定序 [payment,transit,booking,medical,refund,dining] 的存活子集
        assertThat(items.get(0).path("slug").asString()).isEqualTo("pay-new");
        assertThat(items.get(1).path("slug").asString()).isEqualTo("refund-1");
        assertThat(items.get(2).path("slug").asString()).isEqualTo("eat-1");
        assertThat(items.get(0).path("scenarioTag").asString()).isEqualTo("payment");
        assertThat(items.get(0).propertyNames())
                .containsExactly("scenarioTag", "slug", "title");
    }

    // ================= R7 公开读缓存头 =================

    @Test
    void s7_3_publicReadsCarryIsrAlignedCacheControl() throws Exception {
        String post = seedPost("Cached", "b", 0, "open", null);
        Resp sections = sections();
        Resp detail = send("GET", "/api/v1/posts/" + post);
        assertThat(sections.header("cache-control"))
                .isEqualTo("public, max-age=0, s-maxage=60");
        assertThat(detail.header("cache-control"))
                .isEqualTo("public, max-age=0, s-maxage=60");
    }
}

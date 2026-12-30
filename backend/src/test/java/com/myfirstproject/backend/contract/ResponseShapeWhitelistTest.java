package com.myfirstproject.backend.contract;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.myfirstproject.backend.guides.facts.SnapshotStore;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 响应字段白名单（R8）的<b>精确键集</b>门——补契约快照够不到的那一层。
 *
 * 为什么需要它（add-openapi-contract 实现期取证）：本仓库 41 个 handler 里 37 个返回
 * {@code Map<String,Object>}、12 个收 {@code @RequestBody String}，springdoc 从签名推不出字段级
 * schema（响应只能是自由对象、请求体甚至被标成 string）。于是 {@link OpenApiContractSnapshotTest}
 * 比的是"端点/方法/状态码/封套"这一层，<b>多放一个响应字段它看不见</b>；而 AuthResponseBoundaryTest
 * 是禁用词扫描（password_hash/salt/verification_code），同样挡不住"多放一个普通字段"。
 *
 * 所以字段白名单必须由实际响应来钉：这里对含凭据/身份/运营面的端点逐个断言<b>键集恰好等于</b>白名单
 * （containsExactly：多一个红、少一个也红）。新增字段是允许的，但必须同时改这里——改这里就是
 * "有人看过并批准了这个字段"的凭据。
 */
class ResponseShapeWhitelistTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private static final String ME = "/api/v1/auth/me";
    private static final String PROFILE = "/api/v1/users/me/trip-profile";
    private static final String AUTHORIZATION = "authorization";

    private static final String[] SESSION_KEYS = {"user", "accessToken", "refreshToken"};
    private static final String[] PUBLIC_USER_KEYS = {"id", "email", "createdAt"};
    private static final String[] TRIP_PROFILE_KEYS =
            {"exists", "cityCode", "entryDate", "docType", "paymentSetupStatus", "updatedAt"};
    /** 写回显（POST 201 / PUT 200）九键——add-article-engagement D5 明确不因读面加键而变。 */
    private static final String[] POST_DTO_KEYS =
            {"id", "authorId", "title", "content", "coverImage", "tags", "status", "createdAt", "updatedAt"};
    /** 读面（列表项 / 详情）十二键：九键之后恒有三计数（spec R7）。 */
    private static final String[] POST_READ_DTO_KEYS =
            {"id", "authorId", "title", "content", "coverImage", "tags", "status", "createdAt", "updatedAt",
                    "commentCount", "upCount", "favoriteCount"};

    private static final String[] ENVELOPE_KEYS = {"code", "message", "data"};
    private static final String[] PAGE_KEYS = {"list", "total", "page", "size"};
    private static final String[] COMMENT_KEYS =
            {"id", "postId", "parentCommentId", "content", "authorId", "createdAt", "updatedAt"};
    /** articles 侧评论七键：与 posts 侧同形，仅第二键换成 articleId（specs/articles R2）。 */
    private static final String[] ARTICLE_COMMENT_KEYS =
            {"id", "articleId", "parentCommentId", "content", "authorId", "createdAt", "updatedAt"};
    private static final String[] FAVORITE_ITEM_KEYS =
            {"postId", "title", "excerpt", "replyCount", "publishedAt", "favoritedAt"};
    // add-attraction-relations（home R5）：末键 attractions——只多这一键，前十键零位移
    private static final String[] DETAIL_KEYS =
            {"id", "title", "bodyMd", "cardSlug", "publishedAt", "replyCount", "authorType",
                    "commentCount", "upCount", "downCount", "attractions"};
    private static final String[] ATTRACTING_ATTRACTION_KEYS = {"slug", "nameEn", "cityCode"};
    // guides R2（同 change 的 MODIFIED 块）：attraction 块加 description、聚合加 relatedPosts；
    // connect-spots-to-backend D3：末键追加 tags，既有键序零位移
    private static final String[] ATTRACTION_BLOCK_KEYS =
            {"nameEn", "nameZh", "description", "cityCode", "addressEn", "lat", "lng", "openHours",
                    "transport", "ticketPriceNote", "coverUrl", "images", "tags"};
    private static final String[] SPOT_CARD_KEYS =
            {"slug", "nameEn", "cityCode", "coverUrl", "ticketPriceNote", "publishedAt", "stale", "tags"};
    private static final String[] GUIDE_BLOCK_KEYS =
            {"bodyMd", "requiresBooking", "passportChannelNote", "docsRequired", "paymentNote",
                    "checklist", "sourceLinks", "lastVerifiedAt", "stale"};
    private static final String[] RELATED_POST_KEYS = {"id", "title", "publishedAt"};
    private static final String[] ADMIN_LINK_KEYS = {"postId", "title", "sortOrder"};
    private static final String[] POST_FEED_PAGE_KEYS = {"list", "total", "page", "size", "nextCursor"};
    private static final String[] POST_FEED_ITEM_KEYS =
            {"postId", "title", "excerpt", "publishedAt", "commentCount", "upCount", "favoriteCount"};
    /** add-user-module R1–R3：个人资料/用户搜索/通知/私信精确键集。 */
    private static final String[] PUBLIC_PROFILE_KEYS = {"nickname", "bio", "avatarUrl", "interestTags"};
    private static final String[] USER_SEARCH_ITEM_KEYS = {"id", "nickname", "avatarUrl"};
    private static final String[] NOTIFICATION_KEYS = {"id", "type", "actorId", "actorNickname",
            "actorAvatarUrl", "targetType", "targetId", "read", "createdAt"};
    private static final String[] CONVERSATION_KEYS = {"id", "peerId", "peerNickname", "peerAvatarUrl",
            "lastMessagePreview", "lastMessageAt", "unreadCount"};
    private static final String[] DM_MESSAGE_KEYS = {"id", "conversationId", "senderId", "body", "readAt", "createdAt"};
    /** add-spot-ranking-page-and-api R10：容器三键 + 榜单行八键（三榜同形，metricType 区分指标）。 */
    private static final String[] SPOT_RANKING_KEYS = {"type", "top", "items"};
    private static final String[] SPOT_RANKING_ITEM_KEYS =
            {"rank", "slug", "nameEn", "nameZh", "cityCode", "coverUrl", "metricType", "metricValue"};
    /** expand-rag-knowledge-base S12.1/S12.2：观测面七键、outbox 内层五键、reindex 双键。 */
    private static final String[] INDEX_HEALTH_KEYS =
            {"configured", "indexVersion", "dimension", "documents", "chunks", "outbox", "lastError"};
    private static final String[] INDEX_OUTBOX_KEYS =
            {"pending", "done", "failed", "oldestPendingSeconds", "maxAttempts"};
    private static final String[] INDEX_REINDEX_KEYS = {"enqueued", "configured"};
    /**
     * add-semantic-search R7/S7.1：搜索命中项七键。顺序即 SearchService 投影的写入顺序
     * （containsExactly 比顺序，等于同时钉住"键集"与"没有第二份字段字典"）。
     */
    private static final String[] SEARCH_ITEM_KEYS =
            {"sourceType", "sourceId", "title", "slug", "excerpt", "score", "matchedBy"};

    /** 注册即拿到会话与用户 id（operator 白名单按 JWT sub = user.id 放行）。 */
    private record Session(String userId, String accessToken, String refreshToken) {}

    private Session register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(),
                n.path("accessToken").asString(), n.path("refreshToken").asString());
    }

    private static Iterable<String> keys(JsonNode node) {
        return () -> new ArrayList<>(node.propertyNames()).iterator();
    }

    @Test
    @DisplayName("S3.1 注册/登录响应键集恰好 = {user{id,email,createdAt}, accessToken, refreshToken}")
    void registerAndLoginExposeExactlyTheWhitelist() throws Exception {
        register("shape-register@x.com");
        Resp register = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"shape-register2@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(register.status()).as(register.body()).isEqualTo(201);
        JsonNode registerBody = json(register.body());
        assertThat(keys(registerBody)).containsExactly(SESSION_KEYS);
        assertThat(keys(registerBody.path("user"))).containsExactly(PUBLIC_USER_KEYS);

        Resp login = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"shape-register@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(login.status()).as(login.body()).isEqualTo(200);
        JsonNode loginBody = json(login.body());
        assertThat(keys(loginBody)).containsExactly(SESSION_KEYS);
        assertThat(keys(loginBody.path("user"))).containsExactly(PUBLIC_USER_KEYS);
    }

    @Test
    @DisplayName("S3.1 refresh 只回两个 token，不把 user 对象顺带放出来")
    void refreshReturnsTokensOnly() throws Exception {
        Session s = register("shape-refresh@x.com");
        Resp r = send("POST", "/api/v1/auth/refresh", AUTHORIZATION, "Bearer " + s.refreshToken());
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(keys(json(r.body()))).containsExactly("accessToken", "refreshToken");
    }

    @Test
    @DisplayName("S3.1 me 恰好 {id,email,createdAt}：status/role 一类状态字段不在白名单内")
    void meExposesExactlyIdEmailCreatedAt() throws Exception {
        Session s = register("shape-me@x.com");
        Resp r = send("GET", ME, AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        assertThat(keys(json(r.body()))).containsExactly(PUBLIC_USER_KEYS);
    }

    @Test
    @DisplayName("S3.1 trip-profile GET/PATCH 键集恰好（未建档与已建档同一形状）")
    void tripProfileShapeIsFixedInBothStates() throws Exception {
        Session s = register("shape-profile@x.com");
        Resp empty = send("GET", PROFILE, AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(empty.status()).as(empty.body()).isEqualTo(200);
        assertThat(keys(json(empty.body()))).containsExactly(TRIP_PROFILE_KEYS);

        Resp patched = sendBody("PATCH", PROFILE, "{\"cityCode\":\"CN-SH\",\"docType\":\"passport\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        assertThat(keys(json(patched.body()))).containsExactly(TRIP_PROFILE_KEYS);
    }

    @Test
    @DisplayName("S3.1 admin 列表项键集恰好（运营面最容易把内部列直接吐出来）")
    void adminAttractionItemExposesExactlyWhitelistedColumns() throws Exception {
        Session s = register("shape-admin@x.com");
        setAdminUserIds(s.userId());

        Resp created = sendBody("POST", "/api/v1/admin/attractions",
                "{\"slug\":\"shape-" + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"nameEn\":\"Shape\",\"cityCode\":\"CN-SH\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);

        Resp list = send("GET", "/api/v1/admin/attractions", AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode items = json(list.body()).path("items");
        assertThat(items.isArray()).as(list.body()).isTrue();
        assertThat(keys(items.get(0)))
                .containsExactly("id", "slug", "nameEn", "cityCode", "status", "updatedAt");
    }

    /** L-4（测试即交付物，proposal 声明的 TDD 例外）：admin 景点详情精确键集此前无门。 */
    @Test
    @DisplayName("L-4 admin 景点详情精确键集：GET /api/v1/admin/attractions/{id} 16 键恰好（guide 缺席/在场均同）")
    void adminAttractionDetailExposesExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-admin-detail@x.com");
        setAdminUserIds(s.userId());
        String auth = AUTHORIZATION, bearer = "Bearer " + s.accessToken();
        Resp created = sendBody("POST", "/api/v1/admin/attractions",
                "{\"slug\":\"shape-detail-" + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"nameEn\":\"Shape Detail\",\"cityCode\":\"CN-SH\"}", auth, bearer);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String attrId = json(created.body()).path("id").asString();

        String[] keys = {"id", "slug", "nameEn", "nameZh", "description", "cityCode", "addressEn",
                "lat", "lng", "openHours", "transport", "ticketPriceNote", "coverUrl", "status", "tags", "guide"};

        Resp detail = send("GET", "/api/v1/admin/attractions/" + attrId, auth, bearer);
        assertThat(detail.status()).as(detail.body()).isEqualTo(200);
        assertThat(keys(json(detail.body()))).containsExactly(keys);
        assertThat(json(detail.body()).path("guide").isNull()).isTrue();

        Resp guide = sendBody("POST", "/api/v1/admin/guides",
                "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\",\"sourceLinks\":"
                        + "[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                        + "\"lastVerifiedAt\":\"2026-01-01\"}", auth, bearer);
        assertThat(guide.status()).as(guide.body()).isEqualTo(201);
        Resp withGuide = send("GET", "/api/v1/admin/attractions/" + attrId, auth, bearer);
        assertThat(withGuide.status()).as(withGuide.body()).isEqualTo(200);
        assertThat(keys(json(withGuide.body()))).containsExactly(keys);
        assertThat(json(withGuide.body()).path("guide").isObject()).isTrue();
    }

    /** R9 图集 admin 面（add-attraction-images）：运营身份 id/sortOrder 只在这里出现，公开面裁剪归 S2.8 钉。 */
    @Test
    @DisplayName("R9 图集 admin 面键集恰好：{items} × {id,url,alt,sortOrder}")
    void attractionImagesAdminExposesExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-images@x.com");
        setAdminUserIds(s.userId());
        Resp created = sendBody("POST", "/api/v1/admin/attractions",
                "{\"slug\":\"shape-img-" + UUID.randomUUID().toString().substring(0, 8)
                        + "\",\"nameEn\":\"Shape\",\"cityCode\":\"CN-SH\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String attrId = json(created.body()).path("id").asString();

        Resp put = sendBody("PUT", "/api/v1/admin/attractions/" + attrId + "/images",
                "{\"items\":[{\"url\":\"https://cdn.test/a.jpg\"}]}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        assertThat(keys(json(put.body()))).containsExactly("items");
        assertThat(keys(json(put.body()).path("items").get(0)))
                .as("alt 键恒在（null=前端兜底位，键本身不外泄为缺省）").containsExactly("id", "url", "alt", "sortOrder");

        Resp get = send("GET", "/api/v1/admin/attractions/" + attrId + "/images",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(get.status()).as(get.body()).isEqualTo(200);
        assertThat(keys(json(get.body()).path("items").get(0)))
                .containsExactly("id", "url", "alt", "sortOrder");
    }

    /** spec 后端 CRUD（post 模块）：成功封套 {code,message,data} + PostDTO 九键恰好——Entity 永不上线的凭据。 */
    @Test
    @DisplayName("spec CRUD：articles 详情/列表键集恰好（{code,message,data} 封套 + PostDTO 白名单）")
    void postCrudResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-articles@x.com");
        Resp created = sendBody("POST", "/api/v1/articles",
                "{\"title\":\"Shape\",\"content\":\"c\",\"tags\":[\"t1\"],\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        JsonNode createdBody = json(created.body());
        assertThat(keys(createdBody)).containsExactly("code", "message", "data");
        assertThat(keys(createdBody.path("data"))).containsExactly(POST_DTO_KEYS);

        Resp detail = send("GET", "/api/v1/articles/" + createdBody.path("data").path("id").asString());
        assertThat(detail.status()).as(detail.body()).isEqualTo(200);
        assertThat(keys(json(detail.body()).path("data"))).containsExactly(POST_READ_DTO_KEYS);

        Resp list = send("GET", "/api/v1/articles");
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode data = json(list.body()).path("data");
        assertThat(keys(data)).containsExactly("list", "total", "page", "size");
        assertThat(keys(data.path("list").get(0))).containsExactly(POST_READ_DTO_KEYS);
    }

    /**
     * community spec R2：waitlist 是本期唯一的匿名写面——正因为任何人都能打进来，
     * 它的响应形状更要钉死（多一个字段就是多一条对外可探测的线上面），email 一律不回显。
     */
    @Test
    @DisplayName("community R2：waitlist 首次/重复响应键集恰好 = {code,message,data{alreadyOnList}}")
    void waitlistResponseShapeIsFixed() throws Exception {
        Resp first = sendBody("POST", "/api/v1/community/waitlist", "{\"email\":\"shape-waitlist@x.com\"}");
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        assertThat(keys(json(first.body()))).containsExactly("code", "message", "data");
        assertThat(keys(json(first.body()).path("data"))).containsExactly("alreadyOnList");

        Resp again = sendBody("POST", "/api/v1/community/waitlist", "{\"email\":\"shape-waitlist@x.com\"}");
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(keys(json(again.body()))).containsExactly("code", "message", "data");
        assertThat(keys(json(again.body()).path("data"))).containsExactly("alreadyOnList");
    }

    /**
     * add-community-engagement tasks 4.4：把本期所有新投影的<b>精确键集</b>钉进契约门——
     * 覆盖评论投影、分页封套、投票/收藏写面、我的收藏投影、我的状态与详情十键。
     * 任何"顺手多带一列"（比如把 createdAt、userId、verified 从表里漏出去）都会立刻变红。
     */
    @Test
    @DisplayName("community engagement：评论/投票/收藏/我的状态/详情的精确键集")
    void communityEngagementResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-engagement@x.com");
        String postId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, 'Shape', 'body', 'open', 88, ?, ?, ?)", postId, now, now, now);
        String bearer = "Bearer " + s.accessToken();

        Resp created = sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"hi\"}", AUTHORIZATION, bearer);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(keys(json(created.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(created.body()).path("data"))).containsExactly(COMMENT_KEYS);
        String commentId = json(created.body()).path("data").path("id").asString();

        Resp reply = sendBody("POST", "/api/v1/posts/" + postId + "/comments",
                "{\"content\":\"re\",\"parentCommentId\":\"" + commentId + "\"}", AUTHORIZATION, bearer);
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        assertThat(keys(json(reply.body()).path("data"))).containsExactly(COMMENT_KEYS);

        Resp topList = send("GET", "/api/v1/posts/" + postId + "/comments");
        assertThat(keys(json(topList.body()).path("data"))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(topList.body()).path("data").path("list").get(0))).containsExactly(COMMENT_KEYS);

        Resp replies = send("GET", "/api/v1/comments/" + commentId + "/replies");
        assertThat(keys(json(replies.body()).path("data"))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(replies.body()).path("data").path("list").get(0))).containsExactly(COMMENT_KEYS);

        Resp vote = sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}", AUTHORIZATION, bearer);
        assertThat(vote.status()).as(vote.body()).isEqualTo(200);
        assertThat(keys(json(vote.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(vote.body()).path("data"))).containsExactly("value");

        Resp favorite = send("POST", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, bearer);
        assertThat(favorite.status()).as(favorite.body()).isEqualTo(201);
        assertThat(keys(json(favorite.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(favorite.body()).path("data"))).containsExactly("alreadyFavorited");

        Resp mine = send("GET", "/api/v1/users/me/favorites", AUTHORIZATION, bearer);
        assertThat(keys(json(mine.body()).path("data"))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(mine.body()).path("data").path("list").get(0))).containsExactly(FAVORITE_ITEM_KEYS);

        Resp engagement = send("GET", "/api/v1/posts/" + postId + "/engagement", AUTHORIZATION, bearer);
        assertThat(keys(json(engagement.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(engagement.body()).path("data"))).containsExactly("myVote", "favorited");

        Resp detail = send("GET", "/api/v1/posts/" + postId);
        assertThat(keys(json(detail.body()))).containsExactly(DETAIL_KEYS);
    }

    /**
     * R12：帖子列表读面的精确键集（容器五键 + 项七键）。这里钉的是两件"看着无害、其实是契约事故"的改动：
     * ① 有人把 V5 静态列 `replyCount` 顺着列表一起带出来 —— 它与实时 `commentCount` 并排等于让读者
     *    挑一个错的去读（详情带它是 home 老投影的历史包袱，列表不继承）；
     * ② 有人"到底就不输出 nextCursor" —— 客户端由此分不清"没有下一页"和"后端没实现游标"，
     *    所以 null 值 + 键必须在，是这条断言的一部分。
     */
    @Test
    @DisplayName("community R12：列表容器恰五键（到底 nextCursor 为 null 但键在）+ 列表项恰七键（无 replyCount）")
    void postsFeedResponsesExposeExactlyWhitelistedKeys() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, 'Feed shape', 'body body body', 'open', 88, ?, ?, ?)",
                UUID.randomUUID().toString(), now, now, now);

        Resp r = send("GET", "/api/v1/posts");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode body = json(r.body());
        assertThat(keys(body)).containsExactly(ENVELOPE_KEYS);
        JsonNode data = body.path("data");
        assertThat(keys(data)).containsExactly(POST_FEED_PAGE_KEYS);
        assertThat(data.path("nextCursor").isNull()).as(r.body()).isTrue();
        assertThat(keys(data.path("list").get(0))).containsExactly(POST_FEED_ITEM_KEYS);
    }

    /**
     * add-todo-list tasks 3.2：Todo 三面投影的精确键集。userId 是"表里有、契约永无"的字段——
     * 它只从 JWT 来（spec §1），任何"调试时顺手带回 userId"都会在这里变红；409 的
     * {@code data.current} 必须是<b>同一个七键形状</b>（D9），不能漂出第二种 Todo 形状。
     */
    @Test
    @DisplayName("todo：TodoView 恰七键 / 列表容器恰两键 / 409 的 data.current 同七键")
    void todoResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-todo@x.com");
        String bearer = "Bearer " + s.accessToken();
        String[] todoKeys = {"id", "title", "notes", "done", "version", "createdAt", "updatedAt"};

        Resp created = sendBody("POST", "/api/v1/todos", "{\"title\":\"Shape\"}", AUTHORIZATION, bearer);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(keys(json(created.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(created.body()).path("data"))).containsExactly(todoKeys);
        String id = json(created.body()).path("data").path("id").asString();

        Resp page = send("GET", "/api/v1/todos", AUTHORIZATION, bearer);
        assertThat(page.status()).as(page.body()).isEqualTo(200);
        assertThat(keys(json(page.body()).path("data"))).containsExactly("items", "nextCursor");
        assertThat(keys(json(page.body()).path("data").path("items").get(0))).containsExactly(todoKeys);

        Resp conflict = sendBody("PATCH", "/api/v1/todos/" + id, "{\"done\":true,\"version\":999}",
                AUTHORIZATION, bearer);
        assertThat(conflict.status()).as(conflict.body()).isEqualTo(409);
        JsonNode body = json(conflict.body());
        assertThat(keys(body)).containsExactly("code", "message", "data");
        assertThat(keys(body.path("data"))).containsExactly("current");
        assertThat(keys(body.path("data").path("current"))).containsExactly(todoKeys);
        assertThat(body.path("data").path("current").path("userId").isMissingNode()).as(conflict.body()).isTrue();
    }

    // ===== add-attraction-relations（guides R10/R11 + home R5）=====

    /** SQL 直插 published 景点（带 description）＋攻略对 → attrId（AttractionRelationsTest 同法）。 */
    private String seedGuidePair(String slug) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, description,"
                        + " createdAt, updatedAt) VALUES (?, ?, ?, 'CN-BJ', 'published', ?, ?, ?)",
                attrId, "Shape " + slug, slug, "Shape description.", now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, ?, ?, 'published', ?, ?, ?)",
                UUID.randomUUID().toString(), attrId, "[{\"title\":\"o\",\"url\":\"https://official.test\"}]",
                java.time.LocalDate.now(java.time.ZoneOffset.UTC), now, now, now);
        return attrId;
    }

    /** SQL 直插 published 帖 → postId（详情页可见态）。 */
    private String seedPost(String title) {
        String postId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'body', 'open', 3, ?, ?, ?)", postId, title, now, now, now);
        return postId;
    }

    @Test
    @DisplayName("add-attraction-relations：景点详情 description/relatedPosts、admin 挂链回显、帖详情 attractions 键集恰好")
    void attractionRelationsExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-relations@x.com");
        setAdminUserIds(s.userId());
        String bearer = "Bearer " + s.accessToken();
        String slug = "shape-rel-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = seedGuidePair(slug);
        String postId = seedPost("Relations shape");
        jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                + " VALUES (?, ?, 0, NOW(3))", attrId, postId);

        Resp detail = send("GET", "/api/v1/attractions/" + slug);
        assertThat(detail.status()).as(detail.body()).isEqualTo(200);
        JsonNode body = json(detail.body());
        assertThat(keys(body)).containsExactly("attraction", "guide", "publishedAt", "relatedPosts");
        assertThat(keys(body.path("attraction"))).containsExactly(ATTRACTION_BLOCK_KEYS);
        assertThat(keys(body.path("guide"))).containsExactly(GUIDE_BLOCK_KEYS);
        assertThat(keys(body.path("relatedPosts").get(0))).containsExactly(RELATED_POST_KEYS);

        Resp put = sendBody("PUT", "/api/v1/admin/attractions/" + attrId + "/posts",
                "{\"items\":[{\"postId\":\"" + postId + "\"}]}", AUTHORIZATION, bearer);
        assertThat(put.status()).as(put.body()).isEqualTo(200);
        assertThat(keys(json(put.body()))).containsExactly("items");
        assertThat(keys(json(put.body()).path("items").get(0))).containsExactly(ADMIN_LINK_KEYS);

        Resp get = send("GET", "/api/v1/admin/attractions/" + attrId + "/posts", AUTHORIZATION, bearer);
        assertThat(get.status()).as(get.body()).isEqualTo(200);
        assertThat(keys(json(get.body()).path("items").get(0))).containsExactly(ADMIN_LINK_KEYS);

        Resp post = send("GET", "/api/v1/posts/" + postId);
        assertThat(post.status()).as(post.body()).isEqualTo(200);
        JsonNode postBody = json(post.body());
        assertThat(keys(postBody)).containsExactly(DETAIL_KEYS);
        assertThat(keys(postBody.path("attractions").get(0))).containsExactly(ATTRACTING_ATTRACTION_KEYS);
    }

    /**
     * add-article-engagement R2–R6：文章参与面九端点的精确键集。键序即契约，而
     * OpenAPI 快照把 {@code data} 推成自由对象、看不见这里的任何一个键 —— 本用例是字段级唯一防线。
     * 顺带钉三面 {@code DELETE} 的 204 空体：204 还吐封套等于一边声明"无内容"一边塞内容。
     * 撤票后 {@code myVote} 必须是 null 而非缺键 —— 客户端要分得清"没投过"和"后端没实现这个字段"。
     */
    @Test
    @DisplayName("add-article-engagement R2–R6：九端点键集恰好（容器四键 / 项七键 / {value} / {alreadyFavorited} / {myVote,favorited}）+ 三面 DELETE 204 空体")
    void articleEngagementResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-article-engagement@x.com");
        String bearer = "Bearer " + s.accessToken();
        String articles = "/api/v1/articles";

        Resp article = sendBody("POST", articles, "{\"title\":\"shape\",\"content\":\"c\",\"status\":\"published\"}",
                AUTHORIZATION, bearer);
        assertThat(article.status()).as(article.body()).isEqualTo(201);
        // 写回显恒九键：读面加三计数不渗回写面（design D5）
        assertThat(keys(json(article.body()).path("data"))).containsExactly(POST_DTO_KEYS);
        String id = json(article.body()).path("data").path("id").asString();

        Resp top = sendBody("POST", articles + "/" + id + "/comments", "{\"content\":\"hi\"}", AUTHORIZATION, bearer);
        assertThat(top.status()).as(top.body()).isEqualTo(201);
        assertThat(keys(json(top.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(top.body()).path("data"))).containsExactly(ARTICLE_COMMENT_KEYS);
        String commentId = json(top.body()).path("data").path("id").asString();

        Resp reply = sendBody("POST", articles + "/" + id + "/comments",
                "{\"content\":\"re\",\"parentCommentId\":\"" + commentId + "\"}", AUTHORIZATION, bearer);
        assertThat(reply.status()).as(reply.body()).isEqualTo(201);
        assertThat(keys(json(reply.body()).path("data"))).containsExactly(ARTICLE_COMMENT_KEYS);

        Resp topList = send("GET", articles + "/" + id + "/comments");
        assertThat(topList.status()).as(topList.body()).isEqualTo(200);
        assertThat(keys(json(topList.body()).path("data"))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(topList.body()).path("data").path("list").get(0))).containsExactly(ARTICLE_COMMENT_KEYS);

        Resp replies = send("GET", "/api/v1/article-comments/" + commentId + "/replies");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        assertThat(keys(json(replies.body()).path("data"))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(replies.body()).path("data").path("list").get(0))).containsExactly(ARTICLE_COMMENT_KEYS);

        Resp vote = sendBody("PUT", articles + "/" + id + "/vote", "{\"value\":\"up\"}", AUTHORIZATION, bearer);
        assertThat(vote.status()).as(vote.body()).isEqualTo(200);
        assertThat(keys(json(vote.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(vote.body()).path("data"))).containsExactly("value");

        Resp mineVoted = send("GET", articles + "/" + id + "/engagement", AUTHORIZATION, bearer);
        assertThat(mineVoted.status()).as(mineVoted.body()).isEqualTo(200);
        assertThat(keys(json(mineVoted.body()).path("data"))).containsExactly("myVote", "favorited");
        assertThat(json(mineVoted.body()).path("data").path("myVote").asString()).isEqualTo("up");
        assertThat(json(mineVoted.body()).path("data").path("favorited").asBoolean()).isFalse();

        Resp fav = send("POST", articles + "/" + id + "/favorite", AUTHORIZATION, bearer);
        assertThat(fav.status()).as(fav.body()).isEqualTo(201);
        assertThat(keys(json(fav.body()))).containsExactly(ENVELOPE_KEYS);
        assertThat(keys(json(fav.body()).path("data"))).containsExactly("alreadyFavorited");
        assertThat(json(fav.body()).path("data").path("alreadyFavorited").asBoolean()).isFalse();

        Resp favAgain = send("POST", articles + "/" + id + "/favorite", AUTHORIZATION, bearer);
        assertThat(favAgain.status()).as(favAgain.body()).isEqualTo(200);
        assertThat(json(favAgain.body()).path("data").path("alreadyFavorited").asBoolean()).isTrue();

        Resp firstWithdraw = send("DELETE", articles + "/" + id + "/vote", AUTHORIZATION, bearer);
        assertThat(firstWithdraw.status()).as(firstWithdraw.body()).isEqualTo(204);
        assertThat(firstWithdraw.body()).isEmpty();
        Resp secondWithdraw = send("DELETE", articles + "/" + id + "/vote", AUTHORIZATION, bearer);
        assertThat(secondWithdraw.status()).as(secondWithdraw.body()).isEqualTo(204);
        assertThat(secondWithdraw.body()).isEmpty();

        Resp mineAfterWithdraw = send("GET", articles + "/" + id + "/engagement", AUTHORIZATION, bearer);
        assertThat(mineAfterWithdraw.status()).as(mineAfterWithdraw.body()).isEqualTo(200);
        JsonNode mineData = json(mineAfterWithdraw.body()).path("data");
        assertThat(keys(mineData)).containsExactly("myVote", "favorited");
        assertThat(mineData.path("myVote").isNull()).as(mineAfterWithdraw.body()).isTrue();
        assertThat(mineData.path("favorited").asBoolean()).isTrue();

        Resp unfav = send("DELETE", articles + "/" + id + "/favorite", AUTHORIZATION, bearer);
        assertThat(unfav.status()).as(unfav.body()).isEqualTo(204);
        assertThat(unfav.body()).isEmpty();

        Resp delComment = send("DELETE", "/api/v1/article-comments/" + commentId, AUTHORIZATION, bearer);
        assertThat(delComment.status()).as(delComment.body()).isEqualTo(204);
        assertThat(delComment.body()).isEmpty();
    }

    /**
     * connect-spots-to-backend R8/R9：景点列表卡片八键、详情 attraction 十三键与参与面五端点的精确键集。
     * 与 articles 一样全为公开扁平面（无 code/message/data 封套），由本用例逐键钉住。
     */
    @Test
    @DisplayName("connect-spots-to-backend S9.2：景点卡片/参与面键集恰好（容器四键 / 评论七键 / {alreadyFavorited} / engagement 三键）")
    void spotEngagementResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-spot-engagement@x.com");
        String bearer = "Bearer " + s.accessToken();
        String slug = "shape-spot-" + UUID.randomUUID().toString().substring(0, 8);
        seedGuidePair(slug);
        String base = "/api/v1/attractions/" + slug;

        Resp list = send("GET", "/api/v1/attractions");
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        assertThat(keys(json(list.body()).path("items").get(0))).containsExactly(SPOT_CARD_KEYS);

        Resp eng = send("GET", base + "/engagement", AUTHORIZATION, bearer);
        assertThat(eng.status()).as(eng.body()).isEqualTo(200);
        assertThat(keys(json(eng.body()))).containsExactly("favorited", "commentCount", "favoriteCount");

        Resp fav = send("POST", base + "/favorite", AUTHORIZATION, bearer);
        assertThat(fav.status()).as(fav.body()).isEqualTo(201);
        assertThat(keys(json(fav.body()))).containsExactly("alreadyFavorited");
        Resp favAgain = send("POST", base + "/favorite", AUTHORIZATION, bearer);
        assertThat(favAgain.status()).as(favAgain.body()).isEqualTo(200);
        assertThat(keys(json(favAgain.body()))).containsExactly("alreadyFavorited");

        Resp top = sendBody("POST", base + "/comments", "{\"content\":\"hi\"}", AUTHORIZATION, bearer);
        assertThat(top.status()).as(top.body()).isEqualTo(201);
        assertThat(keys(json(top.body()))).containsExactly(COMMENT_KEYS);
        String commentId = json(top.body()).path("id").asString();

        Resp topList = send("GET", base + "/comments");
        assertThat(topList.status()).as(topList.body()).isEqualTo(200);
        assertThat(keys(json(topList.body()))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(topList.body()).path("list").get(0))).containsExactly(COMMENT_KEYS);

        Resp replies = send("GET", base + "/comments/" + commentId + "/replies");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        assertThat(keys(json(replies.body()))).containsExactly(PAGE_KEYS);

        Resp unfav = send("DELETE", base + "/favorite", AUTHORIZATION, bearer);
        assertThat(unfav.status()).as(unfav.body()).isEqualTo(204);
        assertThat(unfav.body()).isEmpty();
        Resp del = send("DELETE", "/api/v1/attraction-comments/" + commentId, AUTHORIZATION, bearer);
        assertThat(del.status()).as(del.body()).isEqualTo(204);
        assertThat(del.body()).isEmpty();
    }

    /** add-spot-ranking-page-and-api R10/S10.1：三榜容器三键与榜单行八键精确锁定。 */
    @Test
    @DisplayName("add-spot-ranking-page-and-api S10.1：GET /api/spots/ranking 容器三键 / 榜单行八键恰好")
    void spotRankingResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-spot-ranking@x.com");
        String slug = "shape-ranking-" + UUID.randomUUID().toString().substring(0, 8);
        String attrId = seedGuidePair(slug);
        jdbc.update("UPDATE attractions SET rating = 4.7, coverUrl = 'https://cdn.test/shape.jpg' WHERE id = ?", attrId);
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, NOW(3))",
                s.userId(), attrId);
        jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv)"
                        + " VALUES ('attraction', ?, UTC_DATE(), 3)", attrId);

        for (String type : new String[] {"heat", "rating", "bookmark"}) {
            Resp res = send("GET", "/api/spots/ranking?type=" + type + "&top=10");
            assertThat(res.status()).as(res.body()).isEqualTo(200);
            JsonNode body = json(res.body());
            assertThat(keys(body)).containsExactly(SPOT_RANKING_KEYS);
            assertThat(body.path("type").asString()).isEqualTo(type);
            assertThat(body.path("items").size()).isEqualTo(1);
            assertThat(keys(body.path("items").get(0))).containsExactly(SPOT_RANKING_ITEM_KEYS);
        }
    }

    /** add-user-module R1–R4：12 条新端点的响应精确键集门。 */
    @Test
    @DisplayName("add-user-module R1–R4：个人中心/通知/私信响应恰好白名单键")
    void userModuleResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session a = register("shape-um-a@x.com");
        Session b = register("shape-um-b@x.com");
        String auth = AUTHORIZATION, bearer = "Bearer " + a.accessToken();
        String bearerB = "Bearer " + b.accessToken();

        Resp profile = send("GET", "/api/v1/users/me/profile", auth, bearer);
        assertThat(profile.status()).as(profile.body()).isEqualTo(200);
        assertThat(keys(json(profile.body()))).containsExactly(PUBLIC_PROFILE_KEYS);
        Resp patched = sendBody("PATCH", "/api/v1/users/me/profile",
                "{\"nickname\":\"阿岚\",\"interestTags\":[]}", auth, bearer);
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        assertThat(keys(json(patched.body()))).containsExactly(PUBLIC_PROFILE_KEYS);
        Resp search = send("GET", "/api/v1/users/search?q=" + java.net.URLEncoder.encode("阿岚",
                java.nio.charset.StandardCharsets.UTF_8), auth, bearerB);
        assertThat(search.status()).as(search.body()).isEqualTo(200);
        assertThat(keys(json(search.body()))).containsExactly("items");
        assertThat(keys(json(search.body()).path("items").get(0))).containsExactly(USER_SEARCH_ITEM_KEYS);

        // 通过帖子投票产生通知，钉通知列表项与未读数
        String postId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, userId, authorType, status, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, 't', 'b', ?, 'user', 'open', ?, ?, ?)",
                postId, a.userId(), now, now, now);
        assertThat(sendBody("PUT", "/api/v1/posts/" + postId + "/vote", "{\"value\":\"up\"}",
                auth, bearerB).status()).isEqualTo(200);
        Resp notifList = send("GET", "/api/v1/notifications", auth, bearer);
        assertThat(notifList.status()).as(notifList.body()).isEqualTo(200);
        assertThat(keys(json(notifList.body()))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(notifList.body()).path("list").get(0))).containsExactly(NOTIFICATION_KEYS);
        assertThat(keys(json(send("GET", "/api/v1/notifications/unread-count", auth, bearer).body())))
                .containsExactly("unreadCount");

        Resp dm = sendBody("POST", "/api/v1/dm/conversations",
                "{\"recipientId\":\"" + b.userId() + "\"}", auth, bearer);
        assertThat(dm.status()).as(dm.body()).isEqualTo(201);
        assertThat(keys(json(dm.body()))).containsExactly(CONVERSATION_KEYS);
        String convId = json(dm.body()).path("id").asString();
        assertThat(keys(json(send("GET", "/api/v1/dm/conversations", auth, bearer).body())))
                .containsExactly(PAGE_KEYS);
        Resp msg = sendBody("POST", "/api/v1/dm/conversations/" + convId + "/messages",
                "{\"body\":\"hi\"}", auth, bearer);
        assertThat(msg.status()).as(msg.body()).isEqualTo(201);
        assertThat(keys(json(msg.body()))).containsExactly(DM_MESSAGE_KEYS);
        Resp history = send("GET", "/api/v1/dm/conversations/" + convId + "/messages", auth, bearer);
        assertThat(history.status()).as(history.body()).isEqualTo(200);
        assertThat(keys(json(history.body()))).containsExactly(PAGE_KEYS);
        assertThat(keys(json(history.body()).path("list").get(0))).containsExactly(DM_MESSAGE_KEYS);
    }

    /** expand-rag-knowledge-base S12.1/S12.2：索引运维面键集恰好（内层 outbox 也必须逐键钉住）。 */
    @Test
    @DisplayName("expand-rag S12.1/S12.2：index health 七键 + outbox 五键 + reindex 双键恰好")
    void indexAdminResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-index@x.com");
        setAdminUserIds(s.userId());
        String auth = AUTHORIZATION, bearer = "Bearer " + s.accessToken();

        Resp health = send("GET", "/api/v1/admin/index/health", auth, bearer);
        assertThat(health.status()).as(health.body()).isEqualTo(200);
        assertThat(keys(json(health.body()))).containsExactly(INDEX_HEALTH_KEYS);
        assertThat(keys(json(health.body()).path("outbox"))).containsExactly(INDEX_OUTBOX_KEYS);

        Resp reindex = sendBody("POST", "/api/v1/admin/index/reindex", "{}", auth, bearer);
        assertThat(reindex.status()).as(reindex.body()).isEqualTo(200);
        assertThat(keys(json(reindex.body()))).containsExactly(INDEX_REINDEX_KEYS);
    }

    /**
     * add-semantic-search R7/S7.1：{@code GET /api/v1/search} 命中项七键恰好。
     * 这里刻意用真实的源表投影行（不 mock 向量）——钉的是"投影出来的形状"，
     * 而不是 service 里手搭的 Map；{@code score} 是数字、{@code matchedBy} 是枚举串，都按值核。
     */
    @Test
    @DisplayName("add-semantic-search S7.1：GET /api/v1/search 容器 items 单键 + 命中项七键恰好")
    void searchResponsesExposeExactlyWhitelistedKeys() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Shape Search Attraction', ?, 'CN-BJ', 'published', ?, ?)",
                id, "shape-search-" + id.substring(0, 8), now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('attraction', ?, 0, '故宫门票', '[0.0,1.0]', 2, 1)", id);

        Resp res = send("GET", "/api/v1/search?q=" + java.net.URLEncoder.encode("故宫门票",
                java.nio.charset.StandardCharsets.UTF_8));
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        JsonNode body = json(res.body());
        assertThat(keys(body)).containsExactly("items");
        assertThat(body.path("items")).hasSize(1);

        JsonNode item = body.path("items").get(0);
        assertThat(keys(item)).containsExactly(SEARCH_ITEM_KEYS);
        assertThat(item.path("sourceType").asString()).isEqualTo("attraction");
        assertThat(item.path("sourceId").asString()).isEqualTo(id);
        assertThat(item.path("slug").asString()).startsWith("shape-search-");
        assertThat(item.path("score").isNumber()).isTrue();
        assertThat(item.path("matchedBy").asString()).isEqualTo("keyword");
    }

    /**
     * add-attraction-fact-collection S13.7/S14：三条 admin 写路径的响应键集恰好，
     * 且<b>候选躺在库里的时候</b>三个公开读面的键集与候选入库前逐字相同。
     *
     * <p>比"键集不变"而不是扫敏感词：扫词会漏掉"多放一个看起来无害的 capturedAt"，
     * 而键集差集对任何新键都红——这才是 S13.7 想要的门。读面里刻意把景点发布出来，
     * 否则空投影的键集比较是空对空，等于没测。
     */
    @Test
    @DisplayName("fact-collection S13.7/S14：import 双键 / accept 三键 / reject 三键恰好，三读面键集零变化")
    void factAdminResponsesExposeExactlyWhitelistedKeys() throws Exception {
        Session s = register("shape-collect@x.com");
        setAdminUserIds(s.userId());
        String auth = AUTHORIZATION, bearer = "Bearer " + s.accessToken();
        String slug = "shape-collect-" + s.userId().substring(0, 8);
        Resp created = sendBody("POST", "/api/v1/admin/attractions",
                "{\"slug\":\"" + slug + "\",\"nameEn\":\"Shape Collect\",\"cityCode\":\"CN-BJ\"}", auth, bearer);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String attrId = json(created.body()).path("id").asString();
        Resp guide = sendBody("POST", "/api/v1/admin/guides",
                "{\"attractionId\":\"" + attrId + "\",\"bodyMd\":\"# Visit\\n\",\"sourceLinks\":"
                        + "[{\"title\":\"official\",\"url\":\"https://official.test\"}],"
                        + "\"lastVerifiedAt\":\"2026-01-01\"}", auth, bearer);
        assertThat(guide.status()).as(guide.body()).isEqualTo(201);
        jdbc.update("UPDATE attractions SET status = 'published' WHERE id = ?", attrId);
        jdbc.update("UPDATE attraction_guides SET status = 'published', publishedAt = NOW(3) WHERE id = ?",
                json(guide.body()).path("id").asString());

        java.util.Map<String, java.util.Set<String>> before = readSurfaceKeys();
        assertThat(before.get("/api/v1/attractions")).as("公开列表没投影任何景点，键集比较就是空对空")
                .contains("slug");

        SnapshotStore.Snapshot snap = new SnapshotStore("docs/collect/snapshots")
                .read(SNAPSHOT).orElseThrow();
        String fact = "{\"attractionId\":\"" + attrId + "\",\"sourceKind\":\"official\","
                + "\"sourceUrl\":\"https://www.dpm.org.cn/visit/hours.html\",\"sourceTitle\":\"参观服务\","
                + "\"capturedAt\":\"2026-01-05T01:02:03.456Z\",\"snapshotPath\":\"" + SNAPSHOT + "\","
                + "\"snapshotSha\":\"" + snap.sha256() + "\",\"extractor\":\"run.mjs@test\","
                + "\"fields\":{\"openHours\":{\"value\":[{\"day\":\"Tue\",\"open\":\"08:30\","
                + "\"close\":\"17:00\"}],\"evidence\":\"08:30 开馆\"},"
                + "\"ticketPriceNote\":{\"value\":\"大门票 旺季 60 元\",\"evidence\":\"大门票 旺季 60 元\"}}}";
        Resp imported = sendBody("POST", FACTS + "/import", "{\"facts\":[" + fact + "]}", auth, bearer);
        assertThat(imported.status()).as(imported.body()).isEqualTo(200);
        assertThat(keys(json(imported.body()))).containsExactly("inserted", "skipped");
        String factId = jdbc.queryForObject("SELECT id FROM attraction_facts WHERE snapshotSha = ?",
                String.class, snap.sha256());

        // 候选已入库、尚未裁决：三个读面的键集必须与入库前逐字相同（S13.7 零外泄）
        assertThat(readSurfaceKeys()).isEqualTo(before);

        Resp accepted = sendBody("POST", FACTS + "/" + factId + "/accept",
                "{\"apply\":[\"openHours\"],\"lastVerifiedAt\":\"2026-01-05\"}", auth, bearer);
        assertThat(accepted.status()).as(accepted.body()).isEqualTo(200);
        assertThat(keys(json(accepted.body()))).containsExactly("id", "status", "applied");

        // 第二条候选必须换快照（幂等键就是 sha）：证据取壳页确有的一句"下载 App"
        String otaSha = new SnapshotStore("docs/collect/snapshots").read(OTA_SNAPSHOT).orElseThrow().sha256();
        Resp second = sendBody("POST", FACTS + "/import", "{\"facts\":[{\"sourceKind\":\"ota\","
                + "\"sourceUrl\":\"https://you.ctrip.com/sight/beijing1/1.html\","
                + "\"capturedAt\":\"2026-01-05T01:02:03.456Z\",\"snapshotPath\":\"" + OTA_SNAPSHOT + "\","
                + "\"snapshotSha\":\"" + otaSha + "\",\"extractor\":\"run.mjs@test\",\"fields\":"
                + "{\"description\":{\"value\":\"页面为无字段壳页\",\"evidence\":\"下载 App\"}}}]} ",
                auth, bearer);
        assertThat(second.status()).as(second.body()).isEqualTo(200);
        String secondId = jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC,"
                + " id DESC LIMIT 1", String.class);
        Resp rejected = sendBody("POST", FACTS + "/" + secondId + "/reject",
                "{\"reason\":\"壳页无字段\"}", auth, bearer);
        assertThat(rejected.status()).as(rejected.body()).isEqualTo(200);
        assertThat(keys(json(rejected.body()))).containsExactly("id", "status", "reason");

        // ---- add-weekly-fact-auto-refresh §3.1/§3.6：自动面两侧的响应键集也钉在本类 ----
        // 自动采纳三键、回滚一键。回滚若"顺手"多放一个 attractionIds 或改前/改后对照，
        // 等于把 attraction_field_history 整张审计表投影成响应面——键集差集对新键必红，扫敏感词不会。
        String jitterSha = new SnapshotStore("docs/collect/snapshots")
                .read(JITTER_SNAPSHOT).orElseThrow().sha256();
        Resp third = sendBody("POST", FACTS + "/import", "{\"facts\":[{\"attractionId\":\"" + attrId + "\","
                + "\"sourceKind\":\"official\",\"sourceUrl\":\"https://www.dpm.org.cn/Visit.html\","
                + "\"sourceTitle\":\"参观服务_故宫博物院\",\"capturedAt\":\"2026-01-12T01:02:03.456Z\","
                + "\"snapshotPath\":\"" + JITTER_SNAPSHOT + "\",\"snapshotSha\":\"" + jitterSha + "\","
                + "\"extractor\":\"run.mjs@test\",\"fields\":{\"ticketPriceNote\":{\"value\":\"大门票 淡季 40 元\","
                + "\"evidence\":\"08:30 开馆\"}}}]}", auth, bearer);
        assertThat(third.status()).as(third.body()).isEqualTo(200);
        String autoId = jdbc.queryForObject("SELECT id FROM attraction_facts ORDER BY createdAt DESC,"
                + " id DESC LIMIT 1", String.class);

        Resp auto = sendBody("POST", FACTS + "/auto-accept",
                "{\"ids\":[\"" + autoId + "\"],\"runId\":\"shape-run\"}", auth, bearer);
        assertThat(auto.status()).as(auto.body()).isEqualTo(200);
        assertThat(keys(json(auto.body()))).containsExactly("applied", "skipped", "attractions");

        Resp rolled = sendBody("POST", FACTS + "/rollback", "{\"runId\":\"shape-run\"}", auth, bearer);
        assertThat(rolled.status()).as(rolled.body()).isEqualTo(200);
        assertThat(keys(json(rolled.body()))).containsExactly("reverted");

        // §3.7 refresh-status 恰为 D8 的五个标量键。这个端点是自动面唯一读出口，"顺手加个最近候选列表"
        // 就把 R13 封死的候选面（含 evidence 原文）从运营面板漏出去——键集差集对新键必红。
        Resp status = send("GET", FACTS + "/refresh-status", auth, bearer);
        assertThat(status.status()).as(status.body()).isEqualTo(200);
        assertThat(keys(json(status.body()))).containsExactly(
                "lastSuccessRunAt", "daysSinceSuccess", "lastBudget", "lastApplied", "consecutiveRefusals");

        // 裁决/自动采纳/回滚都走完了，读面仍零新键：此时 openHours/ticketPriceNote 已落业务列，本就该可见
        assertThat(readSurfaceKeys()).isEqualTo(before);
    }

    private static final String FACTS = "/api/v1/admin/attractions/facts";
    private static final String SNAPSHOT = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String OTA_SNAPSHOT = "fixture/ota__you.ctrip.com__sight__beijing1__1.txt";
    /** 同一官方页只多一行天气 ⇒ sha 变、正文里的证据句一字未动（§1.2 实测的跨天抖动形状）。 */
    private static final String JITTER_SNAPSHOT = "fixture/official__www.dpm.org.cn__visit-shajitter.txt";

    /** 三个公开读面的全部键名（递归、含嵌套），按面分组——S13.7 的"键集不变"以此比对。 */
    private java.util.Map<String, java.util.Set<String>> readSurfaceKeys() throws Exception {
        java.util.Map<String, java.util.Set<String>> out = new java.util.LinkedHashMap<>();
        // 三条公开读面（tasks 2.6 的"三读面"）：注意排行榜的公开路径是 /api/spots/ranking，
        // 写成 /api/v1/spots/* 会被 anyRequest().authenticated() 兜成 401——那不是 S13.7，是没打中门
        for (String path : new String[]{"/api/v1/attractions", "/api/spots/ranking?type=rating",
                "/api/v1/home/sections"}) {
            Resp r = send("GET", path);
            assertThat(r.status()).as(path + " " + r.body()).isEqualTo(200);
            out.put(path, keysOf(json(r.body())));
        }
        return out;
    }

    /**
     * S13.7 的另一半：采集面必须整个挂在 admin 前缀后面。放行表里只要出现 {@code facts}，
     * 就说明有人给候选开了公网口子——那是最坏的一种"顺手"，让它在 CI 里直接红。
     */
    @Test
    @DisplayName("fact-collection S13.7：SecurityConfig 零新增放行（采集面只归 AdminGate）")
    void securityConfigGrantsNothingToTheFactsSurface() throws Exception {
        java.nio.file.Path p = java.nio.file.Path.of(
                "src/main/java/com/myfirstproject/backend/config/SecurityConfig.java");
        if (!java.nio.file.Files.exists(p)) {
            p = java.nio.file.Path.of("..").resolve(p);   // 从仓库根跑 mvn 时的相对位置
        }
        assertThat(java.nio.file.Files.readString(p)).as(p.toString()).doesNotContain("facts");
    }

    // ---- articles R9：写作辅助四 kind 的响应键集（S9.2） ----

    /**
     * R9 的产出面是自由形状 JSON：供应商多回一个键、服务端少滤一个键，就是一次"响应里多放字段"。
     * 所以四 kind 各自的键集钉在本类（本类是"多一个字段就红"的唯一门）；
     * {@code qa/AssistContractTest} 钉的是产出内容、长度守卫与零落库，两边不重复。
     *
     * <p>四面都断非空投影：{@code titles} 2 条、{@code tags} 1 条（越界标签被字典滤掉）、
     * {@code content} 一句、{@code summary} 一句——空对空的键集比较等于没测（S13.7 同判例）。
     *
     * <p>摘要腿单独值得钉一层：它没有表单落点（S9.10），所以"多带一个字段"在这里的形态不是
     * 泄漏，而是有人顺手把摘要塞进 {@code content} 或替作者回一个 {@code summaryEditable} 之类的
     * 开关位——键集白名单是挡这种顺手的唯一门。
     */
    @Test
    @DisplayName("articles R9 S9.2：title/tags/polish/summary 的 data 键集各自恰好 {kind, titles|tags|content|summary}")
    void assistResponsesExposeExactlyWhitelistedKeysPerKind() throws Exception {
        Session s = register("shape-assist@x.com");
        String base = "http://127.0.0.1:" + upstream.getAddress().getPort();
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, 'Beijing', 'beijing')",
                UUID.randomUUID().toString());
        environment.getPropertySources().addFirst(new MapPropertySource("assistShapeProps", Map.of(
                "app.ai.chat.model", "stub-chat", "app.ai.chat.base-url", base, "app.ai.chat.api-key", "k",
                "app.ai.moderation.model", "stub-mod", "app.ai.moderation.base-url", base,
                "app.ai.moderation.api-key", "k")));
        String auth = AUTHORIZATION;
        String bearer = "Bearer " + s.accessToken();
        try {
            upstreamContent.set("[\"Sunrise at the Forbidden City\",\"Hutongs on foot\"]");
            Resp titles = sendBody("POST", ASSIST,
                    "{\"kind\":\"title\",\"content\":\"I walked around Beijing last week.\"}", auth, bearer);
            assertThat(titles.status()).as(titles.body()).isEqualTo(200);
            assertThat(keys(json(titles.body()))).containsExactlyInAnyOrder(ENVELOPE_KEYS);
            JsonNode titleData = json(titles.body()).path("data");
            assertThat(keys(titleData)).containsExactlyInAnyOrder("kind", "titles");
            assertThat(titleData.path("kind").asString()).isEqualTo("title");
            assertThat(titleData.path("titles")).hasSize(2);

            upstreamContent.set("[\"Beijing\",\"NotInDictionary\"]");
            Resp tags = sendBody("POST", ASSIST,
                    "{\"kind\":\"tags\",\"content\":\"I walked around Beijing last week.\"}", auth, bearer);
            assertThat(tags.status()).as(tags.body()).isEqualTo(200);
            JsonNode tagData = json(tags.body()).path("data");
            assertThat(keys(tagData)).containsExactlyInAnyOrder("kind", "tags");
            assertThat(tagData.path("tags")).extracting(JsonNode::asString).containsExactly("Beijing");

            upstreamContent.set("I walked around Beijing last week. The hutongs were quiet at dawn.");
            Resp polished = sendBody("POST", ASSIST,
                    "{\"kind\":\"polish\",\"content\":\"i walk beijing last week hutong quiet\"}", auth, bearer);
            assertThat(polished.status()).as(polished.body()).isEqualTo(200);
            JsonNode contentData = json(polished.body()).path("data");
            assertThat(keys(contentData)).containsExactlyInAnyOrder("kind", "content");
            assertThat(contentData.path("content").asString()).isNotBlank();

            upstreamContent.set("Four checks fix most Alipay card-binding failures.");
            Resp summarised = sendBody("POST", ASSIST,
                    "{\"kind\":\"summary\",\"title\":\"Fixing Alipay card binding\","
                            + "\"content\":\"Open the app, then check these four things.\"}", auth, bearer);
            assertThat(summarised.status()).as(summarised.body()).isEqualTo(200);
            JsonNode summaryData = json(summarised.body()).path("data");
            // 恰两键：摘要请求不得顺带回 content，也不得多带"要不要采纳"之类的开关位
            assertThat(keys(summaryData)).containsExactlyInAnyOrder("kind", "summary");
            assertThat(summaryData.path("kind").asString()).isEqualTo("summary");
            assertThat(summaryData.path("summary").asString()).isNotBlank();
        } finally {
            environment.getPropertySources().remove("assistShapeProps");
        }
    }

    private static final String ASSIST = "/api/v1/ai/assist";
    private static final ObjectMapper ASSIST_OM = JsonMapper.builder().build();
    /** 非流式供应商桩：产出内容由上面那条用例逐 kind 塞进来（R9 的产出面就是自由 JSON）。 */
    static final AtomicReference<String> upstreamContent = new AtomicReference<>("[]");
    static HttpServer upstream;

    @BeforeAll
    static void startUpstream() throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/chat/completions", ex -> {
            byte[] out = ASSIST_OM.writeValueAsBytes(Map.of("choices", List.of(Map.of(
                    "message", Map.of("role", "assistant", "content", upstreamContent.get()),
                    "finish_reason", "stop"))));
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        upstream.createContext("/moderations", ex -> { // 恒 PASS：审核面在 qa 侧钉，这里只保证不拦 200
            byte[] out = "{\"results\":[{\"flagged\":false}]}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("content-type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        upstream.start();
    }

    @AfterAll
    static void stopUpstream() {
        if (upstream != null) {
            upstream.stop(0);
        }
    }

    private static java.util.Set<String> keysOf(JsonNode n) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        if (n.isObject()) {
            for (String k : n.propertyNames()) {
                out.add(k);
                out.addAll(keysOf(n.path(k)));
            }
        } else if (n.isArray()) {
            for (JsonNode c : n) {
                out.addAll(keysOf(c));
            }
        }
        return out;
    }
}

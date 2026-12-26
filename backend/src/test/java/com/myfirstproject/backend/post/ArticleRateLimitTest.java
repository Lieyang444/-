package com.myfirstproject.backend.post;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * spec R8：articles 的三把独立桶（design D8）。阈值全部经属性压小（10→3、60→4、120→5），
 * 默认值由 {@code application.yml} 给出，不在这里重复钉数字——**钉阈值数字是配置的活，
 * 这里钉的是"桶的边界与彼此独立"**（{@code EngagementRateLimitTest} 同法）。
 *
 * <p>本类必须独立成类：{@code @TestPropertySource} 会另起一个上下文，桶实例因此与其余
 * articles 用例隔离；而基座每个用例前 {@code rateLimiters.forEach(clear)}，桶内不残留。
 */
@TestPropertySource(properties = {
        "app.rate-limit.article-read-per-min=5",
        "app.rate-limit.article-comment-per-min=3",
        "app.rate-limit.article-engagement-per-min=4",
        "app.rate-limit.comment-per-min=2",       // posts 侧评论桶：只为验证预算不互占
        "app.rate-limit.engagement-per-min=2"})   // posts 侧参与桶：同上
class ArticleRateLimitTest extends AbstractIntegrationTest {

    private static final String ARTICLES = "/api/v1/articles";
    private static final String COMMENTS = "/api/v1/article-comments";
    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"arl-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private String publish(Session s) throws Exception {
        Resp r = sendBody("POST", ARTICLES,
                "{\"title\":\"a" + (++seq) + "\",\"content\":\"c\",\"status\":\"published\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private String draft(Session s) throws Exception {
        Resp r = sendBody("POST", ARTICLES, "{\"title\":\"d" + (++seq) + "\",\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    /** posts 侧造一篇帖：预算隔离用例要真打 posts 的桶，不能只靠"我们没配它"来推断。 */
    private String insertPost() {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', 'open', 0, ?, ?, ?)", id, now, now, now);
        return id;
    }

    /** 回复面要一个真实父体：走 HTTP 会先吃掉评论桶，这里直插。 */
    private String row(String articleId, String userId, String parentId, String content) {
        String id = UUID.randomUUID().toString();
        Timestamp ts = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content,"
                + " createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, articleId, userId, parentId, content, ts, ts);
        return id;
    }

    private Resp postComment(Session s, String articleId) throws Exception {
        return sendBody("POST", ARTICLES + "/" + articleId + "/comments", "{\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp postsComment(Session s, String postId) throws Exception {
        return sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"c\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp vote(Session s, String articleId, String value) throws Exception {
        return sendBody("PUT", ARTICLES + "/" + articleId + "/vote", "{\"value\":\"" + value + "\"}",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp fav(Session s, String articleId) throws Exception {
        return send("POST", ARTICLES + "/" + articleId + "/favorite",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp engagement(Session s, String articleId) throws Exception {
        return send("GET", ARTICLES + "/" + articleId + "/engagement",
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private Resp asGuest(String ip, String method, String path) throws Exception {
        return send(method, path, "x-forwarded-for", ip);
    }

    private static void assertRateLimited(Resp r) {
        assertThat(r.status()).as(r.body()).isEqualTo(429);
        assertThat(json(r.body()).path("code").asString()).isEqualTo("RATE_LIMITED");
        assertThat(Integer.parseInt(r.header("Retry-After"))).as("Retry-After 头必带且在窗口内")
                .isBetween(1, 60);
    }

    private int count(String table, String articleId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE articleId = ?",
                Integer.class, articleId);
    }

    // ---------------- S8.2 评论桶 ----------------

    @Test
    @DisplayName("S8.2 评论桶：第 4 次 429 且不入库，DELETE 同桶，参与桶不受牵连")
    void commentBucketFillsAndSparesEngagement() throws Exception {
        Session s = register();
        String articleId = publish(s);

        String first = null;
        for (int i = 1; i <= 3; i++) {
            Resp r = postComment(s, articleId);
            assertThat(r.status()).as("第 " + i + " 条应在配额内").isEqualTo(201);
            first = json(r.body()).path("data").path("id").asString();
        }

        Resp fourth = postComment(s, articleId);
        assertRateLimited(fourth);
        assertThat(count("article_comments", articleId)).as("限流发生在写库之前：被拒的评论不留痕").isEqualTo(3);

        Resp del = send("DELETE", COMMENTS + "/" + first, AUTHORIZATION, "Bearer " + s.accessToken());
        assertRateLimited(del);
        assertThat(jdbc.queryForObject("SELECT deletedAt FROM article_comments WHERE id = ?",
                Timestamp.class, first)).as("DELETE 评论同桶，删了再投不是绕过口").isNull();

        assertThat(vote(s, articleId, "up").status()).as("评论桶不影响投票桶（S8.3 反向）").isEqualTo(200);
    }

    // ---------------- S8.3 参与桶 ----------------

    @Test
    @DisplayName("S8.3 参与桶五面共用：第 5 次 429 且不落库，同时发评论仍 201")
    void engagementBucketIsSharedByAllFiveFaces() throws Exception {
        Session s = register();
        String articleId = publish(s);

        assertThat(vote(s, articleId, "up").status()).isEqualTo(200);           // 1
        assertThat(fav(s, articleId).status()).isEqualTo(201);                  // 2
        assertThat(engagement(s, articleId).status()).isEqualTo(200);           // 3
        assertThat(send("DELETE", ARTICLES + "/" + articleId + "/vote",
                AUTHORIZATION, "Bearer " + s.accessToken()).status()).isEqualTo(204);   // 4

        Resp fifth = send("DELETE", ARTICLES + "/" + articleId + "/favorite",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertRateLimited(fifth);
        assertThat(count("article_favorites", articleId)).as("被拒的取消收藏没执行").isEqualTo(1);

        assertThat(postComment(s, articleId).status()).as("两桶独立：参与桶满不影响评论").isEqualTo(201);
    }

    // ---------------- S8.4 读桶覆盖四面 + S8.6 键维度 ----------------

    @Test
    @DisplayName("S8.4/S8.6 读桶覆盖四条公开读：同键同窗四面一起 429，换 IP 与登录态各自独立")
    void readBucketCoversAllFourPublicReads() throws Exception {
        Session owner = register();
        String articleId = publish(owner);
        String parent = row(articleId, owner.userId(), null, "父体");
        row(articleId, owner.userId(), parent, "回复");
        String ipA = "203.0.113.11";
        String ipB = "203.0.113.22";

        // 前五发刻意摊在四个面上：证明它们是同一把桶，而不是各自 5 次
        assertThat(asGuest(ipA, "GET", ARTICLES).status()).isEqualTo(200);
        assertThat(asGuest(ipA, "GET", ARTICLES + "/" + articleId).status()).isEqualTo(200);
        assertThat(asGuest(ipA, "GET", ARTICLES + "/" + articleId + "/comments").status()).isEqualTo(200);
        assertThat(asGuest(ipA, "GET", COMMENTS + "/" + parent + "/replies").status()).isEqualTo(200);
        assertThat(asGuest(ipA, "GET", ARTICLES).status()).isEqualTo(200);

        assertRateLimited(asGuest(ipA, "GET", ARTICLES + "/" + articleId));   // 第 6 发在详情面上
        // 同桶证据：换到另外三个面也一样 429（分桶的话这里就会假绿）
        assertRateLimited(asGuest(ipA, "GET", ARTICLES));
        assertRateLimited(asGuest(ipA, "GET", ARTICLES + "/" + articleId + "/comments"));
        assertRateLimited(asGuest(ipA, "GET", COMMENTS + "/" + parent + "/replies"));

        assertThat(asGuest(ipB, "GET", ARTICLES + "/" + articleId).status())
                .as("游客键是 ip:<XFF 首段>，A 打满不牵连 B").isEqualTo(200);
        assertThat(send("GET", ARTICLES + "/" + articleId, AUTHORIZATION, "Bearer " + owner.accessToken())
                .status()).as("游客打满 ip: 桶不牵连登录用户的 u: 桶").isEqualTo(200);
    }

    @Test
    @DisplayName("S8.6 登录读的键是 u:sub：伪造 XFF 换不了自己的桶")
    void loggedInReadKeyIsUserNotIp() throws Exception {
        Session s = register();
        String articleId = publish(s);

        for (int i = 1; i <= 5; i++) {
            assertThat(send("GET", ARTICLES + "/" + articleId, AUTHORIZATION, "Bearer " + s.accessToken())
                    .status()).as("第 " + i + " 次登录读在配额内").isEqualTo(200);
        }
        Resp spoofed = send("GET", ARTICLES + "/" + articleId, AUTHORIZATION, "Bearer " + s.accessToken(),
                "x-forwarded-for", "203.0.113.77");
        assertRateLimited(spoofed);
        assertThat(asGuest("203.0.113.88", "GET", ARTICLES + "/" + articleId).status())
                .as("u: 桶满不牵连游客").isEqualTo(200);
    }

    // ---------------- S8.5 与 posts 侧预算隔离（双向） ----------------

    @Test
    @DisplayName("S8.5 预算隔离（正向）：文章评论桶打满，posts 评论照样 201")
    void articleCommentBucketDoesNotDrainPostsComment() throws Exception {
        Session s = register();
        String articleId = publish(s);
        String postId = insertPost();

        for (int i = 1; i <= 3; i++) {
            assertThat(postComment(s, articleId).status()).isEqualTo(201);
        }
        assertRateLimited(postComment(s, articleId));

        assertThat(postsComment(s, postId).status())
                .as("两资源不共用桶（add-todo-list 拒共桶判例）：posts 侧首评仍 201").isEqualTo(201);
    }

    @Test
    @DisplayName("S8.5 预算隔离（反向）：posts 评论桶打满，文章评论照样 201")
    void postsCommentBucketDoesNotDrainArticleComment() throws Exception {
        Session s = register();
        String articleId = publish(s);
        String postId = insertPost();

        assertThat(postsComment(s, postId).status()).isEqualTo(201);
        assertThat(postsComment(s, postId).status()).isEqualTo(201);
        assertRateLimited(postsComment(s, postId));            // posts 评论桶（阈值 2）已满

        assertThat(postComment(s, articleId).status()).as("posts 刷评论不该耗尽文章预算").isEqualTo(201);
        assertThat(vote(s, articleId, "up").status()).as("posts 参与桶同样不牵连文章参与桶").isEqualTo(200);
    }

    // ---------------- 判定顺序：限流先于门与解析（见 tasks 6.1 偏差记档） ----------------

    @Test
    @DisplayName("限流排在门之前：配额已尽时打在 draft 文章上得 429 而非 404（拒为门付一次查库）")
    void rateLimitPrecedesArticleGate() throws Exception {
        Session s = register();
        String published = publish(s);
        String hidden = draft(s);
        for (int i = 1; i <= 3; i++) {
            assertThat(postComment(s, published).status()).isEqualTo(201);
        }

        Resp onDraft = postComment(s, hidden);
        assertRateLimited(onDraft);
        Resp malformedOnDraft = sendBody("POST", ARTICLES + "/" + hidden + "/comments", "{",
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertRateLimited(malformedOnDraft);
    }
}

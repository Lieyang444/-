package com.myfirstproject.backend.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.home.BlockCache;
import com.myfirstproject.backend.qa.AskLocks;
import com.myfirstproject.backend.qa.RagSearchService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 接口测试基座：RANDOM_PORT 真实 servlet 链 + test profile 独立库。
 * 每 JVM 一次 clean→migrate（证明空库可重放，tasks 1.1），每用例前全表清空保证隔离；
 * 限流桶是进程内状态、不随库清空，上下文跨用例复用，故每用例前一并 clear 防串窗。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected Flyway flyway;

    @Autowired
    protected List<SlidingWindowRateLimiter> rateLimiters;

    @Autowired
    protected List<BlockCache> homeCaches;   // home 模块进程内缓存，同限流桶不随库清空

    @Autowired
    protected List<AskLocks> askLocks;       // ask 会话锁同为进程内状态（qa S1.7），防跨用例残留锁
    @Autowired
    protected List<RagSearchService> ragCaches; // RAG 版本快照（S3.4）随库清理，防跨用例串版本

    @Autowired
    protected ConfigurableEnvironment environment;

    private final HttpClient client = HttpClient.newHttpClient();

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private static boolean schemaReplayed = false;

    @BeforeEach
    void resetDatabase() {
        if (!schemaReplayed) {
            flyway.clean();   // test profile 允许 clean：从空库整体重放 V1/V2
            flyway.migrate();
            schemaReplayed = true;
        }
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        jdbc.update("DELETE FROM refresh_tokens");
        jdbc.update("DELETE FROM email_verifications");   // add-account-security R12：验证凭据不跨用例残留（send 幂等判据）
        jdbc.update("DELETE FROM trip_profiles");
        jdbc.update("DELETE FROM dm_messages");
        jdbc.update("DELETE FROM dm_conversations");
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM user_interest_tags");
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM attraction_images");   // add-attraction-relations 补登记：V16 行不跨用例残留（id 不复用但聚合读会数到幽灵行）
        jdbc.update("DELETE FROM attraction_tags");
        jdbc.update("DELETE FROM attraction_facts");   // add-attraction-fact-collection V27：候选不跨用例残留（UNIQUE(snapshotSha) 幂等键会被上一例占住）
        jdbc.update("DELETE FROM attraction_field_history");   // add-weekly-fact-auto-refresh V28：回滚与 streak 算的是全表顺序，残留即算错
        jdbc.update("DELETE FROM attraction_refresh_run");     // 同上：D9 的 zeroRunStreak 按轮次表复算
        jdbc.update("DELETE FROM attraction_guides");
        jdbc.update("DELETE FROM attractions");
        jdbc.update("DELETE FROM scene_cards");
        jdbc.update("DELETE FROM tags");
        jdbc.update("DELETE FROM guide_revision_log");
        jdbc.update("DELETE FROM page_view_stats");
        jdbc.update("DELETE FROM page_view_visitors");
        jdbc.update("DELETE FROM index_outbox");
        jdbc.update("DELETE FROM doc_embeddings");
        jdbc.update("DELETE FROM recommend_slots");
        jdbc.update("DELETE FROM posts");
        jdbc.update("DELETE FROM article_comments");   // add-article-engagement V20：计数聚合读的是明细，残留即串数
        jdbc.update("DELETE FROM article_votes");      // 同上（自引用 FK 的 article_comments 靠 FK_CHECKS=0 整体删）
        jdbc.update("DELETE FROM article_favorites");
        jdbc.update("DELETE FROM articles");   // spec CRUD（post 模块）
        jdbc.update("DELETE FROM post_tags");  // add-community-placeholder V13（本期无读写方，仍须清表防跨用例残留）
        jdbc.update("DELETE FROM post_votes");     // add-community-engagement V14：计数聚合读的是明细，残留即串数
        jdbc.update("DELETE FROM post_favorites");
        jdbc.update("DELETE FROM attraction_posts"); // add-attraction-relations V18：关联残留同样串双向投影（relatedPosts/attractions 数行）
        jdbc.update("DELETE FROM attraction_comments"); // connect-spots-to-backend V22：评论计数聚合读明细，残留即串数
        jdbc.update("DELETE FROM attraction_favorites"); // 同上（复合 PK (userId, attractionId) 一人一收藏）
        jdbc.update("DELETE FROM comments");       // V14 自引用 FK 后须整体删（父行仍被子行引用）
        jdbc.update("DELETE FROM community_waitlist");
        jdbc.update("DELETE FROM todo");   // add-todo-list V15：私有待办不跨用例残留（配额 5000 与 keyset 翻页都数行）
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM chat_images");
        jdbc.update("DELETE FROM chat_sessions");
        jdbc.update("DELETE FROM ai_query_log");
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");
        rateLimiters.forEach(SlidingWindowRateLimiter::clear);
        homeCaches.forEach(BlockCache::clear);
        askLocks.forEach(AskLocks::clear);
        ragCaches.forEach(RagSearchService::clearCache);
        setAdminUserIds("");   // operator 白名单每用例归零（guides S5.1），需要者显式注入
    }

    /**
     * guides S5.1：operator 白名单开关。AdminGate 每请求现读 Environment，
     * 这里以同名 MapPropertySource 置顶覆盖（Spring 7 无 MutablePropertySource，先删后加），无需重启上下文。
     */
    protected void setAdminUserIds(String csv) {
        var sources = environment.getPropertySources();
        if (sources.contains("adminTestIds")) {
            sources.remove("adminTestIds");
        }
        sources.addFirst(new MapPropertySource("adminTestIds", Map.of("app.admin.user-ids", csv)));
    }

    /** 响应：状态 + 体 + 头（Retry-After 等契约头必须可断言）。头名一律小写查询。 */
    public record Resp(int status, String body, Map<String, List<String>> headers) {
        public String header(String name) {
            List<String> values = headers.get(name.toLowerCase());
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    /** 真实 HTTP 调用（不重定向），headers 传 "名","值" 交替对。 */
    protected Resp send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> res = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body(), res.headers().map());
    }

    protected Resp sendBody(String method, String path, String jsonBody, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
        builder.header("content-type", "application/json");
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        builder.method(method, HttpRequest.BodyPublishers.ofString(jsonBody));
        HttpResponse<String> res = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body(), res.headers().map());
    }

    /** 封套/契约 JSON 断言入口（Jackson 3，unchecked）。 */
    protected static JsonNode json(String body) {
        return OM.readTree(body);
    }
}

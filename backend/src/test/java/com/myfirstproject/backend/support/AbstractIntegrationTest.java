package com.myfirstproject.backend.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 接口测试基座：RANDOM_PORT 真实 servlet 链 + test profile 独立库。
 * 每 JVM 一次 clean→migrate（证明空库可重放，tasks 1.1），每用例前全表清空保证隔离。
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

    private final HttpClient client = HttpClient.newHttpClient();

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
        jdbc.update("DELETE FROM trip_profiles");
        jdbc.update("DELETE FROM users");
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    public record Resp(int status, String body) {}

    /** 真实 HTTP 调用（不重定向），headers 传 "名","值" 交替对。 */
    protected Resp send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> res = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body());
    }

    protected Resp sendBody(String method, String path, String jsonBody, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
        builder.header("content-type", "application/json");
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        builder.method(method, HttpRequest.BodyPublishers.ofString(jsonBody));
        HttpResponse<String> res = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body());
    }
}

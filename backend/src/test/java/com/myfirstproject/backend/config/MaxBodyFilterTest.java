package com.myfirstproject.backend.config;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全局 JSON 请求体预算（harden-backend-for-public-launch R4 / 体检 H-3，关闭 PAYLOAD_TOO_LARGE 的
 * chunked 缺口）。走 RANDOM_PORT 真实 HTTP，因为要测的是 Content-Length 与 Transfer-Encoding: chunked
 * 两条路径——MockMvc 造不出真实的流式分块。
 */
class MaxBodyFilterTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "Str0ng!Pass123";

    /** 66KB 的合法 JSON（比 64KB 预算多 2KB）；registration 若有半点落库即被断言逮住。 */
    private static String oversizedRegister(String email) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
            + "\",\"pad\":\"" + "x".repeat(66 * 1024) + "\"}";
    }

    @Test
    @DisplayName("S4.1 匿名 66KB 注册体 ⇒ 413 PAYLOAD_TOO_LARGE 且 users 零新增")
    void oversizedJsonRejectedBeforeController() throws Exception {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);

        Resp res = sendBody("POST", "/api/v1/auth/register", oversizedRegister("mbf-oversize@x.com"));

        assertThat(res.status()).as(res.body()).isEqualTo(413);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isEqualTo(before);
    }

    @Test
    @DisplayName("S4.2 chunked（不带 Content-Length）送 66KB 同样 413，封套同形")
    void chunkedCannotBypass() throws Exception {
        byte[] body = oversizedRegister("mbf-chunked@x.com").getBytes(StandardCharsets.UTF_8);
        // ofInputStream 长度未知 ⇒ java.net.http 自动选 Transfer-Encoding: chunked（无 CL）
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/auth/register"))
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                .build();

        HttpResponse<String> res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).as(res.body()).isEqualTo(413);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    @DisplayName("S4.3 正常小 JSON 不变；multipart 上传面不受本闸影响（>64KB 仍走自己的认证/大小链）")
    void normalJsonAndMultipartUnaffected() throws Exception {
        Resp small = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"mbf-small@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(small.status()).as(small.body()).isEqualTo(201);

        String boundary = "mbf-boundary";
        byte[] multipartBody = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"big.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[70 * 1024];
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        bos.writeBytes(multipartBody);
        bos.writeBytes(payload);
        bos.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/chat/images"))
                .header("content-type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray()))
                .build();
        HttpResponse<String> res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).as("multipart 不该被 JSON 闸截成 413").isEqualTo(401);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
    }
}

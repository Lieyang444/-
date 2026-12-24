package com.myfirstproject.backend.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** 写门开关开启（REQUIRE_BFF_CLIENT=true，生产口径）：非安全方法必须带 x-bff-client: 1。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "app.require-bff-client=true")
class CredentialPolicyWriteGateTest {

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    record Resp(int status, String body) {}

    Resp send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path));
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> res = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body());
    }

    @Test
    void s6_6_writeWithoutBffClientHeaderIs403() throws Exception {
        Resp r = send("POST", "/api/v1/whatever");
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.body()).contains("\"code\":\"BFF_CLIENT_REQUIRED\"");
    }

    @Test
    void s6_7_writeWithBffClientHeaderPassesGateIntoAuthPipeline() throws Exception {
        // BFF 转发时恒带此头 → 开关开启后 BFF 流量不受影响，这里验"过门后"落到认证判定
        Resp r = send("POST", "/api/v1/whatever", "x-bff-client", "1");
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    @Test
    void s6_8_safeMethodsUnaffectedByWriteGate() throws Exception {
        assertThat(send("GET", "/api/v1/health").status()).isEqualTo(200);
    }

    @Test
    void s6_9_cookieRuleTakesPrecedenceOverWriteGate() throws Exception {
        Resp r = send("POST", "/api/v1/whatever", "Cookie", "at=fake", "x-bff-client", "1");
        assertThat(r.status()).isEqualTo(401); // Cookie 拒收优先于 403 写门
        assertThat(r.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }
}

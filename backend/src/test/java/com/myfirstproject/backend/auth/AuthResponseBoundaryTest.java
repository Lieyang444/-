package com.myfirstproject.backend.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.GlobalExceptionHandler;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** add-auth-security-and-status R8 / S8.1–S8.4：响应与日志零命中禁用凭据/验证字段。 */
class AuthResponseBoundaryTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String ME = "/api/v1/auth/me";
    private static final String PROFILE = "/api/v1/users/me/trip-profile";
    private static final String PASSWORD = "correct-horse-9";

    private static final Set<String> FORBIDDEN_KEYS = Set.of(
            "password_hash", "passwordhash", "salt", "verification_code", "verificationcode");

    /** 递归扫描全部键名与字符串值（覆盖任意嵌套层与大小写/驼峰变体）。 */
    private static List<String> findings(JsonNode node, String path) {
        List<String> hits = new ArrayList<>();
        if (node == null || node.isNull()) return hits;
        if (node.isObject()) {
            for (var it = node.properties().iterator(); it.hasNext(); ) {
                var entry = it.next();
                String key = entry.getKey();
                String childPath = path + "." + key;
                String normalized = key.toLowerCase(Locale.ROOT).replace("_", "");
                if (FORBIDDEN_KEYS.contains(normalized)) {
                    hits.add("key:" + childPath);
                }
                hits.addAll(findings(entry.getValue(), childPath));
            }
        } else if (node.isArray()) {
            int i = 0;
            for (JsonNode child : node) {
                hits.addAll(findings(child, path + "[" + i++ + "]"));
            }
        } else if (node.isString()) {
            String v = node.asText();
            if (v.contains("$argon2id$")) hits.add("argon2-value:" + path);
        }
        return hits;
    }

    private static void assertClean(Resp r) throws Exception {
        assertThat(findings(json(r.body()), "$"))
                .as("status=%s body=%s", r.status(), r.body()).isEmpty();
    }

    @Test
    @DisplayName("S8.1–S8.3 成功与错误响应递归零命中禁用字段/哈希值")
    void responsesNeverLeakForbiddenFields() throws Exception {
        // S8.1 成功响应
        Resp reg = sendBody("POST", REGISTER, "{\"email\":\"boundary@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(reg.status()).isEqualTo(201);
        assertClean(reg);
        String at = json(reg.body()).path("accessToken").asText();
        String rt = json(reg.body()).path("refreshToken").asText();

        assertClean(sendBody("POST", LOGIN, "{\"email\":\"boundary@x.com\",\"password\":\"" + PASSWORD + "\"}"));
        assertClean(sendBody("POST", REFRESH, "{}", "Authorization", "Bearer " + rt));
        assertClean(send("GET", ME, "Authorization", "Bearer " + at));
        assertClean(send("GET", PROFILE, "Authorization", "Bearer " + at));
        assertClean(sendBody("PATCH", PROFILE, "{\"cityCode\":\"CN-BJ\"}", "Authorization", "Bearer " + at));

        // S8.2 错误响应：400/401/404/405/409/423/429/403
        assertClean(sendBody("POST", REGISTER, "{bad", "x-bff-client", "1"));
        assertClean(sendBody("POST", REGISTER,
                "{\"email\":\"unknown@x.com\",\"password\":\"" + PASSWORD + "\",\"password_hash\":\"x\"}"));
        assertClean(sendBody("POST", LOGIN, "{\"email\":\"boundary@x.com\",\"password\":\"wrong-pass-999\"}"));
        assertClean(sendBody("POST", REGISTER, "{\"email\":\"boundary@x.com\",\"password\":\"" + PASSWORD + "\"}"));
        assertClean(send("GET", "/api/v1/does-not-exist"));
        assertClean(send("PUT", PROFILE, "Authorization", "Bearer " + at));

        jdbc.update("UPDATE users SET status = 'locked' WHERE email = ?", "boundary@x.com");
        assertClean(sendBody("POST", LOGIN, "{\"email\":\"boundary@x.com\",\"password\":\"" + PASSWORD + "\"}"));
        jdbc.update("UPDATE users SET status = 'email_unverified' WHERE email = ?", "boundary@x.com");
        assertClean(sendBody("POST", LOGIN, "{\"email\":\"boundary@x.com\",\"password\":\"" + PASSWORD + "\"}"));

        jdbc.update("UPDATE users SET status = 'active' WHERE email = ?", "boundary@x.com");
        for (int i = 0; i < 5; i++) {
            sendBody("POST", LOGIN, "{\"email\":\"limit@x.com\",\"password\":\"bad-" + i + "-pass\"}");
        }
        assertClean(sendBody("POST", LOGIN, "{\"email\":\"limit@x.com\",\"password\":\"" + PASSWORD + "\"}"));
    }

    /** Logback 异常栈单独存在 IThrowableProxy 中，需沿 cause 链一并扫描。 */
    private static String throwableText(IThrowableProxy proxy) {
        StringBuilder sb = new StringBuilder();
        for (IThrowableProxy p = proxy; p != null; p = p.getCause()) {
            sb.append(p.getClassName()).append(' ').append(p.getMessage()).append(' ');
            for (IThrowableProxy suppressed : p.getSuppressed()) {
                sb.append(throwableText(suppressed));
            }
        }
        return sb.toString();
    }

    @Test
    @DisplayName("S8.2/S8.4 5xx 封套与日志脱敏：禁用字段名及哈希/盐/验证码值不外泄")
    void internalErrorEnvelopeAndLogAreRedacted() {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String poison = "password_hash=$argon2id$v=19$m=65536,t=3,p=4$saltvalue$hashvalue "
                    + "salt=my-salt verification_code=123456 passwordHash=leak";
            Map<String, Object> body = new GlobalExceptionHandler()
                    .handleUnexpected(new IllegalStateException("db failure: " + poison)).getBody();
            assertThat(body).containsOnlyKeys("code", "message", "traceId");
            assertThat(body.get("code")).isEqualTo("INTERNAL");
            assertThat(body.get("message")).isEqualTo("Something went wrong on our side. Please try again later.");

            String logged = appender.list.stream()
                    .map(e -> e.getFormattedMessage() + " " + throwableText(e.getThrowableProxy()))
                    .reduce("", (a, b) -> a + "\n" + b).toLowerCase(Locale.ROOT);
            assertThat(logged).doesNotContain("password_hash").doesNotContain("passwordhash")
                    .doesNotContain("salt").doesNotContain("verification_code").doesNotContain("verificationcode")
                    .doesNotContain("$argon2id$").doesNotContain("123456");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}

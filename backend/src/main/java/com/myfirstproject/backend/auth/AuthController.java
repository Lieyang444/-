package com.myfirstproject.backend.auth;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * /api/v1/auth/register|login（account spec R1/R2 端点层）。
 * 全局判定顺序"限流 429 → MALFORMED → UNKNOWN_FIELD → 业务 → 认证"在此编排：
 * register 的 IP 桶在解析之前就要消费令牌（S1.6 对垃圾体同样 429）；
 * login 的 email 桶在 Service 内、凭据校验之前（键需要先解析出来）。
 * 体一律以原始 String 接收后手动解析——Spring 的 DTO 绑定会吞掉"未知字段"与"坏 JSON"的区分度，
 * 而契约要求两者各有其码（UNKNOWN_FIELD / MALFORMED_REQUEST）。
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    /** register 与 login 共用同一白名单（S1.5：userId/role 之类越权注入由设计拒绝）。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("email", "password");

    /** 架构 §3.1：时间一律 ISO8601 毫秒 UTC，固定 SSS 位数（Instant.toString 会省略 .000）。 */
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final ObjectMapper om = JsonMapper.builder().build();
    private final AuthService authService;
    private final SlidingWindowRateLimiter registerIpLimiter;

    public AuthController(AuthService authService,
                          @Qualifier("registerIpLimiter") SlidingWindowRateLimiter registerIpLimiter) {
        this.authService = authService;
        this.registerIpLimiter = registerIpLimiter;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody String raw, HttpServletRequest request) {
        OptionalLong limited = registerIpLimiter.tryAcquire(clientIp(request));
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
        JsonNode body = parseCredentialBody(raw);
        AuthService.IssuedSession session = authService.register(
                textField(body, "email"), textField(body, "password"));
        return ResponseEntity.status(HttpStatus.CREATED).body(sessionJson(session));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody String raw) {
        JsonNode body = parseCredentialBody(raw);
        AuthService.IssuedSession session = authService.login(
                textField(body, "email"), textField(body, "password"));
        return sessionJson(session);
    }

    /** 限流之后的第一道：坏 JSON / 非对象 → 400 MALFORMED_REQUEST；未知字段 → 400 UNKNOWN_FIELD。 */
    private JsonNode parseCredentialBody(String raw) {
        JsonNode node;
        try {
            node = om.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        for (String name : node.propertyNames()) {
            if (!ALLOWED_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return node;
    }

    /** 存在即必须是字符串（类型错也按业务校验拒，不算 MALFORMED——体本身是好 JSON）；缺失给 null 由 Service 报"必填"。 */
    private String textField(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new ApiException.FieldError(field, "This field must be a string.")));
        }
        return value.asText();
    }

    /** S1.1 响应形：{user:{id,email,createdAt},accessToken,refreshToken}，无 passwordHash/内部字段。 */
    private Map<String, Object> sessionJson(AuthService.IssuedSession s) {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", s.id());
        user.put("email", s.email());
        user.put("createdAt", ISO_MILLIS.format(s.createdAt()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", user);
        body.put("accessToken", s.accessToken());
        body.put("refreshToken", s.refreshToken());
        return body;
    }

    /**
     * 注册限流的 IP 键：XFF 首值优先，否则直连地址。
     * 灰带登记：生产拓扑 BFF 与后端同机，BFF 必须转发客户端真实 IP（16F 在 bff.ts 补 X-Forwarded-For），
     * 否则全站注册流量共享一个桶。
     */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}

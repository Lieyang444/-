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
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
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

    /** R11 改密白名单（S11.4：第三字段一律 UNKNOWN_FIELD，不给"多传一个字段会不会被忽略"留想象空间）。 */
    private static final Set<String> CHANGE_PASSWORD_FIELDS = Set.of("currentPassword", "newPassword");

    /** R12：send 不接受任何字段（空体/{} 即可）；verify 只认 token。 */
    private static final Set<String> EMAIL_SEND_FIELDS = Set.of();
    private static final Set<String> EMAIL_VERIFY_FIELDS = Set.of("token");

    /** 架构 §3.1：时间一律 ISO8601 毫秒 UTC，固定 SSS 位数（Instant.toString 会省略 .000）。 */
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final ObjectMapper om = JsonMapper.builder().build();
    private final AuthService authService;
    private final JwtService jwtService;
    private final EmailVerificationService emailVerificationService;
    private final SlidingWindowRateLimiter registerIpLimiter;
    private final SlidingWindowRateLimiter emailSendLimiter;
    private final SlidingWindowRateLimiter emailVerifyLimiter;
    private final AuthStatusGate statusGate;

    public AuthController(AuthService authService, JwtService jwtService,
                          EmailVerificationService emailVerificationService,
                          @Qualifier("registerIpLimiter") SlidingWindowRateLimiter registerIpLimiter,
                          @Qualifier("emailVerifySendLimiter") SlidingWindowRateLimiter emailSendLimiter,
                          @Qualifier("emailVerifyLimiter") SlidingWindowRateLimiter emailVerifyLimiter,
                          AuthStatusGate statusGate) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
        this.registerIpLimiter = registerIpLimiter;
        this.emailSendLimiter = emailSendLimiter;
        this.emailVerifyLimiter = emailVerifyLimiter;
        this.statusGate = statusGate;
    }

    @ApiResponse(responseCode = "409", description = "邮箱已注册：EMAIL_TAKEN（specs/auth S1.2）。注解只描述不规定，状态码仍由业务代码抛出。")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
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
    public Map<String, Object> login(@RequestBody String raw, HttpServletRequest request) {
        JsonNode body = parseCredentialBody(raw);
        // R5（H-4）：登录 IP 失败桶取连接地址；复用本控制器既有 clientIp() 口径（1.2 统一为 ClientIp.of）。
        AuthService.IssuedSession session = authService.login(
                textField(body, "email"), textField(body, "password"), clientIp(request));
        return sessionJson(session);
    }

    /**
     * R3 刷新：Bearer 必须是 refresh typ——一切密码学失败（错签/过期/access 打错端点/坏格式）
     * 统一 401 TOKEN_INVALID（S3.3/S3.4 不细分原因；且 refresh 端点永不回 AUTH_REQUIRED，
     * 否则 BFF"401→刷新→重放"管线自己咬自己）。裁决通过后进 Service 的原子轮换。
     */
    @PostMapping("/refresh")
    public Map<String, Object> refresh(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = bearerOrNull(authorization);
        if (token == null) {
            throw tokenInvalid();
        }
        JwtService.Claims claims;
        try {
            claims = jwtService.verify(token, JwtService.TYPE_REFRESH);
        } catch (JwtException e) {
            throw tokenInvalid();
        }
        // R9 S9.6：轮换前按最新 status 裁决；deleted 复用 TOKEN_INVALID 保持既有 401 同形
        statusGate.assertActive(claims.sub(), "TOKEN_INVALID", AuthStatusGate.TOKEN_INVALID_MSG);
        AuthService.Tokens tokens = authService.rotateRefresh(claims.sub(), claims.jti(), claims.fid());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accessToken", tokens.accessToken());
        body.put("refreshToken", tokens.refreshToken());
        return body;
    }

    /**
     * R4 登出恒 204（S4.2）：无凭据/凭据失效都 no-op——登出永不因"未登录"报错，BFF 照常清 Cookie。
     * 凭据 access 或 refresh 任一有效即可（S4 括注）：access 给 sub，refresh 同样给 sub；吊销该用户全部族（S4.1）。
     */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = bearerOrNull(authorization);
        if (token != null) {
            String sub = null;
            try {
                sub = jwtService.verify(token, JwtService.TYPE_ACCESS).sub();
            } catch (JwtException e) {
                try {
                    sub = jwtService.verify(token, JwtService.TYPE_REFRESH).sub();
                } catch (JwtException ignored) {
                    // 双 typ 都不过：无主凭据，no-op
                }
            }
            if (sub != null) {
                authService.logoutAllFor(sub);
            }
        }
        return ResponseEntity.noContent().build();
    }

    /** R5 当前用户：归属只认 filter 验通过的 access claims（typ=refresh/过期/缺失都到不了这里，S5.2 由入口点统一 401）。 */
    @GetMapping("/me")
    public Map<String, Object> me() {
        AuthService.PublicUser user = authService.me(AuthContext.require().sub());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", user.id());
        body.put("email", user.email());
        body.put("createdAt", ISO_MILLIS.format(user.createdAt()));
        return body;
    }

    /**
     * R11 改密（S11.1–S11.6）判定序：限流 → MALFORMED/UNKNOWN_FIELD → 旧密码 → 新密码字段。
     * 限流排在解析之前（spec R11 原文），键是 email 而非 sub——见 AuthService#assertChangeAllowed；
     * access 认证与 R9 状态映射已在 JwtAuthFilter 完成（S11.6 四种拒绝都在此之前返回，密码零写入）。
     * 成功恒 204：响应体不放任何凭据派生物，全族 refresh 已吊销，BFF 侧同时清 Cookie（tasks 2.5）。
     */
    @PostMapping("/password/change")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> changePassword(@RequestBody String raw) {
        String userId = AuthContext.require().sub();
        authService.assertChangeAllowed(userId);
        JsonNode body = parseBody(raw, CHANGE_PASSWORD_FIELDS);
        authService.changePassword(userId, textField(body, "currentPassword"), textField(body, "newPassword"));
        return ResponseEntity.noContent().build();
    }

    /**
     * R12 send（需认证，S12.1/S12.2/S12.6）。判定序：桶（键=userId，与 login/register 桶互不相干）→
     * MALFORMED/UNKNOWN_FIELD → 幂等判据。三种结果（首发 / 已验证 / 有效期内已有票）一律 204：
     * 客户端无须分辨，也就不存在"哪种情况回什么"的探测面。链接只经发信通道出去，响应体里永远没有。
     */
    @PostMapping("/email-verification/send")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> sendEmailVerification(@RequestBody(required = false) String raw) {
        String userId = AuthContext.require().sub();
        OptionalLong limited = emailSendLimiter.tryAcquire(userId);
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
        // 空体按 {} 处理：这样"没字段"是合法的，而任何字段一律 UNKNOWN_FIELD
        parseBody(raw == null || raw.isBlank() ? "{}" : raw, EMAIL_SEND_FIELDS);
        emailVerificationService.requestSend(userId);
        return ResponseEntity.noContent().build();
    }

    /**
     * R12 verify（匿名可达——待验证账户按 R9 拿不到任何会话，见 SecurityConfig.PERMIT_ALL）。
     * 桶键=IP（匿名侧唯一可用键）。token 缺失/非字符串按 VALIDATION_FAILED（那是客户端漏字段，
     * 不含任何关于票的信息）；票本身的问题一律 400 VERIFICATION_INVALID（S12.4 三类同形）。
     */
    @PostMapping("/email-verification/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> verifyEmail(@RequestBody String raw, HttpServletRequest request) {
        OptionalLong limited = emailVerifyLimiter.tryAcquire(clientIp(request));
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
        JsonNode body = parseBody(raw, EMAIL_VERIFY_FIELDS);
        String token = textField(body, "token");
        if (token == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new ApiException.FieldError("token", "This field is required.")));
        }
        emailVerificationService.consume(token);
        return ResponseEntity.noContent().build();
    }

    /** RFC 7235 大小写敏感前缀；非 Bearer 形态对本模块等价于"无凭据"。 */
    private static String bearerOrNull(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        String token = authorization.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private ApiException tokenInvalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "TOKEN_INVALID",
                "Session is no longer valid. Please sign in again.");
    }

    /** 限流之后的第一道：坏 JSON / 非对象 → 400 MALFORMED_REQUEST；未知字段 → 400 UNKNOWN_FIELD。 */
    private JsonNode parseCredentialBody(String raw) {
        return parseBody(raw, ALLOWED_FIELDS);
    }

    /** 同一套"坏 JSON/未知字段各有其码"的裁决，白名单按端点传入（R1 与 R2 共用凭据对，R11 是另一对字段）。 */
    private JsonNode parseBody(String raw, Set<String> allowedFields) {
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
            if (!allowedFields.contains(name)) {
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

    /**
     * S1.1 响应形：{user:{id,email,createdAt},accessToken,refreshToken}，无 passwordHash/内部字段。
     * R12 S12.7：{@code EMAIL_VERIFICATION_REQUIRED=true} 时注册不签 token——两个键必须整个缺席，
     * 不能回 {@code null}（BFF 会把 "null" 落进 Cookie，且响应形状就不再是"没有会话"了）。
     */
    private Map<String, Object> sessionJson(AuthService.IssuedSession s) {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", s.id());
        user.put("email", s.email());
        user.put("createdAt", ISO_MILLIS.format(s.createdAt()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user", user);
        if (s.accessToken() != null) {
            body.put("accessToken", s.accessToken());
        }
        if (s.refreshToken() != null) {
            body.put("refreshToken", s.refreshToken());
        }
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

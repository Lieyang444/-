package com.myfirstproject.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HS256 JWT（account spec §3.2，零第三方依赖——HMAC/Base64URL 都是 JDK 原语，
 * JWT 在这里只是一个受严格校验的格式）：
 *   access  {sub, typ:"access",  iat, exp:+900s,     iss:"my-first-project"}
 *   refresh {sub, typ:"refresh", iat, exp:+2592000s, iss, jti, fid}
 * 校验纪律：三段拆分 / alg 恒等于 HS256（拒 none/其他，杜绝算法混淆）/ 签名常数时间比较 /
 * iss 精确匹配 / exp 未到 / typ 与期望一致。失败只抛内部 JwtException，由端点映射契约码。
 */
@Component
public class JwtService {

    public static final String ISSUER = "my-first-project";
    public static final long ACCESS_TTL_SECONDS = 900;        // 15min
    public static final long REFRESH_TTL_SECONDS = 2_592_000; // 30d
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";

    private static final byte[] HEADER = ("{\"alg\":\"HS256\",\"typ\":\"JWT\"}").getBytes(StandardCharsets.UTF_8);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    public record Claims(String sub, String typ, long iat, long exp, String jti, String fid) {}

    private final ObjectMapper om = JsonMapper.builder().build();
    private final SecretKeySpec key;
    private final Clock clock;

    // 双构造器类必须显式声明注入点，否则 Spring 回落无参构造并失败
    @org.springframework.beans.factory.annotation.Autowired
    public JwtService(@Value("${app.jwt-secret}") String secret) {
        this(secret, Clock.systemUTC());
    }

    /** 测试缝：注入固定/前进时钟以验证 exp 边界。 */
    JwtService(String secret, Clock clock) {
        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException("app.jwt-secret must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(secretBytes, "HmacSHA256");
        this.clock = clock;
    }

    public String issueAccessToken(String sub) {
        ObjectNode payload = om.createObjectNode();
        payload.put("sub", sub);
        payload.put("typ", TYPE_ACCESS);
        long now = clock.instant().getEpochSecond();
        payload.put("iat", now);
        payload.put("exp", now + ACCESS_TTL_SECONDS);
        payload.put("iss", ISSUER);
        return sign(payload);
    }

    public String issueRefreshToken(String sub, String jti, String familyId) {
        ObjectNode payload = om.createObjectNode();
        payload.put("sub", sub);
        payload.put("typ", TYPE_REFRESH);
        long now = clock.instant().getEpochSecond();
        payload.put("iat", now);
        payload.put("exp", now + REFRESH_TTL_SECONDS);
        payload.put("iss", ISSUER);
        payload.put("jti", jti);
        payload.put("fid", familyId);
        return sign(payload);
    }

    /** 解析+全量校验；expectedTyp 不符按 WRONG_TYPE 拒（S3.3 类型错配防线）。 */
    public Claims verify(String token, String expectedTyp) {
        String[] parts = token == null ? null : token.split("\\.", -1);
        if (parts == null || parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
            throw new JwtException(JwtException.Reason.MALFORMED);
        }
        try {
            // alg 先于签名校验：alg:none 攻击常以空签名段出现，须在算法层先拒（杜绝算法混淆）
            JsonNode header = om.readTree(B64D.decode(parts[0]));
            if (!"HS256".equals(header.path("alg").asText())) {
                throw new JwtException(JwtException.Reason.ALG_UNSUPPORTED);
            }
            if (parts[2].isEmpty()) {
                throw new JwtException(JwtException.Reason.BAD_SIGNATURE);
            }
            byte[] expectedSig = mac(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expectedSig, B64D.decode(parts[2]))) {
                throw new JwtException(JwtException.Reason.BAD_SIGNATURE);
            }
            JsonNode p = om.readTree(B64D.decode(parts[1]));
            if (!ISSUER.equals(p.path("iss").asText())) {
                throw new JwtException(JwtException.Reason.WRONG_ISSUER);
            }
            if (!expectedTyp.equals(p.path("typ").asText())) {
                throw new JwtException(JwtException.Reason.WRONG_TYPE);
            }
            long now = clock.instant().getEpochSecond();
            if (p.path("exp").asLong(Long.MIN_VALUE) <= now) {
                throw new JwtException(JwtException.Reason.EXPIRED);
            }
            String sub = p.path("sub").asText(null);
            if (sub == null || sub.isBlank()) {
                throw new JwtException(JwtException.Reason.MALFORMED);
            }
            return new Claims(sub, expectedTyp, p.path("iat").asLong(), p.path("exp").asLong(),
                    p.path("jti").asText(null), p.path("fid").asText(null));
        } catch (JwtException e) {
            throw e;
        } catch (IllegalArgumentException e) { // Base64URL 非法字符等
            throw new JwtException(JwtException.Reason.MALFORMED);
        } catch (Exception e) {
            throw new JwtException(JwtException.Reason.MALFORMED);
        }
    }

    public Set<String> types() {
        return Set.of(TYPE_ACCESS, TYPE_REFRESH);
    }

    private String sign(ObjectNode payload) {
        String signingInput = B64.encodeToString(HEADER) + "." + B64.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + B64.encodeToString(mac(signingInput));
    }

    private byte[] mac(String input) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(key);
            return m.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}

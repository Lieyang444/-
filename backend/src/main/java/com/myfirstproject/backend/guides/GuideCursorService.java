package com.myfirstproject.backend.guides;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 列表游标（guides S1.5，机制同 todo spec 3.4：HMAC 签名 + 筛选条件绑定 + 15min 过期）。
 * cursor = base64url(payload) + "." + base64url(HMAC-SHA256)，
 * payload = city \u0001 tag \u0001 排序键毫秒(pub) \u0001 guideId \u0001 过期毫秒(exp)。
 * 条件绑定使"跨筛选复用游标"必然 INVALID_CURSOR；过期/篡改/签名不符同一错误，不给探测面。
 */
@Service
public class GuideCursorService {

    /** 游标指向的上一页末行排序键（publishedAt DESC, id DESC）。 */
    public record CursorPoint(LocalDateTime publishedAt, String id) {
    }

    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final byte[] secret;

    public GuideCursorService(@Value("${app.cursor-secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String create(String city, String tag, LocalDateTime publishedAt, String guideId) {
        return create(city, tag, publishedAt, guideId, Instant.now().plus(TTL).toEpochMilli());
    }

    /** exp 注入口（包内）：过期分支单测用，业务侧永远走 15min TTL。 */
    String create(String city, String tag, LocalDateTime publishedAt, String guideId, long expMillis) {
        long pub = publishedAt.toInstant(ZoneOffset.UTC).toEpochMilli();
        long exp = expMillis;
        String payload = bind(city) + "\u0001" + bind(tag) + "\u0001" + pub + "\u0001" + guideId + "\u0001" + exp;
        byte[] raw = payload.getBytes(StandardCharsets.UTF_8);
        return B64.encodeToString(raw) + "." + B64.encodeToString(hmac(raw));
    }

    public CursorPoint parse(String city, String tag, String cursor) {
        String invalid = "Cursor is invalid or expired.";
        int dot = cursor == null ? -1 : cursor.lastIndexOf('.');
        if (dot <= 0 || dot == cursor.length() - 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        byte[] raw;
        byte[] sig;
        String payloadB64 = cursor.substring(0, dot);
        String sigB64 = cursor.substring(dot + 1);
        try {
            raw = B64D.decode(payloadB64);
            sig = B64D.decode(sigB64);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        // 规范编码校验：base64url 尾组含被忽略的填充位（HMAC 32B → 末字符仅 2 位有效），
        // 不校验则"改尾字符同 2-bit 组"篡改在解码侧字节不变、签名照验通过（半概率漏检）。
        if (!B64.encodeToString(raw).equals(payloadB64) || !B64.encodeToString(sig).equals(sigB64)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        if (!java.security.MessageDigest.isEqual(hmac(raw), sig)
                || Instant.now().toEpochMilli() > expOf(raw, invalid)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        String[] parts = new String(raw, StandardCharsets.UTF_8).split("\u0001", -1);
        if (parts.length != 5 || !parts[0].equals(bind(city)) || !parts[1].equals(bind(tag))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid); // 条件绑定
        }
        try {
            return new CursorPoint(
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(parts[2])), ZoneOffset.UTC),
                    parts[3]);
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
    }

    private static long expOf(byte[] raw, String invalid) {
        String[] parts = new String(raw, StandardCharsets.UTF_8).split("\u0001", -1);
        if (parts.length != 5) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        try {
            return Long.parseLong(parts[4]);
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
    }

    private static String bind(String v) {
        return v == null ? "" : v;
    }

    private byte[] hmac(byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }
}

package com.myfirstproject.backend.qa;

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
 * 会话/消息列表游标（qa spec S8.1/S8.2；GuideCursorService 同判例：HMAC-SHA256 +
 * 规范 base64url 校验 + 15min TTL + 条件绑定）。cursor = base64url(payload)."."
 * base64url(HMAC)，payload = userId \u0001 stream("s"|"m") \u0001 排序键毫秒 \u0001 行 id \u0001 过期毫秒。
 * userId+流向绑定：跨用户复用/会话游标打到消息端点必然 INVALID_CURSOR（私有性不给探测面）。
 */
@Service
public class ChatCursorService {

    /** 游标指向的上一页末行 (排序键 DESC, id DESC)。 */
    public record CursorPoint(LocalDateTime sortKey, String id) {
    }

    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final byte[] secret;

    public ChatCursorService(@Value("${app.cursor-secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String create(String userId, String stream, LocalDateTime sortKey, String id) {
        long ms = sortKey.toInstant(ZoneOffset.UTC).toEpochMilli();
        String payload = userId + "\u0001" + stream + "\u0001" + ms + "\u0001" + id + "\u0001"
                + Instant.now().plus(TTL).toEpochMilli();
        byte[] raw = payload.getBytes(StandardCharsets.UTF_8);
        return B64.encodeToString(raw) + "." + B64.encodeToString(hmac(raw));
    }

    public CursorPoint parse(String userId, String stream, String cursor) {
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
        // 规范编码校验（GuideCursorService L70-74 判例：尾组填充位篡改否则半概率漏检）
        if (!B64.encodeToString(raw).equals(payloadB64) || !B64.encodeToString(sig).equals(sigB64)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        if (!java.security.MessageDigest.isEqual(hmac(raw), sig)
                || Instant.now().toEpochMilli() > expOf(raw, invalid)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid);
        }
        String[] parts = new String(raw, StandardCharsets.UTF_8).split("\u0001", -1);
        if (parts.length != 5 || !parts[0].equals(userId) || !parts[1].equals(stream)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", invalid); // 归属+流向绑定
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

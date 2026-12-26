package com.myfirstproject.backend.common;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 分页游标机制的<b>唯一</b>实现（guides S1.5 / qa S8.1–S8.2 / community R12 共用）。
 * cursor = base64url(payload) + "." + base64url(HMAC-SHA256)，
 * payload = 绑定A \u0001 绑定B \u0001 排序键毫秒 \u0001 行 id \u0001 过期毫秒。
 *
 * <p>两个绑定槽是<b>不透明</b>的，由各读面自己决定绑什么：guides 传 {@code (city, tag)}
 * （跨筛选复用游标必然失效）、qa 传 {@code (userId, stream)}（跨用户/跨流向复用必然失效）、
 * 帖子列表传 {@code ("posts", "")}（面绑定：别的面签出的游标打过来必然失效）。
 * 过期/篡改/签名不符/跨绑定复用同一错误 {@code INVALID_CURSOR}，不给探测面。
 *
 * <p>本类由 add-post-list-stats-pagination D3.1 从 {@code guides.GuideCursorService} 与
 * {@code qa.ChatCursorService} 两份逐字重复（117 + 107 行，后者注释还硬引用前者的行号）合并而来。
 * 五段结构未变，故<b>同绑定下签出的游标逐字节相同</b>——部署与回滚都不作废在途游标
 * （{@code CursorServiceTest} 的黄金串用例钉住这点）。
 */
@Service
public class CursorService {

    /** 游标指向的上一页末行 (排序键 DESC, id DESC)。 */
    public record CursorPoint(LocalDateTime sortKey, String id) {
    }

    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final String INVALID_MESSAGE = "Cursor is invalid or expired.";

    private final byte[] secret;

    public CursorService(@Value("${app.cursor-secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String create(String bindA, String bindB, LocalDateTime sortKey, String id) {
        return create(bindA, bindB, sortKey, id, Instant.now().plus(TTL).toEpochMilli());
    }

    /** exp 注入口（包内）：过期分支单测用，业务侧永远走 15min TTL。 */
    String create(String bindA, String bindB, LocalDateTime sortKey, String id, long expMillis) {
        long ms = sortKey.toInstant(ZoneOffset.UTC).toEpochMilli();
        String payload = bind(bindA) + "\u0001" + bind(bindB) + "\u0001" + ms + "\u0001" + id + "\u0001" + expMillis;
        byte[] raw = payload.getBytes(StandardCharsets.UTF_8);
        return B64.encodeToString(raw) + "." + B64.encodeToString(hmac(raw));
    }

    public CursorPoint parse(String bindA, String bindB, String cursor) {
        int dot = cursor == null ? -1 : cursor.lastIndexOf('.');
        if (dot <= 0 || dot == cursor.length() - 1) {
            throw invalid();
        }
        byte[] raw;
        byte[] sig;
        String payloadB64 = cursor.substring(0, dot);
        String sigB64 = cursor.substring(dot + 1);
        try {
            raw = B64D.decode(payloadB64);
            sig = B64D.decode(sigB64);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        // 规范编码校验：base64url 尾组含被忽略的填充位（HMAC 32B → 末字符仅 2 位有效），
        // 不校验则"改尾字符同 2-bit 组"篡改在解码侧字节不变、签名照验通过（半概率漏检）。
        if (!B64.encodeToString(raw).equals(payloadB64) || !B64.encodeToString(sig).equals(sigB64)) {
            throw invalid();
        }
        if (!java.security.MessageDigest.isEqual(hmac(raw), sig)
                || Instant.now().toEpochMilli() > expOf(raw)) {
            throw invalid();
        }
        String[] parts = new String(raw, StandardCharsets.UTF_8).split("\u0001", -1);
        if (parts.length != 5 || !parts[0].equals(bind(bindA)) || !parts[1].equals(bind(bindB))) {
            throw invalid(); // 绑定/面绑定
        }
        try {
            return new CursorPoint(
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(parts[2])), ZoneOffset.UTC),
                    parts[3]);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static long expOf(byte[] raw) {
        String[] parts = new String(raw, StandardCharsets.UTF_8).split("\u0001", -1);
        if (parts.length != 5) {
            throw invalid();
        }
        try {
            return Long.parseLong(parts[4]);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static String bind(String v) {
        return v == null ? "" : v;
    }

    /**
     * INVALID_CURSOR 的统一构造口（R13）：模块外也要拒游标时走这里——判词文案单源，
     * 如帖子列表"聚合排序 × 游标"组合拒绝（community R13 S13.5）与四成因同一判词的前提不破。
     */
    public static ApiException invalidCursor() {
        return invalid();
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", INVALID_MESSAGE);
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

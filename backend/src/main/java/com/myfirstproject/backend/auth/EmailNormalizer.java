package com.myfirstproject.backend.auth;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * email 规范化 + 校验（account spec S1.1/S1.3）：入库/查询前一律 trim → lowercase(ROOT) → NFC，
 * 与 MySQL 侧 utf8mb4_0900_ai_ci 大小写不敏感形成双保险。
 * 格式 ^[^\s@]+@[^\s@]+\.[^\s@]+$ 且总长 ≤254（VARCHAR(254) 上限，RFC 5321）。
 */
public final class EmailNormalizer {

    private static final Pattern SHAPE = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private EmailNormalizer() {
    }

    /** 按 spec 顺序 trim → lowercase → NFC。raw 为 null 时抛 NPE——调用方先做存在性判定。 */
    public static String normalize(String raw) {
        String lowered = raw.trim().toLowerCase(Locale.ROOT);
        return Normalizer.normalize(lowered, Normalizer.Form.NFC);
    }

    /** 只应对 normalize() 的产物调用（长度按规范化后的码点数计）。 */
    public static boolean isValid(String normalized) {
        return normalized.codePointCount(0, normalized.length()) <= 254 && SHAPE.matcher(normalized).matches();
    }
}

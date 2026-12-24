package com.myfirstproject.backend.common;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * UUIDv7（RFC 9562）：48bit 毫秒时间戳 + rand_a(12bit, ver=7) + rand_b(62bit, var=10)。
 * 时间有序 → InnoDB 主键顺序追加，避免页分裂（account spec §3.1 注释"索引友好"）。
 */
public final class Uuid7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Uuid7() {
    }

    public static String next() {
        long millis = System.currentTimeMillis();
        long msb = (millis << 16)                       // 48bit 时间戳（2^48ms 前不过卷）
                 | 0x7000L                              // version 7
                 | (RANDOM.nextLong() & 0x0FFFL);       // rand_a 12bit
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L; // variant 10
        return new UUID(msb, lsb).toString();
    }
}

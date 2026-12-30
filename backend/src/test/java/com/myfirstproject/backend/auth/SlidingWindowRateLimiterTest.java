package com.myfirstproject.backend.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 桶表自净（harden-backend-for-public-launch R3，体检 M-9 根因）。
 *
 * <p>匿名面的键是<b>攻击者可无限供给</b>的：旧实现只在桶内做窗口裁剪，键本身永不删除，
 * 而且"只观察不消费"的 {@code checkLimit} 还会用 {@code computeIfAbsent} 给陌生键建一个空桶——
 * 一发洪泛就把堆吃出一个只增不减的表。这里钉三件事：窗过后键消失、观测不建桶、异键总量有上界。
 *
 * <p>桶表是内部状态，故走包私有访问器（{@code bucketCount}/{@code tracks}），不为此扩公开面。
 */
class SlidingWindowRateLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");

    @Test
    @DisplayName("S3.1 键打满后静置过窗 ⇒ 再触发一次检查，该键从桶表里消失（桶数回落）")
    void keyDisappearsAfterItsWindowPasses() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(2, WINDOW, clock);

        assertThat(limiter.tryAcquire("ip:1")).isEmpty();
        assertThat(limiter.tryAcquire("ip:1")).isEmpty();
        assertThat(limiter.bucketCount()).isEqualTo(1);
        assertThat(limiter.tryAcquire("ip:1")).isPresent();   // 预算已耗尽

        clock.advance(WINDOW.plusSeconds(1));
        assertThat(limiter.checkLimit("ip:1")).as("额度应已归还").isEmpty();
        assertThat(limiter.bucketCount()).as("空桶连键一起删").isZero();
        assertThat(limiter.tracks("ip:1")).isFalse();
    }

    @Test
    @DisplayName("只观察不消费 ⇒ 不给陌生键建桶（旧实现 checkLimit 自带 computeIfAbsent）")
    void observingAnUnknownKeyCreatesNothing() {
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(5, WINDOW, new MutableClock(T0));

        assertThat(limiter.checkLimit("ip:never-seen")).isEmpty();
        assertThat(limiter.bucketCount()).isZero();
    }

    @Test
    @DisplayName("S3.2 60k 异键洪泛 ⇒ 桶数 ≤50k，且逐出的是最早插入的键")
    void distinctKeyFloodStaysBounded() {
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(1, Duration.ofHours(1),
            new MutableClock(T0));

        for (int i = 0; i < 60_000; i++) {
            limiter.record("ip:" + i);
        }

        assertThat(limiter.bucketCount()).isLessThanOrEqualTo(50_000);
        assertThat(limiter.tracks("ip:0")).as("最旧插入的键先被逐出").isFalse();
        assertThat(limiter.tracks("ip:59999")).as("新键必须还在").isTrue();
    }

    /** 可推进的钟（限流器构造期注入，测试里手动滑窗——不靠 sleep）。 */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}

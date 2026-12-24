package com.myfirstproject.backend.config;

import java.time.Clock;
import java.time.Duration;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 四个限流桶（account spec S1.6/S2.4/R7，阈值来自 app.rate-limit.*，默认值即 spec 数值）。
 * 注入处用 @Qualifier 按 Bean 方法名选取；R7 两桶在 16D JwtAuthFilter 落地后接管已认证流量。
 */
@Configuration
public class RateLimitConfig {

    @Bean
    Clock appClock() {
        return Clock.systemUTC();
    }

    @Bean
    SlidingWindowRateLimiter registerIpLimiter(
            @Value("${app.rate-limit.register-per-hour}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofHours(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter loginFailLimiter(
            @Value("${app.rate-limit.login-fail-per-15min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(15), clock);
    }

    @Bean
    SlidingWindowRateLimiter authWriteLimiter(
            @Value("${app.rate-limit.auth-write-per-min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter authReadLimiter(
            @Value("${app.rate-limit.read-per-min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== guides spec R8 =====
    @Bean
    SlidingWindowRateLimiter contentReadLimiter(
            @Value("${app.rate-limit.public-read-per-min:120}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter adminWriteLimiter(
            @Value("${app.rate-limit.admin-write-per-min:30}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== home spec S1.4：聚合端点单桶 60/min/IP（防刷穿 DB；正常 ISR 流量不可能触发） =====
    @Bean
    SlidingWindowRateLimiter homeReadLimiter(
            @Value("${app.rate-limit.home-read-per-min:60}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== qa spec S1.6：ask 单桶 10/min/用户（LLM 成本护栏；日配额组件另行，tasks 2.5） =====
    @Bean
    SlidingWindowRateLimiter askLimiter(
            @Value("${app.rate-limit.ask-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }
}

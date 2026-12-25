package com.myfirstproject.backend.community;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;

/**
 * community 三个写面共用的桶裁决：键一律是 {@code "u:" + userId}（design D9，凭证比 IP 准），
 * 且调用方都在解析请求体<b>之前</b>调用——超限的代价不该包含一次 JSON 解析或查库。
 * 抽成一处，是为了让 comment / vote / favorite 的键构造永远不可能各写各的。
 */
final class RateLimitGate {

    private RateLimitGate() {
    }

    static void acquire(SlidingWindowRateLimiter limiter, String userId) {
        var limited = limiter.tryAcquire("u:" + userId);
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
    }
}

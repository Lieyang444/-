package com.myfirstproject.backend.common;

import org.springframework.http.HttpStatus;

/**
 * 限流命中（429，架构 §3.2"429 必带 Retry-After"）：GlobalExceptionHandler 专属分支
 * 把 retryAfterSeconds 写进 Retry-After 头；封套 code=RATE_LIMITED（归档时汇入 error-codes.md）。
 */
public class RateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public RateLimitedException(long retryAfterSeconds) {
        this("RATE_LIMITED", retryAfterSeconds, "Too many requests. Please slow down.");
    }

    /** 契约专属码（qa spec S1.6：ASK_RATE_LIMITED/ASK_QUOTA_EXCEEDED 独立可分支）。 */
    public RateLimitedException(String code, long retryAfterSeconds, String message) {
        super(HttpStatus.TOO_MANY_REQUESTS, code, message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}

package com.myfirstproject.backend.post;

import java.util.Optional;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * articles 三把桶（spec R8 / design D8）的键构造，一处收口：写侧与带凭据的读面键是
 * {@code "u:" + sub}，四条公开读是"登录 {@code u:<sub>} / 游客 {@code ip:<XFF 首段>}"。
 * 键规则只写一遍，五个面就不可能出现"评论按 IP 计、投票按用户计"这种各写各的漂移。
 *
 * <p><b>调用点一律排在门与解析之前</b>：超限的代价不该包含一次查库或一次 JSON 解析，
 * 这条原则来自已归档的 {@code community/RateLimitGate}（"调用方都在解析请求体之前调用"）。
 * 副作用是配额已尽时打在 draft 文章上得到 429 而不是 404——429 说的是"你自己的预算"，
 * 不透露任何资源信息，因此不违反 design「门先于一切」要防的存在性泄漏（详见 tasks 6.1 偏差记档）。
 *
 * <p>XFF 取首段：链上第一段是最初客户端，后面几段是各级代理，取末段等于让代理换桶。
 * 没有 XFF 头（直连/内网）退回 {@code getRemoteAddr()}——与 posts/guides/home 四处同一回落。
 */
final class ArticleRateLimitGate {

    private ArticleRateLimitGate() {
    }

    static void acquireUser(SlidingWindowRateLimiter limiter, String userId) {
        throwIfLimited(limiter.tryAcquire("u:" + userId));
    }

    static void acquireReader(SlidingWindowRateLimiter limiter, HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        throwIfLimited(limiter.tryAcquire(sub.isPresent() ? "u:" + sub.get() : "ip:" + clientIp(req)));
    }

    private static void throwIfLimited(java.util.OptionalLong retryAfter) {
        if (retryAfter.isPresent()) {
            throw new RateLimitedException(retryAfter.getAsLong());
        }
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

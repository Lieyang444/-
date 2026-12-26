package com.myfirstproject.backend.community;

import java.util.Optional;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * community R12：{@code GET /api/v1/posts}（匿名公开读）。
 *
 * <p>限流与可缓存性都<b>贴在详情 R5 上</b>而不是自成一格：同一个 {@code contentReadLimiter}
 * （120/min，登录态键 {@code u:<sub>}、游客键 {@code ip:<xff 首段>}）与同一句
 * {@code Cache-Control: public, max-age=0, s-maxage=60}。列表与详情是同一种"公开读"，
 * 分两桶只会让前端算不出自己还剩多少额度；而接受计数最长陈旧 60 秒，是本设计明确写下的代价
 * （刚投完票刷列表可能还是旧数），不为此放弃 CDN 可缓存性。
 */
@RestController
public class PostsFeedController {

    private final PostsFeedService feed;
    private final SlidingWindowRateLimiter readLimiter;

    public PostsFeedController(PostsFeedService feed,
            @Qualifier("contentReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.feed = feed;
        this.readLimiter = readLimiter;
    }

    /**
     * 参数一律收原始串：page/size 的钳制与 fieldErrors 裁决全在
     * {@link com.myfirstproject.backend.common.Paging}（add-article-engagement 起住在 common），
     * sort 的白名单裁决在 {@link PostsFeedService}（design D1：校验与取数同一处），这里不重复一套。
     */
    @GetMapping("/api/v1/posts")
    public PostsFeedResponse.Page list(@RequestParam(name = "page", required = false) String page,
                                       @RequestParam(name = "size", required = false) String size,
                                       @RequestParam(name = "cursor", required = false) String cursor,
                                       @RequestParam(name = "sort", required = false) String sort,
                                       HttpServletRequest req, HttpServletResponse res) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        OptionalLong retry = readLimiter.tryAcquire(sub.isPresent() ? "u:" + sub.get() : "ip:" + clientIp(req));
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
        PostsFeedResponse.Data data = feed.load(page, size, cursor, sort);
        res.setHeader("Cache-Control", "public, max-age=0, s-maxage=60");
        return new PostsFeedResponse.Page(data);
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

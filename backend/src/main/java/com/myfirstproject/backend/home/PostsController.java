package com.myfirstproject.backend.home;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * R5 帖子只读详情（S5.1–S5.3，社区 P1 前的静态详情页数据源）。
 * 限流沿用 guides 公开读桶 contentReadLimiter 120/min（spec 未单列，登记为实施口径）。
 * S5.2 防探测：offline / 不存在 / 非法 id 形状三态 404 封套字节一致（固定 code+message，不回显 id）。
 */
@RestController
public class PostsController {

    private final JdbcTemplate jdbc;
    private final SlidingWindowRateLimiter readLimiter;

    public PostsController(JdbcTemplate jdbc,
            @Qualifier("contentReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.jdbc = jdbc;
        this.readLimiter = readLimiter;
    }

    @GetMapping("/api/v1/posts/{id}")
    public Map<String, Object> detail(@PathVariable("id") String id,
                                      HttpServletRequest req, HttpServletResponse res) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        OptionalLong retry = readLimiter.tryAcquire(sub.isPresent() ? "u:" + sub.get() : "ip:" + clientIp(req));
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
        if (!isUuid(id)) {
            throw postNotFound();
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT p.id, p.title, p.bodyMd, p.status, p.authorType, p.replyCount,"
                        + " p.publishedAt, c.slug AS cardSlug"
                        + " FROM posts p LEFT JOIN scene_cards c ON c.id = p.cardId WHERE p.id = ?", id);
        if (rows.isEmpty() || "offline".equals(rows.get(0).get("status"))) {
            throw postNotFound();
        }
        Map<String, Object> row = rows.get(0);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", row.get("id"));
        body.put("title", row.get("title"));
        body.put("bodyMd", row.get("bodyMd"));
        body.put("cardSlug", row.get("cardSlug")); // 键恒在，无卡显式 null（A1）
        body.put("publishedAt", HomeService.isoMillis(HomeService.toLdt(row.get("publishedAt"))));
        body.put("replyCount", row.get("replyCount"));
        body.put("authorType", row.get("authorType"));
        res.setHeader("Cache-Control", "public, max-age=0, s-maxage=60");
        return body;
    }

    private static boolean isUuid(String id) {
        return id != null && id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}"
                + "-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }

    private static ApiException postNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "POST_NOT_FOUND", "Post not found.");
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

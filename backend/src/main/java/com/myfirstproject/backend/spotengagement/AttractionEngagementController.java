package com.myfirstproject.backend.spotengagement;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.BodyFields;
import com.myfirstproject.backend.common.RateLimitedException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * connect-spots-to-backend S8：景点参与面端点。全部公开读落在 {@code SecurityConfig.PERMIT_ALL_GET}
 * （三条多尾段必须逐条列，"/api/v1/attractions/*" 按 Ant 语义匹配不到它们）；写侧由安全链兜底认证。
 * 限流桶按 design D8 复用既有的 contentReadLimiter / commentLimiter / engagementLimiter，
 * 调用点排在解析与查库之前（超限不烧 DB，也不泄露资源存在性）。
 */
@RestController
public class AttractionEngagementController {

    /** authorId / postId(=attractionId) / verified 由服务端裁定，请求侧注入一律拒收。 */
    private static final java.util.Set<String> ALLOWED_COMMENT_FIELDS = java.util.Set.of("content", "parentCommentId");
    private static final long MAX_BODY_BYTES = 64 * 1024;

    private final AttractionEngagementService service;
    private final SlidingWindowRateLimiter readLimiter;
    private final SlidingWindowRateLimiter commentLimiter;
    private final SlidingWindowRateLimiter engagementLimiter;

    public AttractionEngagementController(AttractionEngagementService service,
                                          @Qualifier("contentReadLimiter") SlidingWindowRateLimiter readLimiter,
                                          @Qualifier("commentLimiter") SlidingWindowRateLimiter commentLimiter,
                                          @Qualifier("engagementLimiter") SlidingWindowRateLimiter engagementLimiter) {
        this.service = service;
        this.readLimiter = readLimiter;
        this.commentLimiter = commentLimiter;
        this.engagementLimiter = engagementLimiter;
    }

    @GetMapping("/api/v1/attractions/{slug}/engagement")
    public Map<String, Object> attractionEngagement(@PathVariable("slug") String slug, HttpServletRequest req) {
        acquireReader(readLimiter, req);
        return service.engagement(slug, AuthContext.optional().map(c -> c.sub()).orElse(null));
    }

    // springdoc 3.3.1：出现任意 @ApiResponse 后自动成功码不再导出，200/201 必须都显式申报且带 content。
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "已收藏，幂等重放：alreadyFavorited=true。",
                    content = @Content(schema = @Schema(implementation = Map.class))),
            @ApiResponse(responseCode = "201", description = "首次收藏成功：alreadyFavorited=false。",
                    content = @Content(schema = @Schema(implementation = Map.class)))
    })
    @PostMapping("/api/v1/attractions/{slug}/favorite")
    public ResponseEntity<Map<String, Object>> favoriteAttraction(@PathVariable("slug") String slug) {
        String userId = AuthContext.require().sub();
        acquireUser(engagementLimiter, userId);
        Map<String, Object> data = service.favorite(slug, userId);
        return ResponseEntity.status(Boolean.TRUE.equals(data.get("alreadyFavorited"))
                ? HttpStatus.OK : HttpStatus.CREATED).body(data);
    }

    @DeleteMapping("/api/v1/attractions/{slug}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> unfavoriteAttraction(@PathVariable("slug") String slug) {
        String userId = AuthContext.require().sub();
        acquireUser(engagementLimiter, userId);
        service.unfavorite(slug, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/attractions/{slug}/comments")
    public Map<String, Object> listTopLevel(@PathVariable("slug") String slug,
                                            @RequestParam(name = "page", required = false) String page,
                                            @RequestParam(name = "size", required = false) String size,
                                            HttpServletRequest req) {
        acquireReader(readLimiter, req);
        return service.listTopLevel(slug, page, size);
    }

    @PostMapping("/api/v1/attractions/{slug}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> createComment(@PathVariable("slug") String slug,
                                                             @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquireUser(commentLimiter, userId);
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                    "Request body exceeds 64KB.");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createComment(slug, userId, BodyFields.parse(raw, ALLOWED_COMMENT_FIELDS)));
    }

    @GetMapping("/api/v1/attractions/{slug}/comments/{commentId}/replies")
    public Map<String, Object> listReplies(@PathVariable("slug") String slug,
                                           @PathVariable("commentId") String commentId,
                                           @RequestParam(name = "page", required = false) String page,
                                           @RequestParam(name = "size", required = false) String size,
                                           HttpServletRequest req) {
        acquireReader(readLimiter, req);
        return service.listReplies(slug, commentId, page, size);
    }

    @DeleteMapping("/api/v1/attraction-comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteComment(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        acquireUser(commentLimiter, userId);
        service.softDelete(userId, id);
        return ResponseEntity.noContent().build();
    }

    private static void acquireUser(SlidingWindowRateLimiter limiter, String userId) {
        throwIfLimited(limiter.tryAcquire("u:" + userId));
    }

    private static void acquireReader(SlidingWindowRateLimiter limiter, HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        throwIfLimited(limiter.tryAcquire(sub.isPresent() ? "u:" + sub.get() : "ip:" + clientIp(req)));
    }

    private static void throwIfLimited(OptionalLong retryAfter) {
        if (retryAfter.isPresent()) throw new RateLimitedException(retryAfter.getAsLong());
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return req.getRemoteAddr();
    }
}

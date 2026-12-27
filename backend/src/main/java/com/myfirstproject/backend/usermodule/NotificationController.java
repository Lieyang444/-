package com.myfirstproject.backend.usermodule;

import java.util.Map;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** specs/users R2：通知四端点；读走 authReadLimiter、写走 authWriteLimiter。 */
@RestController
public class NotificationController {

    private final NotificationService service;
    private final SlidingWindowRateLimiter writeLimiter;
    private final SlidingWindowRateLimiter readLimiter;

    public NotificationController(NotificationService service,
                                  @Qualifier("authWriteLimiter") SlidingWindowRateLimiter writeLimiter,
                                  @Qualifier("authReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.service = service;
        this.writeLimiter = writeLimiter;
        this.readLimiter = readLimiter;
    }

    @GetMapping("/api/v1/notifications")
    public Map<String, Object> list(@RequestParam(name = "page", required = false) String page,
                                    @RequestParam(name = "size", required = false) String size,
                                    @RequestParam(name = "unreadOnly", required = false) String unreadOnly) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.list(userId, page, size, unreadOnly);
    }

    @GetMapping("/api/v1/notifications/unread-count")
    public Map<String, Object> unreadCount() {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.unreadCount(userId);
    }

    @PostMapping("/api/v1/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        service.markRead(userId, id);
    }

    @PostMapping("/api/v1/notifications/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead() {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        service.markAllRead(userId);
    }

    private static void acquire(SlidingWindowRateLimiter limiter, String userId) {
        OptionalLong retryAfter = limiter.tryAcquire("u:" + userId);
        if (retryAfter.isPresent()) {
            throw new RateLimitedException(retryAfter.getAsLong());
        }
    }
}

package com.myfirstproject.backend.usermodule;

import java.util.Map;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.RateLimitedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** specs/users R3：私信五端点，独立 dmWriteLimiter / dmReadLimiter 预算。 */
@RestController
public class DirectMessageController {

    private final DirectMessageService service;
    private final SlidingWindowRateLimiter writeLimiter;
    private final SlidingWindowRateLimiter readLimiter;

    public DirectMessageController(DirectMessageService service,
                                   @Qualifier("dmWriteLimiter") SlidingWindowRateLimiter writeLimiter,
                                   @Qualifier("dmReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.service = service;
        this.writeLimiter = writeLimiter;
        this.readLimiter = readLimiter;
    }

    @PostMapping("/api/v1/dm/conversations")
    public ResponseEntity<Map<String, Object>> create(@RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        Map<String, Object> result = service.createOrGet(userId, raw);
        boolean created = Boolean.TRUE.equals(result.get("created"));
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK)
                .body((Map<String, Object>) result.get("view"));
    }

    @GetMapping("/api/v1/dm/conversations")
    public Map<String, Object> list(@RequestParam(name = "page", required = false) String page,
                                    @RequestParam(name = "size", required = false) String size) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.list(userId, page, size);
    }

    @GetMapping("/api/v1/dm/conversations/{id}/messages")
    public Map<String, Object> history(@PathVariable("id") String id,
                                       @RequestParam(name = "page", required = false) String page,
                                       @RequestParam(name = "size", required = false) String size) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.history(userId, id, page, size);
    }

    @PostMapping("/api/v1/dm/conversations/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> send(@PathVariable("id") String id, @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        return service.send(userId, id, raw);
    }

    @PostMapping("/api/v1/dm/conversations/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        service.markRead(userId, id);
    }

    private static void acquire(SlidingWindowRateLimiter limiter, String userId) {
        OptionalLong retryAfter = limiter.tryAcquire("u:" + userId);
        if (retryAfter.isPresent()) {
            throw new RateLimitedException(retryAfter.getAsLong());
        }
    }
}

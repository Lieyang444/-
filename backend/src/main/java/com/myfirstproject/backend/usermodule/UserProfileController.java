package com.myfirstproject.backend.usermodule;

import java.util.Map;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.BodyFields;
import com.myfirstproject.backend.common.RateLimitedException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** specs/users R1：个人中心三端点。写/读复用 authWriteLimiter/authReadLimiter（authenticated 用户预算）。 */
@RestController
public class UserProfileController {

    private final UserProfileService service;
    private final SlidingWindowRateLimiter writeLimiter;
    private final SlidingWindowRateLimiter readLimiter;

    public UserProfileController(UserProfileService service,
                                 @Qualifier("authWriteLimiter") SlidingWindowRateLimiter writeLimiter,
                                 @Qualifier("authReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.service = service;
        this.writeLimiter = writeLimiter;
        this.readLimiter = readLimiter;
    }

    @GetMapping("/api/v1/users/me/profile")
    public Map<String, Object> get() {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.get(userId);
    }

    @PatchMapping("/api/v1/users/me/profile")
    public Map<String, Object> patch(@RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        return service.patch(userId, BodyFields.parse(raw, UserProfileService.PATCH_FIELDS));
    }

    @GetMapping("/api/v1/users/search")
    public Map<String, Object> search(@RequestParam(name = "q", required = false) String q) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return service.search(userId, q == null ? "" : q);
    }

    private static void acquire(SlidingWindowRateLimiter limiter, String userId) {
        OptionalLong retryAfter = limiter.tryAcquire("u:" + userId);
        if (retryAfter.isPresent()) {
            throw new RateLimitedException(retryAfter.getAsLong());
        }
    }
}

package com.myfirstproject.backend.community;

import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.BodyFields;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * community spec R9 的端点层。两个面都在 {@code SecurityConfig} 的
 * {@code anyRequest().authenticated()} 一侧（票是身份行为，游客不参与），本类零安全代码。
 *
 * <p>PUT 而非 POST：投票的目标状态是"我对这个帖的票 = up"，不是"给我加一条投票记录"——
 * 语义上是幂等的资源写，用 POST 就等于向客户端承认第二次同值提交会做出别的事。
 */
@RestController
public class VoteController {

    /** userId 由 token 裁定，postId 由路径裁定：请求侧注入这两个字段一律拒收。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("value");

    private final VoteService voteService;
    private final SlidingWindowRateLimiter engagementLimiter;

    public VoteController(VoteService voteService,
                          @Qualifier("engagementLimiter") SlidingWindowRateLimiter engagementLimiter) {
        this.voteService = voteService;
        this.engagementLimiter = engagementLimiter;
    }

    @PutMapping("/api/v1/posts/{id}/vote")
    public EngagementResponse.Vote vote(@PathVariable("id") String postId, @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        RateLimitGate.acquire(engagementLimiter, userId);
        JsonNode body = BodyFields.parse(raw, ALLOWED_FIELDS);
        return new EngagementResponse.Vote(voteService.vote(userId, postId, body));
    }

    @DeleteMapping("/api/v1/posts/{id}/vote")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> withdraw(@PathVariable("id") String postId) {
        String userId = AuthContext.require().sub();
        RateLimitGate.acquire(engagementLimiter, userId);
        voteService.withdraw(userId, postId);
        return ResponseEntity.noContent().build();
    }

}

package com.myfirstproject.backend.post;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * spec R6 的"我的状态"端点。带 Bearer 是刻意的：公开详情 {@code GET /articles/{id}} 面向
 * 缓存，个人按钮态绝不能混进可缓存响应。它与写面同桶（R8），但不因"读"而免门。
 */
@RestController
public class ArticleEngagementController {

    private final ArticleEngagementService engagementService;
    private final SlidingWindowRateLimiter engagementLimiter;

    public ArticleEngagementController(ArticleEngagementService engagementService,
            @Qualifier("articleEngagementLimiter") SlidingWindowRateLimiter engagementLimiter) {
        this.engagementService = engagementService;
        this.engagementLimiter = engagementLimiter;
    }

    /**
     * 读侧也进门：它带 Bearer、每次要查两张明细表，"读所以免门"在这里不成立
     * （posts 侧的 engagement 读免门是因为它另属公开预算，articles 明确把它划进参与桶，spec R8）。
     */
    @GetMapping("/api/v1/articles/{id}/engagement")
    public ArticleEngagementResponse.Engagement mine(@PathVariable("id") String articleId) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(engagementLimiter, userId);
        return new ArticleEngagementResponse.Engagement(engagementService.mine(userId, articleId));
    }
}

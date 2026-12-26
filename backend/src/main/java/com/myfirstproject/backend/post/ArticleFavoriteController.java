package com.myfirstproject.backend.post;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * spec R6 的收藏端点层。POST 用状态码区分"这次收着了"（201）与"你早就收着了"（200），
 * 但两者都是成功且响应体同形——重复点击不该产生一条错误分支。
 *
 * <p>两个写面不带请求体：articleId 在路径、userId 在 token，没有第三个输入需要客户端提供，
 * 因此这里也没有 UNKNOWN_FIELD/MALFORMED_REQUEST 一说（有体反而多一个可攻击面）。
 * 与投票、engagement 共用 {@code articleEngagementLimiter}（spec R8）。
 */
@RestController
public class ArticleFavoriteController {

    private final ArticleFavoriteService favoriteService;
    private final SlidingWindowRateLimiter engagementLimiter;

    public ArticleFavoriteController(ArticleFavoriteService favoriteService,
            @Qualifier("articleEngagementLimiter") SlidingWindowRateLimiter engagementLimiter) {
        this.favoriteService = favoriteService;
        this.engagementLimiter = engagementLimiter;
    }

    @PostMapping("/api/v1/articles/{id}/favorite")
    public ResponseEntity<ArticleEngagementResponse.Favorite> favorite(@PathVariable("id") String articleId) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(engagementLimiter, userId);
        ArticleEngagementResponse.FavoriteData data = favoriteService.favorite(userId, articleId);
        return ResponseEntity.status(data.alreadyFavorited() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new ArticleEngagementResponse.Favorite(data));
    }

    @DeleteMapping("/api/v1/articles/{id}/favorite")
    public ResponseEntity<Void> unfavorite(@PathVariable("id") String articleId) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(engagementLimiter, userId);
        favoriteService.unfavorite(userId, articleId);
        return ResponseEntity.noContent().build();
    }
}

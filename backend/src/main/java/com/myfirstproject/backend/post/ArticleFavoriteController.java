package com.myfirstproject.backend.post;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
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

    // 200 与 201 必须都显式申报：只要出现一条 @ApiResponse，springdoc 就不再自动导出返回类型的 200，
    // 单边申报会把它一起抹掉（实测：只报 201 时 responses 变成 [201,400,403,429]）。
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "已收藏，幂等重放：不再重复计数，alreadyFavorited=true。",
                    content = @Content(schema = @Schema(implementation = ArticleEngagementResponse.Favorite.class))),
            @ApiResponse(responseCode = "201", description = "首次收藏成功，alreadyFavorited=false。",
                    content = @Content(schema = @Schema(implementation = ArticleEngagementResponse.Favorite.class)))
    })
    @PostMapping("/api/v1/articles/{id}/favorite")
    public ResponseEntity<ArticleEngagementResponse.Favorite> favorite(@PathVariable("id") String articleId) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(engagementLimiter, userId);
        ArticleEngagementResponse.FavoriteData data = favoriteService.favorite(userId, articleId);
        return ResponseEntity.status(data.alreadyFavorited() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new ArticleEngagementResponse.Favorite(data));
    }

    @DeleteMapping("/api/v1/articles/{id}/favorite")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> unfavorite(@PathVariable("id") String articleId) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(engagementLimiter, userId);
        favoriteService.unfavorite(userId, articleId);
        return ResponseEntity.noContent().build();
    }
}

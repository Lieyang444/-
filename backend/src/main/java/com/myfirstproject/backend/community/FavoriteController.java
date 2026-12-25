package com.myfirstproject.backend.community;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.post.PageResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * community spec R10 的端点层。POST 用状态码区分"这次收着了"（201）与"你早就收着了"
 * （200），但两者都是成功且响应体同形——重复点击不该产生一条错误分支。
 *
 * <p>两个写面不带请求体：postId 在路径、userId 在 token，没有第三个输入需要客户端提供，
 * 因此这里也没有 UNKNOWN_FIELD/MALFORMED_REQUEST 一说（有体反而多一个可攻击面）。
 */
@RestController
public class FavoriteController {

    private final FavoriteService favoriteService;
    private final SlidingWindowRateLimiter engagementLimiter;

    public FavoriteController(FavoriteService favoriteService,
                              @Qualifier("engagementLimiter") SlidingWindowRateLimiter engagementLimiter) {
        this.favoriteService = favoriteService;
        this.engagementLimiter = engagementLimiter;
    }

    @PostMapping("/api/v1/posts/{id}/favorite")
    public ResponseEntity<EngagementResponse.Favorite> favorite(@PathVariable("id") String postId) {
        String userId = AuthContext.require().sub();
        RateLimitGate.acquire(engagementLimiter, userId);
        EngagementResponse.FavoriteData data = favoriteService.favorite(userId, postId);
        return ResponseEntity.status(data.alreadyFavorited() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new EngagementResponse.Favorite(data));
    }

    @DeleteMapping("/api/v1/posts/{id}/favorite")
    public ResponseEntity<Void> unfavorite(@PathVariable("id") String postId) {
        String userId = AuthContext.require().sub();
        RateLimitGate.acquire(engagementLimiter, userId);
        favoriteService.unfavorite(userId, postId);
        return ResponseEntity.noContent().build();
    }

    /** 只能看自己的：userId 取自 token，路径里没有"别人的"这个入口（R10.3）。 */
    @GetMapping("/api/v1/users/me/favorites")
    public EngagementResponse.FavoritePage mine(@RequestParam(name = "page", required = false) String page,
                                                @RequestParam(name = "size", required = false) String size) {
        PageResult<EngagementResponse.FavoriteItem> data =
                favoriteService.list(AuthContext.require().sub(), page, size);
        return new EngagementResponse.FavoritePage(data);
    }

}

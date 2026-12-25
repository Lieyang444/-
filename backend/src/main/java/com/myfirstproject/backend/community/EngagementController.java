package com.myfirstproject.backend.community;

import com.myfirstproject.backend.auth.AuthContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * community spec R10 的"我的状态"端点。带 Bearer 是刻意的（design D2）：
 * 公开详情 {@code GET /posts/{id}} 带 {@code s-maxage=60}，个人按钮态绝不能混进可缓存响应。
 * 读侧不挂新限流桶（D9）。
 */
@RestController
public class EngagementController {

    private final EngagementService engagementService;

    public EngagementController(EngagementService engagementService) {
        this.engagementService = engagementService;
    }

    @GetMapping("/api/v1/posts/{id}/engagement")
    public EngagementResponse.Engagement mine(@PathVariable("id") String postId) {
        return new EngagementResponse.Engagement(engagementService.mine(AuthContext.require().sub(), postId));
    }
}

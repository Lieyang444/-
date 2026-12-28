package com.myfirstproject.backend.guides.index;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 索引面运维路由（guides R12，expand-rag-knowledge-base 4.1/4.2）。
 *
 * <p>挂在 {@code /api/v1/admin/**} 下就自动拿到 401/403/429/413（{@code AdminGateInterceptor}：
 * operator 白名单 + admin 写 30 次/min + 64KB），所以这里<b>零新错误码、零新限流桶</b>（design D10）：
 * 一次 reindex 消费一个 admin 写令牌，误连点既不会打爆 embedding 端点（reindex 自身幂等），
 * 也不会绕过限速。
 */
@RestController
@RequestMapping("/api/v1/admin/index")
public class AdminIndexController {

    private final IndexHealthService health;

    public AdminIndexController(IndexHealthService health) {
        this.health = health;
    }

    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "索引实况：{configured, indexVersion, dimension,"
                    + " documents, chunks, outbox{pending, done, failed, oldestPendingSeconds, maxAttempts},"
                    + " lastError}。空库/未配置同样 200，可观测项为 null 或 0——观测面不因没料而 5xx。",
                    content = @Content(schema = @Schema(implementation = Map.class)))
    })
    @GetMapping("/health")
    public Map<String, Object> health() {
        return health.health();
    }

    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "重灌：对全部 published 文档逐文档入队 UPSERT，"
                    + "返回 {enqueued, configured}。已有 PENDING/FAILED 行的文档跳过（连点第二次"
                    + " enqueued:0）；configured:false 时同样 200 并入队，补配后排空自动发生。",
                    content = @Content(schema = @Schema(implementation = Map.class)))
    })
    @PostMapping("/reindex")
    public Map<String, Object> reindex() {
        return health.reindex();
    }
}

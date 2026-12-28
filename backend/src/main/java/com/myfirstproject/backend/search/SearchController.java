package com.myfirstproject.backend.search;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * search R1/R6：公开语义搜索读端点。匿名可达登记在 {@code SecurityConfig.PERMIT_ALL_GET}
 * （只放行 GET，POST 等方法仍由 AUTH_REQUIRED 入口点兜底）。
 *
 * <p>判定序 <b>429 → VALIDATION_FAILED → 检索</b>：超限的请求一次检索都不做（S6.2），
 * 代价是一条非法查询也会占一格额度——这与 {@code WaitlistController}/{@code SpotRankingController}
 * 同律：预算先于解析，否则校验本身成了免费的 DoS 面。
 *
 * <p>本端点只读 {@code q} 一个查询参数，其余参数忽略（不新增 spec 未写的 UNKNOWN_FIELD 面）。
 */
@RestController
public class SearchController {

    /** S1.2：trim 后码点数上限。按码点而非 char——200 个 emoji（代理对）不该被算成 400。 */
    static final int QUERY_MAX_CODEPOINTS = 200;
    static final String QUERY_INVALID_MESSAGE = "Search query must be 1-200 characters.";

    private final SearchService searchService;
    private final SlidingWindowRateLimiter searchLimiter;

    public SearchController(SearchService searchService,
            @Qualifier("searchLimiter") SlidingWindowRateLimiter searchLimiter) {
        this.searchService = searchService;
        this.searchLimiter = searchLimiter;
    }

    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "文档级命中：{items:[{sourceType,sourceId,title,slug,excerpt,score,matchedBy}]}，无命中即空数组。",
                    content = @Content(schema = @Schema(implementation = Map.class))),
            @ApiResponse(responseCode = "400", description = "VALIDATION_FAILED（fieldErrors 定位 q：缺 / 空 / trim 后空 / 码点 > 200）。"),
            @ApiResponse(responseCode = "429", description = "RATE_LIMITED（searchLimiter：已认证 u:<sub>，匿名 ip:<clientIp>）。")
    })
    @GetMapping("/api/v1/search")
    public Map<String, Object> searchDocuments(@RequestParam(value = "q", required = false) String q,
            HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        OptionalLong retry = searchLimiter.tryAcquire(sub.isPresent() ? "u:" + sub.get() : "ip:" + clientIp(req));
        if (retry.isPresent()) {
            throw new RateLimitedException(retry.getAsLong());
        }
        String query = q == null ? "" : q.trim();
        if (query.isEmpty() || query.codePointCount(0, query.length()) > QUERY_MAX_CODEPOINTS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", QUERY_INVALID_MESSAGE,
                    List.of(new ApiException.FieldError("q", QUERY_INVALID_MESSAGE, "VALIDATION_FAILED")));
        }
        return Map.of("items", searchService.search(query));
    }

    /** 全仓同一 XFF 口径（首元素=客户端 IP，取不到退回 remoteAddr）。 */
    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

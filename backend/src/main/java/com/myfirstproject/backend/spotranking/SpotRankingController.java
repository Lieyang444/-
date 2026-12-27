package com.myfirstproject.backend.spotranking;

import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.common.ApiException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开景点排行榜（add-spot-ranking-page-and-api S10.1）：
 * 判定序 429(contentReadLimiter) → UNKNOWN_FIELD → VALIDATION_FAILED(type|top) → 三榜 SQL。
 * 匿名可达登记在 SecurityConfig.PERMIT_ALL_GET（与 OpenApiConfig 共用唯一事实源）。
 */
@RestController
public class SpotRankingController {

    private final SpotRankingService ranking;

    public SpotRankingController(SpotRankingService ranking) {
        this.ranking = ranking;
    }

    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "公开三榜：{type, top, items}，每项八键。",
                    content = @Content(schema = @Schema(implementation = Map.class))),
            @ApiResponse(responseCode = "400", description = "UNKNOWN_FIELD 或 VALIDATION_FAILED（fieldErrors 定位 type/top）。")
    })
    @GetMapping("/api/spots/ranking")
    public Map<String, Object> getRanking(@RequestParam(value = "type", required = false) String type,
                                          @RequestParam(value = "top", required = false) String top,
                                          HttpServletRequest req, HttpServletResponse res) {
        ranking.readGate(AuthContext.optional().map(c -> c.sub()).orElse(null), clientIp(req));
        for (String name : req.getParameterMap().keySet()) {
            if (!"type".equals(name) && !"top".equals(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        res.setHeader("Cache-Control", "public, max-age=0, s-maxage=60");
        return ranking.ranking(type, top);
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

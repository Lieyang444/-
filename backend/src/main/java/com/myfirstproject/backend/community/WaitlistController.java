package com.myfirstproject.backend.community;

import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * community spec R2：waitlist 收集端点，<b>本期唯一的匿名写面</b>——
 * 故它在 SecurityConfig.PERMIT_ALL（全方法）而非 PERMIT_ALL_GET，且自带 IP 桶（凭证不存在，IP 是唯一可用的键）。
 * 首次 201、重复 200（同 data 形状，前端只读 alreadyOnList，不靠状态码分支）；
 * 体一律 {@code @RequestBody String} 手动解析，才能把 MALFORMED_REQUEST 与 UNKNOWN_FIELD 分开定罪。
 */
@RestController
public class WaitlistController {

    private static final Set<String> ALLOWED_FIELDS = Set.of("email");

    private final WaitlistService waitlistService;
    private final SlidingWindowRateLimiter waitlistLimiter;
    private final ObjectMapper om = JsonMapper.builder().build();

    public WaitlistController(WaitlistService waitlistService,
            @Qualifier("waitlistLimiter") SlidingWindowRateLimiter waitlistLimiter) {
        this.waitlistService = waitlistService;
        this.waitlistLimiter = waitlistLimiter;
    }

    // 200 与 201 必须都显式申报：只要出现一条 @ApiResponse，springdoc 就不再自动导出返回类型的 200，
    // 单边申报会把它一起抹掉（实测：只报 201 时 responses 变成 [201,400,403,429]）。
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "已在榜上，幂等重放：alreadyOnList=true，不重复入库。",
                    content = @Content(schema = @Schema(implementation = WaitlistResponse.class))),
            @ApiResponse(responseCode = "201", description = "首次上榜成功：alreadyOnList=false。",
                    content = @Content(schema = @Schema(implementation = WaitlistResponse.class)))
    })
    @PostMapping("/api/v1/community/waitlist")
    public ResponseEntity<WaitlistResponse> join(@RequestBody String raw, HttpServletRequest request) {
        OptionalLong limited = waitlistLimiter.tryAcquire(clientIp(request));
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
        JsonNode body = parseBody(raw);
        boolean alreadyOnList = waitlistService.join(body);
        return ResponseEntity.status(alreadyOnList ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new WaitlistResponse(alreadyOnList));
    }

    /** 与 PostController#parseBody 同一契约：坏 JSON/非对象 → MALFORMED_REQUEST；白名单外字段 → UNKNOWN_FIELD。 */
    private JsonNode parseBody(String raw) {
        JsonNode node;
        try {
            node = om.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        for (String name : node.propertyNames()) {
            if (!ALLOWED_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return node;
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

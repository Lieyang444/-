package com.myfirstproject.backend.home;

import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * S1 聚合读路由（permitAll）。判定顺序按 spec 头：限流(429) → UNKNOWN_FIELD(400)。
 * 本端点契约为无参数——任何 query 参数即未知字段（S1.3）；IP 口径同 guides（XFF 首值，无则 socket）。
 */
@RestController
public class HomeController {

    private final HomeService home;

    public HomeController(HomeService home) {
        this.home = home;
    }

    @GetMapping("/api/v1/home/sections")
    public Map<String, Object> sections(HttpServletRequest req, HttpServletResponse res) {
        home.readGate(clientIp(req));
        Map<String, String[]> params = req.getParameterMap();
        if (!params.isEmpty()) {
            String name = params.keySet().iterator().next();
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                    "Field '" + name + "' is not accepted.",
                    List.of(new ApiException.FieldError(name, "This field is not accepted.")));
        }
        res.setHeader("Cache-Control", "public, max-age=0, s-maxage=60"); // S7.3 与 ISR 60s 双层对齐
        return home.sections();
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

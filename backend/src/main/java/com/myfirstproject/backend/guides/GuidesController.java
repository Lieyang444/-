package com.myfirstproject.backend.guides;

import java.util.Map;
import java.util.Optional;

import com.myfirstproject.backend.auth.AuthContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开读路由（permitAll，SecurityConfig 已放行 GET）。IP 口径与 BFF 透传约定一致：
 * 入站有 X-Forwarded-For 原样取首值，无则 socket 地址——不发明伪值（account 3.1 同款灰带）。
 */
@RestController
public class GuidesController {

    private final GuidesService guides;

    public GuidesController(GuidesService guides) {
        this.guides = guides;
    }

    /**
     * R11 起多三个查询参数。Controller 只做透传，白名单/越界/游标组合的裁决全在
     * {@link GuidesService#list} 单源（community R13 D1 同判：分诊写在两处就会只改一处）。
     */
    @GetMapping("/api/v1/attractions")
    public Map<String, Object> list(@RequestParam(value = "city", required = false) String city,
                                    @RequestParam(value = "tag", required = false) String tag,
                                    @RequestParam(value = "cursor", required = false) String cursor,
                                    @RequestParam(value = "sort", required = false) String sort,
                                    @RequestParam(value = "page", required = false) String page,
                                    @RequestParam(value = "size", required = false) String size,
                                    HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        guides.readGate(sub.orElse(null), clientIp(req));
        return guides.list(city, tag, cursor, sort, page, size, sub.orElse(null));
    }

    @GetMapping("/api/v1/attractions/{slug}")
    public Map<String, Object> detail(@PathVariable("slug") String slug, HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        guides.readGate(sub.orElse(null), clientIp(req));
        return guides.detail(slug, sub, clientIp(req));
    }

    /** 公开标签字典（3.2 筛选条结构推导：列表接受 tag 参数但前端无从得知取值）。 */
    @GetMapping("/api/v1/tags")
    public Map<String, Object> tags() {
        return Map.of("items", guides.tags());
    }

    @GetMapping("/api/v1/scene-cards/{slug}")
    public Map<String, Object> card(@PathVariable("slug") String slug, HttpServletRequest req) {
        Optional<String> sub = AuthContext.optional().map(c -> c.sub());
        guides.readGate(sub.orElse(null), clientIp(req));
        return guides.card(slug, sub, clientIp(req));
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("x-forwarded-for");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}

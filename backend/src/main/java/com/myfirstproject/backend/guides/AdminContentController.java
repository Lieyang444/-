package com.myfirstproject.backend.guides;

import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * admin CRUD 路由（guides R5，operator 门在 AdminGateInterceptor 已完成 401/403/429/413）。
 * 体解析沿用 TripProfileController 手动分诊：MALFORMED → UNKNOWN_FIELD（端点白名单）→ Service 业务校验。
 * status 不在任何 PATCH 白名单里——S5.4"任意→draft 不可达"即由此结构性保证。
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminContentController {

    static final Set<String> ATTRACT_FIELDS =
            Set.of("slug", "nameEn", "nameZh", "description", "cityCode", "addressEn", "lat", "lng",
                    "openHours", "transport", "ticketPriceNote", "coverUrl", "tags");
    static final Set<String> GUIDE_CREATE_FIELDS =
            Set.of("attractionId", "bodyMd", "requiresBooking", "passportChannelNote", "docsRequired",
                    "paymentNote", "checklist", "sourceLinks", "lastVerifiedAt");
    static final Set<String> GUIDE_PATCH_FIELDS =
            Set.of("bodyMd", "requiresBooking", "passportChannelNote", "docsRequired",
                    "paymentNote", "checklist", "sourceLinks", "lastVerifiedAt");
    static final Set<String> CARD_FIELDS =
            Set.of("slug", "title", "bodyMd", "scenarioTag", "sourceLinks", "lastVerifiedAt");
    static final Set<String> TAG_FIELDS = Set.of("name", "slug");
    static final Set<String> IMAGES_FIELDS = Set.of("items");
    static final Set<String> POSTS_FIELDS = Set.of("items");

    private final ObjectMapper om = JsonMapper.builder().build();
    private final AdminContentService service;

    public AdminContentController(AdminContentService service) {
        this.service = service;
    }

    // ===== attractions =====

    /** admin 列表（3.3 控制台推导，单页 ≤50 全状态，见 Service 注释）。 */
    @GetMapping("/attractions")
    public Map<String, Object> listAttractions() {
        return Map.of("items", service.listAttractions());
    }

    @PostMapping("/attractions")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> createAttraction(@RequestBody String raw) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createAttraction(parse(raw, ATTRACT_FIELDS)));
    }

    @GetMapping("/attractions/{id}")
    public Map<String, Object> getAttraction(@PathVariable("id") String id) {
        return service.attractionView(id);
    }

    @PatchMapping("/attractions/{id}")
    public Map<String, Object> patchAttraction(@PathVariable("id") String id, @RequestBody String raw) {
        return service.patchAttraction(id, parse(raw, ATTRACT_FIELDS));
    }

    @PostMapping("/attractions/{id}/publish")
    public Map<String, Object> publishAttraction(@PathVariable("id") String id) {
        return service.publishAttraction(id);
    }

    @PostMapping("/attractions/{id}/offline")
    public Map<String, Object> offlineAttraction(@PathVariable("id") String id) {
        return service.offlineAttraction(id);
    }

    // ===== R9 景点图集（add-attraction-images；顶层白名单仅 items，条内 url/alt 归 Service） =====

    @GetMapping("/attractions/{id}/images")
    public Map<String, Object> listImages(@PathVariable("id") String id) {
        return service.listImages(id);
    }

    @PutMapping("/attractions/{id}/images")
    public Map<String, Object> replaceImages(@PathVariable("id") String id, @RequestBody String raw) {
        return service.replaceImages(id, parse(raw, IMAGES_FIELDS));
    }

    // ===== R10 景点↔帖子关联（add-attraction-relations；顶层白名单仅 items，条内 postId 归 Service） =====

    @GetMapping("/attractions/{id}/posts")
    public Map<String, Object> listLinkedPosts(@PathVariable("id") String id) {
        return service.listLinkedPosts(id);
    }

    @PutMapping("/attractions/{id}/posts")
    public Map<String, Object> replaceLinkedPosts(@PathVariable("id") String id, @RequestBody String raw) {
        return service.replaceLinkedPosts(id, parse(raw, POSTS_FIELDS));
    }

    // ===== guides =====

    @PostMapping("/guides")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> createGuide(@RequestBody String raw) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createGuide(parse(raw, GUIDE_CREATE_FIELDS)));
    }

    @PatchMapping("/guides/{id}")
    public Map<String, Object> patchGuide(@PathVariable("id") String id, @RequestBody String raw) {
        return service.patchGuide(id, parse(raw, GUIDE_PATCH_FIELDS));
    }

    @PostMapping("/guides/{id}/publish")
    public Map<String, Object> publishGuide(@PathVariable("id") String id) {
        return service.publishGuide(id);
    }

    @PostMapping("/guides/{id}/offline")
    public Map<String, Object> offlineGuide(@PathVariable("id") String id) {
        return service.offlineGuide(id);
    }

    // ===== scene cards =====

    @GetMapping("/scene-cards")
    public Map<String, Object> listCards() {
        return Map.of("items", service.listCards());
    }

    @PostMapping("/scene-cards")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> createCard(@RequestBody String raw) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createCard(parse(raw, CARD_FIELDS)));
    }

    @GetMapping("/scene-cards/{id}")
    public Map<String, Object> getCard(@PathVariable("id") String id) {
        return service.cardView(id);
    }

    @PatchMapping("/scene-cards/{id}")
    public Map<String, Object> patchCard(@PathVariable("id") String id, @RequestBody String raw) {
        return service.patchCard(id, parse(raw, CARD_FIELDS));
    }

    @PostMapping("/scene-cards/{id}/publish")
    public Map<String, Object> publishCard(@PathVariable("id") String id) {
        return service.publishCard(id);
    }

    @PostMapping("/scene-cards/{id}/offline")
    public Map<String, Object> offlineCard(@PathVariable("id") String id) {
        return service.offlineCard(id);
    }

    // ===== taxonomy =====

    @GetMapping("/cities")
    public Map<String, Object> cities() {
        return Map.of("items", service.cities());
    }

    @GetMapping("/tags")
    public Map<String, Object> tags() {
        return Map.of("items", service.tags());
    }

    @PostMapping("/tags")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> createTag(@RequestBody String raw) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createTag(parse(raw, TAG_FIELDS)));
    }

    /** 与 TripProfileController 同款分诊（错误封套全局统一）。 */
    private JsonNode parse(String raw, Set<String> whitelist) {
        JsonNode body;
        try {
            body = om.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (body == null || !body.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        for (String name : body.propertyNames()) {
            if (!whitelist.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return body;
    }
}

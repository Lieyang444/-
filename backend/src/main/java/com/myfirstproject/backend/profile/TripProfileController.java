package com.myfirstproject.backend.profile;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET|PATCH /api/v1/users/me/trip-profile（R6）。必须 access 认证（不在 permitAll 名单，
 * 未认证由入口点统一 AUTH_REQUIRED）；归属只取 AuthContext.sub——路径里的 me 就是唯一主语，
 * body 里的 userId 是 UNKNOWN_FIELD（S6.7"跨用户由设计不可达"）。
 * 体解析同 AuthController 的手动分诊：MALFORMED / UNKNOWN_FIELD / 类型错各归其码。
 */
@RestController
@RequestMapping("/api/v1/users/me/trip-profile")
public class TripProfileController {

    private final ObjectMapper om = JsonMapper.builder().build();
    private final TripProfileService service;

    public TripProfileController(TripProfileService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> get() {
        return service.get(AuthContext.require().sub());
    }

    @PatchMapping
    public Map<String, Object> patch(@RequestBody String raw) {
        String userId = AuthContext.require().sub();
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
            if (!TripProfileService.PATCH_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return service.patch(userId, new TripProfileService.FieldUpdates(
                optionalText(body, "cityCode"),
                optionalDate(body, "entryDate"),
                optionalText(body, "docType"),
                optionalText(body, "paymentSetupStatus")));
    }

    /** 缺 key / 显式 null 都=不触碰该列（Merge Patch 语义，S6.3 原值保留即此）。 */
    private String optionalText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid(field, "This field must be a string.");
        }
        return value.asText();
    }

    /** 形状闸（S6.5"非 YYYY-MM-DD"）：能 parse 才进 Service 的窗口裁决。 */
    private LocalDate optionalDate(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid(field, "This field must be a string.");
        }
        try {
            return LocalDate.parse(value.asText());
        } catch (DateTimeParseException e) {
            throw invalid(field, "Date must be YYYY-MM-DD.");
        }
    }

    private ApiException invalid(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                List.of(new ApiException.FieldError(field, message)));
    }
}

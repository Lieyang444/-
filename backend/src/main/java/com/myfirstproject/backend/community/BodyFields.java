package com.myfirstproject.backend.community;

import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * community 写面的 JSON 体白名单裁决（与 PostController#parseBody 同一契约）。
 * 手工解析而非 DTO 绑定，是因为 Spring 的绑定会把"坏 JSON"和"白名单外字段"压成同一类 400，
 * 而 spec 明确要求两者分别是 MALFORMED_REQUEST 与 UNKNOWN_FIELD。
 * 评论与投票两个控制器共用一份，避免两处白名单实现各自漂移。
 */
final class BodyFields {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private BodyFields() {
    }

    static JsonNode parse(String raw, Set<String> allowed) {
        JsonNode node;
        try {
            node = OM.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        for (String name : node.propertyNames()) {
            if (!allowed.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return node;
    }
}

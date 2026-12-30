package com.myfirstproject.backend.common;

import java.util.List;
import java.util.Set;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactoryBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.http.HttpStatus;

/**
 * 写面 JSON 体的白名单裁决（全仓单源）：手工解析而非 DTO 绑定，是因为 Spring 的绑定会把
 * "坏 JSON"和"白名单外字段"压成同一类 400，而契约要求两者分别是 MALFORMED_REQUEST 与
 * UNKNOWN_FIELD。语义由 community 的包内版本原样提升（add-todo-list design D8：第三面
 * 出现即提单源，防两份白名单实现各自漂移；提升前后行为与测试一字未动）。
 */
public final class BodyFields {

    /** L-7：与 64KB body 闸自洽的显式解析约束（32 层嵌套够用，掐死深嵌套栈攻击）。 */
    private static final ObjectMapper OM = JsonMapper.builder(new JsonFactoryBuilder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(32)
                    .maxStringLength(1_000_000)
                    .maxNameLength(1_000)
                    .build())
            .build()).build();

    private BodyFields() {
    }

    public static JsonNode parse(String raw, Set<String> allowed) {
        JsonNode node = parseObject(raw);
        for (String name : node.propertyNames()) {
            if (!allowed.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return node;
    }

    /**
     * 只裁 MALFORMED_REQUEST、不做白名单的入口（add-todo-list D10）：todo 的 PATCH 把
     * UNKNOWN/IMMUTABLE 裁决排在 404 <b>之后</b>（spec 顺序链），白名单不能绑在解析上；
     * MALFORMED 的两句判词仍单源，两面不可能各漂一份。
     */
    public static JsonNode parseObject(String raw) {
        JsonNode node;
        try {
            node = OM.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        return node;
    }
}

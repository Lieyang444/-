package com.myfirstproject.backend.qa;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;

/**
 * assist 的成功封套：{@code {code, message, data}}，data 的形状随 kind 而变
 * （{@code {kind,titles}} / {@code {kind,tags}} / {@code {kind,content}}，S9.2）。
 *
 * <p>data 用 Map 而不是三个 DTO：本端点的响应键集本来就只有"这一 kind 的两个键"，
 * 精确性由 {@code ResponseShapeWhitelistTest} 按实际响应钉（多一键即红），
 * 而不是靠类型系统的可组合性——类型系统在这里只会多给出 null 键。
 */
@JsonPropertyOrder({"code", "message", "data"})
public class AssistResponse extends BaseResponse {

    private final Map<String, Object> data;

    public AssistResponse(Map<String, Object> data) {
        super("OK", "success");
        this.data = data;
    }

    public Map<String, Object> getData() {
        return data;
    }
}

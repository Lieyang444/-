package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * spec R2「Response 继承 BaseResponse」：成功封套 {code, message, data}。
 * code 固定 "OK"（与错误封套同一值域风格，前端只依赖 code 不依赖 message，架构 A1）；
 * data 只放 DTO——Entity 永不上线（ResponseShapeWhitelistTest 逐端点钉键集）。
 * 键序显式钉死（默认序会把子类 data 排最前），字节级形状可复现。
 */
@JsonPropertyOrder({"code", "message", "data"})
public class BaseResponse {

    private final String code;
    private final String message;

    protected BaseResponse(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}

package com.myfirstproject.backend.common;

import java.util.Map;

import org.springframework.http.HttpStatus;

/**
 * 业务异常：状态码 + 契约错误码（前端只依赖 code，不依赖 message 文本，见 A1）。
 * 由 GlobalExceptionHandler 统一序列化为 {code, message, fieldErrors?}。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, String> fieldErrors;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiException(HttpStatus status, String code, String message, Map<String, String> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }
}

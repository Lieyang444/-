package com.myfirstproject.backend.common;

import java.util.List;

import org.springframework.http.HttpStatus;

/**
 * 业务异常：状态码 + 契约错误码（前端只依赖 code，不依赖 message 文本，见 A1）。
 * 由 GlobalExceptionHandler 统一序列化为 {code, message, fieldErrors?}，
 * fieldErrors 形状对齐 architecture §3.3：[{field, message, code?}]（code 供机器分支，如 CITY_UNKNOWN）。
 */
public class ApiException extends RuntimeException {

    /** 字段级错误；code 可空（如 CITY_UNKNOWN 这类需要前端精确分支的场景才带）。 */
    public record FieldError(String field, String message, String code) {
        public FieldError(String field, String message) {
            this(field, message, null);
        }
    }

    private final HttpStatus status;
    private final String code;
    private final List<FieldError> fieldErrors;
    private java.util.Map<String, Object> data;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiException(HttpStatus status, String code, String message, List<FieldError> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors;
    }

    /**
     * 附加数据槽（add-todo-list D9 加法扩展，既有抛出点零改动）：409 VERSION_CONFLICT
     * 要随错误体带 {@code data.current} 服务端快照。GlobalExceptionHandler 非空才透出，
     * 其余错误封套形状一字不变。
     */
    public ApiException withData(java.util.Map<String, Object> data) {
        this.data = data;
        return this;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldError> fieldErrors() {
        return fieldErrors;
    }

    public java.util.Map<String, Object> data() {
        return data;
    }
}

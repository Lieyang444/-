package com.myfirstproject.backend.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 统一错误封套：{code, message, fieldErrors?, traceId?（仅 5xx）}（architecture.md §3.3）。
 * 5xx 的 message 是固定英文脱敏文案；前端 UI 文案按 code 取本地词典（A1）。
 * 429 走专属分支补 Retry-After 头（§3.2"429 必带"）；空体/不可读体归 MALFORMED_REQUEST，
 * 保证一切错误都是同一封套形状。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApiException(ApiException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", ex.code());
        body.put("message", ex.getMessage());
        if (ex.fieldErrors() != null && !ex.fieldErrors().isEmpty()) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (ApiException.FieldError fe : ex.fieldErrors()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("field", fe.field());
                entry.put("message", fe.message());
                if (fe.code() != null) {
                    entry.put("code", fe.code());
                }
                fields.add(entry);
            }
            body.put("fieldErrors", fields);
        }
        if (ex.data() != null) {
            body.put("data", ex.data());   // 附加数据槽（todo 409 的 current 快照；其余错误恒 null 不出键）
        }
        return ResponseEntity.status(ex.status()).body(body);
    }

    @ExceptionHandler(RateLimitedException.class)
    public ResponseEntity<Map<String, Object>> handleRateLimited(RateLimitedException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .body(envelope(ex.code(), ex.getMessage()));
    }

    /** 体缺失/不可读（@RequestBody String 也逃不过空体）→ 400 MALFORMED_REQUEST，同封套。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(envelope("MALFORMED_REQUEST", "Request body is missing or not readable."));
    }

    /** 方法不支持（如本期禁的 PUT，S6.2）——不吞成 500，同封套 405。 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethod(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(envelope("METHOD_NOT_ALLOWED", "This method is not supported for the resource."));
    }

    /** multipart 超容器上限（qa S5.1 双保险：10MB 业务判在 service，容器 11MB 兜误配）。 */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(envelope("IMAGE_TOO_LARGE", "Image exceeds the 10 MB limit."));
    }

    /** 未知路径兜底 404（否则被 catch-all 吞成 500 INTERNAL，谎报服务端故障）。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(envelope("NOT_FOUND", "Resource not found."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        // R8/S8.4：不把原始 Throwable 交给日志（异常栈可能带 JDBC SQL/参数中的禁用字段），
        // 仅记录类型 + 脱敏消息 + traceId，既能定位又保证 password_hash/salt/verification_code 零外泄。
        log.error("unhandled exception traceId={} type={} message={}", traceId,
                ex.getClass().getName(), LogRedactor.redact(String.valueOf(ex.getMessage())));
        Map<String, Object> body = envelope("INTERNAL", "Something went wrong on our side. Please try again later.");
        body.put("traceId", traceId);
        return ResponseEntity.status(500).body(body);
    }

    private static Map<String, Object> envelope(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("message", message);
        return body;
    }
}

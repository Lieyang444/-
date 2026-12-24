package com.myfirstproject.backend.common;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 统一错误封套：{code, message, fieldErrors?, traceId?（仅 5xx）}（architecture.md §3.3）。
 * 5xx 的 message 是固定英文脱敏文案；前端 UI 文案按 code 取本地词典（A1）。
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
            body.put("fieldErrors", ex.fieldErrors());
        }
        return ResponseEntity.status(ex.status()).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        log.error("unhandled exception traceId={}", traceId, ex);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "INTERNAL");
        body.put("message", "Something went wrong on our side. Please try again later.");
        body.put("traceId", traceId);
        return ResponseEntity.status(500).body(body);
    }
}

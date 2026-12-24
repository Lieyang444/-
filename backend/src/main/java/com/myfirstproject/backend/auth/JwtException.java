package com.myfirstproject.backend.auth;

/**
 * JWT 校验失败（内部语义，不直接作为契约错误码）：
 * 调用方按场景映射 —— /auth/me → AUTH_REQUIRED；/auth/refresh → TOKEN_INVALID。
 * 任何情况都不把 reason 写进响应（避免探测面，spec R7）。
 */
public class JwtException extends RuntimeException {

    public enum Reason { MALFORMED, ALG_UNSUPPORTED, BAD_SIGNATURE, EXPIRED, WRONG_TYPE, WRONG_ISSUER }

    private final Reason reason;

    public JwtException(Reason reason) {
        super("jwt invalid: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

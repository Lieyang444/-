package com.myfirstproject.backend.auth;

/**
 * 请求级 access claims 上下文：JwtAuthFilter 验通后写入，控制器读取（归属一律取 sub，S6.7"userId 由设计不可达"）；
 * filter 的 finally 必清——线程池复用下不清就是跨请求身份泄漏。
 */
public final class AuthContext {

    private static final ThreadLocal<JwtService.Claims> CLAIMS = new ThreadLocal<>();

    private AuthContext() {
    }

    static void set(JwtService.Claims claims) {
        CLAIMS.set(claims);
    }

    /** 公开端点的"可选身份"入口（如 guides PV：登录=userId、匿名=IP 分流，guides S4.1）。 */
    public static java.util.Optional<JwtService.Claims> optional() {
        return java.util.Optional.ofNullable(CLAIMS.get());
    }

    /** 仅已认证路径（Security 已保证非空）；未认证调用点属编程错误。 */
    public static JwtService.Claims require() {
        JwtService.Claims claims = CLAIMS.get();
        if (claims == null) {
            throw new IllegalStateException("AuthContext used on unauthenticated path");
        }
        return claims;
    }

    static void clear() {
        CLAIMS.remove();
    }
}

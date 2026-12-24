package com.myfirstproject.backend.config;

import java.util.Arrays;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * admin 门（guides S5.1/R6/R8），挂在 /api/v1/admin/**：
 * 1) operator：JWT sub ∈ app.admin.user-ids（每请求现读 Environment——白名单轮换不重启）；
 *    未认证早在安全链入口点就 401 AUTH_REQUIRED，走到这里仍无身份只可能是装配异常，防御性 401；
 * 2) 429：admin 写 30 次/min/operator（R8，先于体处理——全局判定顺序 429 最前）；
 * 3) 413：写体 >64KB 直接拒（PAYLOAD_TOO_LARGE，先于 JSON 解析/UNKNOWN_FIELD）。
 * 抛出的 ApiException/RateLimitedException 由 DispatcherServlet 交给 GlobalExceptionHandler 统一封套。
 */
public class AdminGateInterceptor implements HandlerInterceptor {

    private static final long MAX_BODY_BYTES = 64 * 1024;

    private final Environment env;
    private final SlidingWindowRateLimiter adminWriteLimiter;

    public AdminGateInterceptor(Environment env, SlidingWindowRateLimiter adminWriteLimiter) {
        this.env = env;
        this.adminWriteLimiter = adminWriteLimiter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String sub = AuthContext.optional().map(c -> c.sub()).orElse(null);
        if (sub == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required.");
        }
        String csv = env.getProperty("app.admin.user-ids", "");
        boolean operator = Arrays.stream(csv.split(","))
                .map(String::trim)
                .anyMatch(id -> !id.isEmpty() && id.equals(sub));
        if (!operator) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator role is required.");
        }
        String method = request.getMethod();
        boolean write = !("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method));
        if (write) {
            OptionalLong retry = adminWriteLimiter.tryAcquire("u:" + sub);
            if (retry.isPresent()) {
                throw new RateLimitedException(retry.getAsLong());
            }
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                        "Request body exceeds the 64KB limit.");
            }
        }
        return true;
    }
}

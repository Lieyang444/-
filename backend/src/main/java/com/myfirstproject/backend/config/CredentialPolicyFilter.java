package com.myfirstproject.backend.config;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 凭据策略过滤器（revise-stack-nextjs tasks 3.6，architecture.md §4.2 CSRF 结论）：
 *
 * 1. 拒收 Cookie 凭据——后端只接受 Header 凭据（Authorization: Bearer）。/api/v1/** 上一旦出现
 *    任何 Cookie 头即 401 AUTH_REQUIRED，不做内容判别（fail-closed）：浏览器"自动携带 Cookie"
 *    的能力对后端彻底失效 → 经典 CSRF 面归零，无需 CSRF token。
 *    唯一的合法客户端 BFF 从不转发浏览器 Cookie（frontend/src/server/bff.ts call() 重建头集合）。
 *
 * 2. x-bff-client 写门开关（app.require-bff-client，dev 默认关）：开启后 /api/v1/** 的非安全方法
 *    （POST/PUT/PATCH/DELETE）必须带 `x-bff-client: 1`，否则 403 BFF_CLIENT_REQUIRED。
 *    BFF 对每个上游请求打此头；跨站脚本经任何路径都构造不出"经 BFF 且带该头"的写请求。
 *
 * 注册于 Spring Security 链之前（见 SecurityConfig#credentialPolicyFilterRegistration），
 * 保证连 permitAll 端点（如 /api/v1/health）上的 Cookie 凭据同样被拒。
 */
public class CredentialPolicyFilter extends OncePerRequestFilter {

    private static final String API_PREFIX = "/api/v1";

    private final boolean requireBffClient;

    public CredentialPolicyFilter(boolean requireBffClient) {
        this.requireBffClient = requireBffClient;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith(API_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String cookie = request.getHeader("Cookie");
        if (cookie != null && !cookie.isBlank()) {
            reject(response, 401, "AUTH_REQUIRED", "Authentication is required.");
            return;
        }
        if (requireBffClient && isWriteMethod(request.getMethod())
                && !"1".equals(request.getHeader("x-bff-client"))) {
            reject(response, 403, "BFF_CLIENT_REQUIRED", "This request needs the app client header.");
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean isWriteMethod(String method) {
        return switch (method.toUpperCase()) {
            case "POST", "PUT", "PATCH", "DELETE" -> true;
            default -> false;
        };
    }

    /** 错误封套与 SecurityConfig 认证入口点保持同一形状（architecture.md §3.4）。 */
    private static void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}

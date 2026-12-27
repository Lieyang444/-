package com.myfirstproject.backend.auth;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;

import com.myfirstproject.backend.auth.JwtService.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 安全链内的 access 认证 + R7 已认证限流（account spec R5/R7）：
 * - 只认 typ=access——refresh token 打 /me 之类一律视同无凭据（S5.2 不细分原因，统一走入口点 AUTH_REQUIRED，
 *   避免探测面）；refresh/logout 端点自带 Bearer 分诊，不依赖本 filter；
 * - 验通即占 R7 桶：安全方法读桶、其余写桶（429+Retry-After，同全局封套），与 S1.6/S2.4 叠加取先命中者；
 * - 桶后再过 R9 状态闸门与 R13 凭据代次闸门（改密即刻作废既有 access），两者共用同一条 users 现读；
 * - Cookie 形态凭据早在 CredentialPolicyFilter(order -150) 就被拒，这里天然只见 Header。
 * 实例由 SecurityConfig 构造并 addFilterBefore 挂链——故不加 @Component（避免 Boot 双注册）。
 */
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwt;
    private final SlidingWindowRateLimiter authWriteLimiter;
    private final SlidingWindowRateLimiter authReadLimiter;
    private final AuthStatusGate statusGate;

    public JwtAuthFilter(JwtService jwt, SlidingWindowRateLimiter authWriteLimiter,
                         SlidingWindowRateLimiter authReadLimiter, AuthStatusGate statusGate) {
        this.jwt = jwt;
        this.authWriteLimiter = authWriteLimiter;
        this.authReadLimiter = authReadLimiter;
        this.statusGate = statusGate;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ")) {
                try {
                    Claims claims = jwt.verify(header.substring(7).trim(), JwtService.TYPE_ACCESS);
                    AuthContext.set(claims);
                    UsernamePasswordAuthenticationToken auth =
                            new UsernamePasswordAuthenticationToken(claims.sub(), null, List.of());
                    SecurityContextHolder.getContext().setAuthentication(auth);
                    SlidingWindowRateLimiter bucket = isSafeMethod(request.getMethod())
                            ? authReadLimiter : authWriteLimiter;
                    OptionalLong limited = bucket.tryAcquire(claims.sub());
                    if (limited.isPresent()) {
                        rejectRateLimited(response, limited.getAsLong());
                        return;
                    }
                    // R9 S9.6：429 桶之后按最新 status 裁决所有 access 保护端点。
                    // logout 恒 204（S4.2 幂等）故豁免；login/refresh 自带各自的凭据与状态裁决。
                    if (!"/api/v1/auth/logout".equals(request.getRequestURI())) {
                        AuthStatusGate.Gate gate = statusGate.gateOf(claims.sub());
                        AuthStatusGate.Rejection rejected = AuthStatusGate.rejectionFor(
                                gate.status(),
                                "AUTH_REQUIRED", AuthStatusGate.AUTH_REQUIRED_MSG);
                        // R12 唯一例外：email_unverified 在 send 上放行。未验证账户手上的 access 是注册时签的，
                        // 若闸门对所有端点一视同仁地 403，"再要一封验证邮件"也没法做——验证就没有出口了。
                        // 豁免只这一态、只这一路径：send 仍要求有效 access（非匿名端点，不新增账号存在性探测面），
                        // locked/deleted 照旧全拦（裁决回写 delta S12.5）。
                        boolean resendAllowed = rejected != null
                                && "EMAIL_UNVERIFIED".equals(rejected.code())
                                && "/api/v1/auth/email-verification/send".equals(request.getRequestURI());
                        if (rejected != null && !resendAllowed) {
                            rejectStatus(response, rejected);
                            return;
                        }
                        // R13 代次闸门：改密后旧 access 即刻作废。判据取闭区间 <=（非 <）——
                        // iat 只有秒精度，改密与旧票签发落在同一秒时，开区间会让旧票一直活到 exp
                        //（整整一个 access TTL），而闭区间最多多作废一次同秒重登签的新票（一次重登）。
                        // 两侧失败后果不对称，故取保守侧（design D3）。passwordChangedAt 为 NULL 表示
                        // 从未改密，只有一个凭据代次，闸门不加严。
                        // 顺序：429 → 状态 423/403/401 → 代次 401，locked 不会被降格成 TOKEN_INVALID（S13.5）；
                        // logout 恒 204 由外层 if 继承豁免，send 的 EMAIL_UNVERIFIED 例外不外溢到这里（design D5）。
                        Instant epoch = gate.passwordChangedAt();
                        if (epoch != null && claims.iat() <= epoch.getEpochSecond()) {
                            rejectTokenInvalid(response);
                            return;
                        }
                    }
                } catch (JwtException ignored) {
                    // 无效/过期/typ 不符的 access：视同匿名——permitAll 端点自己裁决，受保护路径由入口点统一 401
                }
            }
            chain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private boolean isSafeMethod(String method) {
        return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
    }

    private void rejectRateLimited(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests. Please slow down.\"}");
    }

    /** 过滤器内不经 DispatcherServlet，直接写与 GlobalExceptionHandler 同形的错误封套。 */
    private void rejectStatus(HttpServletResponse response, AuthStatusGate.Rejection r) throws IOException {
        response.setStatus(r.status().value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + r.code() + "\",\"message\":\"" + r.message() + "\"}");
    }

    /** R13 代次闸门拒绝：复用既有 TOKEN_INVALID 码与字节，不新增顶层错误码（design D6）。 */
    private void rejectTokenInvalid(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"TOKEN_INVALID\",\"message\":\""
                + AuthStatusGate.TOKEN_INVALID_MSG + "\"}");
    }
}

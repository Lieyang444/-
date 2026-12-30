package com.myfirstproject.backend.config;

import java.util.List;

import com.myfirstproject.backend.auth.AuthStatusGate;
import com.myfirstproject.backend.auth.JwtAuthFilter;
import com.myfirstproject.backend.auth.JwtService;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.util.AntPathMatcher;

/**
 * 安全配置（architecture.md §4 v2）：无状态、csrf 关闭（后端只接受 Header 凭据）、
 * dev 环境仅放行健康检查，其余全部要求认证，未认证统一返回 401 JSON 错误封套。
 *
 * CORS 默认关闭（§4.1 全零 CORS）：仅当显式配置 app.cors-allowed-origin（本地直连 :8090 自测）
 * 时才注册白名单；默认只放行 Header 凭据（无 credentials 模式——Cookie 本来就被拒）。
 *
 * Cookie 拒收 + 写门开关见 CredentialPolicyFilter（注册在安全链之前）。
 * JwtAuthFilter（account 16D）挂在链内：只认 access typ、验通即占 R7 读写桶；
 * refresh/logout 端点自带 Bearer 分诊（错误语义是 TOKEN_INVALID/no-op，不是入口点的 AUTH_REQUIRED），故 permitAll。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /**
     * 匿名可达（全方法）——<b>这条清单是"哪些端点不需要 Bearer"的唯一事实源</b>：
     * OpenApiConfig 据此决定文档里哪些 operation 挂 bearer 安全要求，改这里就同时改文档，
     * 不存在第二份清单会漂移。
     */
    static final String[] PERMIT_ALL = {
            "/api/v1/health", "/error",
            // 凭据端点匿名可达（认证语义在业务层：401 只以 INVALID_CREDENTIALS/TOKEN_INVALID 封套出现）；
            // /auth/me 与 /users/** 不在名单内 = 必须 access 认证（入口点统一 AUTH_REQUIRED）
            "/api/v1/auth/register", "/api/v1/auth/login",
            "/api/v1/auth/refresh", "/api/v1/auth/logout",
            // R12：待验证账户按 R9 拿不到任何会话（login/refresh/me 一律 403），所以 verify 必须匿名可达，
            // 否则"完成验证"这件事没有入口。send 不在此列（它需要 access，且闸门之后才谈幂等）。
            "/api/v1/auth/email-verification/verify",
            // community R2：waitlist 是本期唯一的匿名<b>写</b>面（谁都可以留邮箱，不需要身份），
            // 必须在 PERMIT_ALL 而非 PERMIT_ALL_GET；成本护栏在端点内的 IP 桶，不在这一层。
            "/api/v1/community/waitlist",
            // 文档面（specs/api-contract R1）：描述的是接口形状而非数据，故匿名可达；
            // 开关关闭后这些路径没有 handler → 404 而非 401/403（R4 的"不透露存在"）。
            // /v3/api-docs 与 .yaml 不会被 "/v3/api-docs/**" 匹配（Ant 语义），必须逐个列。
            "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/**",
            "/swagger-ui.html", "/swagger-ui/**"
    };

    /** 公开读（guides spec §1 / home spec S1.1/S5.1）：游客匿名直连，仅 GET；写侧 /api/v1/admin/** 仍走认证+operator 门。 */
    static final String[] PERMIT_ALL_GET = {
            "/api/v1/attractions", "/api/v1/attractions/*",
            "/api/v1/scene-cards", "/api/v1/scene-cards/*",
            "/api/v1/tags",
            "/api/v1/home/sections", "/api/v1/posts", "/api/v1/posts/*",
            // community R12：列表面是<b>零尾段</b>路径，"/api/v1/posts/*" 匹配不到它（同 Ant 语义坑，
            // 见下面 R7 那段），漏登记就是游客 401——R12 的公开读全靠这一条显式列。
            // spec 后端 CRUD（post 模块）：articles 公开读（GET-only）；写侧 POST/PUT/DELETE
            // 不在任何清单，由 anyRequest().authenticated() + AUTH_REQUIRED 入口点兜底。
            "/api/v1/articles", "/api/v1/articles/*",
            // community R7：游客要能看评论和回复，所以两条读面匿名；「写侧」（POST 评论、
            // DELETE 评论）刻意不在此列——注意 "/api/v1/posts/*" 按 Ant 语义匹配不到
            // "/api/v1/posts/*/comments"，必须逐条列，否则写侧会被误放行或读侧被误挡。
            "/api/v1/posts/*/comments", "/api/v1/comments/*/replies",
            // articles R8（add-article-engagement）：游客要能看文章评论与回复。Ant 语义下
            // "/api/v1/articles/*" 匹配不到 "/api/v1/articles/*/comments"（多尾段必须逐条列，
            // 上面两段注释就是同一坑的两次记账），漏一条就是游客 401；写侧（POST 评论、
            // DELETE 评论）刻意不在此列，由 AUTH_REQUIRED 入口点兜底。
            "/api/v1/articles/*/comments", "/api/v1/article-comments/*/replies",
            // connect-spots-to-backend R8：景点参与面三条公开读；Ant 语义下 "/api/v1/attractions/*"
            // 匹配不到多尾段（同上面 articles 那段坑），漏一条就是游客 401；写侧刻意不在此列。
            "/api/v1/attractions/*/engagement", "/api/v1/attractions/*/comments",
            "/api/v1/attractions/*/comments/*/replies",
            // add-spot-ranking-page-and-api R10：公开景点排行榜三 Tab 读面（匿名直连，仅 GET）
            "/api/spots/ranking",
            // add-semantic-search R6：公开搜索读面（匿名直连，仅 GET）。刻意不写 "/api/v1/search*"
            // 或 "/api/v1/search/*"：前者会把同路径的 POST 一起放行（S6.1 要的就是 POST 401），
            // 后者按 Ant 语义今天无匹配项，只会给未来的写面留一道敞开的门。
            "/api/v1/search"
    };

    /** 该请求（路径+方法）按上面两条清单是否无需凭据——OpenApiConfig 与过滤链共用。 */
    static boolean isAnonymous(String path, String httpMethod) {
        AntPathMatcher matcher = new AntPathMatcher();
        for (String pattern : PERMIT_ALL) {
            if (matcher.match(pattern, path)) {
                return true;
            }
        }
        if ("GET".equalsIgnoreCase(httpMethod)) {
            for (String pattern : PERMIT_ALL_GET) {
                if (matcher.match(pattern, path)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Value("${app.cors-allowed-origin:}")
    private String corsAllowedOrigin;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwtService,
            @Qualifier("authWriteLimiter") SlidingWindowRateLimiter authWriteLimiter,
            @Qualifier("authReadLimiter") SlidingWindowRateLimiter authReadLimiter,
            AuthStatusGate authStatusGate) throws Exception {
        String origin = corsAllowedOrigin == null ? "" : corsAllowedOrigin.trim();
        http
            .csrf(csrf -> csrf.disable())
            // 未配置 origin 时不提供 CorsConfigurationSource → CORS 整段关闭（§4.1"默认关闭"）
            .cors(cors -> {
                if (!origin.isEmpty()) {
                    cors.configurationSource(corsConfigurationSource(origin));
                }
            })
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(new JwtAuthFilter(jwtService, authWriteLimiter, authReadLimiter, authStatusGate),
                    UsernamePasswordAuthenticationFilter.class)
            // 64KB JSON 全局闸挂在 JwtAuthFilter 之后：401/429 仍先于 413（todo/spots 已归档判定序不动），
            // 但仍在控制器、JSON 解析与 Argon2 之前——匿名超限注册/登录体零落库（R4 S4.1）。
            .addFilterAfter(new MaxBodyFilter(), JwtAuthFilter.class)
            .authorizeHttpRequests(auth -> auth
                // SSE/StreamingResponseBody 收尾的 ASYNC 再分发放行：JwtAuthFilter(OncePerRequestFilter)
                // 按 Servlet 规范不参与 ASYNC dispatch，SecurityContext 必为空，若走 anyRequest 会对
                // 已提交的响应抛 AccessDenied 掐断流。首次 REQUEST 已完整认证，ASYNC 仅是容器回收调用。
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(PERMIT_ALL).permitAll()
                // 公开读（guides spec §1：游客匿名直连，RSC/ISR；写侧 /api/v1/admin/** 仍走认证+operator 门）
                .requestMatchers(HttpMethod.GET, PERMIT_ALL_GET).permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(ex -> ex.authenticationEntryPoint((request, response, authException) -> {
                response.setStatus(401);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":\"AUTH_REQUIRED\",\"message\":\"Authentication is required.\"}");
            }));
        return http.build();
    }

    /**
     * 凭据策略过滤器注册在 Spring Security 链（order = -100）之前，
     * 让 Cookie 拒收先于一切认证/授权判定发生。
     */
    @Bean
    FilterRegistrationBean<CredentialPolicyFilter> credentialPolicyFilterRegistration(
            @Value("${app.require-bff-client:false}") boolean requireBffClient) {
        FilterRegistrationBean<CredentialPolicyFilter> registration =
                new FilterRegistrationBean<>(new CredentialPolicyFilter(requireBffClient));
        registration.setOrder(-150);
        return registration;
    }

    /** 仅本地直连联调时生效（origin 非空才会被挂到链上）；Cookie 已被拒，故无 allowCredentials。 */
    CorsConfigurationSource corsConfigurationSource(String origin) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(origin));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "x-bff-client"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}

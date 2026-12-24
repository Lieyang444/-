package com.myfirstproject.backend.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 安全配置（architecture.md §4 v2）：无状态、csrf 关闭（后端只接受 Header 凭据）、
 * dev 环境仅放行健康检查，其余全部要求认证，未认证统一返回 401 JSON 错误封套。
 *
 * CORS 默认关闭（§4.1 全零 CORS）：仅当显式配置 app.cors-allowed-origin（本地直连 :8090 自测）
 * 时才注册白名单；默认只放行 Header 凭据（无 credentials 模式——Cookie 本来就被拒）。
 *
 * Cookie 拒收 + 写门开关见 CredentialPolicyFilter（注册在安全链之前）。
 * JWT 认证过滤器由 add-account-profile 在此链上补充。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${app.cors-allowed-origin:}")
    private String corsAllowedOrigin;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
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
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers("/api/v1/health", "/error").permitAll()
                // 凭据端点匿名可达（认证语义在业务层：401 只以 INVALID_CREDENTIALS 封套出现）；
                // refresh/logout/me 随 16D 逐条放行，authReadLimiter/authWriteLimiter 也在 16D 接管
                .requestMatchers("/api/v1/auth/register", "/api/v1/auth/login").permitAll()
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

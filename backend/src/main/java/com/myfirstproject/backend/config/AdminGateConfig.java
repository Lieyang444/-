package com.myfirstproject.backend.config;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** guides S5.1：operator 门只覆盖 /api/v1/admin/**（写侧专用面；公开读零门）。 */
@Configuration
public class AdminGateConfig implements WebMvcConfigurer {

    private final Environment env;
    private final SlidingWindowRateLimiter adminWriteLimiter;

    public AdminGateConfig(Environment env,
                           @Qualifier("adminWriteLimiter") SlidingWindowRateLimiter adminWriteLimiter) {
        this.env = env;
        this.adminWriteLimiter = adminWriteLimiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AdminGateInterceptor(env, adminWriteLimiter))
                .addPathPatterns("/api/v1/admin/**");
    }
}

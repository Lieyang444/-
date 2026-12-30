package com.myfirstproject.backend.config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 生产形态启动守卫（harden-backend-for-public-launch R1，体检 H-1）。
 *
 * <p>判据是<b>默认强制 + 显式豁免</b>：只有 {@code app.insecure-allowed=true} 才整体跳过。
 * 刻意<b>不看激活了哪个 profile</b>——"忘设 {@code SPRING_PROFILES_ACTIVE=prod}"是最典型的误部署，
 * 按 profile 判据恰好会在这种时候闭眼。豁免口子给本地开发与测试基座
 * （{@code application-test.yml} 固定注入；本地 opt-out 见 harness/env.md）。
 *
 * <p>用 {@code @PostConstruct} 而不是 ReadyEvent：要在任何请求可服务之前就拒启动。
 * 违例一次列全（不是遇到第一项就抛）——排障时不该让人逐项重启。
 *
 * <p>{@code JwtService} 自己的长度校验保持原样（全环境）；本守卫是它的超集，
 * 而"仓库已知默认串"这张表只在这里出现一份。
 */
@Component
public class ProdConfigGuard {

    /** application.yml 里的三个明文默认串。命中即违例——长度够也没用。 */
    private static final Set<String> KNOWN_DEFAULT_SECRETS = Set.of(
        "dev-only-insecure-secret-do-not-use-in-prod",
        "dev-only-insecure-cursor-secret",
        "dev-only-insecure-pv-salt");

    private static final int MIN_SECRET_BYTES = 32;
    /** application.yml 的 DB 口令默认值；生产仍是它 = 没换过。 */
    private static final String DEFAULT_DB_PASSWORD = "123456";

    private final Environment env;

    public ProdConfigGuard(Environment env) {
        this.env = env;
    }

    @PostConstruct
    void verify() {
        if (env.getProperty("app.insecure-allowed", boolean.class, false)) {
            return;
        }
        List<String> violations = new ArrayList<>();

        // ① 三个签名/盐：长度 ≥32 UTF-8 字节且非仓库默认串
        requireSecret(violations, "app.jwt-secret");
        requireSecret(violations, "app.cursor-secret");
        requireSecret(violations, "app.pv-salt");

        // ② DB 口令：非空且非仓库默认
        String dbPassword = env.getProperty("spring.datasource.password", "");
        if (dbPassword.isBlank()) {
            violations.add("spring.datasource.password 为空（生产库口令必须经 DB_PASSWORD 注入）");
        } else if (DEFAULT_DB_PASSWORD.equals(dbPassword)) {
            violations.add("spring.datasource.password 仍是仓库默认串（必须经 DB_PASSWORD 注入）");
        }

        // ③ Redis 无认证 = 排行榜缓存可被任意写
        if (env.getProperty("spring.data.redis.password", "").isBlank()) {
            violations.add("spring.data.redis.password 为空（Redis 无认证，缓存可被任意写）");
        }

        // ④ 无 SMTP ⇒ MailConfig 选 LogMailSender：邮箱验证活票进日志，等于谁都能验
        if (env.getProperty("spring.mail.host", "").isBlank()) {
            violations.add("spring.mail.host 为空（发信会落到 LogMailSender，验证链接进日志）");
        }

        // ⑤ 文档面：生产开着的 Swagger 是免费的攻击面地图
        if (env.getProperty("springdoc.api-docs.enabled", boolean.class, true)) {
            violations.add("springdoc.api-docs.enabled 必须为 false");
        }
        if (env.getProperty("springdoc.swagger-ui.enabled", boolean.class, true)) {
            violations.add("springdoc.swagger-ui.enabled 必须为 false");
        }

        // ⑥ 表结构由 Flyway 独家持有
        String ddlAuto = env.getProperty("spring.jpa.hibernate.ddl-auto", "");
        if (!"none".equalsIgnoreCase(ddlAuto.trim())) {
            violations.add("spring.jpa.hibernate.ddl-auto 必须为 none（现为 " + ddlAuto + "）");
        }

        // ⑦ 演示数据只进开发库
        String locations = env.getProperty("spring.flyway.locations", "");
        if (locations.contains("db/seed")) {
            violations.add("spring.flyway.locations 含 db/seed（生产只跑 classpath:db/migration）");
        }

        if (!violations.isEmpty()) {
            throw new IllegalStateException("ProdConfigGuard 拒绝启动：" + violations.size() + " 项配置违例\n"
                + violations.stream().map(v -> "  - " + v).collect(Collectors.joining("\n"))
                + "\n本地开发确要用不安全默认值：--app.insecure-allowed=true（登记于 harness/env.md）");
        }
    }

    private void requireSecret(List<String> violations, String key) {
        String value = env.getProperty(key, "");
        int bytes = value.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < MIN_SECRET_BYTES) {
            violations.add(key + " 长度 " + bytes + " UTF-8 字节 < " + MIN_SECRET_BYTES + "（必须经环境变量注入）");
        }
        if (KNOWN_DEFAULT_SECRETS.contains(value)) {
            violations.add(key + " 仍是仓库默认串（必须经环境变量注入）");
        }
    }
}

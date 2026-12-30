package com.myfirstproject.backend.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 启动守卫（harden-backend-for-public-launch R1 / 体检 H-1）。
 *
 * <p>判据是<b>默认强制 + 显式豁免</b>，不是 profile 名单——忘设 {@code SPRING_PROFILES_ACTIVE=prod}
 * 也躲不过守卫。所以这里用裸 {@link ApplicationContextRunner}（不加载 application.yml）：要验的是
 * "违例组合能否把上下文挡在门外"，真上下文的 DB/Redis 依赖只会把断言淹在噪声里。
 * 属性缺失即违例 ⇒ 合规用例必须逐键显式给值（{@link #SAFE}）。
 */
class ProdConfigGuardTest {

    /** 仓库里的三个已知默认串（application.yml 明文）；命中任一即违例——这张表只住在守卫里。 */
    private static final String DEFAULT_JWT = "dev-only-insecure-secret-do-not-use-in-prod";
    private static final String DEFAULT_CURSOR = "dev-only-insecure-cursor-secret";
    private static final String DEFAULT_PV_SALT = "dev-only-insecure-pv-salt";

    /** 七项全合规（清单见 design D1）：守卫对此 SHALL 放行。 */
    private static final String[] SAFE = {
        "app.jwt-secret=0123456789abcdef0123456789abcdef",
        "app.cursor-secret=fedcba9876543210fedcba9876543210",
        "app.pv-salt=0f1e2d3c4b5a69788796a5b4c3d2e1f0",
        "spring.datasource.password=str0ng-db-pass",
        "spring.data.redis.password=str0ng-redis-pass",
        "spring.mail.host=smtp.example.com",
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.locations=classpath:db/migration"
    };

    /** 七项全违例（就是今天裸启动的样子）：只用于"豁免/不看 profile"两条。 */
    private static final String[] INSECURE = {
        "app.jwt-secret=" + DEFAULT_JWT,
        "app.cursor-secret=" + DEFAULT_CURSOR,
        "app.pv-salt=" + DEFAULT_PV_SALT,
        "spring.datasource.password=123456",
        "spring.data.redis.password=",
        "spring.mail.host=",
        "springdoc.api-docs.enabled=true",
        "springdoc.swagger-ui.enabled=true",
        "spring.jpa.hibernate.ddl-auto=update",
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed"
    };

    /** 一次启动的结果：上下文是否真起来了 + 失败时整条异常链拼出的消息。 */
    private record Outcome(boolean started, String failure) {
    }

    // ===== 放行侧 =====

    @Test
    @DisplayName("七项全合规 ⇒ 放行（守卫不得误伤正确形态）")
    void safeConfigStarts() {
        assertThat(start(SAFE).started()).isTrue();
    }

    @Test
    @DisplayName("S1.3 显式豁免 ⇒ 七项全违例也放行（test profile 靠这条保持基座零改动）")
    void explicitOptOutSkipsEveryCheck() {
        assertThat(start(with(INSECURE, "app.insecure-allowed=true")).started()).isTrue();
    }

    // ===== 逐项违例（①–⑦）=====

    @Test
    @DisplayName("S1.1 清单① jwt-secret 仍是仓库默认串 ⇒ 拒启动并点名 app.jwt-secret")
    void defaultJwtSecretRejected() {
        assertThat(failureMessageOf("app.jwt-secret=" + DEFAULT_JWT)).contains("app.jwt-secret");
    }

    @Test
    @DisplayName("S1.1 清单① cursor-secret / pv-salt 默认串同样被拒")
    void defaultCursorAndPvSaltRejected() {
        assertThat(failureMessageOf("app.cursor-secret=" + DEFAULT_CURSOR)).contains("app.cursor-secret");
        assertThat(failureMessageOf("app.pv-salt=" + DEFAULT_PV_SALT)).contains("app.pv-salt");
    }

    @Test
    @DisplayName("清单① 短密钥（&lt;32 UTF-8 字节）与空值同样被拒")
    void shortOrBlankSecretRejected() {
        assertThat(failureMessageOf("app.jwt-secret=thirty-one-chars-long-aaaaaaaaa")).contains("app.jwt-secret");
        assertThat(failureMessageOf("app.jwt-secret=")).contains("app.jwt-secret");
    }

    @Test
    @DisplayName("清单① 非 ASCII 密钥按 UTF-8 字节数判（16 个汉字 = 48 字节，够）")
    void secretLengthIsUtf8Bytes() {
        assertThat(start(merged("app.jwt-secret=汉字密钥汉字密钥汉字密钥汉字密钥")).started()).isTrue();
    }

    @Test
    @DisplayName("清单② DB 口令为空或仍是 123456 ⇒ 拒启动并点名 spring.datasource.password")
    void weakDatasourcePasswordRejected() {
        assertThat(failureMessageOf("spring.datasource.password=")).contains("spring.datasource.password");
        assertThat(failureMessageOf("spring.datasource.password=123456")).contains("spring.datasource.password");
    }

    @Test
    @DisplayName("清单③ Redis 无口令 ⇒ 拒启动（排行榜缓存可被任意写）")
    void anonymousRedisRejected() {
        assertThat(failureMessageOf("spring.data.redis.password=")).contains("spring.data.redis.password");
    }

    @Test
    @DisplayName("清单④ spring.mail.host 缺失 ⇒ 拒启动（否则邮箱验证活票进日志）")
    void missingMailHostRejected() {
        assertThat(failureMessageOf("spring.mail.host=")).contains("spring.mail.host");
    }

    @Test
    @DisplayName("清单⑤ 文档端点或 Swagger UI 开着 ⇒ 各自点名")
    void springdocMustBeOff() {
        assertThat(failureMessageOf("springdoc.api-docs.enabled=true")).contains("springdoc.api-docs.enabled");
        assertThat(failureMessageOf("springdoc.swagger-ui.enabled=true")).contains("springdoc.swagger-ui.enabled");
    }

    @Test
    @DisplayName("清单⑥ ddl-auto 非 none ⇒ 拒启动（生产不得让 Hibernate 改表）")
    void ddlAutoMustBeNone() {
        assertThat(failureMessageOf("spring.jpa.hibernate.ddl-auto=update"))
            .contains("spring.jpa.hibernate.ddl-auto");
    }

    @Test
    @DisplayName("清单⑦ flyway locations 含种子 ⇒ 拒启动（演示数据不得进生产库）")
    void seedLocationRejected() {
        assertThat(failureMessageOf("spring.flyway.locations=classpath:db/migration,classpath:db/seed"))
            .contains("spring.flyway.locations");
    }

    // ===== 违例列全 + 判据与 profile 无关 =====

    @Test
    @DisplayName("S1.2 多违例同时成立 ⇒ 单次启动失败的消息把 ③⑤⑥⑦ 一次列全")
    void allViolationsListedAtOnce() {
        String message = failureMessageOf(
            "spring.data.redis.password=",
            "springdoc.api-docs.enabled=true",
            "springdoc.swagger-ui.enabled=true",
            "spring.jpa.hibernate.ddl-auto=update",
            "spring.flyway.locations=classpath:db/migration,classpath:db/seed");
        assertThat(message)
            .contains("spring.data.redis.password")
            .contains("springdoc.api-docs.enabled")
            .contains("springdoc.swagger-ui.enabled")
            .contains("spring.jpa.hibernate.ddl-auto")
            .contains("spring.flyway.locations");
    }

    @Test
    @DisplayName("守卫不看 profile：全违例 + 显式激活 prod 照样被拒（豁免只认 app.insecure-allowed）")
    void guardIsProfileAgnostic() {
        Outcome outcome = start(with(INSECURE, "spring.profiles.active=prod"));
        assertThat(outcome.started()).isFalse();
        assertThat(outcome.failure()).contains("app.jwt-secret");
    }

    // ===== S1.4 prod 形态：关键键无兜底默认（缺 env 即占位符解析失败，先于守卫） =====

    @Test
    @DisplayName("S1.4 application-prod.yml：DB/Redis 凭据全是无兜底的 ${ENV}")
    void prodYamlHasNoFallbackForCredentials() throws IOException {
        String yaml = prodYaml();
        assertThat(yaml).containsPattern("(?m)^\\s*url:\\s*\\$\\{DB_URL\\}$");
        assertThat(yaml).containsPattern("(?m)^\\s*username:\\s*\\$\\{DB_USER\\}$");
        assertThat(yaml).containsPattern("(?m)^\\s*password:\\s*\\$\\{DB_PASSWORD\\}$");
        assertThat(yaml).containsPattern("(?m)^\\s*password:\\s*\\$\\{REDIS_PASSWORD\\}$");
    }

    @Test
    @DisplayName("application-prod.yml：ddl-auto=none、locations 去种子、写门开、代理可覆盖")
    void prodYamlShape() throws IOException {
        String yaml = prodYaml();
        assertThat(yaml).containsPattern("(?m)^\\s*ddl-auto:\\s*none\\s*$");
        assertThat(yaml).contains("classpath:db/migration");
        assertThat(yaml).doesNotContain("db/seed");
        assertThat(yaml).containsPattern("(?m)^\\s*require-bff-client:\\s*true\\s*$");
        assertThat(yaml).contains("TRUSTED_PROXIES");
        // D2：转发地址采信策略只进基线 yml（全 profile 生效），prod 不重复设。
        assertThat(yaml).doesNotContain("forward-headers-strategy");
    }

    // ===== 夹具 =====

    /**
     * 启动一次并如实回报。
     *
     * <p>坑（实测）：runner 把"启动失败"的上下文也照样交给消费者——消费者只要不碰它，{@code run()}
     * 就正常返回，"守卫拦下启动"会静悄悄溜过去（本用例首版就是这么假绿的）。所以必须先摸一下上下文
     * （未启动的替身在方法调用处直接抛），才允许把"没抛异常"当成"启动成功"。
     */
    private static Outcome start(String[] properties) {
        AtomicBoolean started = new AtomicBoolean();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        try {
            new ApplicationContextRunner()
                .withUserConfiguration(ProdConfigGuard.class)
                .withPropertyValues(properties)
                .run(ctx -> {
                    ctx.getBeanNamesForType(Object.class);
                    started.set(true);
                });
        } catch (Throwable t) {
            thrown.set(t);
        }
        return new Outcome(started.get(), thrown.get() == null ? "" : messageChain(thrown.get()));
    }

    /** 违例用例：启动必须被挡下；返回异常链消息，供断言点名违例项。 */
    private static String failureMessageOf(String... overrides) {
        Outcome outcome = start(merged(overrides));
        assertThat(outcome.started()).as("违例组合应把启动挡下来（上下文竟起来了）").isFalse();
        assertThat(outcome.failure()).as("应留下异常链").isNotEmpty();
        return outcome.failure();
    }

    private static String[] merged(String... overrides) {
        return with(SAFE, overrides);
    }

    /** 基线 + 覆盖项，按键去重（同键后写者胜——不去重时"覆盖"看着生效其实未必）。 */
    private static String[] with(String[] base, String... overrides) {
        Map<String, String> byKey = new LinkedHashMap<>();
        for (String kv : base) {
            put(byKey, kv);
        }
        for (String kv : overrides) {
            put(byKey, kv);
        }
        return byKey.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    private static void put(Map<String, String> target, String keyValue) {
        int split = keyValue.indexOf('=');
        target.put(keyValue.substring(0, split), keyValue.substring(split + 1));
    }

    private static String messageChain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null && c != c.getCause(); c = c.getCause()) {
            sb.append(c.getClass().getName()).append(": ").append(c.getMessage()).append('\n');
        }
        return sb.toString();
    }

    private static String prodYaml() throws IOException {
        try (InputStream in = ProdConfigGuardTest.class.getResourceAsStream("/application-prod.yml")) {
            assertThat(in).as("application-prod.yml 必须在主资源里（生产形态件）").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }
}

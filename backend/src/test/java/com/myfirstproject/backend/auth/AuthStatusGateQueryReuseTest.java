package com.myfirstproject.backend.auth;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.myfirstproject.backend.auth.AuthStatusGate.Gate;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * delta S13.4：代次闸门不得给受保护请求再加一次 DB 往返。
 * 纯单测（不起 Spring、不连库）——用手写计数 JdbcTemplate 钉住"每次裁决恰好一条 SQL、
 * 且那一条同时取回 status 与 passwordChangedAt"。用 JdbcTemplate 子类而非 mock 框架，
 * 与本仓 JwtServiceTest 手写 fakes 的风格一致。
 */
class AuthStatusGateQueryReuseTest {

    /** 记录每条被请求的 SQL，并把预置行喂给 RowMapper；永不触碰 DataSource。 */
    static class CountingJdbc extends JdbcTemplate {
        final List<String> sqls = new ArrayList<>();
        String status = "active";
        Timestamp passwordChangedAt = null;
        boolean returnNoRow = false;

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            sqls.add(sql);
            if (returnNoRow) return List.of();
            ResultSet rs = (ResultSet) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {ResultSet.class}, (proxy, method, methodArgs) -> switch (method.getName()) {
                        case "getString" -> "status".equals(methodArgs[0]) ? status : null;
                        case "getTimestamp" -> "passwordChangedAt".equals(methodArgs[0]) ? passwordChangedAt : null;
                        case "toString" -> "fakeResultSet";
                        default -> throw new IllegalStateException(
                                "AuthStatusGate 用到了未预置的 ResultSet 方法：" + method.getName());
                    });
            try {
                return List.of(rowMapper.mapRow(rs, 0));
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void gateOfReadsStatusAndEpochInOneQuery() {
        CountingJdbc jdbc = new CountingJdbc();
        Instant epoch = Instant.parse("2026-12-26T12:00:00Z").plusMillis(123);
        jdbc.passwordChangedAt = Timestamp.from(epoch);
        AuthStatusGate gate = new AuthStatusGate(jdbc);

        Gate result = gate.gateOf("user-1");

        assertThat(jdbc.sqls).as("一次裁决只允许一条 SQL").hasSize(1);
        assertThat(jdbc.sqls.get(0))
                .as("同一条 SQL 必须同时取回两列，否则就是两次往返")
                .contains("status").contains("passwordChangedAt").contains("users");
        assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(result.passwordChangedAt()).isEqualTo(epoch);
    }

    @Test
    void nullEpochMeansSingleCredentialGeneration() {
        CountingJdbc jdbc = new CountingJdbc();
        AuthStatusGate gate = new AuthStatusGate(jdbc);

        Gate result = gate.gateOf("user-2");

        assertThat(jdbc.sqls).hasSize(1);
        assertThat(result.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(result.passwordChangedAt()).as("从未改密 → 不加严").isNull();
    }

    @Test
    void missingRowIsDeletedWithNullEpoch() {
        CountingJdbc jdbc = new CountingJdbc();
        jdbc.returnNoRow = true;

        Gate result = new AuthStatusGate(jdbc).gateOf("user-3");

        assertThat(jdbc.sqls).hasSize(1);
        assertThat(result.status()).isEqualTo(UserStatus.DELETED);
        assertThat(result.passwordChangedAt()).isNull();
    }

    @Test
    void statusOfDelegatesToTheSameSingleQuery() {
        CountingJdbc jdbc = new CountingJdbc();
        jdbc.status = "locked";

        UserStatus status = new AuthStatusGate(jdbc).statusOf("user-4");

        assertThat(status).isEqualTo(UserStatus.LOCKED);
        assertThat(jdbc.sqls).as("statusOf 复用 gateOf，不得留第二条旧 SQL").hasSize(1);
        assertThat(jdbc.sqls.get(0)).contains("passwordChangedAt");
    }

    @Test
    void rejectionSemanticsUnchangedByGateRecord() {
        assertThat(AuthStatusGate.rejectionFor(UserStatus.ACTIVE, "AUTH_REQUIRED", "x")).isNull();
        assertThat(AuthStatusGate.rejectionFor(UserStatus.LOCKED, "AUTH_REQUIRED", "x").status().value())
                .isEqualTo(423);
        assertThat(AuthStatusGate.rejectionFor(UserStatus.EMAIL_UNVERIFIED, "AUTH_REQUIRED", "x").code())
                .isEqualTo("EMAIL_UNVERIFIED");
        assertThat(AuthStatusGate.rejectionFor(UserStatus.DELETED, "AUTH_REQUIRED", "x").code())
                .as("S9.3 防探测：deleted 沿用调用方的 code，绝不被代次闸门改写")
                .isEqualTo("AUTH_REQUIRED");
    }
}
